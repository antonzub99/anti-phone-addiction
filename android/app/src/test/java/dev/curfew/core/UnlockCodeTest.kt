package dev.curfew.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class UnlockCodeTest {

    /** testvectors/unlock.json, shared with cli/test_curfew.py. Tests run from android/app. */
    private val vectors = Json.parseToJsonElement(File("../../testvectors/unlock.json").readText()).jsonObject

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun mac(secret: ByteArray) = UnlockCode.Mac { message ->
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }.doFinal(message)
    }

    @Test fun `matches the CLI's vectors`() {
        for (case in vectors.getValue("cases").jsonArray.map { it.jsonObject }) {
            val secret = hex(case.getValue("secret").jsonPrimitive.content)
            val nonce = hex(case.getValue("nonce").jsonPrimitive.content)
            val minutes = case.getValue("minutes").jsonPrimitive.int
            val response = case.getValue("response").jsonPrimitive.content
            assertEquals(case.getValue("challenge").jsonPrimitive.content, UnlockCode.challenge(nonce))
            assertEquals(response, UnlockCode.response(nonce, minutes, mac(secret)))
            assertEquals(minutes, UnlockCode.verify(nonce, response, mac(secret)))
            assertArrayEquals(nonce, UnlockCode.parseChallenge(case.getValue("challenge").jsonPrimitive.content))
        }
    }

    @Test fun `pairing link carries the secret`() {
        val pairing = vectors.getValue("pairing").jsonObject
        val secret = hex(pairing.getValue("secret").jsonPrimitive.content)
        assertArrayEquals(secret, Pairing.parse(pairing.getValue("uri").jsonPrimitive.content))
        assertNull(Pairing.parse("curfew://pair?v=2&k=000G"))
        assertNull(Pairing.parse("https://example.com/?k=000G40R40M30E209185GR38E1W8124GK2GAHC5RR34D1P70X3RFG"))
    }

    @Test fun `typing slips are forgiven`() {
        val secret = ByteArray(32) { it.toByte() }
        val nonce = hex("0123456789ab")
        val response = UnlockCode.response(nonce, 30, mac(secret))
        assertEquals(30, UnlockCode.verify(nonce, response.lowercase().replace("-", " "), mac(secret)))
    }

    @Test fun `wrong secret, nonce or tampered minutes are rejected`() {
        val secret = ByteArray(32) { it.toByte() }
        val nonce = hex("0123456789ab")
        val response = UnlockCode.response(nonce, 10, mac(secret))
        assertNull(UnlockCode.verify(nonce, response, mac(ByteArray(32))))
        assertNull(UnlockCode.verify(hex("0123456789ac"), response, mac(secret)))
        // Same tag, more minutes.
        val bytes = Base32.decode(response)!!.also { it[1] = 60 }
        assertNull(UnlockCode.verify(nonce, Base32.encode(bytes), mac(secret)))
        assertNull(UnlockCode.verify(nonce, "not a code", mac(secret)))
    }

    @Test fun `codes of the wrong shape are rejected`() {
        assertNull(Base32.decode("K7QM2-FXA9U")) // U isn't in the alphabet
        assertNull(Base32.decode("ZZZZZ-ZZZZZ")) // leftover bits set
        assertNull(UnlockCode.parseChallenge("00000-000"))
        assertNull(UnlockCode.parseChallenge(""))
        val secret = ByteArray(32) { it.toByte() }
        val nonce = hex("0123456789ab")
        val response = UnlockCode.response(nonce, 10, mac(secret))
        assertNull(UnlockCode.verify(nonce, response.dropLast(1), mac(secret)))
        assertNull(UnlockCode.verify(nonce, response + "0", mac(secret)))
        assertNull(UnlockCode.verify(nonce, "", mac(secret)))
    }

    @Test fun `minutes outside 1 to 1440 are rejected even with a valid tag`() {
        val secret = ByteArray(32) { it.toByte() }
        val nonce = hex("0123456789ab")
        for (minutes in listOf(0, 1441, 65535)) {
            val m = byteArrayOf((minutes shr 8).toByte(), minutes.toByte())
            val tag = mac(secret).sign("curfew-v1".encodeToByteArray() + nonce + m).copyOf(5)
            assertNull(UnlockCode.verify(nonce, Base32.encode(m + tag), mac(secret)))
        }
    }

    @Test fun `pairing links of the wrong shape are rejected`() {
        val key = "000G40R40M30E209185GR38E1W8124GK2GAHC5RR34D1P70X3RFG"
        assertEquals(32, Pairing.parse("curfew://pair?k=$key&v=1")?.size)
        assertNull(Pairing.parse("curfew://pair?v=1"))
        assertNull(Pairing.parse("curfew://pair?v=1&k="))
        assertNull(Pairing.parse("curfew://pair?v=1&k=${key.dropLast(2)}"))
        assertNull(Pairing.parse("curfew://pair?k=$key"))
        assertNull(Pairing.parse(""))
    }
}
