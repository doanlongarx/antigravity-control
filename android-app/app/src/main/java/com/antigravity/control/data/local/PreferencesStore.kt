package com.antigravity.control.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.antigravity.control.data.drive.OidcTokenParser
import com.antigravity.control.data.model.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class PendingOAuthSession(
    val codeVerifier: String,
    val state: String,
    val nonce: String,
    val redirectUri: String,
    val clientId: String,
    val includeClientSecret: Boolean
)

class PreferencesStore(context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val prefs: SharedPreferences = runCatching {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "antigravity_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }.getOrElse {
        context.getSharedPreferences("antigravity_prefs_fallback", Context.MODE_PRIVATE)
    }

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun readSettings(): AppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        val parsed = runCatching { json.decodeFromString<AppSettings>(raw) }.getOrDefault(AppSettings())

        // Seamless migration across upgrades: Android OIDC Client ID + latest Antigravity default model
        val needsClientMigration = parsed.googleClientId.isBlank()
        val needsModeMigration = parsed.googleClientId.isBlank() ||
            (parsed.googleClientId == OidcTokenParser.DEFAULT_ANDROID_CLIENT_ID && parsed.oauthRedirectMode == "LOOPBACK") ||
            parsed.oauthRedirectMode == "CUSTOM_SCHEME"
        val needsModelMigration = parsed.defaultModel == "gemini-2.5-flash"

        return if (needsClientMigration || needsModeMigration || needsModelMigration) {
            val migrated = parsed.copy(
                googleClientId = parsed.googleClientId.ifBlank { OidcTokenParser.DEFAULT_ANDROID_CLIENT_ID },
                oauthRedirectMode = if (needsModeMigration) "ANDROID_OIDC" else parsed.oauthRedirectMode,
                defaultModel = if (needsModelMigration) "gemini-4-neon" else parsed.defaultModel,
                defaultEffort = if (needsModelMigration) "xhigh" else parsed.defaultEffort
            )
            prefs.edit().putString(KEY_SETTINGS, json.encodeToString(migrated)).apply()
            migrated
        } else {
            parsed
        }
    }

    fun update(transform: (AppSettings) -> AppSettings): AppSettings {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(next)).apply()
        return next
    }

    fun savePendingOAuthSession(session: PendingOAuthSession) {
        prefs.edit()
            .putString(KEY_PKCE_VERIFIER, session.codeVerifier)
            .putString(KEY_PKCE_STATE, session.state)
            .putString(KEY_OIDC_NONCE, session.nonce)
            .putString(KEY_OAUTH_REDIRECT_URI, session.redirectUri)
            .putString(KEY_OAUTH_CLIENT_ID, session.clientId)
            .putBoolean(KEY_OAUTH_USE_SECRET, session.includeClientSecret)
            .apply()
    }

    fun consumePendingOAuthSession(): PendingOAuthSession? {
        val verifier = prefs.getString(KEY_PKCE_VERIFIER, null)
        val state = prefs.getString(KEY_PKCE_STATE, null)
        val nonce = prefs.getString(KEY_OIDC_NONCE, null).orEmpty()
        val redirectUri = prefs.getString(KEY_OAUTH_REDIRECT_URI, null)
        val clientId = prefs.getString(KEY_OAUTH_CLIENT_ID, null)
        val useSecret = prefs.getBoolean(KEY_OAUTH_USE_SECRET, false)

        if (verifier.isNullOrBlank() || state.isNullOrBlank() || redirectUri.isNullOrBlank() || clientId.isNullOrBlank()) {
            return null
        }

        prefs.edit()
            .remove(KEY_PKCE_VERIFIER)
            .remove(KEY_PKCE_STATE)
            .remove(KEY_OIDC_NONCE)
            .remove(KEY_OAUTH_REDIRECT_URI)
            .remove(KEY_OAUTH_CLIENT_ID)
            .remove(KEY_OAUTH_USE_SECRET)
            .apply()

        return PendingOAuthSession(
            codeVerifier = verifier,
            state = state,
            nonce = nonce,
            redirectUri = redirectUri,
            clientId = clientId,
            includeClientSecret = useSecret
        )
    }

    companion object {
        private const val KEY_SETTINGS = "settings_json"
        private const val KEY_PKCE_VERIFIER = "pkce_verifier"
        private const val KEY_PKCE_STATE = "pkce_state"
        private const val KEY_OIDC_NONCE = "oidc_nonce"
        private const val KEY_OAUTH_REDIRECT_URI = "oauth_redirect_uri"
        private const val KEY_OAUTH_CLIENT_ID = "oauth_client_id"
        private const val KEY_OAUTH_USE_SECRET = "oauth_use_secret"
    }
}
