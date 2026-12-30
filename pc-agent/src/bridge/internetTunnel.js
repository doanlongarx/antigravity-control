import { spawn, execFile } from 'node:child_process';
import fs from 'node:fs';
import https from 'node:https';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { createLogger } from '../utils/logger.js';

const log = createLogger('InternetTunnel');

const CLOUDFLARED_WIN_URL =
  'https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-windows-amd64.exe';
const CLOUDFLARED_LINUX_URL =
  'https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64';

/**
 * Probes a local TCP port quickly (reused from DUO rdpManager).
 */
export function probeTcpPort(host, port, timeoutMs = 500) {
  return new Promise((resolve) => {
    let settled = false;
    const sock = net.connect({ host, port });
    const done = (ok) => {
      if (settled) return;
      settled = true;
      try { sock.destroy(); } catch { /* ignore */ }
      resolve(ok);
    };
    sock.setTimeout(timeoutMs);
    sock.once('connect', () => done(true));
    sock.once('timeout', () => done(false));
    sock.once('error', () => done(false));
  });
}

/**
 * Inspects Windows RDP readiness (reused from DUO's rdpManager) so Android users can see
 * whether full Windows Remote Desktop (:3389) is also ready alongside Antigravity Control.
 */
export async function inspectWindowsRdpQuick() {
  const username = (() => {
    try { return os.userInfo().username || 'Administrator'; } catch { return 'Administrator'; }
  })();
  if (process.platform !== 'win32') {
    return { supported: false, enabled: false, listening: false, port: 3389, username };
  }
  const listening = await probeTcpPort('127.0.0.1', 3389, 450);
  return {
    supported: true,
    enabled: listening,
    listening,
    port: 3389,
    username,
  };
}

/**
 * Locates an existing `cloudflared` binary — proactively reusing DUO's already-cached
 * `%APPDATA%/duo-windows/bin/cloudflared.exe` when installed on the same PC (0 MB duplicate!).
 */
export function findExistingCloudflared(dataDir) {
  const binName = process.platform === 'win32' ? 'cloudflared.exe' : 'cloudflared';
  const appData = process.env.APPDATA || path.join(os.homedir(), 'AppData', 'Roaming');
  const candidates = [
    dataDir ? path.join(dataDir, 'bin', binName) : '',
    path.join(appData, 'duo-windows', 'bin', binName), // Reuse DUO's binary directly!
    path.join(appData, 'antigravity-control-support', 'bin', binName),
    path.join(os.homedir(), '.antigravity-control', 'bin', binName),
    'C:\\Program Files\\cloudflared\\cloudflared.exe',
    'C:\\Program Files (x86)\\cloudflared\\cloudflared.exe',
    '/usr/local/bin/cloudflared',
    '/usr/bin/cloudflared',
  ];
  for (const c of candidates) {
    try {
      if (c && fs.existsSync(c) && fs.statSync(c).size > 5 * 1024 * 1024) {
        return c;
      }
    } catch {
      // ignore
    }
  }
  return null;
}

export function isCloudflareRateLimited(text) {
  const t = String(text || '').toLowerCase();
  return t.includes('status 429') || t.includes('too many requests') || t.includes('rate limit');
}

/**
 * Zero-Config Worldwide Internet Tunnel Manager (adopted from DUO's proven `internetRemote.ts`):
 * - Opens a free encrypted HTTPS + WSS Cloudflare Quick Tunnel (`--protocol http2`) straight to local Bridge (:4810).
 * - Works behind NAT / CGNAT / firewalls / 4G / 5G from anywhere on Earth with ZERO VPS and ZERO router port-forwarding!
 * - Built-in watchdog auto-probes `/api/ping` over the live tunnel and auto-restarts on ISP IP change or drop.
 * - Protected end-to-end by cryptographic `Bearer` token enforced by `DesktopBridgeServer`.
 */
export class InternetTunnelManager extends EventEmitter {
  constructor({ port = 4810, dataDir = null, enabled = true } = {}) {
    super();
    this.port = port;
    this.dataDir = dataDir || path.join(os.homedir(), '.antigravity-control');
    this.enabled = enabled;
    this.state = enabled ? 'idle' : 'disabled';
    this.statusMessage = enabled ? 'Chưa khởi động đường hầm Internet' : 'Đã tắt kết nối Internet toàn cầu';
    this.tunnelUrl = '';
    this.lastError = null;
    this.proc = null;
    this.restartTimer = null;
    this.watchdogTimer = null;
    this.healthFailCount = 0;
    this.exitStreak = 0;
    this.downloading = false;
    this.disposed = false;
    this.binaryPath = null;
  }

  getStatus() {
    const ready = this.enabled && Boolean(this.tunnelUrl);
    return {
      enabled: this.enabled,
      ready,
      state: ready ? 'ready' : this.state,
      tunnelUrl: this.tunnelUrl,
      statusMessage: ready ? 'Sẵn sàng kết nối từ mọi nơi trên thế giới (HTTPS/WSS)' : this.statusMessage,
      lastError: this.lastError,
      binaryPath: this.binaryPath,
    };
  }

  emitStatus() {
    this.emit('statusChanged', this.getStatus());
  }

  async start() {
    this.disposed = false;
    if (!this.enabled) {
      this.state = 'disabled';
      this.statusMessage = 'Đã tắt kết nối Internet toàn cầu';
      this.emitStatus();
      return this.getStatus();
    }
    await this.bringOnline();
    return this.getStatus();
  }

  async setEnabled(enabled) {
    this.enabled = Boolean(enabled);
    if (!this.enabled) {
      this.stopTunnelProcess();
      this.state = 'disabled';
      this.lastError = null;
      this.statusMessage = 'Đã tắt kết nối Internet toàn cầu';
      this.emitStatus();
      return this.getStatus();
    }
    this.disposed = false;
    await this.bringOnline();
    return this.getStatus();
  }

  async restart() {
    if (!this.enabled) return this.getStatus();
    this.exitStreak = 0;
    this.stopTunnelProcess();
    await this.bringOnline();
    return this.getStatus();
  }

  stop() {
    this.disposed = true;
    this.stopTunnelProcess();
  }

  stopTunnelProcess() {
    if (this.restartTimer) {
      clearTimeout(this.restartTimer);
      this.restartTimer = null;
    }
    if (this.watchdogTimer) {
      clearInterval(this.watchdogTimer);
      this.watchdogTimer = null;
    }
    if (this.proc) {
      try {
        if (process.platform === 'win32' && this.proc.pid) {
          spawn('taskkill', ['/PID', String(this.proc.pid), '/T', '/F'], { windowsHide: true });
        } else {
          this.proc.kill('SIGTERM');
        }
      } catch {
        // ignore
      }
      this.proc = null;
    }
    const hadUrl = Boolean(this.tunnelUrl);
    this.tunnelUrl = '';
    if (hadUrl) this.emit('tunnelClosed');
  }

  async ensureBinary() {
    const existing = findExistingCloudflared(this.dataDir);
    if (existing) {
      this.binaryPath = existing;
      return existing;
    }
    if (this.downloading) return null;
    this.downloading = true;
    this.state = 'downloading';
    this.statusMessage = 'Đang tải cloudflared (chỉ 1 lần) để mở kênh Internet toàn cầu…';
    this.lastError = null;
    this.emitStatus();

    const binName = process.platform === 'win32' ? 'cloudflared.exe' : 'cloudflared';
    const dest = path.join(this.dataDir, 'bin', binName);
    const tmp = `${dest}.part`;
    fs.mkdirSync(path.dirname(dest), { recursive: true });
    const url = process.platform === 'win32' ? CLOUDFLARED_WIN_URL : CLOUDFLARED_LINUX_URL;

    const download = (targetUrl, redirects = 6) =>
      new Promise((resolve) => {
        if (redirects <= 0 || this.disposed || !this.enabled) return resolve(false);
        const req = https.get(targetUrl, { headers: { 'User-Agent': 'AntigravityControl/1.13' }, timeout: 30_000 }, (res) => {
          if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location) {
            res.resume();
            download(res.headers.location, redirects - 1).then(resolve);
            return;
          }
          if (res.statusCode !== 200) {
            res.resume();
            return resolve(false);
          }
          const total = Number(res.headers['content-length'] || 0);
          let got = 0;
          let lastPct = -1;
          const out = fs.createWriteStream(tmp);
          res.on('data', (chunk) => {
            got += chunk.length;
            if (total > 0) {
              const pct = Math.min(99, Math.round((got / total) * 100));
              if (pct - lastPct >= 10) {
                lastPct = pct;
                this.statusMessage = `Đang tải thành phần Internet toàn cầu (${pct}%)…`;
                this.emitStatus();
              }
            }
          });
          res.pipe(out);
          out.on('finish', () => {
            out.close(() => {
              try {
                if (fs.existsSync(tmp) && fs.statSync(tmp).size > 5 * 1024 * 1024) {
                  fs.renameSync(tmp, dest);
                  if (process.platform !== 'win32') fs.chmodSync(dest, 0o755);
                  resolve(true);
                } else {
                  try { fs.unlinkSync(tmp); } catch { /* ignore */ }
                  resolve(false);
                }
              } catch {
                resolve(false);
              }
            });
          });
          out.on('error', () => {
            try { fs.unlinkSync(tmp); } catch { /* ignore */ }
            resolve(false);
          });
        });
        req.on('error', () => resolve(false));
        req.on('timeout', () => { req.destroy(); resolve(false); });
      });

    try {
      const ok = await download(url);
      if (ok && fs.existsSync(dest)) {
        this.binaryPath = dest;
        log.info(`Đã tải cloudflared về ${dest}`);
        return dest;
      }
      this.state = 'error';
      this.lastError = 'Không thể tải cloudflared. Kiểm tra kết nối Internet.';
      this.statusMessage = this.lastError;
      this.emitStatus();
      return null;
    } finally {
      this.downloading = false;
    }
  }

  async bringOnline() {
    if (this.disposed || !this.enabled) return;
    const bin = await this.ensureBinary();
    if (!bin || this.disposed || !this.enabled) return;
    this.spawnTunnel(bin);
  }

  spawnTunnel(binPath) {
    this.stopTunnelProcess();
    if (this.disposed || !this.enabled) return;

    this.state = 'connecting';
    this.statusMessage = 'Đang tạo đường hầm HTTPS/WSS toàn cầu (Cloudflare)…';
    this.lastError = null;
    this.emitStatus();

    try {
      const proc = spawn(
        binPath,
        ['tunnel', '--url', `http://127.0.0.1:${this.port}`, '--no-autoupdate', '--protocol', 'http2'],
        { windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] }
      );
      this.proc = proc;

      let sawRateLimit = false;
      const onData = (chunk) => {
        const text = chunk.toString('utf8');
        if (isCloudflareRateLimited(text)) {
          sawRateLimit = true;
        }
        const m = text.match(/https:\/\/[a-z0-9-]+\.trycloudflare\.com/i);
        if (m && m[0] !== this.tunnelUrl) {
          sawRateLimit = false;
          this.tunnelUrl = m[0];
          this.exitStreak = 0;
          this.healthFailCount = 0;
          this.lastError = null;
          this.state = 'ready';
          this.statusMessage = 'Sẵn sàng kết nối từ mọi nơi trên thế giới (HTTPS/WSS)';
          log.info(`Đường hầm Internet toàn cầu sẵn sàng: ${this.tunnelUrl}`);
          this.emit('tunnelReady', this.tunnelUrl);
          this.emitStatus();
          this.startWatchdog();
        }
      };

      proc.stdout.on('data', onData);
      proc.stderr.on('data', onData);

      proc.on('error', (err) => {
        if (this.proc !== proc) return;
        this.state = 'error';
        this.lastError = `Lỗi khởi chạy cloudflared: ${err.message}`;
        this.statusMessage = this.lastError;
        this.emitStatus();
      });

      proc.on('exit', (code) => {
        if (this.proc !== proc) return;
        this.proc = null;
        this.tunnelUrl = '';
        if (this.watchdogTimer) {
          clearInterval(this.watchdogTimer);
          this.watchdogTimer = null;
        }
        if (!this.disposed && this.enabled) {
          this.exitStreak += 1;
          const delayMs = sawRateLimit
            ? 10 * 60_000 // Back off 10 min on HTTP 429 so Cloudflare clears rate limit
            : Math.min(60_000, 3500 * Math.pow(2, Math.min(4, this.exitStreak - 1)));
          this.state = sawRateLimit ? 'rate_limited' : 'connecting';
          this.lastError = sawRateLimit
            ? 'Cloudflare tạm giới hạn tạo tunnel (HTTP 429). Dùng LAN hoặc Google Drive 4G Queue trong khi chờ.'
            : null;
          this.statusMessage = sawRateLimit
            ? 'Cloudflare tạm giới hạn (429) — tự thử lại sau 10 phút (vẫn nhận lệnh qua LAN & Drive 4G)'
            : `Đang tự nối lại đường hầm Internet (${Math.round(delayMs / 1000)}s)…`;
          log.warn(
            sawRateLimit
              ? 'Cloudflare Quick Tunnel tạm giới hạn HTTP 429 — nghỉ 10 phút trước khi thử lại (tránh bị khóa thêm).'
              : `Đường hầm Cloudflare ngắt (code=${code}), tự kết nối lại sau ${Math.round(delayMs / 1000)}s`
          );
          this.emitStatus();
          this.restartTimer = setTimeout(() => {
            if (!this.disposed && this.enabled) {
              const b = findExistingCloudflared(this.dataDir);
              if (b) this.spawnTunnel(b);
            }
          }, delayMs);
        }
      });
    } catch (err) {
      this.state = 'error';
      this.lastError = err.message;
      this.statusMessage = `Không mở được đường hầm: ${err.message}`;
      this.emitStatus();
    }
  }

  startWatchdog() {
    if (this.watchdogTimer) clearInterval(this.watchdogTimer);
    const startedAtMs = Date.now();
    this.watchdogTimer = setInterval(async () => {
      if (this.disposed || !this.enabled || !this.tunnelUrl) return;
      // Allow 90s warmup grace for trycloudflare DNS propagation so healthy tunnels are never killed early
      if (Date.now() - startedAtMs < 90_000) return;
      try {
        const res = await fetch(`${this.tunnelUrl}/api/ping`, { signal: AbortSignal.timeout(12_000) });
        if (res.ok) {
          this.healthFailCount = 0;
        } else {
          this.healthFailCount += 1;
        }
      } catch {
        this.healthFailCount += 1;
      }
      if (this.healthFailCount >= 5) {
        log.warn('Watchdog phát hiện đường hầm Internet bị treo kéo dài — tự khởi động lại…');
        this.healthFailCount = 0;
        this.restart();
      }
    }, 90_000);
  }
}

/**
 * 1-click Auto-Enable Windows Remote Desktop (RDP) via elevated PowerShell (reused from DUO).
 */
export function enableWindowsRdpElevated() {
  if (process.platform !== 'win32') return Promise.resolve({ ok: false, error: 'Chỉ hỗ trợ Windows' });
  const script = [
    'Set-ItemProperty -Path "HKLM:\\SYSTEM\\CurrentControlSet\\Control\\Terminal Server" -Name "fDenyTSConnections" -Value 0;',
    'Set-ItemProperty -Path "HKLM:\\SYSTEM\\CurrentControlSet\\Control\\Terminal Server\\WinStations\\RDP-Tcp" -Name "UserAuthentication" -Value 1;',
    'Enable-NetFirewallRule -DisplayGroup "Remote Desktop" -ErrorAction SilentlyContinue;',
    'Set-Service -Name TermService -StartupType Automatic -ErrorAction SilentlyContinue;',
    'Start-Service -Name TermService -ErrorAction SilentlyContinue;',
  ].join(' ');
  return new Promise((resolve) => {
    execFile(
      'powershell.exe',
      ['-NoProfile', '-Command', `Start-Process powershell -Verb RunAs -Wait -ArgumentList '-NoProfile -Command ${script.replace(/'/g, "''")}'`],
      { timeout: 30_000, windowsHide: true },
      (err) => resolve({ ok: !err, error: err?.message })
    );
  });
}
