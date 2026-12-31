import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import crypto from 'node:crypto';
import { WebSocketServer } from 'ws';
import { listProjectFiles, IgnoreFilter } from '../sync/ignoreFilter.js';
import { getGitInfo, getUnifiedDiff, switchBranch } from './gitService.js';
import { sendBundledLogsToTelegram, readRecentPcLogs } from '../utils/telegramLogSender.js';
import { buildPairingUri, renderSvgQr } from './qrPairing.js';
import { saveConfig } from '../config.js';
import { detectNetworkAddresses } from '../utils/network.js';
import { createLogger } from '../utils/logger.js';

const log = createLogger('BridgeServer');

function sendJson(res, status, data) {
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Headers': 'Authorization, Content-Type',
    'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
  });
  res.end(JSON.stringify(data));
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (c) => {
      total += c.length;
      if (total > 15 * 1024 * 1024) {
        reject(new Error('Body quá lớn (>15MB)'));
        req.destroy();
        return;
      }
      chunks.push(c);
    });
    req.on('end', () => {
      try {
        const str = Buffer.concat(chunks).toString('utf8').trim();
        resolve(str ? JSON.parse(str) : {});
      } catch {
        reject(new Error('JSON không hợp lệ'));
      }
    });
    req.on('error', reject);
  });
}

function isLocalhostRequest(req) {
  const ip = req.socket.remoteAddress || '';
  return ip === '127.0.0.1' || ip === '::1' || ip === '::ffff:127.0.0.1';
}

function safeResolveInProject(projectRoot, relPath) {
  const resolved = path.resolve(projectRoot, relPath);
  const rootWithSep = projectRoot.endsWith(path.sep) ? projectRoot : projectRoot + path.sep;
  if (resolved !== projectRoot && !resolved.startsWith(rootWithSep)) {
    throw new Error('Đường dẫn file nằm ngoài thư mục dự án');
  }
  return resolved;
}

export class DesktopBridgeServer {
  constructor({ config, watcher, syncEngine, agyRunner, driveAuth, quotaStore = null, modelCatalog = null, nativeWatcher = null, internetTunnel = null, desktopInjector = null, duoRelay = null, onQuotaRefreshRequested = null, onQuotaSwitchRequested = null, onQuotaSwitchRemoteStart = null, onQuotaSwitchRemoteCode = null, onQuotaSwitchRemoteCancel = null, onQuotaPrefsUpdated = null, onAndroidReplyReceived = null, onLivePrefsUpdated = null }) {
    this.config = config;
    this.watcher = watcher;
    this.syncEngine = syncEngine;
    this.agyRunner = agyRunner;
    this.driveAuth = driveAuth;
    this.quotaStore = quotaStore;
    this.modelCatalog = modelCatalog;
    this.nativeWatcher = nativeWatcher;
    this.internetTunnel = internetTunnel;
    this.desktopInjector = desktopInjector;
    this.duoRelay = duoRelay;
    this.onQuotaRefreshRequested = onQuotaRefreshRequested;
    this.onQuotaSwitchRequested = onQuotaSwitchRequested;
    this.onQuotaSwitchRemoteStart = onQuotaSwitchRemoteStart;
    this.onQuotaSwitchRemoteCode = onQuotaSwitchRemoteCode;
    this.onQuotaSwitchRemoteCancel = onQuotaSwitchRemoteCancel;
    this.onQuotaPrefsUpdated = onQuotaPrefsUpdated;
    this.onAndroidReplyReceived = onAndroidReplyReceived;
    this.onLivePrefsUpdated = onLivePrefsUpdated;
    this.androidInbox = [];
    this.server = null;
    this.wss = null;
    this.clients = new Set();
  }

  async buildPendingChangesPayload(projectName = null) {
    this._pendingChangesSeq = (this._pendingChangesSeq || 0) + 1;
    const reqSeq = this._pendingChangesSeq;
    const rev = this.desktopInjector?.getStatusSync?.().pendingReviewState || {
      hasAcceptAll: false,
      hasRejectAll: false,
      headerText: '',
      updatedAtMs: 0,
    };
    const targetProjName = projectName || this.getLivePrefs()?.selectedProject || null;
    const proj = targetProjName ? this.findProject(targetProjName) : this.watcher?.discoverProjects?.()[0];
    let files = [];
    if (proj?.localPath && (rev.hasAcceptAll || rev.hasRejectAll)) {
      try {
        const diffRes = await getUnifiedDiff(proj.localPath);
        // Drop stale async diff result if a newer review update / clear happened while awaiting git diff!
        if (reqSeq !== this._pendingChangesSeq) return null;
        files = (diffRes.files || []).slice(0, 40).map((f) => ({
          name: path.basename(f.path),
          path: f.path,
          fullPath: path.join(proj.localPath, f.path),
          status: f.status || 'MODIFIED',
          additions: Number(f.additions || 0),
          deletions: Number(f.deletions || 0),
        }));
      } catch {
        // ignore git errors
      }
    }
    if (reqSeq !== this._pendingChangesSeq) return null;
    return {
      hasAcceptAll: Boolean(rev.hasAcceptAll),
      hasRejectAll: Boolean(rev.hasRejectAll),
      headerText: rev.headerText || (files.length > 0 ? `${files.length} Files With Changes` : ''),
      projectName: proj?.name || targetProjName || null,
      files,
      updatedAtMs: rev.updatedAtMs || Date.now(),
    };
  }

  getLivePrefs() {
    return this.config.livePrefs || {
      defaultModel: 'gemini-4-neon',
      defaultEffort: 'xhigh',
      permissionPreset: 'TURBO',
      selectedProject: null,
      activeConversationId: null,
      activeConversationTitle: null,
      updatedAtMs: 0,
      updatedBy: 'windows',
    };
  }

  applyLivePrefsUpdate(patch, { sourceWs = null, publishDrive = true } = {}) {
    if (!patch || typeof patch !== 'object') return this.getLivePrefs();
    const cur = this.getLivePrefs();
    const updatedBy = String(patch.updatedBy || 'unknown');
    // Authoritative real-time events from PC native UI or live Android WS bypass cross-device clock skew!
    const isAuthoritativeLive = updatedBy === 'pc_native' || Boolean(sourceWs);
    const incomingTs = isAuthoritativeLive ? Date.now() : Number(patch.updatedAtMs || Date.now());
    if (!isAuthoritativeLive && cur.updatedAtMs && incomingTs < cur.updatedAtMs) {
      return cur;
    }
    const nextModel = patch.defaultModel ? String(patch.defaultModel) : cur.defaultModel;
    const nextEffort = patch.defaultEffort ? String(patch.defaultEffort) : cur.defaultEffort;
    const nextProject = patch.selectedProject !== undefined ? (patch.selectedProject || null) : cur.selectedProject;
    const nextTitle = patch.activeConversationTitle !== undefined ? (patch.activeConversationTitle || null) : cur.activeConversationTitle;

    // Merge per-project / per-conversation AI model map so every project stays synced across both devices!
    const nextProjectModels = { ...(cur.projectModels && typeof cur.projectModels === 'object' ? cur.projectModels : {}) };
    if (patch.projectModels && typeof patch.projectModels === 'object') {
      for (const [k, v] of Object.entries(patch.projectModels)) {
        if (k && v && v.model) {
          const prevEntry = nextProjectModels[k];
          if (isAuthoritativeLive || !prevEntry || Number(v.updatedAtMs || incomingTs) >= Number(prevEntry.updatedAtMs || 0)) {
            nextProjectModels[k] = {
              model: String(v.model),
              effort: String(v.effort || nextEffort || 'high'),
              updatedAtMs: Math.round(Number(v.updatedAtMs || incomingTs)),
            };
          }
        }
      }
    }
    if (patch.defaultModel) {
      const scopeKeys = [nextProject, nextTitle].filter((s) => s && String(s).trim());
      for (const sk of scopeKeys) {
        nextProjectModels[String(sk).trim()] = {
          model: nextModel,
          effort: nextEffort,
          updatedAtMs: Math.round(incomingTs),
        };
      }
    }

    const next = {
      defaultModel: nextModel,
      defaultEffort: nextEffort,
      permissionPreset: patch.permissionPreset ? String(patch.permissionPreset) : cur.permissionPreset,
      selectedProject: nextProject,
      activeConversationId: patch.activeConversationId !== undefined ? (patch.activeConversationId || null) : cur.activeConversationId,
      activeConversationTitle: nextTitle,
      projectModels: nextProjectModels,
      updatedAtMs: Math.round(incomingTs),
      updatedBy,
    };
    this.config.livePrefs = next;
    const payload = JSON.stringify({ type: 'live_prefs_update', prefs: next });
    for (const ws of this.clients) {
      if (ws !== sourceWs && ws.readyState === 1) {
        ws.send(payload);
      }
    }
    this.onLivePrefsUpdated?.(next);
    if (patch.updatedBy === 'android') {
      this.desktopInjector?.applySelectionToNativeUi?.(next).catch(() => {});
    }
    this.duoRelay?.publishLivePrefs?.(next);
    if (publishDrive) {
      this.syncEngine?.publishLivePrefs?.(next);
    }
    return next;
  }

  isAuthorized(req, urlObj) {
    const expected = this.config.bridge?.token;
    if (!expected) return true;
    const authHeader = req.headers.authorization || '';
    if (authHeader === `Bearer ${expected}`) return true;
    if (urlObj.searchParams.get('token') === expected) return true;
    return false;
  }

  broadcast(event) {
    const payload = JSON.stringify(event);
    for (const ws of this.clients) {
      if (ws.readyState === 1) {
        ws.send(payload);
      }
    }
  }

  findProject(name) {
    const projects = this.watcher.discoverProjects();
    return projects.find((p) => p.name === name) || null;
  }

  async renderSetupHtml() {
    const net = detectNetworkAddresses();
    const pairUri = buildPairingUri(this.config, { includeSecrets: true });
    const qrSvg = await renderSvgQr(pairUri);
    const projects = this.watcher.discoverProjects();
    const account = this.driveAuth.getAccountInfo();
    const syncSummary = this.syncEngine.lastSummary;

    return `<!doctype html>
<html lang="vi">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>Antigravity Control — PC Sync &amp; Bridge</title>
  <style>
    body { margin:0; font-family: system-ui, -apple-system, sans-serif; background:#090a0d; color:#f3f4f6; }
    .wrap { max-width:960px; margin:0 auto; padding:28px 20px; }
    .card { background:#14161b; border:1px solid #262a34; border-radius:16px; padding:20px; margin-bottom:18px; }
    h1 { font-size:22px; margin:0 0 6px; }
    h2 { font-size:16px; margin:0 0 12px; color:#93c5fd; }
    .grid { display:grid; grid-template-columns:1fr 280px; gap:20px; align-items:start; }
    @media (max-width:740px) { .grid { grid-template-columns:1fr; } }
    .badge { display:inline-block; padding:4px 10px; border-radius:999px; font-size:12px; font-weight:600; }
    .ok { background:#14532d; color:#86efac; }
    .warn { background:#7c2d12; color:#fdba74; }
    .qr-box { background:#fff; padding:12px; border-radius:14px; display:inline-block; }
    input, textarea { width:100%; box-sizing:border-box; background:#0d0f13; border:1px solid #2e3340; color:#fff; border-radius:10px; padding:10px 12px; margin:6px 0 12px; font-family:inherit; }
    button { background:#2563eb; color:#fff; border:none; border-radius:10px; padding:10px 16px; font-weight:600; cursor:pointer; }
    button.secondary { background:#1f2430; border:1px solid #323847; }
    code { background:#1d2028; padding:2px 6px; border-radius:6px; font-size:13px; }
    ul { margin:8px 0 0; padding-left:20px; color:#cbd5e1; }
  </style>
</head>
<body>
  <div class="wrap">
    <div class="card">
      <h1>Antigravity Control — PC Sync Agent &amp; Desktop Bridge</h1>
      <p style="color:#9ca3af;margin:0 0 12px">Máy tính: <strong>${this.config.deviceName}</strong> · LAN: <code>${net.primaryLan}:${this.config.bridge.port}</code> ${net.tailscale ? `· Tailscale: <code>${net.tailscale}:${this.config.bridge.port}</code>` : ''}</p>
      <span class="badge ${this.driveAuth.isSignedIn() ? 'ok' : 'warn'}">
        Google (OAuth 2.0 / OIDC): ${this.driveAuth.isSignedIn() ? `${this.driveAuth.isOidcSignedIn() ? 'OIDC ✓ ' : ''}${account?.name ? `${account.name} · ` : ''}${account?.email || 'OK'}` : 'Chưa đăng nhập'}
      </span>
      <span class="badge ok" style="margin-left:8px">Sync: ${syncSummary.status} (${projects.length} dự án)</span>
    </div>

    <div class="grid">
      <div class="card">
        <h2>Cấu hình Google Drive &amp; Thư mục đồng bộ</h2>
        <form id="cfgForm">
          <label>Tên thiết bị</label>
          <input name="deviceName" value="${this.config.deviceName}" />
          <label>Thư mục theo dõi dự án (mỗi dòng 1 đường dẫn)</label>
          <textarea name="watchRoots" rows="3">${(this.config.watchRoots || []).join('\n')}</textarea>
          <label>Google OAuth Client ID (Desktop/Android)</label>
          <input name="clientId" value="${this.config.googleOAuth?.clientId || ''}" placeholder="xxxx.apps.googleusercontent.com" />
          <label>Google OAuth Client Secret (tùy chọn cho PC)</label>
          <input name="clientSecret" value="${this.config.googleOAuth?.clientSecret || ''}" placeholder="GOCSPX-..." />
          <label>Gemini API Key (tùy chọn — nhúng vào QR để dùng AI Cloud khi tắt PC)</label>
          <input name="geminiKey" value="${this.config.geminiApiKeyForPairing || ''}" placeholder="AIza..." />
          <div style="display:flex;gap:10px;flex-wrap:wrap">
            <button type="submit">Lưu cấu hình</button>
            <button type="button" class="secondary" onclick="startAuth()">Đăng nhập bằng Google (OIDC)</button>
            <button type="button" class="secondary" onclick="syncNow()">Đồng bộ ngay</button>
          </div>
        </form>
        <p id="msg" style="color:#86efac;margin-top:12px"></p>

        <h2 style="margin-top:20px">Dự án đang theo dõi (${projects.length})</h2>
        <ul>
          ${projects.map((p) => `<li><strong>${p.name}</strong> — <code>${p.localPath}</code></li>`).join('') || '<li>Chưa có dự án nào trong thư mục theo dõi</li>'}
        </ul>
      </div>

      <div class="card" style="text-align:center">
        <h2>Quét QR bằng Android 8+</h2>
        <div class="qr-box">${qrSvg}</div>
        <p style="font-size:12px;color:#9ca3af;margin-top:10px">Mở app <strong>Antigravity Control</strong> trên Android &gt; chọn <strong>Thiết bị</strong> &gt; <strong>Kết nối máy tính…</strong> để quét mã này.</p>
        <p style="font-size:11px;color:#64748b;word-break:break-all">${pairUri}</p>
      </div>
    </div>
  </div>
  <script>
    document.getElementById('cfgForm').addEventListener('submit', async (e) => {
      e.preventDefault();
      const fd = new FormData(e.target);
      const body = {
        deviceName: fd.get('deviceName'),
        watchRoots: String(fd.get('watchRoots')).split(/\\r?\\n/).map(s => s.trim()).filter(Boolean),
        clientId: fd.get('clientId'),
        clientSecret: fd.get('clientSecret'),
        geminiKey: fd.get('geminiKey'),
      };
      const r = await fetch('/setup/config', { method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify(body) });
      const d = await r.json();
      document.getElementById('msg').textContent = d.message || 'Đã lưu!';
      setTimeout(() => location.reload(), 800);
    });
    async function startAuth() {
      document.getElementById('msg').textContent = 'Đang mở cửa sổ đăng nhập Google...';
      const r = await fetch('/setup/auth', { method:'POST' });
      const d = await r.json();
      document.getElementById('msg').textContent = d.message || d.error;
    }
    async function syncNow() {
      document.getElementById('msg').textContent = 'Đang đồng bộ 2 chiều Google Drive...';
      const r = await fetch('/setup/sync', { method:'POST' });
      const d = await r.json();
      document.getElementById('msg').textContent = 'Hoàn tất đồng bộ: ' + JSON.stringify(d.status);
    }
  </script>
</body>
</html>`;
  }

  async handleHttpRequest(req, res) {
    if (req.method === 'OPTIONS') {
      sendJson(res, 204, {});
      return;
    }

    const urlObj = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
    const pathname = urlObj.pathname;

    // Localhost-only Setup Dashboard (no bearer needed on PC itself)
    if (pathname === '/setup' || pathname === '/') {
      if (!isLocalhostRequest(req)) {
        sendJson(res, 403, { error: 'Trang thiết lập chỉ truy cập được từ localhost trên PC.' });
        return;
      }
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
      res.end(await this.renderSetupHtml());
      return;
    }

    if (pathname.startsWith('/setup/') && isLocalhostRequest(req)) {
      try {
        if (pathname === '/setup/config' && req.method === 'POST') {
          const body = await readJsonBody(req);
          if (body.deviceName) this.config.deviceName = body.deviceName.trim();
          if (Array.isArray(body.watchRoots) && body.watchRoots.length > 0) {
            this.config.watchRoots = body.watchRoots;
          }
          this.config.googleOAuth.clientId = (body.clientId || '').trim();
          this.config.googleOAuth.clientSecret = (body.clientSecret || '').trim();
          this.config.geminiApiKeyForPairing = (body.geminiKey || '').trim();
          saveConfig(this.config);
          sendJson(res, 200, { ok: true, message: 'Đã lưu cấu hình thành công!' });
          return;
        }
        if (pathname === '/setup/auth' && req.method === 'POST') {
          this.driveAuth.authenticateInteractive().then(() => this.syncEngine.syncAll()).catch((e) => {
            log.error('OAuth thất bại:', e.message);
          });
          sendJson(res, 200, { ok: true, message: 'Đã mở trình duyệt để đăng nhập Google Drive.' });
          return;
        }
        if (pathname === '/setup/sync' && req.method === 'POST') {
          const summary = await this.syncEngine.syncAll();
          sendJson(res, 200, summary);
          return;
        }
      } catch (err) {
        sendJson(res, 400, { error: err.message });
        return;
      }
    }

    // Public LAN discovery ping & Antigravity Quota read-only endpoints (for Auto-Find Laptop on Android!)
    if (pathname === '/api/ping' && req.method === 'GET') {
      sendJson(res, 200, {
        ok: true,
        app: 'antigravity-control-support',
        appVersion: '1.29.2',
        protocolVersion: 23,
        deviceId: this.config.deviceId,
        deviceName: this.config.deviceName,
        port: this.config.bridge?.port || 4810,
        tunnelUrl: this.internetTunnel?.tunnelUrl || null,
        internetReady: Boolean(this.internetTunnel?.tunnelUrl || this.duoRelay?.isReady?.()),
        duoRelayReady: Boolean(this.duoRelay?.isReady?.()),
        nativeWindowOpen: Boolean(this.desktopInjector?.getStatusSync?.().nativeWindowOpen),
        refreshNonce: this.quotaStore?.refreshNonce || 1,
      });
      return;
    }

    if ((pathname === '/api/quota/accounts' || pathname === '/api/accounts') && req.method === 'GET') {
      if (!this.quotaStore) {
        sendJson(res, 200, { accounts: [], allAccounts: [], refreshNonce: 1 });
        return;
      }
      sendJson(res, 200, {
        ...this.quotaStore.getSnapshot(),
        ...this.quotaStore.getLegacyPayload(),
        deviceName: this.config.deviceName,
        appVersion: '1.29.2',
      });
      return;
    }

    if (pathname === '/api/models/catalog' && req.method === 'GET') {
      if (this.modelCatalog) {
        sendJson(res, 200, this.modelCatalog.getCatalog());
      } else {
        sendJson(res, 200, { models: [], source: 'unavailable' });
      }
      return;
    }

    if (pathname === '/api/models/refresh' && req.method === 'POST') {
      if (!isLocalhostRequest(req) && !this.isAuthorized(req, urlObj)) {
        sendJson(res, 401, { error: 'Unauthorized' });
        return;
      }
      const catalog = this.modelCatalog
        ? await this.modelCatalog.refresh(this.agyRunner?.getAgyPath?.() || this.config.bridge?.agyPath || 'agy')
        : { models: [] };
      await this.syncEngine?.publishModelCatalog?.();
      sendJson(res, 200, catalog);
      return;
    }

    // Localhost extension / standalone quota report push
    if ((pathname === '/api/usage' || pathname === '/api/quota/usage') && req.method === 'POST') {
      if (!isLocalhostRequest(req) && !this.isAuthorized(req, urlObj)) {
        sendJson(res, 401, { error: 'Unauthorized' });
        return;
      }
      try {
        const body = await readJsonBody(req);
        const saved = this.quotaStore?.upsertAccount(body);
        this.syncEngine?.publishQuotaSnapshot?.();
        sendJson(res, 200, { ok: true, account: saved, refreshNonce: this.quotaStore?.refreshNonce || 1 });
      } catch (err) {
        sendJson(res, 400, { error: err.message });
      }
      return;
    }

    if (pathname === '/api/quota/refresh' && req.method === 'POST') {
      if (!isLocalhostRequest(req) && !this.isAuthorized(req, urlObj)) {
        sendJson(res, 401, { error: 'Unauthorized' });
        return;
      }
      this.quotaStore?.bumpRefreshNonce();
      if (this.onQuotaRefreshRequested) {
        await this.onQuotaRefreshRequested();
      } else if (this.quotaStore) {
        await this.quotaStore.refreshFromAgyCli(this.config.bridge?.agyPath || 'agy');
      }
      await this.syncEngine?.publishQuotaSnapshot?.();
      const snap = this.quotaStore ? this.quotaStore.getSnapshot() : { accounts: [] };
      this.broadcast({ type: 'quota_update', quota: snap });
      sendJson(res, 200, snap);
      return;
    }

    if (pathname === '/api/quota/switch' && req.method === 'POST') {
      if (!isLocalhostRequest(req) && !this.isAuthorized(req, urlObj)) {
        sendJson(res, 401, { error: 'Unauthorized' });
        return;
      }
      try {
        const body = await readJsonBody(req);
        const email = String(body.email || '').trim().toLowerCase();
        if (!email) {
          sendJson(res, 400, { ok: false, error: 'Thiếu email tài khoản cần đổi' });
          return;
        }
        const resSwitch = this.onQuotaSwitchRequested
          ? await this.onQuotaSwitchRequested(email)
          : { ok: false, error: 'PC không hỗ trợ đổi tài khoản tự động' };
        const snap = this.quotaStore ? this.quotaStore.getSnapshot() : { accounts: [] };
        this.broadcast({ type: 'quota_update', quota: snap });
        sendJson(res, resSwitch?.ok ? 200 : 500, { ...resSwitch, quota: snap });
      } catch (err) {
        sendJson(res, 400, { ok: false, error: err.message });
      }
      return;
    }

    if (pathname === '/api/quota/switch-remote/start' && req.method === 'POST') {
      if (!isLocalhostRequest(req) && !this.isAuthorized(req, urlObj)) {
        sendJson(res, 401, { error: 'Unauthorized' });
        return;
      }
      try {
        const body = await readJsonBody(req);
        const email = String(body.email || '').trim().toLowerCase();
        const r = this.onQuotaSwitchRemoteStart
          ? await this.onQuotaSwitchRemoteStart(email)
          : { ok: false, error: 'PC chưa hỗ trợ đổi tài khoản từ xa (--no-browser)' };
        const snap = this.quotaStore ? this.quotaStore.getSnapshot() : { accounts: [] };
        sendJson(res, r?.ok ? 200 : 500, { ...r, quota: snap });
      } catch (err) {
        sendJson(res, 400, { ok: false, error: err.message });
      }
      return;
    }

    if (pathname === '/api/quota/switch-remote/code' && req.method === 'POST') {
      if (!isLocalhostRequest(req) && !this.isAuthorized(req, urlObj)) {
        sendJson(res, 401, { error: 'Unauthorized' });
        return;
      }
      try {
        const body = await readJsonBody(req);
        const r = this.onQuotaSwitchRemoteCode
          ? await this.onQuotaSwitchRemoteCode(body.sessionId || '', body.code || '')
          : { ok: false, error: 'PC chưa hỗ trợ nhận mã xác nhận từ xa' };
        const snap = this.quotaStore ? this.quotaStore.getSnapshot() : { accounts: [] };
        if (r?.ok) this.broadcast({ type: 'quota_update', quota: snap });
        sendJson(res, r?.ok ? 200 : 400, { ...r, quota: snap });
      } catch (err) {
        sendJson(res, 400, { ok: false, error: err.message });
      }
      return;
    }

    if (pathname === '/api/quota/switch-remote/cancel' && req.method === 'POST') {
      if (!isLocalhostRequest(req) && !this.isAuthorized(req, urlObj)) {
        sendJson(res, 401, { error: 'Unauthorized' });
        return;
      }
      const body = await readJsonBody(req).catch(() => ({}));
      const r = this.onQuotaSwitchRemoteCancel ? this.onQuotaSwitchRemoteCancel(body.sessionId || '') : { ok: true };
      sendJson(res, 200, r || { ok: true });
      return;
    }

    if (pathname === '/api/quota/prefs' && req.method === 'POST') {
      if (!isLocalhostRequest(req) && !this.isAuthorized(req, urlObj)) {
        sendJson(res, 401, { error: 'Unauthorized' });
        return;
      }
      try {
        const body = await readJsonBody(req);
        this.quotaStore?.updatePreferences(body);
        this.onQuotaPrefsUpdated?.(body);
        await this.syncEngine?.publishQuotaSnapshot?.();
        const snap = this.quotaStore ? this.quotaStore.getSnapshot() : { accounts: [] };
        this.broadcast({ type: 'quota_update', quota: snap });
        sendJson(res, 200, { ok: true, quota: snap });
      } catch (err) {
        sendJson(res, 400, { ok: false, error: err.message });
      }
      return;
    }

    if (pathname === '/api/quota/register' && req.method === 'POST') {
      if (!isLocalhostRequest(req) && !this.isAuthorized(req, urlObj)) {
        sendJson(res, 401, { error: 'Unauthorized' });
        return;
      }
      try {
        const body = await readJsonBody(req);
        const saved = this.quotaStore?.upsertAccount(body);
        await this.syncEngine?.publishQuotaSnapshot?.();
        const snap = this.quotaStore ? this.quotaStore.getSnapshot() : { accounts: [] };
        this.broadcast({ type: 'quota_update', quota: snap });
        sendJson(res, 200, { ok: true, account: saved, quota: snap });
      } catch (err) {
        sendJson(res, 400, { ok: false, error: err.message });
      }
      return;
    }

    // All other /api/* and /proxy/* endpoints require Bearer token
    if (!this.isAuthorized(req, urlObj)) {
      sendJson(res, 401, { error: 'Unauthorized: sai hoặc thiếu Bridge token' });
      return;
    }

    try {
      // 1. Health & capabilities
      if (pathname === '/api/health' && req.method === 'GET') {
        const [agyVersion, projects] = await Promise.all([
          this.agyRunner.getVersion(),
          Promise.resolve(this.watcher.discoverProjects()),
        ]);
        sendJson(res, 200, {
          ok: true,
          appVersion: '1.29.2',
          protocolVersion: 23,
          githubRepo: 'doanlongarx/antigravity-control',
          deviceId: this.config.deviceId,
          deviceName: this.config.deviceName,
          platform: process.platform,
          hostname: os.hostname(),
          agyVersion,
          tunnelUrl: this.internetTunnel?.tunnelUrl || null,
          duoRelayReady: Boolean(this.duoRelay?.isReady?.()),
          nativeWindowOpen: Boolean(this.desktopInjector?.getStatusSync?.().nativeWindowOpen),
          driveSignedIn: this.driveAuth.isSignedIn(),
          oidcSignedIn: this.driveAuth.isOidcSignedIn?.() ?? false,
          driveAccount: this.driveAuth.getAccountInfo(),
          oidc: this.driveAuth.getOidcInfo?.() ?? null,
          sync: this.syncEngine.lastSummary,
          projectCount: projects.length,
          connectedClients: this.clients.size,
          network: detectNetworkAddresses(),
          timestamp: new Date().toISOString(),
        });
        return;
      }

      // 2. Projects list
      if (pathname === '/api/drive/search' && req.method === 'GET') {
        const q = urlObj.searchParams.get('q') || '';
        const limit = Number(urlObj.searchParams.get('limit') || 25);
        if (!this.syncEngine?.driveClient || !this.driveAuth?.isSignedIn?.()) {
          sendJson(res, 200, { files: [], signedIn: false });
          return;
        }
        try {
          const files = await this.syncEngine.driveClient.searchFiles(q, limit);
          sendJson(res, 200, { files, signedIn: true });
        } catch (err) {
          sendJson(res, 200, { files: [], signedIn: true, error: err.message });
        }
        return;
      }

      if (pathname === '/api/drive/meta' && req.method === 'GET') {
        const id = (urlObj.searchParams.get('id') || '').trim();
        if (!id || !this.syncEngine?.driveClient || !this.driveAuth?.isSignedIn?.()) {
          sendJson(res, 200, { file: null });
          return;
        }
        try {
          const file = await this.syncEngine.driveClient.getFileMetadata(id);
          sendJson(res, 200, { file });
        } catch (err) {
          sendJson(res, 200, { file: null, error: err.message });
        }
        return;
      }

      if (pathname === '/api/projects' && req.method === 'GET') {
        const discovered = this.watcher.discoverProjects();
        const projects = await Promise.all(
          discovered.map(async (p) => {
            const git = await getGitInfo(p.localPath);
            const state = this.syncEngine.stateStore.getProject(p.name);
            return {
              name: p.name,
              localPath: p.localPath,
              driveFolderId: state.driveFolderId,
              lastSyncAt: state.lastSyncAt,
              git,
            };
          })
        );
        sendJson(res, 200, { projects });
        return;
      }

      // 3. Project files, file read/write, git diff, git branch
      const projMatch = pathname.match(/^\/api\/projects\/([^/]+)\/(files|file|diff|branch)$/);
      if (projMatch) {
        const projectName = decodeURIComponent(projMatch[1]);
        const action = projMatch[2];
        const project = this.findProject(projectName);
        if (!project) {
          sendJson(res, 404, { error: `Không tìm thấy dự án "${projectName}"` });
          return;
        }

        if (action === 'files' && req.method === 'GET') {
          const { files } = listProjectFiles(project.localPath, {
            extraPatterns: this.config.extraIgnorePatterns || [],
            maxFileSizeMB: this.config.maxFileSizeMB || 10,
          });
          sendJson(res, 200, {
            project: projectName,
            files: files.map((f) => ({ path: f.relPath, size: f.size, mtimeMs: f.mtimeMs })),
          });
          return;
        }

        if (action === 'file' && req.method === 'GET') {
          const relPath = urlObj.searchParams.get('path');
          if (!relPath) {
            sendJson(res, 400, { error: 'Thiếu tham số path' });
            return;
          }
          const full = safeResolveInProject(project.localPath, relPath);
          if (!fs.existsSync(full)) {
            sendJson(res, 404, { error: 'Không tìm thấy file' });
            return;
          }
          const content = fs.readFileSync(full, 'utf8');
          sendJson(res, 200, { path: relPath, content });
          return;
        }

        if (action === 'file' && req.method === 'PUT') {
          const body = await readJsonBody(req);
          if (!body.path || typeof body.content !== 'string') {
            sendJson(res, 400, { error: 'Thiếu path hoặc content' });
            return;
          }
          const full = safeResolveInProject(project.localPath, body.path);
          fs.mkdirSync(path.dirname(full), { recursive: true });
          fs.writeFileSync(full, body.content, 'utf8');
          this.watcher.scheduleProjectSync(projectName, project.localPath, body.path);
          sendJson(res, 200, { ok: true, path: body.path });
          return;
        }

        if (action === 'diff' && req.method === 'GET') {
          const diff = await getUnifiedDiff(project.localPath);
          sendJson(res, 200, diff);
          return;
        }

        if (action === 'branch' && req.method === 'POST') {
          const body = await readJsonBody(req);
          const result = await switchBranch(project.localPath, body.branch);
          sendJson(res, 200, result);
          return;
        }
      }

      // 4. Trigger Google Drive sync now
      if (pathname === '/api/sync' && req.method === 'POST') {
        const summary = await this.syncEngine.syncAll();
        sendJson(res, 200, summary);
        return;
      }

      // 5b. Real-time Official Antigravity PC Sessions Mirror (PC <-> Android)
      // Staged raw binary upload for Android composer attachments (images, audio, video, docs)
      if (pathname === '/api/native/upload' && req.method === 'POST') {
        const rawName = String(urlObj.searchParams.get('name') || 'attachment.bin');
        const safeName = rawName.replace(/[<>:"/\\|?*\x00-\x1f]/g, '_').replace(/^\.+/, '').slice(0, 120) || 'attachment.bin';
        const batchId = String(urlObj.searchParams.get('batchId') || `b-${Date.now()}`).replace(/[^a-zA-Z0-9_-]/g, '').slice(0, 48) || `b-${Date.now()}`;
        const mimeType = String(urlObj.searchParams.get('mime') || req.headers['content-type'] || 'application/octet-stream');
        const expectedSize = Number(urlObj.searchParams.get('size') || req.headers['content-length'] || 0);
        const expectedSha = String(urlObj.searchParams.get('sha256') || '').trim().toLowerCase();
        const MAX_UPLOAD_BYTES = 50 * 1024 * 1024;
        if (expectedSize > MAX_UPLOAD_BYTES) {
          sendJson(res, 413, { ok: false, error: 'Tệp quá lớn (> 50 MB)' });
          return;
        }
        const uploadDir = path.join(os.homedir(), '.antigravity-control', 'uploads', batchId);
        fs.mkdirSync(uploadDir, { recursive: true });
        const destPath = path.join(uploadDir, safeName);
        const hash = crypto.createHash('sha256');
        let bytesReceived = 0;

        await new Promise((resolve, reject) => {
          const ws = fs.createWriteStream(destPath);
          req.on('data', (chunk) => {
            bytesReceived += chunk.length;
            if (bytesReceived > MAX_UPLOAD_BYTES) {
              ws.destroy();
              reject(new Error('Tệp vượt quá giới hạn 50 MB'));
              return;
            }
            hash.update(chunk);
          });
          req.on('error', reject);
          ws.on('error', reject);
          ws.on('finish', resolve);
          req.pipe(ws);
        });

        const actualSha = hash.digest('hex');
        if (expectedSize > 0 && bytesReceived !== expectedSize) {
          try { fs.unlinkSync(destPath); } catch { /* ignore */ }
          sendJson(res, 400, { ok: false, error: 'size_mismatch', expectedSize, bytesReceived });
          return;
        }
        if (expectedSha && actualSha !== expectedSha) {
          try { fs.unlinkSync(destPath); } catch { /* ignore */ }
          sendJson(res, 400, { ok: false, error: 'sha256_mismatch', expectedSha, actualSha });
          return;
        }
        sendJson(res, 200, {
          ok: true,
          batchId,
          name: safeName,
          mimeType,
          sizeBytes: bytesReceived,
          sha256: actualSha,
          localPath: destPath,
        });
        return;
      }

      if (pathname === '/api/native/media' && req.method === 'GET') {
        const rel = urlObj.searchParams.get('path') || '';
        const brainRoot = this.nativeWatcher?.brainDir;
        if (!rel || !brainRoot) {
          sendJson(res, 400, { error: 'Thiếu đường dẫn media' });
          return;
        }
        let targetPath;
        try {
          targetPath = safeResolveInProject(brainRoot, rel);
        } catch {
          sendJson(res, 403, { error: 'Đường dẫn media không hợp lệ' });
          return;
        }
        if (!fs.existsSync(targetPath) || !fs.statSync(targetPath).isFile()) {
          sendJson(res, 404, { error: 'Không tìm thấy tệp media' });
          return;
        }
        const ext = path.extname(targetPath).toLowerCase();
        const mimeMap = {
          '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png',
          '.webp': 'image/webp', '.gif': 'image/gif', '.bmp': 'image/bmp',
          '.mp4': 'video/mp4', '.webm': 'video/webm', '.mkv': 'video/x-matroska', '.mov': 'video/quicktime',
          '.mp3': 'audio/mpeg', '.wav': 'audio/wav', '.m4a': 'audio/mp4', '.aac': 'audio/aac', '.ogg': 'audio/ogg', '.opus': 'audio/ogg', '.flac': 'audio/flac',
          '.pdf': 'application/pdf', '.apk': 'application/vnd.android.package-archive', '.zip': 'application/zip',
          '.txt': 'text/plain; charset=utf-8', '.json': 'application/json; charset=utf-8',
        };
        const stat = fs.statSync(targetPath);
        res.writeHead(200, {
          'Content-Type': mimeMap[ext] || 'application/octet-stream',
          'Content-Length': stat.size,
          'Cache-Control': 'private, max-age=86400',
          'Access-Control-Allow-Origin': '*',
        });
        fs.createReadStream(targetPath).pipe(res);
        return;
      }

      if (pathname === '/api/native/sessions' && req.method === 'GET') {
        const compact = urlObj.searchParams.get('full') !== '1';
        const sessions = this.nativeWatcher ? this.nativeWatcher.listSessions({ compact }) : [];
        const androidSessions = this.syncEngine?.androidConversations || [];
        sendJson(res, 200, {
          deviceId: this.config.deviceId,
          deviceName: this.config.deviceName,
          sessions,
          androidSessions,
        });
        return;
      }

      const nativeDetailMatch = pathname.match(/^\/api\/native\/sessions\/([^/]+)$/);
      if (nativeDetailMatch && req.method === 'GET') {
        const sid = decodeURIComponent(nativeDetailMatch[1]);
        this.nativeWatcher?.markHotConversation?.(sid);
        const session = this.nativeWatcher?.refreshConversation?.(sid.replace(/^native-/, ''), false) || this.nativeWatcher?.getSession(sid) || null;
        if (!session) {
          sendJson(res, 404, { error: 'Không tìm thấy phiên Antigravity PC này' });
          return;
        }
        sendJson(res, 200, { session });
        return;
      }

      const nativeReplyMatch = pathname.match(/^\/api\/native\/sessions\/([^/]+)\/reply$/);
      if (nativeReplyMatch && req.method === 'POST') {
        const sid = decodeURIComponent(nativeReplyMatch[1]);
        const body = await readJsonBody(req);
        const prompt = String(body.prompt || '').trim();
        if (!prompt) {
          sendJson(res, 400, { error: 'Thiếu nội dung lệnh' });
          return;
        }
        const session = this.nativeWatcher?.getSession(sid) || null;
        const entry = {
          id: `inbox-${Date.now()}`,
          sessionId: sid,
          projectName: body.projectName || session?.projectName || null,
          prompt,
          model: body.model || session?.model || 'gemini-4-neon',
          effort: body.effort || session?.effort || 'high',
          createdAtMs: Date.now(),
        };
        this.androidInbox.unshift(entry);
        if (this.androidInbox.length > 30) this.androidInbox.pop();
        this.onAndroidReplyReceived?.(entry);

        // If `agy` CLI is available on PC, also execute directly in the project workspace!
        const agyVer = await this.agyRunner?.getVersion?.().catch(() => null);
        if (agyVer) {
          const project = entry.projectName ? this.findProject(entry.projectName) : null;
          const cwd = project?.localPath || this.config.watchRoots?.[0] || process.cwd();
          const runId = this.agyRunner.startAgyRun({
            prompt,
            cwd,
            model: entry.model,
            effort: entry.effort,
            mode: body.mode || 'auto',
            conversationId: session?.nativeConversationId || undefined,
            onEvent: (ev) => this.broadcast({ type: 'run_event', sessionId: sid, ...ev }),
            onClose: (info) => {
              this.broadcast({ type: 'run_complete', sessionId: sid, ...info });
              if (project) this.syncEngine?.syncProjects?.([project.name]);
            },
          });
          sendJson(res, 200, { ok: true, mode: 'agy_cli', runId, entry });
        } else {
          sendJson(res, 200, {
            ok: true,
            mode: 'desktop_inbox',
            message: 'Đã chuyển lệnh sang Antigravity Control Support trên Windows (chưa cài `agy` CLI trên PATH).',
            entry,
          });
        }
        return;
      }

      // 5. Agy CLI models & plugins
      if (pathname === '/api/agy/models' && req.method === 'GET') {
        const models = await this.agyRunner.listModels();
        sendJson(res, 200, { models });
        return;
      }

      if (pathname === '/api/agy/plugins' && req.method === 'GET') {
        const plugins = await this.agyRunner.listPlugins();
        sendJson(res, 200, { plugins });
        return;
      }

      // 6. Stop active run & 2-way interactive approval endpoints (works over LAN & Global Internet HTTPS!)
      if (pathname === '/api/runs/active' && req.method === 'GET') {
        sendJson(res, 200, { runs: this.agyRunner?.listActiveRuns?.() || [] });
        return;
      }

      if (pathname === '/api/internet/status' && req.method === 'GET') {
        sendJson(res, 200, this.internetTunnel ? this.internetTunnel.getStatus() : { enabled: false, ready: false });
        return;
      }

      if (pathname === '/api/prefs/live' && req.method === 'GET') {
        sendJson(res, 200, { prefs: this.getLivePrefs() });
        return;
      }

      if (pathname === '/api/prefs/live' && req.method === 'POST') {
        const body = await readJsonBody(req);
        const saved = this.applyLivePrefsUpdate(body.prefs || body);
        sendJson(res, 200, { ok: true, prefs: saved });
        return;
      }

      if (pathname === '/api/logs/send-telegram' && req.method === 'POST') {
        const body = await readJsonBody(req);
        const result = await sendBundledLogsToTelegram({
          config: this.config,
          botToken: body.botToken || '',
          chatId: body.chatId || '',
          androidLogText: body.androidLogText || '',
          androidDeviceName: body.androidDeviceName || '',
          androidErrorCount: Number(body.androidErrorCount || 0),
          androidWarnCount: Number(body.androidWarnCount || 0),
          errorsOnly: body.errorsOnly !== false,
          appVersion: '1.29.2',
          note: body.note || '',
        });
        sendJson(res, result.ok ? 200 : 500, result);
        return;
      }

      if (pathname === '/api/logs/summary' && req.method === 'GET') {
        const pcLogs = readRecentPcLogs({ errorsOnly: urlObj.searchParams.get('errorsOnly') === '1', maxLines: 150 });
        sendJson(res, 200, { ok: true, ...pcLogs });
        return;
      }

      const approveMatch = pathname.match(/^\/api\/runs\/([^/]+)\/approve$/);
      if (approveMatch && req.method === 'POST') {
        const runId = decodeURIComponent(approveMatch[1]);
        const body = await readJsonBody(req);
        const ok = this.agyRunner.respondToApproval(runId, body);
        this.broadcast({ type: 'approval_resolved', runId, approvalId: body.approvalId, approved: Boolean(body.approved) });
        sendJson(res, 200, { ok, runId });
        return;
      }

      if (pathname === '/api/runs/stop' && req.method === 'POST') {
        const body = await readJsonBody(req);
        const stopped = this.agyRunner.stopRun(body.runId);
        sendJson(res, 200, { ok: stopped, runId: body.runId });
        return;
      }

      // 7. Localhost dev server reverse proxy (/proxy/<port>/<rest>)
      const proxyMatch = pathname.match(/^\/proxy\/(\d+)(\/.*)?$/);
      if (proxyMatch) {
        const targetPort = Number(proxyMatch[1]);
        const targetPath = (proxyMatch[2] || '/') + urlObj.search;
        if (targetPort < 1024 || targetPort > 65535) {
          sendJson(res, 400, { error: 'Port preview không hợp lệ (1024-65535)' });
          return;
        }
        const upstream = await fetch(`http://127.0.0.1:${targetPort}${targetPath}`, {
          method: req.method,
        });
        const buf = Buffer.from(await upstream.arrayBuffer());
        res.writeHead(upstream.status, {
          'Content-Type': upstream.headers.get('content-type') || 'text/html; charset=utf-8',
        });
        res.end(buf);
        return;
      }

      sendJson(res, 404, { error: 'Endpoint không tồn tại' });
    } catch (err) {
      log.error(`Lỗi HTTP ${pathname}:`, err.message);
      sendJson(res, 500, { error: err.message });
    }
  }

  async handleWsMessage(ws, raw) {
    let msg;
    try {
      msg = JSON.parse(raw.toString('utf8'));
    } catch {
      ws.send(JSON.stringify({ type: 'error', message: 'Invalid JSON' }));
      return;
    }

    const send = (obj) => {
      if (ws.readyState === 1) ws.send(JSON.stringify(obj));
    };

    if (msg.type === 'ping') {
      send({ type: 'pong', timestamp: Date.now() });
      return;
    }

    if (msg.type === 'subscribe_live') {
      const sessions = this.nativeWatcher ? this.nativeWatcher.listSessions({ compact: true }) : [];
      const androidSessions = this.syncEngine?.androidConversations || [];
      const pendingChanges = (await this.buildPendingChangesPayload()) || {
        hasAcceptAll: false,
        hasRejectAll: false,
        headerText: '',
        projectName: this.getLivePrefs()?.selectedProject || null,
        files: [],
        updatedAtMs: Date.now(),
      };
      const injStatus = this.desktopInjector?.getStatusSync?.() || {};
      send({
        type: 'native_sessions_snapshot',
        deviceId: this.config.deviceId,
        deviceName: this.config.deviceName,
        serverNowMs: Date.now(),
        sessions,
        androidSessions,
        livePrefs: this.getLivePrefs(),
        liveDraft: injStatus.lastDraft || '',
        liveDraftCursorStart: Number.isFinite(Number(injStatus.lastDraftCursorStart)) ? Number(injStatus.lastDraftCursorStart) : (injStatus.lastDraft || '').length,
        liveDraftCursorEnd: Number.isFinite(Number(injStatus.lastDraftCursorEnd)) ? Number(injStatus.lastDraftCursorEnd) : (injStatus.lastDraft || '').length,
        liveDraftChips: Array.isArray(injStatus.lastDraftChips) ? injStatus.lastDraftChips : [],
        liveDraftAttachments: Array.isArray(injStatus.lastDraftAttachments) ? injStatus.lastDraftAttachments : [],
        queuedMessages: Array.isArray(injStatus.queuedMessages) ? injStatus.queuedMessages : [],
        liveTimer: injStatus.liveTimerState || null,
        pendingChanges,
        quota: this.quotaStore ? this.quotaStore.getSnapshot() : null,
      });
      return;
    }

    if (msg.type === 'quota_switch_account') {
      const email = String(msg.email || '').trim().toLowerCase();
      const resSwitch = this.onQuotaSwitchRequested
        ? await this.onQuotaSwitchRequested(email)
        : { ok: false, error: 'switch_not_configured' };
      const snap = this.quotaStore ? this.quotaStore.getSnapshot() : null;
      send({ type: 'quota_switch_ack', email, ...resSwitch, quota: snap });
      if (snap) this.broadcast({ type: 'quota_update', quota: snap });
      return;
    }

    if (msg.type === 'quota_update_prefs' && msg.prefs) {
      this.quotaStore?.updatePreferences(msg.prefs);
      this.onQuotaPrefsUpdated?.(msg.prefs);
      this.syncEngine?.publishQuotaSnapshot?.();
      const snap = this.quotaStore ? this.quotaStore.getSnapshot() : null;
      if (snap) this.broadcast({ type: 'quota_update', quota: snap });
      return;
    }

    if (msg.type === 'quota_register_account' && msg.account) {
      this.quotaStore?.upsertAccount(msg.account);
      this.syncEngine?.publishQuotaSnapshot?.();
      const snap = this.quotaStore ? this.quotaStore.getSnapshot() : null;
      if (snap) this.broadcast({ type: 'quota_update', quota: snap });
      return;
    }

    if (msg.type === 'review_changes_action') {
      const action = String(msg.action || 'accept_all');
      const isResolveAll = action === 'accept_all' || action === 'reject_all';
      if (isResolveAll) {
        // Invalidate any in-flight buildPendingChangesPayload git diff immediately!
        this._pendingChangesSeq = (this._pendingChangesSeq || 0) + 1;
      }
      const res = await this.desktopInjector?.invokeReviewChangesAction?.(action, { emitChange: false });
      const pendingChanges = isResolveAll
        ? {
            hasAcceptAll: false,
            hasRejectAll: false,
            headerText: '',
            projectName: msg.project || this.getLivePrefs()?.selectedProject || null,
            files: [],
            updatedAtMs: Date.now(),
          }
        : (await this.buildPendingChangesPayload(msg.project || null));
      send({ type: 'review_changes_ack', action, ok: Boolean(res?.ok), error: res?.error || null, pendingChanges });
      if (pendingChanges) {
        // Broadcast single authoritative cleared state to OTHER connected clients (ack already updates caller!)
        const payload = JSON.stringify({ type: 'pending_changes_update', pendingChanges });
        for (const client of this.clients) {
          if (client !== ws && client.readyState === 1) client.send(payload);
        }
      }
      return;
    }

    if (msg.type === 'sync_prefs' && msg.prefs) {
      const saved = this.applyLivePrefsUpdate(msg.prefs, { sourceWs: ws, publishDrive: true });
      send({ type: 'live_prefs_ack', prefs: saved });
      return;
    }

    if (msg.type === 'queued_message_action') {
      const action = String(msg.action || 'delete');
      const index = Number.isFinite(Number(msg.index)) ? Number(msg.index) : 0;
      const text = String(msg.text || '').trim();
      const res = await this.desktopInjector?.invokeQueuedMessageAction?.(action, index, text);
      send({
        type: 'queued_message_ack',
        action,
        index,
        text,
        ok: Boolean(res?.ok),
        retracted: Boolean(res?.retracted),
        invoked: res?.invoked || null,
        error: res?.error || null,
      });
      return;
    }

    if (msg.type === 'live_draft_attach') {
      const action = String(msg.action || 'add');
      if (action === 'add') {
        const paths = Array.isArray(msg.attachmentPaths)
          ? msg.attachmentPaths.map((p) => String(p || '').trim()).filter(Boolean)
          : (msg.localPath ? [String(msg.localPath).trim()] : []);
        const r = await this.desktopInjector?.attachDraftFilesToNative?.(paths);
        send({ type: 'live_draft_attach_ack', action, ok: Boolean(r?.ok), error: r?.error || null });
      } else if (action === 'remove') {
        const idx = Number.isFinite(Number(msg.index)) ? Number(msg.index) : 0;
        const r = await this.desktopInjector?.removeDraftAttachmentFromNative?.(idx);
        send({ type: 'live_draft_attach_ack', action, ok: Boolean(r?.ok), error: r?.error || null });
      } else if (action === 'clear') {
        const r = await this.desktopInjector?.removeDraftAttachmentFromNative?.(-1);
        send({ type: 'live_draft_attach_ack', action, ok: Boolean(r?.ok), error: r?.error || null });
      }
      return;
    }

    if (msg.type === 'live_draft') {
      const draftText = String(msg.text ?? '');
      const cStart = Number.isFinite(Number(msg.cursorStart)) ? Number(msg.cursorStart) : -1;
      const cEnd = Number.isFinite(Number(msg.cursorEnd)) ? Number(msg.cursorEnd) : cStart;
      this.desktopInjector?.setLiveDraft?.({
        text: draftText,
        cursorStart: cStart,
        cursorEnd: cEnd,
        project: msg.project || null,
        updatedAtMs: Date.now(),
        pushToNative: true,
      });
      const payload = JSON.stringify({
        type: 'live_draft_update',
        text: draftText,
        cursorStart: cStart >= 0 ? cStart : draftText.length,
        cursorEnd: cEnd >= 0 ? cEnd : draftText.length,
        project: msg.project || null,
        source: 'android',
        updatedAtMs: Date.now(),
      });
      for (const client of this.clients) {
        if (client !== ws && client.readyState === 1) client.send(payload);
      }
      this.onLivePrefsUpdated?.(this.getLivePrefs());
      return;
    }

    if (msg.type === 'focus_conversation') {
      if (msg.conversationId) {
        this.nativeWatcher?.markHotConversation?.(msg.conversationId);
        const fresh = this.nativeWatcher?.refreshConversation?.(String(msg.conversationId).replace(/^native-/, ''), false)
          || this.nativeWatcher?.getSession?.(msg.conversationId);
        if (fresh) {
          send({ type: 'native_session_update', session: fresh });
        }
      }
      const saved = this.applyLivePrefsUpdate({
        activeConversationId: msg.conversationId || null,
        activeConversationTitle: msg.title || null,
        selectedProject: msg.project !== undefined ? msg.project : undefined,
        updatedAtMs: Date.now(),
        updatedBy: 'android',
      }, { sourceWs: ws, publishDrive: true });
      send({ type: 'focus_ack', prefs: saved });
      return;
    }

    if (msg.type === 'new_conversation') {
      const r = await this.desktopInjector?.triggerNewConversation?.();
      send({ type: 'new_conversation_ack', ok: Boolean(r?.ok), error: r?.error || null });
      return;
    }

    if (msg.type === 'agy_run') {
      const project = msg.project ? this.findProject(msg.project) : null;
      const cwd = project?.localPath || this.config.watchRoots?.[0] || process.cwd();
      const promptText = String(msg.prompt || '').trim();
      const clientReqId = msg.clientReqId ? String(msg.clientReqId) : null;
      const attachmentPaths = Array.isArray(msg.attachmentPaths)
        ? msg.attachmentPaths.map((p) => String(p || '').trim()).filter(Boolean)
        : [];
      const verifyExact = msg.verifyExact !== false;
      const preferDesktop = !msg.forceCli &&
        this.desktopInjector &&
        this.desktopInjector.isDirectInjectEnabled?.();

      if (preferDesktop) {
        send({
          type: 'send_progress',
          clientReqId,
          percent: attachmentPaths.length > 0 ? 70 : 76,
          phase: attachmentPaths.length > 0 ? 'attaching_files' : 'writing_text',
        });
        const injectRes = await this.desktopInjector.sendPromptToNative({
          prompt: promptText,
          conversationTitle: msg.title || msg.project || '',
          model: msg.model || '',
          attachmentPaths,
          verifyExact,
          autoSubmit: this.config.desktopControl?.autoSubmitPrompt !== false,
          onProgress: (p) => {
            send({ type: 'send_progress', clientReqId, percent: p.percent, phase: p.phase });
          },
        });
        if (injectRes.ok) {
          this.onAndroidReplyReceived?.({
            projectName: project?.name || msg.project || null,
            prompt: promptText,
            method: injectRes.method,
            ts: Date.now(),
          });
          const runId = `native-inject-${Date.now()}`;
          send({
            type: 'send_progress',
            clientReqId,
            percent: 100,
            phase: 'sent',
            verified: Boolean(injectRes.verified),
            attachedCount: injectRes.attachedCount || attachmentPaths.length,
          });
          send({ type: 'run_started', runId, clientReqId, kind: 'native_inject', method: injectRes.method, project: project?.name || null });
          send({
            type: 'run_event',
            runId,
            clientReqId,
            kind: 'agy_result',
            finalResponse: `✓ Đã xác minh & gửi hoàn chỉnh sang **Antigravity zin trên PC** (${injectRes.windowTitle || injectRes.method}${injectRes.attachedCount ? ` · ${injectRes.attachedCount} tệp đính kèm` : ''}). Tiến trình xử lý sẽ đồng bộ thời gian thực tại luồng Live Mirror!`,
          });
          send({ type: 'run_complete', runId, clientReqId, exitCode: 0, method: injectRes.method, verified: Boolean(injectRes.verified) });
          return;
        }
        // Strict safety: if verification or attachment paste failed, DO NOT silently fall back to CLI or claim success!
        if (verifyExact && (injectRes.error === 'verify_mismatch' || injectRes.error === 'attachment_missing_on_pc' || injectRes.error === 'attachment_paste_failed')) {
          send({
            type: 'send_progress',
            clientReqId,
            percent: 0,
            phase: 'failed',
            error: injectRes.error,
            expectedLength: injectRes.expectedLength,
            actualLength: injectRes.actualLength,
          });
          send({
            type: 'run_complete',
            runId: `native-inject-fail-${Date.now()}`,
            clientReqId,
            exitCode: 1,
            method: 'verify_failed',
            error: injectRes.error,
            expectedLength: injectRes.expectedLength,
            actualLength: injectRes.actualLength,
          });
          return;
        }
      }

      let contextSummary = '';
      if (msg.conversationId && !this.agyRunner.isKnownCliConversation(msg.conversationId) && this.nativeWatcher) {
        const mirrored = this.nativeWatcher.getSession(msg.conversationId);
        if (mirrored && Array.isArray(mirrored.messages) && mirrored.messages.length > 0) {
          const recent = mirrored.messages.slice(-4).map((m) => `[${m.role === 'user' ? 'User' : 'Assistant'}]: ${String(m.text || '').slice(0, 500)}`).join('\n');
          contextSummary = `Ngữ cảnh gần nhất từ phiên Antigravity trên PC (${mirrored.title || ''}):\n${recent}`;
        }
      }
      const runId = this.agyRunner.startAgyRun({
        prompt: promptText,
        cwd,
        model: msg.model,
        effort: msg.effort,
        mode: msg.mode,
        conversationId: msg.conversationId,
        contextSummary,
        onEvent: (ev) => {
          send({ type: 'run_event', ...ev });
          if (ev.kind === 'approval_request') {
            this.broadcast({ type: 'approval_request', ...ev });
          }
        },
        onClose: (info) => {
          send({ type: 'run_complete', ...info });
          if (project) this.syncEngine.syncProjects([project.name]);
        },
      });
      send({ type: 'run_started', runId, kind: 'agy', project: project?.name || null });
      return;
    }

    if (msg.type === 'shell_exec') {
      const project = msg.project ? this.findProject(msg.project) : null;
      const cwd = project?.localPath || this.config.watchRoots?.[0] || process.cwd();
      const runId = this.agyRunner.startShellCommand({
        command: msg.command || '',
        cwd,
        onEvent: (ev) => {
          send({ type: 'run_event', ...ev });
          if (ev.kind === 'approval_request') {
            this.broadcast({ type: 'approval_request', ...ev });
          }
        },
        onClose: (info) => send({ type: 'run_complete', ...info }),
      });
      send({ type: 'run_started', runId, kind: 'shell', command: msg.command });
      return;
    }

    if (msg.type === 'approval_response' && msg.runId) {
      const ok = this.agyRunner.respondToApproval(msg.runId, {
        approvalId: msg.approvalId,
        approved: msg.approved,
        allowForConversation: msg.allowForConversation,
        instruction: msg.instruction,
      });
      this.broadcast({ type: 'approval_resolved', runId: msg.runId, approvalId: msg.approvalId, approved: Boolean(msg.approved) });
      send({ type: 'approval_ack', runId: msg.runId, ok });
      return;
    }

    if (msg.type === 'stop_run' && msg.runId) {
      const stopped = this.agyRunner.stopRun(msg.runId);
      send({ type: 'run_stopped', runId: msg.runId, ok: stopped });
    }
  }

  start() {
    const port = this.config.bridge?.port ?? 4810;
    const host = this.config.bridge?.host || '0.0.0.0';

    this.server = http.createServer((req, res) => this.handleHttpRequest(req, res));
    this.wss = new WebSocketServer({ server: this.server, path: '/ws' });

    this.wss.on('connection', (ws, req) => {
      const urlObj = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
      if (!this.isAuthorized(req, urlObj)) {
        ws.close(4001, 'Unauthorized');
        return;
      }
      this.clients.add(ws);
      ws.send(JSON.stringify({
        type: 'connected',
        deviceId: this.config.deviceId,
        deviceName: this.config.deviceName,
        sync: this.syncEngine.lastSummary,
      }));
      ws.on('message', (data) => this.handleWsMessage(ws, data));
      ws.on('close', () => this.clients.delete(ws));
    });

    this.syncEngine.on('syncStatus', (summary) => {
      this.broadcast({ type: 'sync_status', summary });
    });

    if (this.desktopInjector && !this._injectorBound) {
      this._injectorBound = true;
      this.desktopInjector.on('pcDraftChanged', (ev) => {
        const txt = ev.text || '';
        const cStart = Number.isFinite(Number(ev.cursorStart)) ? Number(ev.cursorStart) : txt.length;
        const cEnd = Number.isFinite(Number(ev.cursorEnd)) ? Number(ev.cursorEnd) : cStart;
        this.broadcast({
          type: 'live_draft_update',
          text: txt,
          cursorStart: cStart,
          cursorEnd: cEnd,
          chips: Array.isArray(ev.chips) ? ev.chips : [],
          cleared: Boolean(ev.cleared),
          source: 'pc',
          conversationTitle: ev.conversationTitle || null,
          updatedAtMs: ev.updatedAtMs || Date.now(),
        });
        this.duoRelay?.publishLiveDraft?.(ev);
      });
      this.desktopInjector.on('pcQueuedMessagesChanged', (items) => {
        this.broadcast({
          type: 'queued_messages_update',
          queuedMessages: Array.isArray(items) ? items : [],
          serverNowMs: Date.now(),
        });
      });
      this.desktopInjector.on('pcDraftAttachmentsChanged', (items) => {
        this.broadcast({
          type: 'live_draft_attachments_update',
          attachments: Array.isArray(items) ? items : [],
          serverNowMs: Date.now(),
        });
      });
      this.desktopInjector.on('pcUiFileChanges', (summaries) => {
        this.nativeWatcher?.applyUiFileChangeSummaries?.(summaries);
      });
      this.desktopInjector.on('pcLiveTimerChanged', (timer) => {
        this.broadcast({
          type: 'live_timer_update',
          liveTimer: timer || null,
          serverNowMs: Date.now(),
        });
      });
      this.desktopInjector.on('pcPrefsChanged', (patch) => {
        this.applyLivePrefsUpdate(patch, { publishDrive: true });
      });
      this.desktopInjector.on('pcPendingChangesChanged', async () => {
        const pendingChanges = await this.buildPendingChangesPayload();
        if (pendingChanges) {
          this.broadcast({ type: 'pending_changes_update', pendingChanges });
        }
      });
      this.desktopInjector.on('pcSidebarChanged', (items) => {
        if (this.nativeWatcher) this.nativeWatcher.applySidebarMetadata(items);
        const sessions = this.nativeWatcher ? this.nativeWatcher.listSessions({ compact: true }) : [];
        this.broadcast({
          type: 'native_sessions_snapshot',
          deviceId: this.config.deviceId,
          deviceName: this.config.deviceName,
          sessions,
          androidSessions: this.syncEngine?.androidConversations || [],
          livePrefs: this.getLivePrefs(),
        });
        this.syncEngine?.publishNativeLiveSessions?.();
      });
    }

    if (this.nativeWatcher && !this._nativeBound) {
      this._nativeBound = true;
      this.nativeWatcher.on('sessionUpdated', (session) => {
        this.broadcast({ type: 'native_session_update', session });
        // Also mirror active PC Antigravity Desktop model/effort/project changes to Android in real time!
        if (session?.model && session.status === 'RUNNING') {
          const cur = this.getLivePrefs();
          if (session.updatedAtMs > (cur.updatedAtMs || 0) &&
              (session.model !== cur.defaultModel || session.effort !== cur.defaultEffort)) {
            this.applyLivePrefsUpdate({
              defaultModel: session.model,
              defaultEffort: session.effort || cur.defaultEffort,
              selectedProject: session.projectName || cur.selectedProject,
              updatedAtMs: session.updatedAtMs,
              updatedBy: 'pc_native',
            });
          }
        }
      });
    }

    return new Promise((resolve, reject) => {
      this.server.on('error', reject);
      this.server.listen(port, host, () => {
        const net = detectNetworkAddresses();
        log.info(`Desktop Bridge đang chạy tại http://${net.primaryLan}:${port} (Setup UI: http://localhost:${port}/setup)`);
        if (net.tailscale) {
          log.info(`Tailscale Bridge sẵn sàng tại http://${net.tailscale}:${port}`);
        }
        resolve({ port, host });
      });
    });
  }

  stop() {
    for (const ws of this.clients) ws.close();
    this.clients.clear();
    if (this.wss) this.wss.close();
    if (this.server) this.server.close();
  }
}
