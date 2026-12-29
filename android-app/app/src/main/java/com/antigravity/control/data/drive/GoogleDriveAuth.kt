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
import java.security.MessageDigest
import java.security.SecureRandom

class GoogleDriveAuth(
    private val prefs: PreferencesStore,
    private val http: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        const val REDIRECT_URI = "com.antigravity.control:/oauth2redirect"
        private const val SCOPES =
            "https://www.googleapis.com/auth/drive https://www.googleapis.com/auth/userinfo.email"
    }

    fun launchSignIn(context: Context) {
        val clientId = prefs.settings.value.googleClientId.trim()
        require(clientId.isNotBlank()) {
            "Vui lòng nhập Google OAuth Client ID trong Cài đặt (hoặc quét mã QR từ PC Sync Agent)."
        }

        val verifier = randomBase64Url(32)
        val challenge = sha256Base64Url(verifier)
        val state = randomBase64Url(16)
        prefs.savePendingPkceVerifier(verifier, state)

        val authUri = Uri.parse("https://accounts.google.com/o/oauth2/v2/auth").buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .build()

        val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
        customTabs.launchUrl(context, authUri)
    }

    suspend fun handleAuthRedirect(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val error = uri.getQueryParameter("error")
            if (!error.isNullOrBlank()) error("Google từ chối đăng nhập: $error")

            val code = uri.getQueryParameter("code") ?: error("Thiếu mã xác thực OAuth")
            val returnedState = uri.getQueryParameter("state")
            val pending = prefs.consumePendingPkce() ?: error("Phiên đăng nhập OAuth đã hết hạn")
            if (returnedState != pending.second) error("Trạng thái OAuth không khớp")

            val s = prefs.settings.value
            val formBuilder = FormBody.Builder()
                .add("code", code)
                .add("client_id", s.googleClientId.trim())
                .add("redirect_uri", REDIRECT_URI)
                .add("grant_type", "authorization_code")
                .add("code_verifier", pending.first)
            if (s.googleClientSecret.isNotBlank()) {
                formBuilder.add("client_secret", s.googleClientSecret.trim())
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
            val refreshToken = obj["refresh_token"]?.jsonPrimitive?.content ?: s.driveRefreshToken
            val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L

            val email = fetchUserEmail(accessToken) ?: s.driveAccountEmail

            prefs.update {
                it.copy(
                    driveAccessToken = accessToken,
                    driveRefreshToken = refreshToken,
                    driveTokenExpiryMs = System.currentTimeMillis() + expiresIn * 1000L,
                    driveAccountEmail = email
                )
            }
            email.ifBlank { "Google Account" }
        }
    }

    suspend fun getValidAccessToken(): String = withContext(Dispatchers.IO) {
        val s = prefs.settings.value
        val now = System.currentTimeMillis()
        if (s.driveAccessToken.isNotBlank() && (s.driveTokenExpiryMs == 0L || now < s.driveTokenExpiryMs - 60_000L)) {
            return@withContext s.driveAccessToken
        }

        if (s.driveRefreshToken.isBlank()) {
            if (s.driveAccessToken.isNotBlank()) return@withContext s.driveAccessToken
            error("Chưa đăng nhập Google Drive. Hãy vào Cài đặt để kết nối.")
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

    private fun fetchUserEmail(accessToken: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url("https://www.googleapis.com/oauth2/v2/userinfo")
                .header("Authorization", "Bearer $accessToken")
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val obj = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                obj["email"]?.jsonPrimitive?.content
            }
        }.getOrNull()
    }

    fun signOut() {
        prefs.update {
            it.copy(
                driveAccessToken = "",
                driveRefreshToken = "",
                driveTokenExpiryMs = 0L,
                driveAccountEmail = ""
            )
        }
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
