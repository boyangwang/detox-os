package com.detoxos

import com.detoxos.security.AdminAuth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminAuthTest {

    @Test
    fun sha256HexMatchesKnownVector() {
        val digest = AdminAuth.sha256Hex("abc")
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            digest
        )
    }

    @Test
    fun hmacSha256HexMatchesKnownVector() {
        val sig = AdminAuth.hmacSha256Hex("key", "The quick brown fox jumps over the lazy dog")
        assertEquals(
            "f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8",
            sig
        )
    }

    @Test
    fun verifyTokenChecksHashAndRejectsInvalid() {
        val secret = "super-secret-detox-token-123"
        val hash = AdminAuth.sha256Hex(secret)

        assertTrue(AdminAuth.verifyToken(secret, hash))
        assertTrue(AdminAuth.verifyToken("  $secret  ", hash.uppercase()))
        assertFalse(AdminAuth.verifyToken("wrong-token", hash))
        assertFalse(AdminAuth.verifyToken("", hash))
        assertFalse(AdminAuth.verifyToken(secret, "too-short"))
        assertFalse(AdminAuth.verifyToken(null, hash))
    }
}
