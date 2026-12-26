package io.github.xiaoyuto233.quotadeck.engine.signing

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object SigningCrypto {

    const val EMPTY_SHA256_HEX =
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

    fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return toLowerHex(digest)
    }

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    fun hmacSha256(key: ByteArray, message: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8))
    }

    fun hmacSha256Hex(key: ByteArray, message: String): String =
        toLowerHex(hmacSha256(key, message))

    fun toLowerHex(bytes: ByteArray): String {
        val hexChars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hexChars[i * 2] = digits[v ushr 4]
            hexChars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hexChars)
    }

    /**
     * Strict RFC 3986 percent-encoding (spaces as %20, preserves unreserved chars A-Z a-z 0-9 - _ . ~).
     */
    fun rfc3986Encode(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val out = StringBuilder(bytes.size)
        val digits = "0123456789ABCDEF"
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            val isUnreserved = (c in 'A'.code..'Z'.code) ||
                (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (isUnreserved) {
                out.append(c.toChar())
            } else {
                out.append('%')
                out.append(digits[c ushr 4])
                out.append(digits[c and 0x0F])
            }
        }
        return out.toString()
    }

    fun rfc3986EncodePath(path: String): String {
        if (path.isEmpty() || path == "/") return "/"
        return path.split("/").joinToString("/") { segment -> rfc3986Encode(segment) }
            .let { if (it.startsWith("/")) it else "/$it" }
    }
}
