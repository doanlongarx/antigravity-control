package com.antigravity.control.data.drive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.Base64

data class OidcClaims(
    val sub: String,
    val email: String,
    val emailVerified: Boolean,
    val name: String,
    val picture: String,
    val iss: String,
    val aud: String,
    val nonce: String?,
    val exp: Long
)

object OidcTokenParser {

    const val DEFAULT_ANDROID_CLIENT_ID =
        "1069291716509-pund56m34c8ssftp116jqh5m8adjsu5q.apps.googleusercontent.com"

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Converts a Google OAuth Client ID (`<id>.apps.googleusercontent.com`)
     * into Google's official Android reversed-DNS custom URI scheme:
     * `com.googleusercontent.apps.<id>:/oauth2redirect` (single slash per Google spec).
     */
    fun buildReversedClientRedirectUri(clientId: String, path: String = "/oauth2redirect"): String {
        val clean = clientId.trim()
        val suffix = ".apps.googleusercontent.com"
        val scheme = if (clean.endsWith(suffix, ignoreCase = true)) {
            val prefix = clean.dropLast(suffix.length)
            "com.googleusercontent.apps.$prefix"
        } else {
            "com.antigravity.control"
        }
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        return "$scheme:$cleanPath"
    }

    /**
     * Decodes and validates a Google OpenID Connect `id_token` JWT returned directly
     * from `https://oauth2.googleapis.com/token` over TLS.
     */
    fun parseAndValidateIdToken(
        idToken: String,
        expectedClientId: String,
        expectedNonce: String?,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L
    ): OidcClaims {
        val segments = idToken.split(".")
        require(segments.size == 3) { "OIDC id_token không đúng định dạng JWT." }

        val payloadBytes = decodeBase64Url(segments[1])
        val payloadJson = String(payloadBytes, Charsets.UTF_8)
        val obj = json.parseToJsonElement(payloadJson).jsonObject

        val iss = obj["iss"]?.jsonPrimitive?.content.orEmpty()
        require(iss == "https://accounts.google.com" || iss == "accounts.google.com") {
            "OIDC issuer không hợp lệ: $iss"
        }

        val aud = obj["aud"]?.jsonPrimitive?.content.orEmpty()
        require(aud == expectedClientId.trim()) {
            "OIDC audience không khớp Client ID ứng dụng."
        }

        val exp = obj["exp"]?.jsonPrimitive?.longOrNull ?: 0L
        require(exp > nowEpochSeconds - 300L) {
            "OIDC id_token đã hết hạn."
        }

        val nonce = obj["nonce"]?.jsonPrimitive?.content
        if (!expectedNonce.isNullOrBlank()) {
            require(nonce == expectedNonce) {
                "OIDC nonce không khớp — từ chối phiên đăng nhập để đảm bảo an toàn."
            }
        }

        val sub = obj["sub"]?.jsonPrimitive?.content.orEmpty()
        require(sub.isNotBlank()) { "OIDC id_token thiếu trường sub." }

        return OidcClaims(
            sub = sub,
            email = obj["email"]?.jsonPrimitive?.content.orEmpty(),
            emailVerified = obj["email_verified"]?.jsonPrimitive?.booleanOrNull ?: false,
            name = obj["name"]?.jsonPrimitive?.content.orEmpty(),
            picture = obj["picture"]?.jsonPrimitive?.content.orEmpty(),
            iss = iss,
            aud = aud,
            nonce = nonce,
            exp = exp
        )
    }

    private fun decodeBase64Url(input: String): ByteArray {
        val padded = when (input.length % 4) {
            2 -> "$input=="
            3 -> "$input="
            else -> input
        }
        return Base64.getUrlDecoder().decode(padded)
    }
}
