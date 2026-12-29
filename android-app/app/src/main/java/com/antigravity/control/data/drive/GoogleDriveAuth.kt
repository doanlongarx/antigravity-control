package com.antigravity.control.data.drive

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import com.antigravity.control.data.local.PendingOAuthSession
import com.antigravity.control.data.local.PreferencesStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.security.SecureRandom

data class GoogleAccountProfile(
    val sub: String = "",
    val email: String,
    val emailVerified: Boolean = false,
    val name: String = "",
    val picture: String = "",
    val idToken: String = ""
)

/**
 * Full Sign in with Google — OAuth 2.0 + OpenID Connect (OIDC) implementation for Android 8.0+ (API 26+):
 *
 * 1. Generates PKCE (`code_verifier` + SHA-256 `code_challenge`), CSRF `state`, and OIDC `nonce`.
 * 2. Launches `https://accounts.google.com/o/oauth2/v2/auth` in Chrome Custom Tabs with:
 *    - `scope = openid email profile https://www.googleapis.com/auth/drive`
 *    - `redirect_uri = com.googleusercontent.apps.<client-id-prefix>:/oauth2redirect` (Android native OIDC public client)
 *    - `prompt = select_account consent` & `access_type = offline`
 * 3. Intercepts callback directly in `MainActivity`, exchanges `code + code_verifier` (no client_secret for Android!)
 *    at `https://oauth2.googleapis.com/token` for `id_token` (JWT) + `access_token` + `refresh_token`.
 * 4. Validates OIDC JWT claims (`iss`, `aud`, `exp`, `nonce`, `sub`) and signs user right into Antigravity Control!
 */
class GoogleDriveAuth(
    private val prefs: PreferencesStore,
    private val http: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var activeLoopbackServer: ServerSocket? = null

    companion object {
        const val REDIRECT_URI_PACKAGE = "com.antigravity.control:/oauth2redirect"
        const val AUTH_COMPLETE_URI = "com.antigravity.control://auth-complete"
        const val GOOGLE_CLOUD_CREDENTIALS_URL = "https://console.cloud.google.com/apis/credentials"
        private const val OIDC_DRIVE_SCOPES =
            "openid email profile https://www.googleapis.com/auth/drive"
    }

    fun launchCloudConsoleSetup(context: Context) {
        val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
        customTabs.launchUrl(context, Uri.parse(GOOGLE_CLOUD_CREDENTIALS_URL))
    }

    /**
     * Initiates real OAuth 2.0 / OIDC Sign in with Google.
     * For Android OIDC public clients (default), returns PENDING_REDIRECT immediately and
     * completes inside `MainActivity.onNewIntent` -> `handleAuthRedirect(uri)`.
     */
    suspend fun signInWithGoogleOidc(context: Context): Result<GoogleAccountProfile> {
        val s = prefs.settings.value
        val clientId = s.googleClientId.trim().ifBlank { OidcTokenParser.DEFAULT_ANDROID_CLIENT_ID }

        return when (s.oauthRedirectMode.uppercase()) {
            "LOOPBACK" -> runLoopbackOidc(context, clientId, s.googleClientSecret.trim())
            "PACKAGE_SCHEME" -> {
                launchCustomSchemeOidc(context, clientId, REDIRECT_URI_PACKAGE)
                Result.success(GoogleAccountProfile(email = "", name = "PENDING_REDIRECT"))
            }
            else -> {
                // Default: ANDROID_OIDC using Google's official Reversed Client ID custom URI scheme
                val reversedRedirect = OidcTokenParser.buildReversedClientRedirectUri(clientId)
                launchCustomSchemeOidc(context, clientId, reversedRedirect)
                Result.success(GoogleAccountProfile(email = "", name = "PENDING_REDIRECT"))
            }
        }
    }

    private fun launchCustomSchemeOidc(context: Context, clientId: String, redirectUri: String) {
        val verifier = randomBase64Url(32)
        val challenge = sha256Base64Url(verifier)
        val state = randomBase64Url(16)
        val nonce = randomBase64Url(16)

        prefs.savePendingOAuthSession(
            PendingOAuthSession(
                codeVerifier = verifier,
                state = state,
                nonce = nonce,
                redirectUri = redirectUri,
                clientId = clientId,
                includeClientSecret = false // Android public clients MUST omit client_secret (PKCE only)
            )
        )

        val authUri = buildOidcAuthorizeUri(
            clientId = clientId,
            redirectUri = redirectUri,
            codeChallenge = challenge,
            state = state,
            nonce = nonce
        )

        val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
        customTabs.launchUrl(context, authUri)
    }

    private suspend fun runLoopbackOidc(
        context: Context,
        clientId: String,
        clientSecret: String
    ): Result<GoogleAccountProfile> = withContext(Dispatchers.IO) {
        cancelActiveLoopback()
        val verifier = randomBase64Url(32)
        val challenge = sha256Base64Url(verifier)
        val state = randomBase64Url(16)
        val nonce = randomBase64Url(16)

        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 300_000
        }
        activeLoopbackServer = server

        try {
            val port = server.localPort
            val redirectUri = "http://127.0.0.1:$port/oauth2callback"
            val authUri = buildOidcAuthorizeUri(
                clientId = clientId,
                redirectUri = redirectUri,
                codeChallenge = challenge,
                state = state,
                nonce = nonce
            )

            withContext(Dispatchers.Main) {
                val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
                customTabs.launchUrl(context, authUri)
            }

            while (true) {
                val socket = server.accept()
                socket.soTimeout = 10_000
                try {
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                    val requestLine = reader.readLine().orEmpty()
                    while (true) {
                        val h = reader.readLine()
                        if (h.isNullOrEmpty()) break
                    }

                    val pathPart = requestLine.split(" ").getOrNull(1).orEmpty()
                    if (!pathPart.startsWith("/oauth2callback")) {
                        writeHttpResponse(socket, 404, "text/plain", "Not found")
                        continue
                    }

                    val callbackUri = Uri.parse("http://127.0.0.1:$port$pathPart")
                    val error = callbackUri.getQueryParameter("error")
                    if (!error.isNullOrBlank()) {
                        writeHttpResponse(
                            socket,
                            400,
                            "text/html; charset=utf-8",
                            buildCallbackHtml(false, "Đăng nhập bị hủy", "Lỗi: $error", "$AUTH_COMPLETE_URI?status=error")
                        )
                        return@withContext Result.failure(IllegalStateException("Google trả về lỗi: $error"))
                    }

                    val code = callbackUri.getQueryParameter("code")
                    val returnedState = callbackUri.getQueryParameter("state")
                    if (code.isNullOrBlank() || returnedState != state) {
                        writeHttpResponse(
                            socket,
                            400,
                            "text/html; charset=utf-8",
                            buildCallbackHtml(false, "Phiên không hợp lệ", "State không khớp.", "$AUTH_COMPLETE_URI?status=error")
                        )
                        return@withContext Result.failure(IllegalStateException("Thiếu authorization code hoặc sai state"))
                    }

                    val profile = exchangeCodeForOidcTokens(
                        code = code,
                        clientId = clientId,
                        clientSecret = clientSecret,
                        includeClientSecret = clientSecret.isNotBlank(),
                        redirectUri = redirectUri,
                        codeVerifier = verifier,
                        expectedNonce = nonce
                    )

                    writeHttpResponse(
                        socket,
                        200,
                        "text/html; charset=utf-8",
                        buildCallbackHtml(
                            true,
                            "Đăng nhập Google OIDC thành công!",
                            "${profile.name.ifBlank { profile.email }} (${profile.email})",
                            "$AUTH_COMPLETE_URI?status=ok"
                        )
                    )
                    return@withContext Result.success(profile)
                } finally {
                    runCatching { socket.close() }
                }
            }
            @Suppress("UNREACHABLE_CODE")
            Result.failure(IllegalStateException("Không nhận được phản hồi OAuth"))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { server.close() }
            if (activeLoopbackServer === server) activeLoopbackServer = null
        }
    }

    fun cancelActiveLoopback() {
        runCatching { activeLoopbackServer?.close() }
        activeLoopbackServer = null
    }

    fun buildOidcAuthorizeUri(
        clientId: String,
        redirectUri: String,
        codeChallenge: String,
        state: String,
        nonce: String
    ): Uri {
        return Uri.parse("https://accounts.google.com/o/oauth2/v2/auth").buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirectUri)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", OIDC_DRIVE_SCOPES)
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "select_account consent")
            .appendQueryParameter("code_challenge", codeChallenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .appendQueryParameter("nonce", nonce)
            .build()
    }

    /**
     * Completes the OAuth 2.0 / OIDC redirect caught by MainActivity (`com.googleusercontent.apps.<id>:/oauth2redirect`).
     */
    suspend fun handleAuthRedirect(uri: Uri): Result<GoogleAccountProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val error = uri.getQueryParameter("error")
            if (!error.isNullOrBlank()) {
                val desc = uri.getQueryParameter("error_description").orEmpty()
                error("Google từ chối đăng nhập ($error): $desc".trim())
            }

            val code = uri.getQueryParameter("code") ?: error("Thiếu authorization code từ Google.")
            val returnedState = uri.getQueryParameter("state")
            val pending = prefs.consumePendingOAuthSession()
                ?: error("Phiên đăng nhập OIDC đã hết hạn. Vui lòng bấm Đăng nhập Google lại.")
            if (returnedState != pending.state) {
                error("Mã bảo mật OAuth state không khớp.")
            }

            exchangeCodeForOidcTokens(
                code = code,
                clientId = pending.clientId,
                clientSecret = prefs.settings.value.googleClientSecret.trim(),
                includeClientSecret = pending.includeClientSecret,
                redirectUri = pending.redirectUri,
                codeVerifier = pending.codeVerifier,
                expectedNonce = pending.nonce
            )
        }
    }

    private fun exchangeCodeForOidcTokens(
        code: String,
        clientId: String,
        clientSecret: String,
        includeClientSecret: Boolean,
        redirectUri: String,
        codeVerifier: String,
        expectedNonce: String
    ): GoogleAccountProfile {
        val formBuilder = FormBody.Builder()
            .add("code", code)
            .add("client_id", clientId)
            .add("redirect_uri", redirectUri)
            .add("grant_type", "authorization_code")
            .add("code_verifier", codeVerifier)

        if (includeClientSecret && clientSecret.isNotBlank()) {
            formBuilder.add("client_secret", clientSecret)
        }

        val req = Request.Builder()
            .url("https://oauth2.googleapis.com/token")
            .post(formBuilder.build())
            .build()

        val bodyStr = http.newCall(req).execute().use { res ->
            val str = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                error("Trao đổi OAuth/OIDC token thất bại (${res.code}): $str")
            }
            str
        }

        val obj = json.parseToJsonElement(bodyStr).jsonObject
        val accessToken = obj["access_token"]?.jsonPrimitive?.content ?: error("Thiếu access_token")
        val refreshToken = obj["refresh_token"]?.jsonPrimitive?.content ?: prefs.settings.value.driveRefreshToken
        val idToken = obj["id_token"]?.jsonPrimitive?.content.orEmpty()
        val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L

        val profile = if (idToken.isNotBlank()) {
            val claims = OidcTokenParser.parseAndValidateIdToken(
                idToken = idToken,
                expectedClientId = clientId,
                expectedNonce = expectedNonce
            )
            GoogleAccountProfile(
                sub = claims.sub,
                email = claims.email,
                emailVerified = claims.emailVerified,
                name = claims.name,
                picture = claims.picture,
                idToken = idToken
            )
        } else {
            fetchUserProfile(accessToken) ?: GoogleAccountProfile(
                email = prefs.settings.value.driveAccountEmail.ifBlank { "Google Account" }
            )
        }

        prefs.update {
            it.copy(
                oidcSub = profile.sub,
                oidcIdToken = profile.idToken,
                oidcEmailVerified = profile.emailVerified,
                driveAccessToken = accessToken,
                driveRefreshToken = refreshToken,
                driveTokenExpiryMs = System.currentTimeMillis() + expiresIn * 1000L,
                driveAccountEmail = profile.email,
                driveAccountName = profile.name,
                driveAccountPicture = profile.picture,
                hasCompletedWelcome = true
            )
        }

        return profile
    }

    suspend fun getValidAccessToken(): String = withContext(Dispatchers.IO) {
        val s = prefs.settings.value
        val now = System.currentTimeMillis()
        if (s.driveAccessToken.isNotBlank() && (s.driveTokenExpiryMs == 0L || now < s.driveTokenExpiryMs - 60_000L)) {
            return@withContext s.driveAccessToken
        }

        if (s.driveRefreshToken.isBlank()) {
            if (s.driveAccessToken.isNotBlank()) return@withContext s.driveAccessToken
            error("Chưa đăng nhập Google (OAuth 2.0 / OIDC). Hãy nhấn \"Đăng nhập bằng Google\".")
        }

        val clientId = s.googleClientId.trim().ifBlank { OidcTokenParser.DEFAULT_ANDROID_CLIENT_ID }
        val formBuilder = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "refresh_token")
            .add("refresh_token", s.driveRefreshToken)
        if (s.oauthRedirectMode.equals("LOOPBACK", ignoreCase = true) && s.googleClientSecret.isNotBlank()) {
            formBuilder.add("client_secret", s.googleClientSecret.trim())
        }

        val req = Request.Builder()
            .url("https://oauth2.googleapis.com/token")
            .post(formBuilder.build())
            .build()

        val bodyStr = http.newCall(req).execute().use { res ->
            val str = res.body?.string().orEmpty()
            if (!res.isSuccessful) error("Làm mới Google token thất bại (${res.code}): $str")
            str
        }

        val obj = json.parseToJsonElement(bodyStr).jsonObject
        val newAccess = obj["access_token"]?.jsonPrimitive?.content ?: error("Thiếu access_token mới")
        val newIdToken = obj["id_token"]?.jsonPrimitive?.content ?: s.oidcIdToken
        val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L

        prefs.update {
            it.copy(
                driveAccessToken = newAccess,
                oidcIdToken = newIdToken,
                driveTokenExpiryMs = System.currentTimeMillis() + expiresIn * 1000L
            )
        }
        newAccess
    }

    private fun fetchUserProfile(accessToken: String): GoogleAccountProfile? {
        return runCatching {
            val req = Request.Builder()
                .url("https://openidconnect.googleapis.com/v1/userinfo")
                .header("Authorization", "Bearer $accessToken")
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val obj = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                GoogleAccountProfile(
                    sub = obj["sub"]?.jsonPrimitive?.content.orEmpty(),
                    email = obj["email"]?.jsonPrimitive?.content.orEmpty(),
                    name = obj["name"]?.jsonPrimitive?.content.orEmpty(),
                    picture = obj["picture"]?.jsonPrimitive?.content.orEmpty()
                )
            }
        }.getOrNull()
    }

    fun signOut() {
        cancelActiveLoopback()
        prefs.update {
            it.copy(
                oidcSub = "",
                oidcIdToken = "",
                oidcEmailVerified = false,
                driveAccessToken = "",
                driveRefreshToken = "",
                driveTokenExpiryMs = 0L,
                driveAccountEmail = "",
                driveAccountName = "",
                driveAccountPicture = ""
            )
        }
    }

    private fun writeHttpResponse(socket: java.net.Socket, status: Int, contentType: String, body: String) {
        val statusText = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            else -> "Not Found"
        }
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $status $statusText\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        val out = socket.getOutputStream()
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    private fun buildCallbackHtml(success: Boolean, title: String, subtitle: String, deepLink: String): String {
        val accent = if (success) "#22c55e" else "#f97316"
        return """
            <!doctype html><html lang="vi"><head><meta charset="utf-8"/>
            <meta name="viewport" content="width=device-width,initial-scale=1"/>
            <meta http-equiv="refresh" content="0;url=$deepLink"/>
            <title>$title</title>
            <style>body{margin:0;font-family:system-ui;background:#090a0d;color:#f3f4f6;display:flex;align-items:center;justify-content:center;min-height:100vh;padding:20px}
            .card{background:#13151a;border:1px solid #282c36;border-radius:20px;padding:28px 22px;max-width:380px;width:100%;text-align:center}
            h2{color:$accent;margin:0 0 10px}p{color:#9ca3af;margin:0 0 20px}
            a{display:inline-block;background:#3b82f6;color:#fff;text-decoration:none;padding:12px 20px;border-radius:12px;font-weight:600}</style></head>
            <body><div class="card"><h2>$title</h2><p>$subtitle</p><a href="$deepLink">Quay lại Antigravity Control</a></div>
            <script>setTimeout(function(){window.location.replace("$deepLink");},120);</script></body></html>
        """.trimIndent()
    }

    private fun randomBase64Url(size: Int): String {
        val bytes = ByteArray(size)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun sha256Base64Url(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}
