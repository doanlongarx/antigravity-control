const { BrowserWindow } = require('electron');
const http = require('node:http');

/**
 * Standalone Multi-Account Antigravity Quota Monitor for Windows (Electron):
 * - Isolated Chromium session partitions (`persist:quota-<safe_email>`) per Google account
 * - Interactive 1-time Google login window per account (zero cross-contamination!)
 * - Silent headless background refresh for every standalone account + live `agy usage --json`
 * - Optional backward-compatible listeners on 127.0.0.1:47821 (Chrome/CocCoc extension) & 0.0.0.0:47822 (Android Quota LAN)
 */
class StandaloneQuotaRunner {
  constructor({ quotaStore, config, domScript, onUpdated, log }) {
    this.quotaStore = quotaStore;
    this.config = config;
    this.domScript = domScript;
    this.onUpdated = onUpdated;
    this.log = log || (() => {});
    this.isRefreshing = false;
    this.timer = null;
    this.legacyServers = [];
  }

  partitionFor(profileKey) {
    return `persist:quota-${profileKey}`;
  }

  /**
   * Opens an isolated BrowserWindow for the user to sign in once to a Google account
   * and immediately reads Gemini Weekly / 5h limits into QuotaStore.
   */
  openLoginWindow(emailInput = '') {
    const cleanEmail = String(emailInput || '').trim().toLowerCase();
    const profileKey = cleanEmail
      ? cleanEmail.replace(/[^a-z0-9._-]+/g, '_')
      : `account_${Date.now()}`;
    const partition = this.partitionFor(profileKey);

    const loginUrl = cleanEmail
      ? `https://accounts.google.com/AccountChooser?Email=${encodeURIComponent(cleanEmail)}&continue=${encodeURIComponent('https://antigravity.google.com/')}`
      : 'https://accounts.google.com/AccountChooser?continue=https%3A%2F%2Fantigravity.google.com%2F';

    const win = new BrowserWindow({
      width: 980,
      height: 740,
      title: cleanEmail
        ? `Đăng nhập Antigravity Quota — ${cleanEmail}`
        : 'Thêm tài khoản Google — Antigravity Quota',
      backgroundColor: '#090A0D',
      autoHideMenuBar: true,
      webPreferences: {
        partition,
        contextIsolation: true,
        nodeIntegration: false,
      },
    });

    let captured = false;

    const tryExtract = async () => {
      if (win.isDestroyed()) return;
      const url = win.webContents.getURL();
      if (!/^https:\/\/antigravity\.google(\.com)?\//i.test(url)) return;

      try {
        const res = await win.webContents.executeJavaScript(this.domScript, true);
        if (res && !res.needsRelogin && (res.geminiWeekly || res.gemini5h)) {
          const detectedEmail = (res.email || cleanEmail || '').trim().toLowerCase();
          const finalEmail = detectedEmail || cleanEmail || `account-${profileKey}`;
          this.quotaStore.upsertAccount({
            id: finalEmail,
            email: finalEmail,
            label: finalEmail,
            source: 'Độc lập',
            plan: res.plan || null,
            profileKey,
            hasStandaloneProfile: true,
            needsRelogin: false,
            geminiWeekly: res.geminiWeekly,
            gemini5h: res.gemini5h,
            claudeWeekly: res.claudeWeekly,
            claude5h: res.claude5h,
          });
          this.log('INFO', 'Quota', `Đã đọc hạn mức độc lập cho ${finalEmail}: Weekly ${res.geminiWeekly?.percentLeft ?? '—'}%, 5h ${res.gemini5h?.percentLeft ?? '—'}%`);
          this.onUpdated?.();
          if (!captured) {
            captured = true;
            setTimeout(() => {
              if (!win.isDestroyed()) win.close();
            }, 1500);
          }
        }
      } catch {
        // Page still hydrating
      }
    };

    const pollTimer = setInterval(tryExtract, 3500);
    win.webContents.on('did-finish-load', () => {
      setTimeout(tryExtract, 2800);
    });
    win.on('closed', () => {
      clearInterval(pollTimer);
      if (cleanEmail && !captured) {
        // Save account stub so user sees it & can refresh/relogin
        this.quotaStore.upsertAccount({
          id: cleanEmail,
          email: cleanEmail,
          label: cleanEmail,
          source: 'Độc lập',
          profileKey,
          hasStandaloneProfile: true,
          needsRelogin: false,
        });
        this.onUpdated?.();
      }
    });

    win.loadURL(loginUrl);
    return { ok: true, profileKey };
  }

  /**
   * Headlessly refreshes one standalone isolated Google account in a hidden Electron window.
   */
  refreshStandaloneAccount(account) {
    if (!account?.profileKey) return Promise.resolve(false);
    const partition = this.partitionFor(account.profileKey);

    return new Promise((resolve) => {
      const win = new BrowserWindow({
        width: 1180,
        height: 820,
        show: false,
        webPreferences: {
          partition,
          contextIsolation: true,
          nodeIntegration: false,
          backgroundThrottling: false,
        },
      });

      let finished = false;
      const done = (ok) => {
        if (finished) return;
        finished = true;
        clearTimeout(timeout);
        if (!win.isDestroyed()) win.destroy();
        resolve(ok);
      };

      const timeout = setTimeout(() => done(false), 26_000);

      win.webContents.on('did-finish-load', async () => {
        const url = win.webContents.getURL();
        if (/accounts\.google\.com/i.test(url)) {
          this.quotaStore.upsertAccount({ ...account, needsRelogin: true });
          this.log('WARN', 'Quota', `${account.email} cần đăng nhập lại.`);
          done(false);
          return;
        }

        if (!/^https:\/\/antigravity\.google(\.com)?\//i.test(url)) return;

        // Wait for SPA to hydrate, then run DOM extractor up to 3 attempts
        for (let attempt = 0; attempt < 3; attempt++) {
          await new Promise((r) => setTimeout(r, attempt === 0 ? 3500 : 3000));
          if (win.isDestroyed() || finished) return;
          try {
            const res = await win.webContents.executeJavaScript(this.domScript, true);
            if (res?.needsRelogin) {
              this.quotaStore.upsertAccount({ ...account, needsRelogin: true });
              done(false);
              return;
            }
            if (res && (res.geminiWeekly || res.gemini5h)) {
              this.quotaStore.upsertAccount({
                ...account,
                email: (res.email || account.email).trim(),
                plan: res.plan || account.plan,
                needsRelogin: false,
                geminiWeekly: res.geminiWeekly,
                gemini5h: res.gemini5h,
                claudeWeekly: res.claudeWeekly,
                claude5h: res.claude5h,
              });
              this.log(
                'INFO',
                'Quota',
                `Cập nhật ${account.email}: Weekly ${res.geminiWeekly?.percentLeft ?? '—'}% · 5h ${res.gemini5h?.percentLeft ?? '—'}%`
              );
              done(true);
              return;
            }
          } catch {
            // retry
          }
        }
        done(false);
      });

      win.webContents.on('did-fail-load', () => done(false));
      win.loadURL('https://antigravity.google.com/').catch(() => done(false));
    });
  }

  async refreshAll() {
    if (this.isRefreshing) return this.quotaStore.getSnapshot();
    this.isRefreshing = true;
    try {
      this.quotaStore.bumpRefreshNonce();
      // 1. Live refresh Desktop (agy usage --json)
      const desktopRes = await this.quotaStore.refreshFromAgyCli(this.config.bridge?.agyPath || 'agy');
      if (desktopRes) {
        this.log(
          'INFO',
          'Quota',
          `Desktop (agy): Weekly ${desktopRes.geminiWeekly?.percentLeft ?? '—'}% · 5h ${desktopRes.gemini5h?.percentLeft ?? '—'}%`
        );
      }

      // 2. Refresh each standalone isolated Google account sequentially
      const standalone = this.quotaStore.getVisibleAccounts().filter(
        (a) => a.hasStandaloneProfile && a.profileKey
      );
      for (const acc of standalone) {
        await this.refreshStandaloneAccount(acc);
      }

      this.onUpdated?.();
      return this.quotaStore.getSnapshot();
    } finally {
      this.isRefreshing = false;
    }
  }

  startPeriodicRefresh() {
    this.stopPeriodicRefresh();
    const intervalMs = Math.max(60, this.quotaStore.data.refreshIntervalSeconds || 120) * 1000;
    this.timer = setInterval(() => {
      this.refreshAll();
    }, intervalMs);
    // Initial Desktop CLI refresh right after boot
    setTimeout(() => {
      this.quotaStore.refreshFromAgyCli(this.config.bridge?.agyPath || 'agy').then(() => this.onUpdated?.());
    }, 1500);
  }

  stopPeriodicRefresh() {
    if (this.timer) {
      clearInterval(this.timer);
      this.timer = null;
    }
  }

  /**
   * Starts optional backward-compatible servers on:
   * - 127.0.0.1:47821 (Chrome / Coc Coc Antigravity Quota extension)
   * - 0.0.0.0:47822 (Legacy AntigravityQuota Android LAN discovery)
   * Fails silently if port is already used by another app.
   */
  startLegacyCompatListeners() {
    const createHandler = (allowPost) => (req, res) => {
      res.setHeader('Access-Control-Allow-Origin', '*');
      res.setHeader('Access-Control-Allow-Headers', 'Content-Type');
      res.setHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS');
      if (req.method === 'OPTIONS') {
        res.writeHead(204);
        res.end();
        return;
      }

      const urlPath = (req.url || '/').split('?')[0];
      if (urlPath === '/api/ping' && req.method === 'GET') {
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ ok: true, app: 'antigravity-control-support', refreshNonce: this.quotaStore.refreshNonce }));
        return;
      }
      if ((urlPath === '/api/accounts' || urlPath === '/api/quota/accounts') && req.method === 'GET') {
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ ...this.quotaStore.getSnapshot(), ...this.quotaStore.getLegacyPayload() }));
        return;
      }
      if (allowPost && urlPath === '/api/usage' && req.method === 'POST') {
        const chunks = [];
        req.on('data', (c) => chunks.push(c));
        req.on('end', () => {
          try {
            const payload = JSON.parse(Buffer.concat(chunks).toString('utf8'));
            this.quotaStore.upsertAccount(payload);
            this.onUpdated?.();
            res.writeHead(200, { 'Content-Type': 'application/json' });
            res.end(JSON.stringify({ ok: true, refreshNonce: this.quotaStore.refreshNonce }));
          } catch (e) {
            res.writeHead(400, { 'Content-Type': 'application/json' });
            res.end(JSON.stringify({ ok: false, error: e.message }));
          }
        });
        return;
      }
      res.writeHead(404);
      res.end('Not found');
    };

    const specs = [
      { host: '127.0.0.1', port: 47821, allowPost: true },
      { host: '0.0.0.0', port: 47822, allowPost: false },
    ];

    for (const spec of specs) {
      const srv = http.createServer(createHandler(spec.allowPost));
      srv.on('error', () => {
        // Ignore if legacy AntigravityQuotaTray is already occupying the port
      });
      srv.listen(spec.port, spec.host, () => {
        this.log('INFO', 'QuotaCompat', `Tương thích Antigravity Quota đang lắng nghe trên ${spec.host}:${spec.port}`);
      });
      this.legacyServers.push(srv);
    }
  }

  stop() {
    this.stopPeriodicRefresh();
    for (const s of this.legacyServers) {
      try { s.close(); } catch {}
    }
    this.legacyServers = [];
  }
}

module.exports = { StandaloneQuotaRunner };
