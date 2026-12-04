package com.yohai.careerpathmate.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthCallbackParserTest {

    @Test
    fun parsesAuthorizationCodeAndState() {
        val callback = AuthCallbackParser.parse(
            "careerpathmate://auth-callback?code=abc123&state=state-value"
        )

        assertEquals(AuthCallbackKind.Unknown, callback?.kind)
        assertEquals("abc123", callback?.code)
        assertEquals("state-value", callback?.state)
        assertTrue(callback?.hasSessionMaterial == true)
    }

    @Test
    fun parsesImplicitRecoveryFragment() {
        val callback = AuthCallbackParser.parse(
            "careerpathmate://auth-callback#access_token=access&refresh_token=refresh&type=recovery"
        )

        assertEquals(AuthCallbackKind.Recovery, callback?.kind)
        assertEquals("access", callback?.accessToken)
        assertEquals("refresh", callback?.refreshToken)
        assertFalse(callback?.isError == true)
    }

    @Test
    fun parsesExpiredLinkError() {
        val callback = AuthCallbackParser.parse(
            "careerpathmate://auth-callback?error=access_denied&error_code=otp_expired" +
                    "&error_description=Email+link+is+invalid+or+has+expired"
        )

        assertTrue(callback?.isError == true)
        assertEquals("otp_expired", callback?.errorCode)
        assertEquals("Email link is invalid or has expired", callback?.errorDescription)
    }

    @Test
    fun parsesEmailConfirmationType() {
        val callback = AuthCallbackParser.parse(
            "careerpathmate://auth-callback?code=verify-code&type=signup"
        )

        assertEquals(AuthCallbackKind.Confirmation, callback?.kind)
    }

    @Test
    fun rejectsMalformedOrUnrelatedUris() {
        assertNull(AuthCallbackParser.parse("not a uri"))
        assertNull(AuthCallbackParser.parse("careerpathmate://auth-callback"))
        assertNull(AuthCallbackParser.parse("https://example.com/"))
    }

    @Test
    fun decodesEncodedValues() {
        val callback = AuthCallbackParser.parse(
            "careerpathmate://auth-callback?error_description=Link%20expired%2Fused"
        )

        assertEquals("Link expired/used", callback?.errorDescription)
    }
}
