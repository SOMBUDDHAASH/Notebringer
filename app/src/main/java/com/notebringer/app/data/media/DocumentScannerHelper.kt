package com.notebringer.app.data.media

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.result.IntentSenderRequest
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.notebringer.app.data.security.NoteLockSessionStore
import javax.inject.Inject
import javax.inject.Singleton

data class ScannedDocumentOutput(
    val pdfUri: Uri?,
    val pageImageUris: List<Uri>
)

/**
 * Integrates Google ML Kit Document Scanner (`SCANNER_MODE_FULL`) supporting multi-page PDF scans
 * (for Library import) and cleaned JPEG pages (for inserting into existing note pages).
 */
@Singleton
class DocumentScannerHelper @Inject constructor(
    private val noteLockSessionStore: NoteLockSessionStore
) {

    fun launchScanner(
        activity: Activity,
        allowMultiPage: Boolean = true,
        onIntentSenderReady: (IntentSenderRequest) -> Unit,
        onUnavailableOrError: (String) -> Unit
    ) {
        val optionsBuilder = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setResultFormats(
                GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                GmsDocumentScannerOptions.RESULT_FORMAT_PDF
            )
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)

        if (!allowMultiPage) {
            optionsBuilder.setPageLimit(10)
        }

        runCatching {
            val scanner = GmsDocumentScanning.getClient(optionsBuilder.build())
            noteLockSessionStore.markExternalTransition()
            scanner.getStartScanIntent(activity)
                .addOnSuccessListener { intentSender ->
                    onIntentSenderReady(IntentSenderRequest.Builder(intentSender).build())
                }
                .addOnFailureListener { err ->
                    noteLockSessionStore.clearExternalTransitionFlag()
                    onUnavailableOrError(
                        err.localizedMessage
                            ?: "Document Scanner requires Google Play Services and could not start."
                    )
                }
        }.onFailure { err ->
            noteLockSessionStore.clearExternalTransitionFlag()
            onUnavailableOrError(
                err.localizedMessage ?: "Document Scanner is unavailable on this device."
            )
        }
    }

    fun parseScanResult(resultCode: Int, data: Intent?): ScannedDocumentOutput? {
        noteLockSessionStore.clearExternalTransitionFlag()
        if (resultCode != Activity.RESULT_OK || data == null) return null
        val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(data) ?: return null
        val pdfUri = scanResult.pdf?.uri
        val images = scanResult.pages?.mapNotNull { it.imageUri }.orEmpty()
        if (pdfUri == null && images.isEmpty()) return null
        return ScannedDocumentOutput(pdfUri = pdfUri, pageImageUris = images)
    }
}
