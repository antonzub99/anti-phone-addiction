package dev.curfew.ui

import android.content.Context
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import dev.curfew.core.Pairing
import dev.curfew.data.UnlockKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Scans the QR code from `curfew pair` with Google Play services' scanner, which runs in its own
 * UI: Curfew needs no camera permission. [onResult] gets the raw text, or null if cancelled or failed.
 */
fun scanPairingCode(context: Context, onResult: (String?) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { onResult(it.rawValue) }
        .addOnCanceledListener { onResult(null) }
        .addOnFailureListener { onResult(null) }
}

/** Pairs with the secret in [link]; returns a message for the user. */
suspend fun pairWith(link: String?): String = withContext(Dispatchers.IO) {
    if (link == null) return@withContext "Scan cancelled."
    if (UnlockKey.isPaired()) return@withContext "A laptop is already paired."
    val secret = Pairing.parse(link) ?: return@withContext "That isn't a Curfew pairing code. Run `curfew pair` on your Mac."
    UnlockKey.pair(secret)
    "Laptop paired. Emergency unlocks are ready."
}
