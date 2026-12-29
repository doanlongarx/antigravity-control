package com.antigravity.control

import com.antigravity.control.data.drive.OidcTokenParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class OidcTokenParserTest {

    @Test
    fun buildsOfficialReversedClientIdRedirectUri() {
        val uri = OidcTokenParser.buildReversedClientRedirectUri(
            "1069291716509-pund56m34c8ssftp116jqh5m8adjsu5q.apps.googleusercontent.com"
        )
        assertEquals(
            "com.googleusercontent.apps.1069291716509-pund56m34c8ssftp116jqh5m8adjsu5q:/oauth2redirect",
            uri
        )
    }

    @Test
    fun parsesAndValidatesGoogleOidcIdToken() {
        val header = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"alg":"RS256","typ":"JWT"}""".toByteArray())
        val payloadJson = """
            {
              "iss": "https://accounts.google.com",
              "aud": "1069291716509-pund56m34c8ssftp116jqh5m8adjsu5q.apps.googleusercontent.com",
              "sub": "117200475532672775346",
              "email": "doanlongarx@gmail.com",
              "email_verified": true,
              "name": "Doan Long",
              "picture": "https://lh3.googleusercontent.com/a/demo",
              "nonce": "nonce_abc123",
              "exp": 4102444800
            }
        """.trimIndent()
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString(payloadJson.toByteArray())
        val fakeJwt = "$header.$payload.signature"

        val claims = OidcTokenParser.parseAndValidateIdToken(
            idToken = fakeJwt,
            expectedClientId = OidcTokenParser.DEFAULT_ANDROID_CLIENT_ID,
            expectedNonce = "nonce_abc123",
            nowEpochSeconds = 1700000000L
        )
        assertEquals("117200475532672775346", claims.sub)
        assertEquals("doanlongarx@gmail.com", claims.email)
        assertTrue(claims.emailVerified)
        assertEquals("Doan Long", claims.name)
    }
}
