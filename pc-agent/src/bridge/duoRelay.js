import crypto from 'node:crypto';
import WebSocket from 'ws';
import { EventEmitter } from 'node:events';
import { detectNetworkAddresses } from '../utils/network.js';
import { createLogger } from '../utils/logger.js';

const log = createLogger('DuoRelay');

// Reuses DUO's proven zero-config encrypted MQTT-over-WSS rendezvous brokers
// so PC <-> Android stays online across the Internet even when Cloudflare Tunnel hits HTTP 429!
export const DUO_MQTT_BROKERS = [
  'wss://broker.emqx.io:8084/mqtt',
  'wss://broker.hivemq.com:8884/mqtt',
];

export function computeDuoTopicHash(deviceId) {
  const clean = String(deviceId || '').trim().toLowerCase();
  return crypto.createHash('sha256').update(`ag-duo-topic-v1:${clean}`).digest('hex').slice(0, 32);
}

export function deriveDuoAesKey(deviceId, token) {
  const clean = String(deviceId || '').trim().toLowerCase();
  return crypto.createHash('sha256').update(`ag-duo-key-v1:${clean}:${String(token || '').trim()}`).digest();
}

export function encryptDuoEnvelope(deviceId, token, payloadObj) {
  const key = deriveDuoAesKey(deviceId, token);
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv('aes-256-gcm', key, iv);
  const pt = Buffer.from(JSON.stringify(payloadObj), 'utf8');
  const ct = Buffer.concat([cipher.update(pt), cipher.final()]);
  const tag = cipher.getAuthTag();
  return JSON.stringify({
    v: 1,
    iv: iv.toString('base64'),
    ct: ct.toString('base64'),
    tag: tag.toString('base64'),
    ts: Date.now(),
  });
}

export function decryptDuoEnvelope(deviceId, token, envelopeText) {
  try {
    const env = typeof envelopeText === 'string' ? JSON.parse(envelopeText) : envelopeText;
    if (!env || env.v !== 1 || !env.iv || !env.ct || !env.tag) return null;
    const key = deriveDuoAesKey(deviceId, token);
    const decipher = crypto.createDecipheriv('aes-256-gcm', key, Buffer.from(env.iv, 'base64'));
    decipher.setAuthTag(Buffer.from(env.tag, 'base64'));
    const pt = Buffer.concat([
      decipher.update(Buffer.from(env.ct, 'base64')),
      decipher.final(),
    ]).toString('utf8');
    return JSON.parse(pt);
  } catch {
    return null;
  }
}

// ===== Minimal Zero-Dependency MQTT 3.1.1 over WebSocket Codec (from DUO) =====

function encodeRemainingLength(len) {
  const bytes = [];
  let x = len;
  do {
    let digit = x % 128;
    x = Math.floor(x / 128);
    if (x > 0) digit |= 0x80;
    bytes.push(digit);
  } while (x > 0);
  return Buffer.from(bytes);
}

function encodeMqttUtf8(str) {
  const buf = Buffer.from(String(str), 'utf8');
  const out = Buffer.allocUnsafe(2 + buf.length);
  out.writeUInt16BE(buf.length, 0);
  buf.copy(out, 2);
  return out;
}

export function buildMqttConnectPacket(clientId, keepAliveSec = 45) {
  const varHeader = Buffer.concat([
    encodeMqttUtf8('MQTT'),
    Buffer.from([0x04, 0x02]),
    Buffer.from([(keepAliveSec >> 8) & 0xff, keepAliveSec & 0xff]),
  ]);
  const body = Buffer.concat([varHeader, encodeMqttUtf8(clientId)]);
  return Buffer.concat([Buffer.from([0x10]), encodeRemainingLength(body.length), body]);
}

export function buildMqttSubscribePacket(packetId, topic) {
  const body = Buffer.concat([
    Buffer.from([(packetId >> 8) & 0xff, packetId & 0xff]),
    encodeMqttUtf8(topic),
    Buffer.from([0x00]),
  ]);
  return Buffer.concat([Buffer.from([0x82]), encodeRemainingLength(body.length), body]);
}

export function buildMqttPublishPacket(topic, payload, retain = false) {
  const payloadBuf = Buffer.isBuffer(payload) ? payload : Buffer.from(String(payload), 'utf8');
  const body = Buffer.concat([encodeMqttUtf8(topic), payloadBuf]);
  const headerByte = retain ? 0x31 : 0x30;
  return Buffer.concat([Buffer.from([headerByte]), encodeRemainingLength(body.length), body]);
}

export function buildMqttPingreqPacket() {
  return Buffer.from([0xc0, 0x00]);
}

export function parseMqttPackets(buf) {
  const packets = [];
  let off = 0;
  while (off + 2 <= buf.length) {
    const header = buf[off];
    const type = (header >> 4) & 0x0f;
    let mul = 1;
    let remLen = 0;
    let pos = off + 1;
    let completeLen = false;
    while (pos < buf.length && pos < off + 5) {
      const b = buf[pos++];
      remLen += (b & 0x7f) * mul;
      if ((b & 0x80) === 0) {
        completeLen = true;
        break;
      }
      mul *= 128;
    }
    if (!completeLen) break;
    const total = pos - off + remLen;
    if (off + total > buf.length) break;

    if (type === 3) {
      const qos = (header >> 1) & 0x03;
      if (pos + 2 <= off + total) {
        const tLen = buf.readUInt16BE(pos);
        const tStart = pos + 2;
        const tEnd = tStart + tLen;
        if (tEnd <= off + total) {
          const topic = buf.subarray(tStart, tEnd).toString('utf8');
          const pStart = qos > 0 ? tEnd + 2 : tEnd;
          const payload = buf.subarray(pStart, off + total);
          packets.push({ type, topic, payload });
        }
      }
    } else {
      packets.push({ type });
    }
    off += total;
  }
  return { packets, rest: off > 0 ? buf.subarray(off) : buf };
}

/**
 * DUO-powered zero-VPS encrypted Internet Rendezvous & Real-time Command Relay:
 * - Maintains encrypted WSS connections to redundant MQTT brokers.
 * - Continuously broadcasts live LAN/VPN/Tunnel/RDP endpoints + native Antigravity status.
 * - Accepts AES-256-GCM encrypted RPC commands (`ping`, `agy_run`, `live_prefs`, `live_draft`)
 *   and responds in < 300ms worldwide — completely immune to Cloudflare 429 limits!
 */
export class DuoInternetRelay extends EventEmitter {
  constructor({ config, getBeaconPayload, onCommand }) {
    super();
    this.config = config;
    this.getBeaconPayload = getBeaconPayload;
    this.onCommand = onCommand;
    this.sockets = new Map(); // brokerUrl -> { ws, rxBuf, ready, pingTimer }
    this.reconnectTimers = new Map();
    this.beaconTimer = null;
    this.disposed = false;
    this.nextPacketId = 1;
  }

  getTopics() {
    const hash = computeDuoTopicHash(this.config.deviceId);
    return {
      hash,
      info: `ag/r/v1/${hash}/info`,
      cmd: `ag/r/v1/${hash}/cmd`,
      res: `ag/r/v1/${hash}/res`,
      prefs: `ag/r/v1/${hash}/prefs`,
    };
  }

  isReady() {
    for (const s of this.sockets.values()) {
      if (s.ready && s.ws.readyState === 1) return true;
    }
    return false;
  }

  getStatus() {
    let connected = 0;
    for (const s of this.sockets.values()) {
      if (s.ready && s.ws.readyState === 1) connected++;
    }
    return {
      enabled: this.config.desktopControl?.duoRelayEnabled !== false,
      ready: connected > 0,
      brokersConnected: connected,
      totalBrokers: DUO_MQTT_BROKERS.length,
      topicHash: computeDuoTopicHash(this.config.deviceId).slice(0, 12),
    };
  }

  start() {
    if (this.config.desktopControl?.duoRelayEnabled === false) return;
    this.disposed = false;
    for (const brokerUrl of DUO_MQTT_BROKERS) {
      this.connectBroker(brokerUrl);
    }
    if (this.beaconTimer) clearInterval(this.beaconTimer);
    this.beaconTimer = setInterval(() => this.publishBeacon(), 45_000);
  }

  stop() {
    this.disposed = true;
    if (this.beaconTimer) {
      clearInterval(this.beaconTimer);
      this.beaconTimer = null;
    }
    for (const t of this.reconnectTimers.values()) clearTimeout(t);
    this.reconnectTimers.clear();
    for (const entry of this.sockets.values()) {
      if (entry.pingTimer) clearInterval(entry.pingTimer);
      try { entry.ws.close(); } catch { /* ignore */ }
    }
    this.sockets.clear();
  }

  connectBroker(brokerUrl) {
    if (this.disposed) return;
    const prev = this.sockets.get(brokerUrl);
    if (prev) {
      if (prev.pingTimer) clearInterval(prev.pingTimer);
      try { prev.ws.close(); } catch { /* ignore */ }
    }

    const ws = new WebSocket(brokerUrl, 'mqtt', {
      perMessageDeflate: false,
      handshakeTimeout: 8000,
    });
    const entry = { ws, rxBuf: Buffer.alloc(0), ready: false, pingTimer: null };
    this.sockets.set(brokerUrl, entry);

    const topics = this.getTopics();

    ws.on('open', () => {
      const cid = `ag-h-${crypto.randomBytes(6).toString('hex')}`;
      ws.send(buildMqttConnectPacket(cid, 45));
      entry.pingTimer = setInterval(() => {
        if (ws.readyState === 1) ws.send(buildMqttPingreqPacket());
      }, 30_000);
    });

    ws.on('message', async (data) => {
      const chunk = Buffer.isBuffer(data) ? data : Buffer.from(data);
      entry.rxBuf = Buffer.concat([entry.rxBuf, chunk]);
      const { packets, rest } = parseMqttPackets(entry.rxBuf);
      entry.rxBuf = rest;

      for (const pkt of packets) {
        if (pkt.type === 2) {
          // CONNACK -> subscribe to cmd topic & broadcast live beacon
          entry.ready = true;
          ws.send(buildMqttSubscribePacket(this.nextPacketId++, topics.cmd));
          this.publishBeacon();
          this.emit('statusChanged', this.getStatus());
          log.info(`DUO Internet Relay sẵn sàng qua ${brokerUrl}`);
        } else if (pkt.type === 3 && pkt.topic === topics.cmd && pkt.payload) {
          const cmd = decryptDuoEnvelope(this.config.deviceId, this.config.bridge?.token, pkt.payload.toString('utf8'));
          if (!cmd || !cmd.id) continue;
          try {
            const reply = await this.onCommand?.(cmd);
            if (reply !== undefined) {
              const env = encryptDuoEnvelope(this.config.deviceId, this.config.bridge?.token, {
                id: cmd.id,
                ok: true,
                ts: Date.now(),
                ...reply,
              });
              this.broadcastPublish(topics.res, env, false);
            }
          } catch (err) {
            const env = encryptDuoEnvelope(this.config.deviceId, this.config.bridge?.token, {
              id: cmd.id,
              ok: false,
              error: err.message,
              ts: Date.now(),
            });
            this.broadcastPublish(topics.res, env, false);
          }
        }
      }
    });

    const scheduleReconnect = () => {
      if (entry.pingTimer) {
        clearInterval(entry.pingTimer);
        entry.pingTimer = null;
      }
      entry.ready = false;
      this.emit('statusChanged', this.getStatus());
      if (this.disposed) return;
      if (this.reconnectTimers.has(brokerUrl)) return;
      const t = setTimeout(() => {
        this.reconnectTimers.delete(brokerUrl);
        this.connectBroker(brokerUrl);
      }, 10_000);
      this.reconnectTimers.set(brokerUrl, t);
    };

    ws.on('close', scheduleReconnect);
    ws.on('error', () => { /* close fires next */ });
  }

  broadcastPublish(topic, payload, retain = false) {
    const pkt = buildMqttPublishPacket(topic, payload, retain);
    for (const s of this.sockets.values()) {
      if (s.ready && s.ws.readyState === 1) {
        try { s.ws.send(pkt); } catch { /* ignore */ }
      }
    }
  }

  publishBeacon() {
    if (!this.isReady()) return;
    const net = detectNetworkAddresses();
    const extra = this.getBeaconPayload?.() || {};
    const body = {
      deviceId: this.config.deviceId,
      deviceName: this.config.deviceName,
      lanIp: net.primaryLan,
      tailscaleIp: net.tailscale || null,
      port: this.config.bridge?.port || 4810,
      online: true,
      ts: Date.now(),
      ...extra,
    };
    const env = encryptDuoEnvelope(this.config.deviceId, this.config.bridge?.token, body);
    this.broadcastPublish(this.getTopics().info, env, true);
  }

  publishLivePrefs(prefs) {
    if (!this.isReady() || !prefs) return;
    const env = encryptDuoEnvelope(this.config.deviceId, this.config.bridge?.token, {
      type: 'live_prefs_update',
      prefs,
      ts: Date.now(),
    });
    this.broadcastPublish(this.getTopics().prefs, env, true);
  }

  publishLiveDraft(ev) {
    if (!this.isReady() || !ev) return;
    const env = encryptDuoEnvelope(this.config.deviceId, this.config.bridge?.token, {
      type: 'live_draft_update',
      text: ev.text || '',
      source: ev.source || 'pc',
      updatedAtMs: ev.updatedAtMs || Date.now(),
    });
    this.broadcastPublish(this.getTopics().prefs, env, false);
  }
}
