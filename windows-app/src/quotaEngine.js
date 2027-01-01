const { BrowserWindow, session, shell } = require('electron');
const http = require('node:http');
const { execFile, spawn } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

// Standard desktop Chrome User-Agent so Google OAuth never rejects Electron with "browser may not be secure"
const CHROME_USER_AGENT =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';

async function hasGoogleSessionCookies(partition) {
  try {
    const ses = session.fromPartition(partition);
    const cookies = await ses.cookies.get({ domain: 'google.com' });
    return cookies.some((c) => /^(SID|SAPISID|__Secure-1PSID|__Secure-3PSID|SSID|HSID)$/i.test(c.name));
  } catch {
    return false;
  }
}

function resolveAgyExe(configuredPath = '') {
  const t = String(configuredPath || '').trim();
  if (t && t !== 'agy' && fs.existsSync(t)) return t;
  const cands = process.platform === 'win32'
    ? [
        path.join(os.homedir(), '.gemini', 'bin', 'agy.exe'),
        path.join(os.homedir(), '.gemini', 'bin', 'agy.cmd'),
        path.join(process.env.LOCALAPPDATA || '', 'Programs', 'antigravity', 'bin', 'agy.exe'),
      ]
    : [path.join(os.homedir(), '.gemini', 'bin', 'agy'), '/usr/local/bin/agy'];
  for (const c of cands) {
    if (c && fs.existsSync(c)) return c;
  }
  return t || 'agy';
}

function execAgy(agyExe, args, timeoutMs = 15_000) {
  return new Promise((resolve) => {
    execFile(agyExe, args, { timeout: timeoutMs, windowsHide: true }, (err, stdout, stderr) => {
      resolve({ ok: !err, code: err?.code ?? 0, stdout: String(stdout || ''), stderr: String(stderr || '') });
    });
  });
}

/**
 * Standalone Multi-Account Antigravity Quota Monitor for Windows (Electron):
 * - Isolated Chromium session partitions (`persist:quota-<safe_email>`) per Google account
 * - Interactive 1-time Google login window per account (zero cross-contamination!)
 * - Silent headless background refresh for every standalone account + live `agy usage --json`
 * - Optional backward-compatible listeners on 127.0.0.1:47821 (Chrome/CocCoc extension) & 0.0.0.0:47822 (Android Quota LAN)
 */
class StandaloneQuotaRunner {
  constructor({ quotaStore, config, domScript, onUpdated, onAccountSwitched, log }) {
    this.quotaStore = quotaStore;
    this.config = config;
    this.domScript = domScript;
    this.onUpdated = onUpdated;
    this.onAccountSwitched = onAccountSwitched || null;
    this.log = log || (() => {});
    this.isRefreshing = false;
    this.isActivePolling = false;
    this.isSwitching = false;
    this.switchingEmail = '';
    this.timer = null;
    this.activePollTimer = null;
    this.soonRefreshTimer = null;
    this.lastActiveSignature = '';
    this.lastActiveRefreshAtMs = 0;
    this.lastExpiredRefreshAt = new Map();
    this.remoteLoginSession = null;
    this.legacyServers = [];
  }

  partitionFor(profileKey) {
    const part = `persist:quota-${profileKey}`;
    try {
      session.fromPartition(part).setUserAgent(CHROME_USER_AGENT);
    } catch { /* ignore */ }
    return part;
  }

  /**
   * Adds or signs in a Google account using the user's REAL system browser (Chrome/Edge) via
   * official `agy login` — NEVER opens Google OAuth in an embedded Electron BrowserWindow
   * (Google blocks embedded WebViews with "This browser or app may not be secure").
   */
  openLoginWindow(emailInput = '') {
    const cleanEmail = String(emailInput || '').trim().toLowerCase();
    const profileKey = cleanEmail
      ? cleanEmail.replace(/[^a-z0-9._-]+/g, '_')
      : `account_${Date.now()}`;

    if (cleanEmail && cleanEmail.includes('@')) {
      this.quotaStore.upsertAccount({
        id: cleanEmail,
        email: cleanEmail,
        label: cleanEmail,
        source: 'Google',
        profileKey,
        hasStandaloneProfile: false,
        needsRelogin: false,
      });
      this.onUpdated?.();
      this.switchAccount(cleanEmail).catch(() => {});
    } else {
      // Open official Antigravity login in the user's real Chrome/Edge system browser
      const agyExe = resolveAgyExe(this.config.bridge?.agyPath || 'agy');
      this._runAgySystemBrowserLogin(agyExe, '').then(async (ok) => {
        if (ok) {
          const detected = await this.quotaStore.detectActiveAgyEmail(agyExe);
          if (detected) {
            this.quotaStore.setActiveAccountEmail(detected);
            await this.quotaStore.refreshFromAgyCli(agyExe);
            this.onUpdated?.();
          }
        }
      }).catch(() => {});
    }
    return { ok: true, profileKey, mode: 'system_browser' };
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
      win.loadURL('https://antigravity.google.com/', { userAgent: CHROME_USER_AGENT }).catch(() => done(false));
    });
  }

  /**
   * Switches the active Google account in official Antigravity (`agy` CLI + shared server)
   * using the documented RFC 8252 **real system browser** flow (`agy login`), which Google
   * OAuth always trusts (NEVER triggers "This browser or app may not be secure"!).
   */
  async switchAccount(targetEmail) {
    const email = String(targetEmail || '').trim().toLowerCase();
    if (!email || !email.includes('@')) {
      return { ok: false, error: 'Email tài khoản Google không hợp lệ' };
    }
    if (this.isSwitching) {
      return { ok: false, error: `Đang chuyển sang ${this.switchingEmail || 'tài khoản khác'}, vui lòng đợi vài giây…` };
    }

    this.isSwitching = true;
    this.switchingEmail = email;
    const agyExe = resolveAgyExe(this.config.bridge?.agyPath || 'agy');
    this.log('INFO', 'AccountSwitch', `Bắt đầu chuyển tài khoản Antigravity sang ${email} qua trình duyệt hệ thống…`);

    try {
      const currentEmail = await this.quotaStore.detectActiveAgyEmail(agyExe);
      if (currentEmail && currentEmail.toLowerCase() === email) {
        this.quotaStore.setActiveAccountEmail(email);
        await this.quotaStore.refreshFromAgyCli(agyExe);
        this.onUpdated?.();
        return {
          ok: true,
          alreadyActive: true,
          activeAccountEmail: email,
          message: `Antigravity zin đang dùng sẵn tài khoản ${email}`,
        };
      }

      const existing = (this.quotaStore.data.accounts || []).find(
        (a) => a.email.toLowerCase() === email || a.id.toLowerCase() === email
      );
      const profileKey = existing?.profileKey || email.replace(/[^a-z0-9._-]+/g, '_');

      // 1. Run official `agy login` in the user's real system browser (Chrome/Edge)
      const startMs = Date.now();
      let loginOk = await this._runAgySystemBrowserLogin(agyExe, email);
      let verifiedEmail = await this.quotaStore.detectActiveAgyEmail(agyExe);

      // 2. If `agy login` exited quickly because an account was already signed in, run documented `agy logout` then `agy login`
      if (
        (!loginOk || (verifiedEmail && currentEmail && verifiedEmail.toLowerCase() === currentEmail.toLowerCase())) &&
        (Date.now() - startMs) < 5000
      ) {
        this.log('INFO', 'AccountSwitch', `Phiên cũ (${currentEmail || 'active'}) đang giữ trạng thái — đăng xuất rồi mở lại Google Sign-In cho ${email}…`);
        await execAgy(agyExe, ['logout'], 10_000).catch(() => {});
        loginOk = await this._runAgySystemBrowserLogin(agyExe, email);
        verifiedEmail = await this.quotaStore.detectActiveAgyEmail(agyExe);
      }

      if (verifiedEmail) {
        const cleanVerified = verifiedEmail.trim().toLowerCase();
        this.quotaStore.setActiveAccountEmail(cleanVerified);
        this.quotaStore.upsertAccount({
          id: cleanVerified,
          email: cleanVerified,
          label: existing?.label || cleanVerified,
          source: existing?.source && !existing.source.toLowerCase().includes('desktop') ? existing.source : 'Google',
          profileKey: cleanVerified.replace(/[^a-z0-9._-]+/g, '_'),
          hasStandaloneProfile: Boolean(existing?.hasStandaloneProfile),
          needsRelogin: false,
        });
        await execAgy(agyExe, ['server', 'restart'], 10_000).catch(() => {});
        this.onAccountSwitched?.(cleanVerified);
        this._autoClickOnboardingContinue(90_000).catch(() => {});
        await this.quotaStore.refreshFromAgyCli(agyExe);
        this.onUpdated?.();

        if (cleanVerified === email) {
          this.log('INFO', 'AccountSwitch', `✓ Đã chuyển Antigravity sang ${cleanVerified} thành công!`);
          return {
            ok: true,
            activeAccountEmail: cleanVerified,
            message: `Đã chuyển tài khoản Antigravity sang ${cleanVerified}`,
          };
        }
        this.log('INFO', 'AccountSwitch', `✓ Đã đăng nhập tài khoản ${cleanVerified} trên Antigravity (yêu cầu ban đầu: ${email}).`);
        return {
          ok: true,
          activeAccountEmail: cleanVerified,
          message: `Đã chuyển tài khoản Antigravity sang ${cleanVerified}`,
        };
      }

      this.log('WARN', 'AccountSwitch', `Chuyển tài khoản sang ${email} chưa hoàn tất (loginOk=${loginOk}, verified=none).`);
      return {
        ok: false,
        error: `Chưa hoàn tất chọn tài khoản ${email} trong trình duyệt Chrome/Edge trên PC (quá thời gian hoặc đã đóng tab).`,
      };
    } catch (err) {
      this.log('ERROR', 'AccountSwitch', `Lỗi chuyển tài khoản: ${err.message}`);
      return { ok: false, error: err.message };
    } finally {
      this.isSwitching = false;
      this.switchingEmail = '';
    }
  }

  /**
   * Launches official `agy login` using the OS default browser (Chrome / Edge),
   * which Google OAuth trusts 100% (RFC 8252) and handles localhost loopback automatically.
   */
  _runAgySystemBrowserLogin(agyExe, targetEmail = '') {
    return new Promise((resolve) => {
      let finished = false;
      let child = null;
      let browserOpenedFallback = false;

      const finish = (ok) => {
        if (finished) return;
        finished = true;
        clearTimeout(overallTimer);
        if (child && !child.killed) {
          try { child.kill(); } catch { /* ignore */ }
        }
        resolve(ok);
      };

      const overallTimer = setTimeout(() => finish(false), 180_000);

      try {
        child = spawn(agyExe, ['login'], {
          windowsHide: true,
          stdio: ['ignore', 'pipe', 'pipe'],
        });
      } catch {
        finish(false);
        return;
      }

      let combinedOut = '';
      const inspectOutput = (chunk) => {
        const txt = chunk.toString('utf8');
        combinedOut += txt;
        if (/successfully signed in|signed in as|authentication complete/i.test(txt)) {
          setTimeout(() => finish(true), 350);
          return;
        }
        // Fallback: if CLI prints an OAuth URL and says it couldn't open browser automatically, open it via shell.openExternal
        if (!browserOpenedFallback && /could not open|open this url|visit/i.test(combinedOut)) {
          const m = combinedOut.match(/https:\/\/accounts\.google\.com\/[^\s"'<>]+/i);
          if (m && m[0]) {
            browserOpenedFallback = true;
            let authUrl = m[0].replace(/[).,;]+$/, '');
            if (targetEmail && !/[?&]login_hint=/i.test(authUrl)) {
              authUrl += (authUrl.includes('?') ? '&' : '?') + `login_hint=${encodeURIComponent(targetEmail)}`;
            }
            shell.openExternal(authUrl).catch(() => {});
          }
        }
      };

      child.stdout.on('data', inspectOutput);
      child.stderr.on('data', inspectOutput);
      child.on('exit', (code) => {
        finish(code === 0);
      });
      child.on('error', () => finish(false));
    });
  }

  async refreshAll() {
    if (this.isRefreshing) return this.quotaStore.getSnapshot();
    this.isRefreshing = true;
    try {
      this.quotaStore.bumpRefreshNonce();
      const agyExe = resolveAgyExe(this.config.bridge?.agyPath || 'agy');
      // 1. Live refresh active account via documented `agy login --status` + `agy usage --json`
      const activeRes = await this.quotaStore.refreshFromAgyCli(agyExe);
      if (activeRes) {
        this.log(
          'INFO',
          'Quota',
          `Tài khoản đang dùng (${activeRes.email}): Weekly ${activeRes.geminiWeekly?.percentLeft ?? '—'}% · 5h ${activeRes.gemini5h?.percentLeft ?? '—'}%`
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

  _accountQuotaSignature(acc, activeEmail) {
    if (!acc) return '';
    return [
      activeEmail || '',
      acc.email || '',
      acc.geminiWeekly?.percentLeft ?? '',
      acc.geminiWeekly?.resetIso ?? '',
      acc.gemini5h?.percentLeft ?? '',
      acc.gemini5h?.resetIso ?? '',
      acc.claudeWeekly?.percentLeft ?? '',
      acc.claude5h?.percentLeft ?? '',
    ].join('|');
  }

  /**
   * Debounced immediate active-account refresh (called when Antigravity zin executes a step,
   * completes a turn, or when the user opens the Tray Quota popup).
   */
  requestActiveRefreshSoon(delayMs = 2500) {
    if (this.soonRefreshTimer) return;
    const elapsed = Date.now() - (this.lastActiveRefreshAtMs || 0);
    if (elapsed < 10_000) return;
    this.soonRefreshTimer = setTimeout(() => {
      this.soonRefreshTimer = null;
      this.refreshActiveOnly().catch(() => {});
    }, Math.max(1000, delayMs));
  }

  /**
   * Lightweight real-time fetch ONLY for the currently active ("Đang dùng") Google account
   * via documented `agy login --status` + `agy usage --json` (~120ms local CLI, zero browser).
   * Pushes instant updates over WebSocket & Tray whenever W%, 5h%, resetIso, or active email changes!
   */
  async refreshActiveOnly({ forceBroadcast = false } = {}) {
    if (this.isSwitching || this.isRefreshing || this.isActivePolling) return null;
    this.isActivePolling = true;
    this.lastActiveRefreshAtMs = Date.now();
    try {
      const agyExe = resolveAgyExe(this.config.bridge?.agyPath || 'agy');
      const prevEmail = String(this.quotaStore.data.activeAccountEmail || '').toLowerCase();
      const updated = await this.quotaStore.refreshFromAgyCli(agyExe);
      const nextEmail = String(this.quotaStore.data.activeAccountEmail || '').toLowerCase();
      if (updated) {
        const sig = this._accountQuotaSignature(updated, nextEmail);
        const switched = Boolean(prevEmail && nextEmail && prevEmail !== nextEmail);
        if (forceBroadcast || switched || updated._changed || sig !== this.lastActiveSignature) {
          this.lastActiveSignature = sig;
          this.quotaStore.bumpRefreshNonce();
          if (switched) {
            this.log('INFO', 'AccountSwitch', `Phát hiện Antigravity zin đổi sang ${nextEmail} — đã đồng bộ tự động!`);
          }
          this.onUpdated?.();
        }
      }
      return updated;
    } catch {
      return null;
    } finally {
      this.isActivePolling = false;
    }
  }

  startPeriodicRefresh() {
    this.stopPeriodicRefresh();
    const intervalMs = Math.max(30, this.quotaStore.data.refreshIntervalSeconds || 120) * 1000;
    this.timer = setInterval(() => {
      this.refreshAll();
    }, intervalMs);

    // Real-time 20-second active-account ("Đang dùng") quota stream (prevents agy.exe CPU/IPC storm!).
    // Fetches live W%, 5h%, resetIso & active email without hammering the CLI hub every 5s.
    this.activePollTimer = setInterval(async () => {
      if (this.isSwitching || this.isRefreshing) return;
      await this.refreshActiveOnly();

      // Auto-refresh any inactive standalone account whose resetIso has elapsed (fixes stuck "Sắp làm mới" rows!)
      const now = Date.now();
      const expired = this.quotaStore.getVisibleAccounts().find((a) => {
        if (a.isActive || !a.hasStandaloneProfile || !a.profileKey || a.needsRelogin) return false;
        const wPast = a.geminiWeekly?.resetIso && Date.parse(a.geminiWeekly.resetIso) <= now;
        const hPast = a.gemini5h?.resetIso && Date.parse(a.gemini5h.resetIso) <= now;
        if (!wPast && !hPast) return false;
        const lastTry = this.lastExpiredRefreshAt.get(a.email.toLowerCase()) || 0;
        return (now - lastTry) > 90_000;
      });
      if (expired) {
        this.lastExpiredRefreshAt.set(expired.email.toLowerCase(), now);
        this.refreshStandaloneAccount(expired).then((ok) => {
          if (ok) this.onUpdated?.();
        }).catch(() => {});
      }
    }, 20_000);

    // Initial live CLI active-account + quota refresh right after boot
    setTimeout(() => {
      this.refreshActiveOnly({ forceBroadcast: true });
    }, 1200);
  }

  stopPeriodicRefresh() {
    if (this.timer) {
      clearInterval(this.timer);
      this.timer = null;
    }
    if (this.activePollTimer) {
      clearInterval(this.activePollTimer);
      this.activePollTimer = null;
    }
    if (this.soonRefreshTimer) {
      clearTimeout(this.soonRefreshTimer);
      this.soonRefreshTimer = null;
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

  /**
   * Remote Account Switch (Cách 2 — documented `agy login --no-browser` handoff):
   * PC runs official `agy login --no-browser`, extracts Google's official OAuth URL,
   * and keeps stdin open waiting for the authorization code pasted from the user's phone Chrome!
   */
  async startRemoteNoBrowserLogin(targetEmail = '') {
    const email = String(targetEmail || '').trim().toLowerCase();
    if (!email || !email.includes('@')) {
      return { ok: false, error: 'Email tài khoản Google không hợp lệ' };
    }
    const agyExe = resolveAgyExe(this.config.bridge?.agyPath || 'agy');
    this.cancelRemoteLogin();

    const currentEmail = await this.quotaStore.detectActiveAgyEmail(agyExe);
    if (currentEmail && currentEmail.toLowerCase() === email) {
      this.quotaStore.setActiveAccountEmail(email);
      await this.quotaStore.refreshFromAgyCli(agyExe);
      this.onUpdated?.();
      return {
        ok: true,
        alreadyActive: true,
        activeAccountEmail: email,
        message: `Antigravity zin đang dùng sẵn tài khoản ${email}`,
      };
    }

    // Clear previous account only right before starting the new official `--no-browser` login
    if (currentEmail) {
      this.log('INFO', 'RemoteSwitch', `Đăng xuất phiên cũ (${currentEmail}) để mở luồng --no-browser cho ${email}…`);
      await execAgy(agyExe, ['logout'], 10_000).catch(() => {});
    }

    const sessionId = `rlog-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
    this.isSwitching = true;
    this.switchingEmail = email;

    return new Promise((resolve) => {
      let settled = false;
      let child = null;
      let combinedOut = '';

      const settle = (payload) => {
        if (settled) return;
        settled = true;
        clearTimeout(urlTimer);
        resolve(payload);
      };

      const urlTimer = setTimeout(() => {
        this.cancelRemoteLogin(sessionId);
        settle({
          ok: false,
          error: 'Không nhận được đường dẫn đăng nhập từ agy login --no-browser (quá thời gian).',
        });
      }, 20_000);

      try {
        child = spawn(agyExe, ['login', '--no-browser'], {
          windowsHide: true,
          stdio: ['pipe', 'pipe', 'pipe'],
        });
      } catch (err) {
        this.isSwitching = false;
        this.switchingEmail = '';
        settle({ ok: false, error: err.message });
        return;
      }

      const sessionObj = {
        sessionId,
        email,
        agyExe,
        child,
        authUrl: '',
        output: '',
        exited: false,
        exitCode: null,
        expireTimer: setTimeout(() => {
          if (this.remoteLoginSession?.sessionId === sessionId) {
            this.cancelRemoteLogin(sessionId);
          }
        }, 5 * 60_000),
      };
      this.remoteLoginSession = sessionObj;

      const handleChunk = (chunk) => {
        const txt = chunk.toString('utf8');
        combinedOut += txt;
        sessionObj.output += txt;
        if (!settled) {
          const m = combinedOut.match(/https:\/\/accounts\.google\.com\/[^\s"'<>]+/i);
          if (m && m[0]) {
            const authUrl = m[0].replace(/[).,;]+$/, '');
            sessionObj.authUrl = authUrl;
            this.log('INFO', 'RemoteSwitch', `Đã tạo đường dẫn Google OAuth chính thức (--no-browser) cho ${email}`);
            settle({
              ok: true,
              mode: 'remote_code',
              sessionId,
              targetEmail: email,
              authUrl,
            });
          }
        }
      };

      child.stdout.on('data', handleChunk);
      child.stderr.on('data', handleChunk);
      child.on('exit', (code) => {
        sessionObj.exited = true;
        sessionObj.exitCode = code;
        if (!settled) {
          this.cancelRemoteLogin(sessionId);
          settle({
            ok: false,
            error: `agy login --no-browser thoát sớm (code=${code}). ${combinedOut.trim().slice(0, 200)}`,
          });
        }
      });
      child.on('error', (err) => {
        sessionObj.exited = true;
        if (!settled) {
          this.cancelRemoteLogin(sessionId);
          settle({ ok: false, error: err.message });
        }
      });
    });
  }

  /**
   * Feeds the Google OAuth authorization code pasted by the user on Android back into
   * the running official `agy login --no-browser` process on PC.
   */
  async submitRemoteLoginCode(sessionId, rawCode) {
    const code = String(rawCode || '').trim();
    if (!code) return { ok: false, error: 'Chưa nhập mã xác nhận Google' };
    const sess = this.remoteLoginSession;
    if (!sess || (sessionId && sess.sessionId !== sessionId)) {
      return { ok: false, error: 'Phiên đổi tài khoản đã hết hạn hoặc bị hủy. Hãy bấm Đổi nhanh lại.' };
    }
    if (sess.exited || !sess.child?.stdin?.writable) {
      this.cancelRemoteLogin(sess.sessionId);
      return { ok: false, error: 'Tiến trình agy login --no-browser đã đóng. Hãy bấm Đổi nhanh lại.' };
    }

    const { agyExe, email } = sess;
    const ok = await new Promise((resolve) => {
      let done = false;
      const finish = (v) => {
        if (done) return;
        done = true;
        clearTimeout(waitTimer);
        resolve(v);
      };
      const waitTimer = setTimeout(() => finish(false), 30_000);
      const onOut = (chunk) => {
        const txt = chunk.toString('utf8');
        if (/successfully signed in|signed in as|authentication complete/i.test(txt)) {
          setTimeout(() => finish(true), 300);
        }
      };
      sess.child.stdout.on('data', onOut);
      sess.child.stderr.on('data', onOut);
      sess.child.once('exit', (c) => finish(c === 0));
      try {
        sess.child.stdin.write(`${code}\n`, 'utf8');
      } catch {
        finish(false);
      }
    });

    const verifiedEmail = await this.quotaStore.detectActiveAgyEmail(agyExe);
    this.cancelRemoteLogin(sess.sessionId);

    if (verifiedEmail) {
      const cleanVerified = verifiedEmail.trim().toLowerCase();
      const existing = (this.quotaStore.data.accounts || []).find(
        (a) => a.email.toLowerCase() === cleanVerified || a.id.toLowerCase() === cleanVerified
      );
      this.quotaStore.setActiveAccountEmail(cleanVerified);
      this.quotaStore.upsertAccount({
        id: cleanVerified,
        email: cleanVerified,
        label: existing?.label || cleanVerified,
        source: existing?.source && !existing.source.toLowerCase().includes('desktop') ? existing.source : 'Google',
        profileKey: cleanVerified.replace(/[^a-z0-9._-]+/g, '_'),
        hasStandaloneProfile: Boolean(existing?.hasStandaloneProfile),
        needsRelogin: false,
      });
      await execAgy(agyExe, ['server', 'restart'], 10_000).catch(() => {});
      this.onAccountSwitched?.(cleanVerified);
      this._autoClickOnboardingContinue(90_000).catch(() => {});
      await this.quotaStore.refreshFromAgyCli(agyExe);
      this.onUpdated?.();
      this.log('INFO', 'RemoteSwitch', `✓ Đổi tài khoản từ xa thành công sang ${cleanVerified}!`);
      return {
        ok: true,
        activeAccountEmail: cleanVerified,
        message: `Đã chuyển tài khoản Antigravity sang ${cleanVerified}`,
      };
    }

    return {
      ok: false,
      error: ok
        ? `Chưa xác nhận được email mới cho ${email}. Hãy thử lại.`
        : 'Mã xác nhận Google không hợp lệ hoặc đã hết hạn. Hãy thử bấm Đổi nhanh lại.',
    };
  }

  /**
   * Automatically clicks the "Continue" button on Antigravity's
   * "Before you get started" dialog after switching accounts.
   * Per-Monitor DPI-aware so physical UIA coords match SetCursorPos 1:1 on 125%/150%/200% scaling!
   */
  _autoClickOnboardingContinue(timeoutMs = 90_000) {
    return new Promise((resolve) => {
      const psScript = `
$ErrorActionPreference = 'SilentlyContinue'
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes, System.Windows.Forms
Add-Type @"
using System;
using System.Runtime.InteropServices;
public static class WinClickOb {
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern bool ShowWindowAsync(IntPtr hWnd, int nCmdShow);
  [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr hWnd);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int X, int Y);
  [DllImport("user32.dll")] public static extern bool GetCursorPos(out POINT lpPoint);
  [DllImport("user32.dll")] public static extern void mouse_event(uint dwFlags, int dx, int dy, uint dwData, UIntPtr dwExtraInfo);
  [DllImport("user32.dll")] public static extern bool SetProcessDpiAwarenessContext(IntPtr dpiContext);
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  [StructLayout(LayoutKind.Sequential)] public struct POINT { public int X; public int Y; }
  public static void EnableDpi() {
    try { if (!SetProcessDpiAwarenessContext(new IntPtr(-4))) SetProcessDPIAware(); }
    catch { try { SetProcessDPIAware(); } catch {} }
  }
  public static void ClickAt(int x, int y) {
    POINT prev = new POINT(); GetCursorPos(out prev);
    SetCursorPos(x, y); System.Threading.Thread.Sleep(40);
    mouse_event(0x0002, 0, 0, 0, UIntPtr.Zero); System.Threading.Thread.Sleep(35);
    mouse_event(0x0004, 0, 0, 0, UIntPtr.Zero); System.Threading.Thread.Sleep(25);
    SetCursorPos(prev.X, prev.Y);
  }
}
"@
[WinClickOb]::EnableDpi()
function Find-Ob($w) {
  $wr = $w.Current.BoundingRectangle
  if ($wr.Width -lt 200 -or $wr.Height -lt 200) { return $null }
  $hc = New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::NameProperty, 'Before you get started')
  $hs = $w.FindAll([System.Windows.Automation.TreeScope]::Descendants, $hc)
  $vh = $null; $hr = [System.Windows.Rect]::Empty
  foreach ($h in $hs) {
    if ($h.Current.IsOffscreen) { continue }
    $r = $h.Current.BoundingRectangle
    if ($r.Width -lt 40 -or $r.Top -lt ($wr.Top - 5) -or $r.Bottom -gt ($wr.Bottom + 5)) { continue }
    $vh = $h; $hr = $r; break
  }
  if ($null -eq $vh) { return $null }
  $okMarker = $false
  foreach ($mn in @('A few things to know and two settings to review.', 'Customize your setup', 'Know the security risks', 'Verify agent actions', 'Help us improve Antigravity')) {
    $mc = New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::NameProperty, $mn)
    foreach ($m in $w.FindAll([System.Windows.Automation.TreeScope]::Descendants, $mc)) {
      if ($m.Current.IsOffscreen) { continue }
      $mr = $m.Current.BoundingRectangle
      if ($mr.Top -gt ($hr.Top + 10) -and $mr.Top -lt ($hr.Top + 720) -and [Math]::Abs($mr.Left - $hr.Left) -lt 220) { $okMarker = $true; break }
    }
    if ($okMarker) { break }
  }
  if (-not $okMarker) { return $null }
  $bt = New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::ControlTypeProperty, [System.Windows.Automation.ControlType]::Button)
  $bn = New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::NameProperty, 'Continue')
  $bc = New-Object System.Windows.Automation.AndCondition($bt, $bn)
  $btn = $null
  foreach ($b in $w.FindAll([System.Windows.Automation.TreeScope]::Descendants, $bc)) {
    if ($b.Current.IsOffscreen -or -not $b.Current.IsEnabled) { continue }
    $br = $b.Current.BoundingRectangle
    if ($br.Top -gt ($hr.Top + 150) -and $br.Top -lt ($hr.Top + 980) -and $br.Left -ge ($hr.Left - 80) -and $br.Left -lt ($hr.Left + 1000)) { $btn = $b; break }
  }
  if ($null -eq $btn) {
    $wk = [System.Windows.Automation.TreeWalker]::RawViewWalker
    foreach ($el in $w.FindAll([System.Windows.Automation.TreeScope]::Descendants, $bn)) {
      if ($el.Current.IsOffscreen -or -not $el.Current.IsEnabled) { continue }
      $er = $el.Current.BoundingRectangle
      if ($er.Top -le ($hr.Top + 150) -or $er.Top -ge ($hr.Top + 980)) { continue }
      $cand = $el; $p = $wk.GetParent($el)
      for ($d = 0; $d -lt 3 -and $null -ne $p; $d++) {
        if ($p.Current.ControlType -eq [System.Windows.Automation.ControlType]::Button) { $cand = $p; break }
        $p = $wk.GetParent($p)
      }
      $btn = $cand; break
    }
  }
  if ($null -eq $btn) { return $null }
  return @{ btn = $btn; hwnd = [IntPtr]$w.Current.NativeWindowHandle }
}
$deadline = (Get-Date).AddMilliseconds(${timeoutMs})
while ((Get-Date) -lt $deadline) {
  $pids = @{}
  Get-Process | Where-Object { $_.ProcessName -match '^Antigravity( IDE)?$' } | ForEach-Object { $pids[[int]$_.Id] = $true }
  $root = [System.Windows.Automation.AutomationElement]::RootElement
  $wins = $root.FindAll([System.Windows.Automation.TreeScope]::Children, [System.Windows.Automation.Condition]::TrueCondition)
  foreach ($w in $wins) {
    $wp = 0; try { $wp = [int]$w.Current.ProcessId } catch { continue }
    if (-not $pids.ContainsKey($wp)) { continue }
    $ob = Find-Ob $w
    if ($null -eq $ob) { continue }
    $btn = $ob.btn; $hwnd = $ob.hwnd
    $inv = $null
    if ($btn.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
      $inv.Invoke(); Start-Sleep -Milliseconds 350
      if ($null -eq (Find-Ob $w)) { Write-Output 'CLICKED_INVOKE'; exit 0 }
    }
    if ($hwnd -ne [IntPtr]::Zero) {
      if ([WinClickOb]::IsIconic($hwnd)) { [WinClickOb]::ShowWindowAsync($hwnd, 9) | Out-Null; Start-Sleep -Milliseconds 180 }
      [WinClickOb]::SetForegroundWindow($hwnd) | Out-Null; Start-Sleep -Milliseconds 140
    }
    $r = $btn.Current.BoundingRectangle
    if ($r.Width -gt 0 -and $r.Height -gt 0) {
      [WinClickOb]::ClickAt([int][Math]::Round($r.Left + $r.Width / 2), [int][Math]::Round($r.Top + $r.Height / 2))
      Start-Sleep -Milliseconds 380
      if ($null -eq (Find-Ob $w)) { Write-Output 'CLICKED_MOUSE'; exit 0 }
    }
    try {
      $btn.SetFocus(); Start-Sleep -Milliseconds 80
      [System.Windows.Forms.SendKeys]::SendWait('{ENTER}')
      Start-Sleep -Milliseconds 380
      if ($null -eq (Find-Ob $w)) { Write-Output 'CLICKED_ENTER'; exit 0 }
    } catch {}
  }
  Start-Sleep -Milliseconds 800
}
Write-Output 'NOT_FOUND'
`;
      const encoded = Buffer.from(psScript, 'utf16le').toString('base64');
      const child = spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-EncodedCommand', encoded], {
        windowsHide: true,
        stdio: ['ignore', 'pipe', 'ignore'],
      });
      let out = '';
      child.stdout.on('data', (d) => { out += d.toString(); });
      child.on('close', () => {
        const res = out.trim();
        if (res.startsWith('CLICKED_')) {
          this.log('INFO', 'AccountSwitch', `Đã tự động bấm "Continue" trên bảng Before you get started (${res}).`);
        }
        resolve(res);
      });
      child.on('error', () => resolve('ERROR'));
    });
  }

  cancelRemoteLogin(sessionId = '') {
    const sess = this.remoteLoginSession;
    if (!sess) return { ok: true };
    if (sessionId && sess.sessionId !== sessionId) return { ok: true };
    clearTimeout(sess.expireTimer);
    if (sess.child && !sess.exited) {
      try { sess.child.kill(); } catch { /* ignore */ }
    }
    this.remoteLoginSession = null;
    this.isSwitching = false;
    this.switchingEmail = '';
    return { ok: true };
  }

  stop() {
    this.cancelRemoteLogin();
    this.stopPeriodicRefresh();
    for (const s of this.legacyServers) {
      try { s.close(); } catch {}
    }
    this.legacyServers = [];
  }
}

module.exports = { StandaloneQuotaRunner };
