import fs from 'node:fs';
import http from 'node:http';
import crypto from 'node:crypto';
import { execFile } from 'node:child_process';
import { TOKENS_PATH } from '../config.js';
import { createLogger } from '../utils/logger.js';

const log = createLogger('DriveAuth');

export const OIDC_DRIVE_SCOPES = [
  'openid',
  'email',
  'profile',
  'https://www.googleapis.com/auth/drive',
].join(' ');

export const ANDROID_ONLY_CLIENT_ID =
  '1069291716509-pund56m34c8ssftp116jqh5m8adjsu5q.apps.googleusercontent.com';

function base64Url(buf) {
  return buf.toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function decodeBase64UrlJson(segment) {
  const normalized = segment.replace(/-/g, '+').replace(/_/g, '/');
  const padded = normalized + '='.repeat((4 - (normalized.length % 4)) % 4);
  return JSON.parse(Buffer.from(padded, 'base64').toString('utf8'));
}

function defaultOpenBrowser(url) {
  if (process.platform === 'win32') {
    execFile('powershell.exe', ['-NoProfile', '-WindowStyle', 'Hidden', '-Command', `Start-Process '${url.replace(/'/g, "''")}'`]);
  } else if (process.platform === 'darwin') {
    execFile('open', [url]);
  } else {
    execFile('xdg-open', [url]);
  }
}

function escapeHtml(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

/**
 * Parses and validates a Google OpenID Connect (OIDC) `id_token` JWT received
 * directly over TLS from `https://oauth2.googleapis.com/token`.
 */
export function parseAndValidateOidcIdToken(
  idToken,
  { expectedClientId, expectedNonce = null, nowEpochSeconds = Math.floor(Date.now() / 1000) } = {}
) {
  const segments = String(idToken || '').split('.');
  if (segments.length !== 3) {
    throw new Error('OIDC id_token không đúng định dạng JWT.');
  }

  let claims;
  try {
    claims = decodeBase64UrlJson(segments[1]);
  } catch {
    throw new Error('Không thể giải mã payload của OIDC id_token.');
  }

  const iss = String(claims.iss || '');
  if (iss !== 'https://accounts.google.com' && iss !== 'accounts.google.com') {
    throw new Error(`OIDC issuer không hợp lệ: ${iss}`);
  }

  const aud = String(claims.aud || '');
  if (expectedClientId && aud !== String(expectedClientId).trim()) {
    throw new Error('OIDC audience không khớp Client ID ứng dụng.');
  }

  const exp = Number(claims.exp || 0);
  if (!Number.isFinite(exp) || exp <= nowEpochSeconds - 300) {
    throw new Error('OIDC id_token đã hết hạn.');
  }

  if (expectedNonce && String(claims.nonce || '') !== String(expectedNonce)) {
    throw new Error('OIDC nonce không khớp — từ chối phiên đăng nhập để đảm bảo an toàn.');
  }

  const sub = String(claims.sub || '').trim();
  if (!sub) {
    throw new Error('OIDC id_token thiếu trường định danh sub.');
  }

  return {
    sub,
    email: String(claims.email || ''),
    emailVerified: Boolean(claims.email_verified),
    name: String(claims.name || ''),
    picture: String(claims.picture || ''),
    iss,
    aud,
    nonce: claims.nonce ? String(claims.nonce) : null,
    exp,
  };
}

/**
 * Builds standard Google Sign-In OAuth 2.0 + OpenID Connect (OIDC) authorization URL (RFC 8252 + PKCE S256).
 */
export function buildOidcAuthorizeUrl({
  clientId,
  redirectUri,
  codeChallenge,
  state,
  nonce,
  loginHint = '',
}) {
  const authUrl = new URL('https://accounts.google.com/o/oauth2/v2/auth');
  authUrl.searchParams.set('client_id', String(clientId).trim());
  authUrl.searchParams.set('redirect_uri', redirectUri);
  authUrl.searchParams.set('response_type', 'code');
  authUrl.searchParams.set('scope', OIDC_DRIVE_SCOPES);
  authUrl.searchParams.set('access_type', 'offline');
  authUrl.searchParams.set('include_granted_scopes', 'true');
  authUrl.searchParams.set('prompt', 'select_account consent');
  authUrl.searchParams.set('code_challenge', codeChallenge);
  authUrl.searchParams.set('code_challenge_method', 'S256');
  authUrl.searchParams.set('state', state);
  authUrl.searchParams.set('nonce', nonce);
  if (loginHint) {
    authUrl.searchParams.set('login_hint', String(loginHint).trim());
  }
  return authUrl.toString();
}

/**
 * Parses Google Cloud OAuth Desktop JSON file (`client_secret_*.json`).
 */
export function parseGoogleOAuthCredentialsJson(rawText) {
  let parsed;
  try {
    parsed = JSON.parse(String(rawText || ''));
  } catch {
    throw new Error('Tệp JSON không hợp lệ.');
  }

  const root = parsed.installed || parsed.web || parsed;
  const clientId = String(root.client_id || root.clientId || '').trim();
  const clientSecret = String(root.client_secret || root.clientSecret || '').trim();
  if (!clientId || !clientId.includes('.apps.googleusercontent.com')) {
    throw new Error('Không tìm thấy Google OAuth client_id hợp lệ trong tệp JSON.');
  }
  return {
    clientId,
    clientSecret,
    clientType: parsed.installed ? 'desktop' : parsed.web ? 'web' : 'unknown',
  };
}

export function isKnownAndroidClientId(clientId) {
  return String(clientId || '').trim().toLowerCase() === ANDROID_ONLY_CLIENT_ID.toLowerCase();
}

function buildCallbackHtml({ ok, title, subtitle, detail = '' }) {
  const accent = ok ? '#22c55e' : '#f97316';
  return `<!doctype html>
<html lang="vi">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>${escapeHtml(title)}</title>
  <style>
    body { margin:0; font-family:"Segoe UI",system-ui,sans-serif; background:#090a0d; color:#f3f4f6; display:flex; align-items:center; justify-content:center; min-height:100vh; padding:20px; }
    .card { text-align:center; background:#13151a; padding:32px 28px; border-radius:20px; border:1px solid #282c36; max-width:440px; width:100%; box-shadow:0 20px 50px rgba(0,0,0,0.45); }
    .badge { display:inline-block; padding:4px 12px; border-radius:999px; font-size:12px; font-weight:600; background:rgba(59,130,246,0.16); color:#93c5fd; margin-bottom:12px; }
    h2 { color:${accent}; margin:0 0 10px; font-size:20px; }
    p { color:#9ca3af; margin:6px 0; font-size:14px; line-height:1.5; }
    .strong { color:#f3f4f6; font-weight:600; }
  </style>
</head>
<body>
  <div class="card">
    <div class="badge">Sign in with Google · OAuth 2.0 / OIDC</div>
    <h2>${escapeHtml(title)}</h2>
    <p class="strong">${escapeHtml(subtitle)}</p>
    ${detail ? `<p>${escapeHtml(detail)}</p>` : ''}
    <p style="margin-top:16px;font-size:12.5px">Bạn có thể đóng tab trình duyệt này — ứng dụng <strong>Antigravity Control Support</strong> đã tự động đăng nhập.</p>
  </div>
  ${ok ? '<script>setTimeout(function(){ try { window.close(); } catch(e) {} }, 1800);</script>' : ''}
</body>
</html>`;
}

export class DriveAuth {
  constructor(config, { openExternalUrl = null, tokensPath = TOKENS_PATH } = {}) {
    this.config = config;
    this.openExternalUrl = openExternalUrl || defaultOpenBrowser;
    this.tokensPath = tokensPath;
    this.tokens = this.loadTokens();
    this.pendingServer = null;
    this.pendingTimer = null;
  }

  loadTokens() {
    if (!fs.existsSync(this.tokensPath)) return null;
    try {
      return JSON.parse(fs.readFileSync(this.tokensPath, 'utf8'));
    } catch {
      return null;
    }
  }

  saveTokens(tokens) {
    this.tokens = tokens;
    fs.writeFileSync(this.tokensPath, JSON.stringify(tokens, null, 2), 'utf8');
  }

  isConfigured() {
    return Boolean(this.config.googleOAuth?.clientId);
  }

  isSignedIn() {
    return Boolean(this.tokens?.refresh_token || this.tokens?.access_token);
  }

  isOidcSignedIn() {
    return Boolean(this.isSignedIn() && (this.tokens?.oidc?.sub || this.tokens?.id_token));
  }

  getAccountInfo() {
    return this.tokens?.account || this.tokens?.oidc || null;
  }

  getOidcInfo() {
    const acc = this.getAccountInfo();
    const oidc = this.tokens?.oidc || null;
    return {
      signedIn: this.isSignedIn(),
      oidcSignedIn: this.isOidcSignedIn(),
      sub: oidc?.sub || acc?.sub || '',
      email: oidc?.email || acc?.email || '',
      emailVerified: Boolean(oidc?.emailVerified ?? acc?.emailVerified),
      name: oidc?.name || acc?.name || '',
      picture: oidc?.picture || acc?.picture || '',
      issuer: oidc?.issuer || (this.isOidcSignedIn() ? 'https://accounts.google.com' : ''),
      signedInAtIso: oidc?.signedInAtIso || null,
    };
  }

  cancelPendingAuth() {
    if (this.pendingTimer) {
      clearTimeout(this.pendingTimer);
      this.pendingTimer = null;
    }
    if (this.pendingServer) {
      try {
        this.pendingServer.close();
      } catch {
        // ignore
      }
      this.pendingServer = null;
    }
  }

  async signOut() {
    this.cancelPendingAuth();
    const tokenToRevoke = this.tokens?.refresh_token || this.tokens?.access_token;
    if (tokenToRevoke) {
      try {
        await fetch('https://oauth2.googleapis.com/revoke', {
          method: 'POST',
          headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
          body: new URLSearchParams({ token: tokenToRevoke }).toString(),
        });
      } catch {
        // Best-effort revocation when offline
      }
    }
    if (fs.existsSync(this.tokensPath)) {
      fs.unlinkSync(this.tokensPath);
    }
    this.tokens = null;
    log.info('Đã đăng xuất tài khoản Google (OAuth 2.0 / OIDC)');
  }

  async getValidAccessToken() {
    if (!this.tokens) {
      throw new Error('Chưa đăng nhập bằng Google (OAuth 2.0 / OIDC). Hãy bấm "Đăng nhập bằng Google".');
    }

    const now = Date.now();
    if (this.tokens.access_token && this.tokens.expiry_date && now < this.tokens.expiry_date - 60_000) {
      return this.tokens.access_token;
    }

    if (!this.tokens.refresh_token) {
      throw new Error('Token hết hạn và không có refresh_token. Vui lòng đăng nhập lại bằng Google.');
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
      throw new Error(`Làm mới Google token thất bại: ${data.error_description || data.error || res.status}`);
    }

    const updated = {
      ...this.tokens,
      access_token: data.access_token,
      id_token: data.id_token || this.tokens.id_token,
      expiry_date: Date.now() + (data.expires_in || 3600) * 1000,
      token_type: data.token_type || 'Bearer',
    };
    this.saveTokens(updated);
    log.info('Đã làm mới Google OAuth 2.0 / OIDC access token');
    return updated.access_token;
  }

  /**
   * Starts standard Sign in with Google — OAuth 2.0 + OpenID Connect (OIDC)
   * interactive loopback flow (RFC 8252 + PKCE S256 + state + nonce + id_token JWT validation).
   */
  async authenticateInteractive({ loginHint = '' } = {}) {
    const { clientId, clientSecret } = this.config.googleOAuth || {};
    if (!clientId) {
      throw new Error(
        'Chưa cấu hình Google OAuth Desktop Client ID. Hãy nhập Client ID hoặc chọn tệp JSON tải từ Google Cloud Console (Loại: Desktop app).'
      );
    }
    if (isKnownAndroidClientId(clientId)) {
      throw new Error(
        'Client ID này là loại Android (chỉ dùng cho app điện thoại). Trên Windows, hãy tạo thêm 1 OAuth Client ID loại "Desktop app" trong cùng dự án Google Cloud Console rồi dán vào hoặc nhập tệp JSON.'
      );
    }

    this.cancelPendingAuth();

    const codeVerifier = base64Url(crypto.randomBytes(32));
    const codeChallenge = base64Url(crypto.createHash('sha256').update(codeVerifier).digest());
    const state = base64Url(crypto.randomBytes(16));
    const nonce = base64Url(crypto.randomBytes(16));

    return new Promise((resolve, reject) => {
      let settled = false;
      const finish = (err, value) => {
        if (settled) return;
        settled = true;
        this.cancelPendingAuth();
        if (err) reject(err);
        else resolve(value);
      };

      const server = http.createServer(async (req, res) => {
        try {
          const port = server.address()?.port;
          const url = new URL(req.url, `http://127.0.0.1:${port}`);
          if (url.pathname !== '/oauth2callback') {
            res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
            res.end('Not found');
            return;
          }

          const code = url.searchParams.get('code');
          const returnedState = url.searchParams.get('state');
          const err = url.searchParams.get('error');

          if (err) {
            res.writeHead(400, { 'Content-Type': 'text/html; charset=utf-8' });
            res.end(buildCallbackHtml({
              ok: false,
              title: 'Đăng nhập Google bị hủy',
              subtitle: `Lỗi: ${err}`,
            }));
            finish(new Error(`Google trả về lỗi OAuth: ${err}`));
            return;
          }

          if (!code || returnedState !== state) {
            res.writeHead(400, { 'Content-Type': 'text/html; charset=utf-8' });
            res.end(buildCallbackHtml({
              ok: false,
              title: 'Phiên xác thực không hợp lệ',
              subtitle: 'Mã bảo mật OAuth state không khớp hoặc thiếu authorization code.',
            }));
            finish(new Error('Invalid OAuth state or missing authorization code'));
            return;
          }

          const redirectUri = `http://127.0.0.1:${port}/oauth2callback`;
          const body = new URLSearchParams({
            code,
            client_id: clientId.trim(),
            redirect_uri: redirectUri,
            grant_type: 'authorization_code',
            code_verifier: codeVerifier,
          });
          if (clientSecret) body.set('client_secret', clientSecret.trim());

          const tokenRes = await fetch('https://oauth2.googleapis.com/token', {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
            body: body.toString(),
          });
          const tokenData = await tokenRes.json();
          if (!tokenRes.ok) {
            throw new Error(tokenData.error_description || tokenData.error || 'Trao đổi OAuth/OIDC token thất bại');
          }

          let oidcProfile = null;
          if (tokenData.id_token) {
            const claims = parseAndValidateOidcIdToken(tokenData.id_token, {
              expectedClientId: clientId,
              expectedNonce: nonce,
            });
            oidcProfile = {
              sub: claims.sub,
              email: claims.email,
              emailVerified: claims.emailVerified,
              name: claims.name,
              picture: claims.picture,
              issuer: claims.iss,
              signedInAtIso: new Date().toISOString(),
            };
          } else {
            // Standard OpenID Connect UserInfo fallback
            const profRes = await fetch('https://openidconnect.googleapis.com/v1/userinfo', {
              headers: { Authorization: `Bearer ${tokenData.access_token}` },
            });
            if (profRes.ok) {
              const prof = await profRes.json();
              oidcProfile = {
                sub: String(prof.sub || ''),
                email: String(prof.email || ''),
                emailVerified: Boolean(prof.email_verified),
                name: String(prof.name || ''),
                picture: String(prof.picture || ''),
                issuer: 'https://accounts.google.com',
                signedInAtIso: new Date().toISOString(),
              };
            }
          }

          const account = oidcProfile
            ? {
                sub: oidcProfile.sub,
                email: oidcProfile.email,
                emailVerified: oidcProfile.emailVerified,
                name: oidcProfile.name,
                picture: oidcProfile.picture,
              }
            : null;

          const saved = {
            access_token: tokenData.access_token,
            refresh_token: tokenData.refresh_token || this.tokens?.refresh_token,
            id_token: tokenData.id_token || '',
            scope: tokenData.scope || OIDC_DRIVE_SCOPES,
            expiry_date: Date.now() + (tokenData.expires_in || 3600) * 1000,
            token_type: tokenData.token_type || 'Bearer',
            oidc: oidcProfile,
            account,
          };
          this.saveTokens(saved);

          res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
          res.end(buildCallbackHtml({
            ok: true,
            title: 'Đăng nhập bằng Google thành công!',
            subtitle: `${account?.name || account?.email || 'Google Account'}${account?.email ? ` (${account.email})` : ''}`,
            detail: `Đã xác thực OpenID Connect (OIDC JWT) & kích hoạt đồng bộ Google Drive 2 chiều.`,
          }));

          log.info('Đăng nhập Google (OAuth 2.0 / OIDC) thành công:', account?.email || 'OK');
          finish(null, saved);
        } catch (e) {
          res.writeHead(500, { 'Content-Type': 'text/html; charset=utf-8' });
          res.end(buildCallbackHtml({
            ok: false,
            title: 'Lỗi xác thực Google OIDC',
            subtitle: e.message,
          }));
          finish(e);
        }
      });

      this.pendingServer = server;
      this.pendingTimer = setTimeout(() => {
        finish(new Error('Hết thời gian chờ đăng nhập Google (5 phút). Vui lòng thử lại.'));
      }, 5 * 60_000);

      server.on('error', (err) => finish(err));

      server.listen(0, '127.0.0.1', () => {
        const port = server.address().port;
        const redirectUri = `http://127.0.0.1:${port}/oauth2callback`;
        const authUrl = buildOidcAuthorizeUrl({
          clientId,
          redirectUri,
          codeChallenge,
          state,
          nonce,
          loginHint,
        });

        log.info(`Mở trình duyệt đăng nhập Sign in with Google (OAuth 2.0 / OIDC) qua loopback :${port}`);
        this.openExternalUrl(authUrl);
      });
    });
  }
}
