const { BrowserWindow, session } = require('electron');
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
  constructor({ quotaStore, config, domScript, onUpdated, log }) {
    this.quotaStore = quotaStore;
    this.config = config;
    this.domScript = domScript;
    this.onUpdated = onUpdated;
    this.log = log || (() => {});
    this.isRefreshing = false;
    this.isSwitching = false;
    this.switchingEmail = '';
    this.timer = null;
    this.activePollTimer = null;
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

    win.loadURL(loginUrl, { userAgent: CHROME_USER_AGENT });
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
      win.loadURL('https://antigravity.google.com/', { userAgent: CHROME_USER_AGENT }).catch(() => done(false));
    });
  }

  /**
   * Automatically switches the active Google account in official Antigravity (`agy` CLI + shared server)
   * using the account's persisted isolated Electron partition (`persist:quota-<safe_email>`).
   * - Checks real Google cookies in the partition:
   *   - If already signed in once: silent automatic switch (zero confirmation dialogs!).
   *   - If never signed in on Electron yet: opens the clean Chrome-UA Google sign-in window on PC
   *     once to save the session permanently (without logging out the current account if cancelled!).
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
    this.log('INFO', 'AccountSwitch', `Bắt đầu chuyển nhanh tài khoản Antigravity sang ${email}…`);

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
      const partition = this.partitionFor(profileKey);
      const hasCookies = await hasGoogleSessionCookies(partition);

      this.log(
        'INFO',
        'AccountSwitch',
        `Phiên Google cho ${email}: ${hasCookies ? 'đã lưu sẵn cookie (chuyển tự động)' : 'chưa đăng nhập trên PC (sẽ mở cửa sổ Google 1 lần để lưu vĩnh viễn)'}`
      );

      // Start documented `agy login --no-browser` directly (no destructive pre-logout so cancel never breaks current login!)
      const loginOk = await this._completeAgyOAuthInPartition(agyExe, email, partition, hasCookies);

      // Verify active email & restart shared Antigravity server (if running) so IDE/CLI pick up the new account immediately
      const verifiedEmail = await this.quotaStore.detectActiveAgyEmail(agyExe);
      if (loginOk && verifiedEmail && verifiedEmail.toLowerCase() === email) {
        this.quotaStore.setActiveAccountEmail(email);
        this.quotaStore.upsertAccount({
          id: email,
          email,
          label: existing?.label || email,
          source: existing?.source && !existing.source.toLowerCase().includes('desktop') ? existing.source : 'Độc lập',
          profileKey,
          hasStandaloneProfile: true,
          needsRelogin: false,
        });
        await execAgy(agyExe, ['server', 'restart'], 10_000).catch(() => {});
        await this.quotaStore.refreshFromAgyCli(agyExe);
        this.log('INFO', 'AccountSwitch', `✓ Đã chuyển Antigravity sang ${email} thành công!`);
        this.onUpdated?.();
        return {
          ok: true,
          activeAccountEmail: email,
          message: `Đã chuyển tài khoản Antigravity sang ${email}`,
        };
      }

      if (verifiedEmail) {
        this.quotaStore.setActiveAccountEmail(verifiedEmail);
        this.onUpdated?.();
      }
      this.log('WARN', 'AccountSwitch', `Chuyển tài khoản sang ${email} chưa hoàn tất (hasCookies=${hasCookies}, verified=${verifiedEmail || 'none'}).`);
      return {
        ok: false,
        error: hasCookies
          ? `Google yêu cầu xác minh lại cho ${email}. Hãy xác nhận 1 lần trong cửa sổ Google vừa mở trên PC.`
          : `Chưa lưu phiên Google cho ${email} trên PC. Hãy hoàn tất đăng nhập 1 lần trong cửa sổ Google trên màn hình PC — các lần sau sẽ chuyển tự động 100%!`,
      };
    } catch (err) {
      this.log('ERROR', 'AccountSwitch', `Lỗi chuyển tài khoản: ${err.message}`);
      return { ok: false, error: err.message };
    } finally {
      this.isSwitching = false;
      this.switchingEmail = '';
    }
  }

  _completeAgyOAuthInPartition(agyExe, email, partition, hasSavedCookies) {
    return new Promise((resolve) => {
      let finished = false;
      let win = null;
      let oauthStarted = false;
      let codeSubmitted = false;
      let child = null;

      const finish = (ok) => {
        if (finished) return;
        finished = true;
        clearTimeout(overallTimer);
        if (win && !win.isDestroyed()) {
          try { win.destroy(); } catch { /* ignore */ }
        }
        if (child && !child.killed) {
          try { child.kill(); } catch { /* ignore */ }
        }
        resolve(ok);
      };

      // Give 180s for 1-time interactive sign-in, 75s for saved-cookie silent switch (which may still reveal window if 2FA)
      const overallTimer = setTimeout(() => finish(false), hasSavedCookies ? 75_000 : 180_000);

      try {
        child = spawn(agyExe, ['login', '--no-browser'], {
          windowsHide: true,
          stdio: ['pipe', 'pipe', 'pipe'],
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
        if (!oauthStarted) {
          const m = combinedOut.match(/https:\/\/accounts\.google\.com\/[^\s"'<>]+/i)
            || combinedOut.match(/https:\/\/[^\s"'<>]+oauth[^\s"'<>]*/i);
          if (m && m[0]) {
            oauthStarted = true;
            let authUrl = m[0].replace(/[).,;]+$/, '');
            if (!/[?&]login_hint=/i.test(authUrl)) {
              authUrl += (authUrl.includes('?') ? '&' : '?') + `login_hint=${encodeURIComponent(email)}`;
            }
            this._driveOAuthWindow(authUrl, email, partition, hasSavedCookies, {
              onWindowCreated: (w) => { win = w; },
              onCallbackCaptured: (callbackOrCode) => {
                if (codeSubmitted || !callbackOrCode || !child?.stdin?.writable) return;
                codeSubmitted = true;
                this.log('INFO', 'AccountSwitch', `Đã nhận mã xác thực OAuth cho ${email} — đang hoàn tất đăng nhập Antigravity…`);
                try {
                  child.stdin.write(`${callbackOrCode}\n`);
                } catch { /* ignore */ }
              },
              onClosedEarly: () => {
                if (!codeSubmitted) {
                  setTimeout(() => { if (!finished) finish(false); }, 800);
                }
              },
            });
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

  _driveOAuthWindow(authUrl, email, partition, startHidden, callbacks) {
    const win = new BrowserWindow({
      width: 560,
      height: 700,
      show: !startHidden,
      alwaysOnTop: !startHidden,
      title: `Đăng nhập Antigravity — ${email}`,
      backgroundColor: '#090A0D',
      autoHideMenuBar: true,
      webPreferences: {
        partition,
        contextIsolation: true,
        nodeIntegration: false,
        backgroundThrottling: false,
      },
    });
    if (!startHidden) {
      win.once('ready-to-show', () => {
        if (!win.isDestroyed()) {
          win.show();
          win.focus();
          setTimeout(() => { if (!win.isDestroyed()) win.setAlwaysOnTop(false); }, 1500);
        }
      });
    }
    callbacks.onWindowCreated?.(win);

    const revealToUser = () => {
      if (win.isDestroyed() || win.isVisible()) return;
      win.setAlwaysOnTop(true);
      win.show();
      win.focus();
      setTimeout(() => { if (!win.isDestroyed()) win.setAlwaysOnTop(false); }, 1500);
    };

    const checkUrlForCallback = (urlStr) => {
      if (!urlStr) return false;
      try {
        const u = new URL(urlStr);
        const code = u.searchParams.get('code');
        if (code && (
          /antigravity\.google/i.test(u.hostname) ||
          u.hostname === '127.0.0.1' ||
          u.hostname === 'localhost' ||
          /oauth-callback|approval|callback/i.test(u.pathname)
        )) {
          // Pass full callback URL directly to `agy login --no-browser` stdin!
          callbacks.onCallbackCaptured?.(urlStr);
          return true;
        }
      } catch { /* ignore */ }
      return false;
    };

    win.webContents.on('will-redirect', (_ev, url) => checkUrlForCallback(url));
    win.webContents.on('did-redirect-navigation', (_ev, url) => checkUrlForCallback(url));
    win.webContents.on('did-navigate', (_ev, url) => checkUrlForCallback(url));

    const autoScript = `
      (function() {
        try {
          var email = ${JSON.stringify(email)};
          var bodyTxt = (document.body && document.body.innerText || '').toLowerCase();
          // 1. Check if Google requires user input (email, password, 2FA, verification, captcha)
          var emailInp = document.querySelector('input[type="email"], input#identifierId');
          if (emailInp && emailInp.offsetParent !== null) {
            if (!emailInp.value) {
              emailInp.value = email;
              emailInp.dispatchEvent(new Event('input', { bubbles: true }));
            }
            return { action: 'needs_user', reason: 'email' };
          }
          var pwd = document.querySelector('input[type="password"]:not([aria-hidden="true"])');
          var totp = document.querySelector('input[name="totpPin"], input[type="tel"]');
          if ((pwd && pwd.offsetParent !== null) || (totp && totp.offsetParent !== null)) {
            return { action: 'needs_user', reason: 'password_or_2fa' };
          }
          if (/verify it.?s you|2-step|xác minh danh tính|mã xác minh|not secure|không an toàn/i.test(bodyTxt)) {
            return { action: 'needs_user', reason: 'challenge' };
          }
          // 2. Check if Google/Antigravity displayed an authorization code on page
          var codeNodes = document.querySelectorAll('textarea, input[readonly], code, pre');
          for (var c = 0; c < codeNodes.length; c++) {
            var val = (codeNodes[c].value || codeNodes[c].textContent || '').trim();
            if (/^4\\/[0-9A-Za-z_\\-]{20,}$/.test(val)) {
              return { action: 'code', code: val };
            }
          }
          // 3. Auto-select exact target Google account on Account Chooser
          var acct = document.querySelector('[data-identifier="' + email + '"], [data-email="' + email + '"]');
          if (acct) {
            acct.click();
            return { action: 'clicked_account' };
          }
          // 4. Auto-confirm Continue / Allow consent screen on already-authenticated saved session
          var approveBtn = document.querySelector('#submit_approve_access');
          if (approveBtn && !approveBtn.disabled) {
            approveBtn.click();
            return { action: 'clicked_approve' };
          }
          var btns = Array.from(document.querySelectorAll('button, [role="button"]'));
          for (var i = 0; i < btns.length; i++) {
            var t = (btns[i].innerText || '').trim().toLowerCase();
            if (t === 'continue' || t === 'tiếp tục' || t === 'allow' || t === 'cho phép') {
              btns[i].click();
              return { action: 'clicked_continue' };
            }
          }
          return { action: 'idle' };
        } catch (e) { return { action: 'err' }; }
      })();
    `;

    let idleTicks = 0;
    const runStep = async () => {
      if (win.isDestroyed()) return;
      const curUrl = win.webContents.getURL();
      if (checkUrlForCallback(curUrl)) return;
      try {
        const res = await win.webContents.executeJavaScript(autoScript, true);
        if (res?.action === 'code' && res.code) {
          callbacks.onCallbackCaptured?.(res.code);
        } else if (res?.action === 'needs_user') {
          revealToUser();
        } else if (res?.action === 'idle') {
          idleTicks++;
          // Safety net: if a hidden window stays idle on Google for > 8s, always show it to the user!
          if (startHidden && idleTicks >= 7 && /accounts\.google\.com/i.test(curUrl)) {
            revealToUser();
          }
        } else {
          idleTicks = 0;
        }
      } catch { /* page navigating */ }
    };

    const stepTimer = setInterval(runStep, 1200);
    win.webContents.on('did-finish-load', () => setTimeout(runStep, 600));
    win.on('closed', () => {
      clearInterval(stepTimer);
      callbacks.onClosedEarly?.();
    });

    win.loadURL(authUrl, { userAgent: CHROME_USER_AGENT }).catch(() => {});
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

  startPeriodicRefresh() {
    this.stopPeriodicRefresh();
    const intervalMs = Math.max(30, this.quotaStore.data.refreshIntervalSeconds || 120) * 1000;
    this.timer = setInterval(() => {
      this.refreshAll();
    }, intervalMs);

    // Lightweight 10-second active-account sync poller (~70ms, zero network) so any switch on Antigravity zin syncs immediately!
    this.activePollTimer = setInterval(async () => {
      if (this.isSwitching || this.isRefreshing) return;
      const agyExe = resolveAgyExe(this.config.bridge?.agyPath || 'agy');
      const prev = String(this.quotaStore.data.activeAccountEmail || '').toLowerCase();
      const detected = await this.quotaStore.detectActiveAgyEmail(agyExe);
      if (detected && detected.toLowerCase() !== prev) {
        this.quotaStore.setActiveAccountEmail(detected);
        await this.quotaStore.refreshFromAgyCli(agyExe);
        this.log('INFO', 'AccountSwitch', `Phát hiện Antigravity zin đổi sang ${detected} — đã đồng bộ tự động!`);
        this.onUpdated?.();
      }
    }, 10_000);

    // Initial live CLI active-account + quota refresh right after boot
    setTimeout(() => {
      const agyExe = resolveAgyExe(this.config.bridge?.agyPath || 'agy');
      this.quotaStore.refreshFromAgyCli(agyExe).then(() => this.onUpdated?.());
    }, 1500);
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
