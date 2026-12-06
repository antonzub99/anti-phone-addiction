package dev.curfew.data

import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import dev.curfew.core.UnlockCode
import java.security.KeyStore
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The secret shared with the laptop (§8.1), held in the Android Keystore. It goes in once, at
 * pairing, and can never be read back out: the phone can only compute HMACs with it.
 */
object UnlockKey {
    private const val ALIAS = "curfew-unlock"

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun isPaired(): Boolean = keyStore().containsAlias(ALIAS)

    /** Imports [secret] and wipes the caller's copy. Refuses to replace an existing pairing. */
    fun pair(secret: ByteArray) {
        try {
            val store = keyStore()
            check(!store.containsAlias(ALIAS)) { "Already paired" }
            store.setEntry(
                ALIAS,
                KeyStore.SecretKeyEntry(SecretKeySpec(secret, KeyProperties.KEY_ALGORITHM_HMAC_SHA256)),
                KeyProtection.Builder(KeyProperties.PURPOSE_SIGN).setDigests(KeyProperties.DIGEST_SHA256).build(),
            )
        } finally {
            secret.fill(0)
        }
    }

    val mac = UnlockCode.Mac { message ->
        Mac.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256)
            .apply { init(keyStore().getKey(ALIAS, null)) }
            .doFinal(message)
    }
}
