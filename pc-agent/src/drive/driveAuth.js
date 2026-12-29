import fs from 'node:fs';
import http from 'node:http';
import crypto from 'node:crypto';
import { exec } from 'node:child_process';
import { TOKENS_PATH } from '../config.js';
import { createLogger } from '../utils/logger.js';

const log = createLogger('DriveAuth');
const DRIVE_SCOPES = [
  'https://www.googleapis.com/auth/drive.file',
  'https://www.googleapis.com/auth/drive',
  'https://www.googleapis.com/auth/userinfo.email',
  'https://www.googleapis.com/auth/userinfo.profile',
].join(' ');

function base64Url(buf) {
  return buf.toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function openBrowser(url) {
  if (process.platform === 'win32') {
    exec(`start "" "${url}"`);
  } else if (process.platform === 'darwin') {
    exec(`open "${url}"`);
  } else {
    exec(`xdg-open "${url}"`);
  }
}

export class DriveAuth {
  constructor(config) {
    this.config = config;
    this.tokens = this.loadTokens();
  }

  loadTokens() {
    if (!fs.existsSync(TOKENS_PATH)) return null;
    try {
      return JSON.parse(fs.readFileSync(TOKENS_PATH, 'utf8'));
    } catch {
      return null;
    }
  }

  saveTokens(tokens) {
    this.tokens = tokens;
    fs.writeFileSync(TOKENS_PATH, JSON.stringify(tokens, null, 2), 'utf8');
  }

  isConfigured() {
    return Boolean(this.config.googleOAuth?.clientId);
  }

  isSignedIn() {
    return Boolean(this.tokens?.refresh_token || this.tokens?.access_token);
  }

  getAccountInfo() {
    return this.tokens?.account || null;
  }

  async getValidAccessToken() {
    if (!this.tokens) {
      throw new Error('Google Drive chưa đăng nhập. Hãy chạy "npm run auth" hoặc mở trang thiết lập Bridge.');
    }

    const now = Date.now();
    if (this.tokens.access_token && this.tokens.expiry_date && now < this.tokens.expiry_date - 60_000) {
      return this.tokens.access_token;
    }

    if (!this.tokens.refresh_token) {
      throw new Error('Token hết hạn và không có refresh_token. Vui lòng đăng nhập lại Google Drive.');
    }

    return this.refreshAccessToken();
  }

  async refreshAccessToken() {
    const { clientId, clientSecret } = this.config.googleOAuth || {};
    if (!clientId) {
      throw new Error('Thiếu googleOAuth.clientId trong cấu hình.');
    }

    const params = new URLSearchParams({
      client_id: clientId,
      grant_type: 'refresh_token',
      refresh_token: this.tokens.refresh_token,
    });
    if (clientSecret) params.set('client_secret', clientSecret);

    const res = await fetch('https://oauth2.googleapis.com/token', {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: params.toString(),
    });

    const data = await res.json();
    if (!res.ok) {
      throw new Error(`Refresh Google token thất bại: ${data.error_description || data.error || res.status}`);
    }

    const updated = {
      ...this.tokens,
      access_token: data.access_token,
      expiry_date: Date.now() + (data.expires_in || 3600) * 1000,
      token_type: data.token_type || 'Bearer',
    };
    this.saveTokens(updated);
    log.info('Đã làm mới Google Drive access token');
    return updated.access_token;
  }

  /**
   * Starts interactive loopback OAuth 2.0 PKCE flow in the user's browser.
   */
  async authenticateInteractive() {
    const { clientId, clientSecret } = this.config.googleOAuth || {};
    if (!clientId) {
      throw new Error(
        'Vui lòng điền googleOAuth.clientId vào ~/.antigravity-control/config.json trước khi đăng nhập Google Drive.'
      );
    }

    const codeVerifier = base64Url(crypto.randomBytes(32));
    const codeChallenge = base64Url(crypto.createHash('sha256').update(codeVerifier).digest());
    const state = base64Url(crypto.randomBytes(16));

    return new Promise((resolve, reject) => {
      const server = http.createServer(async (req, res) => {
        try {
          const url = new URL(req.url, `http://127.0.0.1:${server.address().port}`);
          if (url.pathname !== '/oauth2callback') {
            res.writeHead(404);
            res.end('Not found');
            return;
          }

          const code = url.searchParams.get('code');
          const returnedState = url.searchParams.get('state');
          const err = url.searchParams.get('error');

          if (err) {
            res.writeHead(400, { 'Content-Type': 'text/html; charset=utf-8' });
            res.end(`<h2>Đăng nhập bị từ chối: ${err}</h2>`);
            server.close();
            reject(new Error(`OAuth error: ${err}`));
            return;
          }

          if (!code || returnedState !== state) {
            res.writeHead(400, { 'Content-Type': 'text/html; charset=utf-8' });
            res.end('<h2>Invalid OAuth state or code</h2>');
            server.close();
            reject(new Error('Invalid OAuth state or code'));
            return;
          }

          const redirectUri = `http://127.0.0.1:${server.address().port}/oauth2callback`;
          const body = new URLSearchParams({
            code,
            client_id: clientId,
            redirect_uri: redirectUri,
            grant_type: 'authorization_code',
            code_verifier: codeVerifier,
          });
          if (clientSecret) body.set('client_secret', clientSecret);

          const tokenRes = await fetch('https://oauth2.googleapis.com/token', {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
            body: body.toString(),
          });
          const tokenData = await tokenRes.json();
          if (!tokenRes.ok) {
            throw new Error(tokenData.error_description || tokenData.error || 'Token exchange failed');
          }

          // Fetch user profile
          let account = null;
          try {
            const profRes = await fetch('https://www.googleapis.com/oauth2/v2/userinfo', {
              headers: { Authorization: `Bearer ${tokenData.access_token}` },
            });
            if (profRes.ok) {
              const prof = await profRes.json();
              account = { email: prof.email, name: prof.name, picture: prof.picture };
            }
          } catch {
            // Optional profile fetch
          }

          const saved = {
            access_token: tokenData.access_token,
            refresh_token: tokenData.refresh_token || this.tokens?.refresh_token,
            expiry_date: Date.now() + (tokenData.expires_in || 3600) * 1000,
            token_type: tokenData.token_type || 'Bearer',
            account,
          };
          this.saveTokens(saved);

          res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
          res.end(`
            <html><body style="font-family:system-ui;background:#090a0d;color:#fff;display:flex;align-items:center;justify-content:center;height:100vh;margin:0">
              <div style="text-align:center;background:#14161b;padding:32px;border-radius:16px;border:1px solid #2a2e38">
                <h2 style="color:#22c55e;margin:0 0 12px">Đã kết nối Google Drive thành công!</h2>
                <p style="color:#9ca3af">Tài khoản: ${account?.email || 'Google Account'}</p>
                <p style="color:#9ca3af">Bạn có thể đóng tab này và quay lại Antigravity Control.</p>
              </div>
            </body></html>
          `);

          server.close();
          log.info('Đăng nhập Google Drive thành công', account?.email);
          resolve(saved);
        } catch (e) {
          res.writeHead(500, { 'Content-Type': 'text/plain; charset=utf-8' });
          res.end(`Lỗi: ${e.message}`);
          server.close();
          reject(e);
        }
      });

      server.listen(0, '127.0.0.1', () => {
        const port = server.address().port;
        const redirectUri = `http://127.0.0.1:${port}/oauth2callback`;
        const authUrl = new URL('https://accounts.google.com/o/oauth2/v2/auth');
        authUrl.searchParams.set('client_id', clientId);
        authUrl.searchParams.set('redirect_uri', redirectUri);
        authUrl.searchParams.set('response_type', 'code');
        authUrl.searchParams.set('scope', DRIVE_SCOPES);
        authUrl.searchParams.set('access_type', 'offline');
        authUrl.searchParams.set('prompt', 'select_account consent');
        authUrl.searchParams.set('code_challenge', codeChallenge);
        authUrl.searchParams.set('code_challenge_method', 'S256');
        authUrl.searchParams.set('state', state);

        log.info(`Mở trình duyệt để đăng nhập Google Drive: ${authUrl.toString()}`);
        openBrowser(authUrl.toString());
      });
    });
  }
}
