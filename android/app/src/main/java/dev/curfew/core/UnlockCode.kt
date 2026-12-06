package dev.curfew.core

import java.security.MessageDigest

/**
 * The emergency-unlock protocol (§8.2), mirrored by the laptop CLI (cli/curfew).
 *
 * - The phone shows a challenge: a 6-byte random nonce, as 10 base32 characters.
 * - The laptop answers with 7 bytes, as 12 characters: the minutes granted (uint16, big-endian)
 *   followed by the first 5 bytes of HMAC-SHA256(secret, "curfew-v1" ‖ nonce ‖ minutes).
 *
 * The HMAC is passed in as [Mac] so the phone can compute it inside the Android Keystore, where
 * the secret never leaves secure hardware, and tests can use a plain key.
 */
object UnlockCode {
    const val NONCE_BYTES = 6
    const val MAX_MINUTES = 1440
    private const val TAG_BYTES = 5
    private val DOMAIN = "curfew-v1".encodeToByteArray()

    fun interface Mac {
        fun sign(message: ByteArray): ByteArray
    }

    /** "K7QM2-FXA9P" */
    fun challenge(nonce: ByteArray): String {
        require(nonce.size == NONCE_BYTES)
        return Base32.encode(nonce).chunked(5).joinToString("-")
    }

    fun parseChallenge(text: String): ByteArray? = Base32.decode(text)?.takeIf { it.size == NONCE_BYTES }

    /** "0A2B-C3D4-E5F6" */
    fun response(nonce: ByteArray, minutes: Int, mac: Mac): String {
        require(minutes in 1..MAX_MINUTES)
        val bytes = minutesBytes(minutes) + tag(nonce, minutes, mac)
        return Base32.encode(bytes).chunked(4).joinToString("-")
    }

    /** The minutes granted, or null if [response] isn't a valid answer to [nonce]. */
    fun verify(nonce: ByteArray, response: String, mac: Mac): Int? {
        val bytes = Base32.decode(response)?.takeIf { it.size == 2 + TAG_BYTES } ?: return null
        val minutes = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        if (minutes !in 1..MAX_MINUTES) return null
        val expected = tag(nonce, minutes, mac)
        return minutes.takeIf { MessageDigest.isEqual(expected, bytes.copyOfRange(2, bytes.size)) }
    }

    private fun tag(nonce: ByteArray, minutes: Int, mac: Mac): ByteArray =
        mac.sign(DOMAIN + nonce + minutesBytes(minutes)).copyOf(TAG_BYTES)

    private fun minutesBytes(minutes: Int) = byteArrayOf((minutes shr 8).toByte(), minutes.toByte())
}

/**
 * Crockford base32: no padding, case-insensitive, and forgiving about the characters people mix
 * up when typing (I and L read as 1, O as 0). Dashes and spaces are ignored.
 */
object Base32 {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun encode(bytes: ByteArray): String {
        val out = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                out.append(ALPHABET[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) out.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return out.toString()
    }

    /** Null if [text] contains anything but base32 characters, or has non-zero leftover bits. */
    fun decode(text: String): ByteArray? {
        val out = ArrayList<Byte>()
        var buffer = 0
        var bits = 0
        for (raw in text) {
            if (raw == '-' || raw.isWhitespace()) continue
            val c = when (val u = raw.uppercaseChar()) {
                'I', 'L' -> '1'
                'O' -> '0'
                else -> u
            }
            val value = ALPHABET.indexOf(c).takeIf { it >= 0 } ?: return null
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                out += (buffer shr (bits - 8)).toByte()
                bits -= 8
            }
            buffer = buffer and ((1 shl bits) - 1)
        }
        if (buffer != 0) return null
        return out.toByteArray()
    }
}

/** The pairing link the CLI shows as a QR code: `curfew://pair?v=1&k=<base32 secret>` (§8.1). */
object Pairing {
    const val SECRET_BYTES = 32
    private const val PREFIX = "curfew://pair?"

    /** The shared secret, or null if [link] isn't a version-1 pairing link. */
    fun parse(link: String): ByteArray? {
        if (!link.startsWith(PREFIX)) return null
        val params = link.removePrefix(PREFIX).split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
        if (params["v"] != "1") return null
        return params["k"]?.let(Base32::decode)?.takeIf { it.size == SECRET_BYTES }
    }
}
