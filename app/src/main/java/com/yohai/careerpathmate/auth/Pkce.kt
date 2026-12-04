package com.yohai.careerpathmate.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Minimal RFC 7636 helpers for Supabase's PKCE flow.
 *
 * The verifier is kept in app-private storage until the matching callback arrives. Codes are
 * exchanged exactly once and are never written to logs.
 */
object Pkce {
    private const val VERIFIER_BYTES = 32
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val random = SecureRandom()

    fun newVerifier(): String {
        val bytes = ByteArray(VERIFIER_BYTES)
        random.nextBytes(bytes)
        return encoder.encodeToString(bytes)
    }

    fun challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        return encoder.encodeToString(digest)
    }

    fun newState(): String = newVerifier()
}
