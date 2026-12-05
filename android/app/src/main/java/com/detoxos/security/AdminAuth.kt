package com.detoxos.security

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object AdminAuth {
    private const val HEX_CHARS = "0123456789abcdef"

    fun sha256Hex(input: String): String =
        sha256Hex(input.toByteArray(StandardCharsets.UTF_8))

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return bytesToHex(digest)
    }

    fun hmacSha256Hex(secret: String, payload: String): String =
        hmacSha256Hex(secret, payload.toByteArray(StandardCharsets.UTF_8))

    fun hmacSha256Hex(secret: String, payload: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        val keySpec = SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256")
        mac.init(keySpec)
        return bytesToHex(mac.doFinal(payload))
    }

    fun constantTimeEquals(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        val aBytes = a.toByteArray(StandardCharsets.UTF_8)
        val bBytes = b.toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.isEqual(aBytes, bBytes)
    }

    fun verifyToken(candidateToken: String?, expectedTokenHashHex: String?): Boolean {
        if (candidateToken.isNullOrBlank() || expectedTokenHashHex.isNullOrBlank()) {
            return false
        }
        val normalizedExpected = expectedTokenHashHex.trim().lowercase()
        if (normalizedExpected.length != 64) {
            return false
        }
        val actualHash = sha256Hex(candidateToken.trim())
        return constantTimeEquals(actualHash, normalizedExpected)
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = HEX_CHARS[v ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(chars)
    }
}
