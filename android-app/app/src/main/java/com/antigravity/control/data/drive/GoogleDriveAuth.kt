package com.antigravity.control.data.drive

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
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
    val email: String,
    val name: String = "",
    val picture: String = ""
)

class GoogleDriveAuth(
    private val prefs: PreferencesStore,
    private val http: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var activeLoopbackServer: ServerSocket? = null

    companion object {
        const val REDIRECT_URI_CUSTOM = "com.antigravity.control:/oauth2redirect"
        const val AUTH_COMPLETE_URI = "com.antigravity.control://auth-complete"
        const val GOOGLE_ACCOUNT_CHOOSER_ANTIGRAVITY_URL =
            "https://accounts.google.com/AccountChooser?continue=https%3A%2F%2Fantigravity.google.com%2F"
        const val GOOGLE_CLOUD_CREDENTIALS_URL =
            "https://console.cloud.google.com/apis/credentials"

        private const val SCOPES =
            "openid email profile https://www.googleapis.com/auth/drive"
    }

    /**
     * Opens Google's native Account Chooser (accounts.google.com/v3/signin/accountchooser)
     * in Chrome Custom Tabs pointing to Antigravity Web — works immediately even before a
     * custom Google Cloud OAuth Client ID is entered!
     */
    fun launchWebAccountChooser(context: Context) {
        val customTabs = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()
        customTabs.launchUrl(context, Uri.parse(GOOGLE_ACCOUNT_CHOOSER_ANTIGRAVITY_URL))
    }

    fun launchCloudConsoleSetup(context: Context) {
        val customTabs = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()
        customTabs.launchUrl(context, Uri.parse(GOOGLE_CLOUD_CREDENTIALS_URL))
    }

    /**
     * Starts full Google OAuth 2.0 PKCE sign-in with Account Chooser (`prompt=select_account consent`).
     *
     * - When `oauthRedirectMode == "LOOPBACK"` (default): starts a temporary 127.0.0.1 loopback server
     *   so the exact same Desktop OAuth Client ID from Windows PC Sync Agent works directly on Android 8+
     *   with zero SHA-1 setup, and snaps Chrome Custom Tab straight back into Antigravity Control.
     * - When `oauthRedirectMode == "CUSTOM_SCHEME"`: uses `com.antigravity.control:/oauth2redirect`
     *   for Android-type OAuth Client IDs.
     */
    suspend fun signInWithGoogleOAuth(context: Context): Result<GoogleAccountProfile> {
        val s = prefs.settings.value
        val clientId = s.googleClientId.trim()
        if (clientId.isBlank()) {
            return Result.failure(
                IllegalStateException("Chưa có Google OAuth Client ID. Vui lòng nhập Client ID hoặc quét QR từ PC.")
            )
        }

        return if (s.oauthRedirectMode.equals("CUSTOM_SCHEME", ignoreCase = true)) {
            launchCustomSchemeOAuth(context, clientId)
            // Result will arrive asynchronously in MainActivity.onNewIntent -> handleAuthRedirect
            Result.success(GoogleAccountProfile(email = "", name = "PENDING_CUSTOM_SCHEME"))
        } else {
            runLoopbackOAuth(context, clientId, s.googleClientSecret.trim())
        }
    }

    private fun launchCustomSchemeOAuth(context: Context, clientId: String) {
        val verifier = randomBase64Url(32)
        val challenge = sha256Base64Url(verifier)
        val state = randomBase64Url(16)
        prefs.savePendingPkceVerifier(verifier, state)

        val authUri = buildOAuthAuthorizeUri(
            clientId = clientId,
            redirectUri = REDIRECT_URI_CUSTOM,
            codeChallenge = challenge,
            state = state
        )

        val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
        customTabs.launchUrl(context, authUri)
    }

    private suspend fun runLoopbackOAuth(
        context: Context,
        clientId: String,
        clientSecret: String
    ): Result<GoogleAccountProfile> = withContext(Dispatchers.IO) {
        cancelActiveLoopback()
        val verifier = randomBase64Url(32)
        val challenge = sha256Base64Url(verifier)
        val state = randomBase64Url(16)

        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 300_000 // 5 minutes
        }
        activeLoopbackServer = server

        try {
            val port = server.localPort
            val redirectUri = "http://127.0.0.1:$port/oauth2callback"
            val authUri = buildOAuthAuthorizeUri(
                clientId = clientId,
                redirectUri = redirectUri,
                codeChallenge = challenge,
                state = state
            )

            withContext(Dispatchers.Main) {
                val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
                customTabs.launchUrl(context, authUri)
            }

            // Wait for the browser redirect to /oauth2callback (ignore /favicon.ico)
            while (true) {
                val socket = server.accept()
                socket.soTimeout = 10_000
                var callbackUri: Uri? = null

                try {
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                    val requestLine = reader.readLine().orEmpty()
                    // Drain headers
                    while (true) {
                        val h = reader.readLine()
                        if (h.isNullOrEmpty()) break
                    }

                    val pathPart = requestLine.split(" ").getOrNull(1).orEmpty()
                    if (!pathPart.startsWith("/oauth2callback")) {
                        writeHttpResponse(socket, 404, "text/plain", "Not found")
                        continue
                    }

                    callbackUri = Uri.parse("http://127.0.0.1:$port$pathPart")
                    val error = callbackUri.getQueryParameter("error")
                    if (!error.isNullOrBlank()) {
                        writeHttpResponse(
                            socket,
                            400,
                            "text/html; charset=utf-8",
                            buildCallbackHtml(
                                success = false,
                                title = "Đăng nhập Google đã bị hủy",
                                subtitle = "Lỗi: $error",
                                deepLink = "$AUTH_COMPLETE_URI?status=error"
                            )
                        )
                        return@withContext Result.failure(IllegalStateException("Google từ chối đăng nhập: $error"))
                    }

                    val code = callbackUri.getQueryParameter("code")
                    val returnedState = callbackUri.getQueryParameter("state")
                    if (code.isNullOrBlank() || returnedState != state) {
                        writeHttpResponse(
                            socket,
                            400,
                            "text/html; charset=utf-8",
                            buildCallbackHtml(
                                success = false,
                                title = "Phiên xác thực không hợp lệ",
                                subtitle = "Vui lòng thử đăng nhập lại từ Antigravity Control.",
                                deepLink = "$AUTH_COMPLETE_URI?status=error"
                            )
                        )
                        return@withContext Result.failure(IllegalStateException("Thiếu mã xác thực hoặc sai state"))
                    }

                    val profile = exchangeCodeForTokens(
                        code = code,
                        clientId = clientId,
                        clientSecret = clientSecret,
                        redirectUri = redirectUri,
                        codeVerifier = verifier
                    )

                    writeHttpResponse(
                        socket,
                        200,
                        "text/html; charset=utf-8",
                        buildCallbackHtml(
                            success = true,
                            title = "Đăng nhập Google thành công!",
                            subtitle = "${profile.name.ifBlank { profile.email }} (${profile.email})",
                            deepLink = "$AUTH_COMPLETE_URI?status=ok"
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

    fun buildOAuthAuthorizeUri(
        clientId: String,
        redirectUri: String,
        codeChallenge: String,
        state: String
    ): Uri {
        return Uri.parse("https://accounts.google.com/o/oauth2/v2/auth").buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirectUri)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "select_account consent")
            .appendQueryParameter("code_challenge", codeChallenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .build()
    }

    suspend fun handleAuthRedirect(uri: Uri): Result<GoogleAccountProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val error = uri.getQueryParameter("error")
            if (!error.isNullOrBlank()) error("Google từ chối đăng nhập: $error")

            val code = uri.getQueryParameter("code") ?: error("Thiếu mã xác thực OAuth")
            val returnedState = uri.getQueryParameter("state")
            val pending = prefs.consumePendingPkce() ?: error("Phiên đăng nhập OAuth đã hết hạn")
            if (returnedState != pending.second) error("Trạng thái OAuth không khớp")

            val s = prefs.settings.value
            exchangeCodeForTokens(
                code = code,
                clientId = s.googleClientId.trim(),
                clientSecret = s.googleClientSecret.trim(),
                redirectUri = REDIRECT_URI_CUSTOM,
                codeVerifier = pending.first
            )
        }
    }

    private fun exchangeCodeForTokens(
        code: String,
        clientId: String,
        clientSecret: String,
        redirectUri: String,
        codeVerifier: String
    ): GoogleAccountProfile {
        val formBuilder = FormBody.Builder()
            .add("code", code)
            .add("client_id", clientId)
            .add("redirect_uri", redirectUri)
            .add("grant_type", "authorization_code")
            .add("code_verifier", codeVerifier)
        if (clientSecret.isNotBlank()) {
            formBuilder.add("client_secret", clientSecret)
        }

        val req = Request.Builder()
            .url("https://oauth2.googleapis.com/token")
            .post(formBuilder.build())
            .build()

        val bodyStr = http.newCall(req).execute().use { res ->
            val str = res.body?.string().orEmpty()
            if (!res.isSuccessful) error("Trao đổi token thất bại (${res.code}): $str")
            str
        }

        val obj = json.parseToJsonElement(bodyStr).jsonObject
        val accessToken = obj["access_token"]?.jsonPrimitive?.content ?: error("Thiếu access_token")
        val refreshToken = obj["refresh_token"]?.jsonPrimitive?.content ?: prefs.settings.value.driveRefreshToken
        val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L

        val profile = fetchUserProfile(accessToken)
            ?: GoogleAccountProfile(email = prefs.settings.value.driveAccountEmail.ifBlank { "Google Account" })

        prefs.update {
            it.copy(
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
            error("Chưa đăng nhập Google Drive. Hãy nhấn \"Đăng nhập với tài khoản Google\".")
        }

        val formBuilder = FormBody.Builder()
            .add("client_id", s.googleClientId.trim())
            .add("grant_type", "refresh_token")
            .add("refresh_token", s.driveRefreshToken)
        if (s.googleClientSecret.isNotBlank()) {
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
        val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L

        prefs.update {
            it.copy(
                driveAccessToken = newAccess,
                driveTokenExpiryMs = System.currentTimeMillis() + expiresIn * 1000L
            )
        }
        newAccess
    }

    private fun fetchUserProfile(accessToken: String): GoogleAccountProfile? {
        return runCatching {
            val req = Request.Builder()
                .url("https://www.googleapis.com/oauth2/v2/userinfo")
                .header("Authorization", "Bearer $accessToken")
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val obj = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                GoogleAccountProfile(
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

    private fun buildCallbackHtml(
        success: Boolean,
        title: String,
        subtitle: String,
        deepLink: String
    ): String {
        val accent = if (success) "#22c55e" else "#f97316"
        return """
            <!doctype html>
            <html lang="vi">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <meta http-equiv="refresh" content="0;url=$deepLink" />
              <title>$title</title>
              <style>
                body { margin:0; font-family:system-ui,-apple-system,sans-serif; background:#090a0d; color:#f3f4f6; display:flex; align-items:center; justify-content:center; min-height:100vh; padding:20px; box-sizing:border-box; }
                .card { background:#13151a; border:1px solid #282c36; border-radius:20px; padding:28px 22px; max-width:380px; width:100%; text-align:center; }
                h2 { color:$accent; margin:0 0 10px; font-size:20px; }
                p { color:#9ca3af; margin:0 0 20px; font-size:14px; line-height:1.5; }
                a.btn { display:inline-block; background:#3b82f6; color:#fff; text-decoration:none; padding:12px 20px; border-radius:12px; font-weight:600; font-size:15px; }
              </style>
            </head>
            <body>
              <div class="card">
                <h2>$title</h2>
                <p>$subtitle</p>
                <a class="btn" href="$deepLink">Quay lại Antigravity Control</a>
              </div>
              <script>
                setTimeout(function() { window.location.replace("$deepLink"); }, 120);
              </script>
            </body>
            </html>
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
