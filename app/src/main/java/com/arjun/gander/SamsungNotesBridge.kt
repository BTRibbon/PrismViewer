package com.arjun.gander

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintToPdfHelper
import android.webkit.MimeTypeMap
import android.webkit.WebView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors

/**
 * First-class "Continue in Samsung Notes" handoff.
 *
 * Files opened from Messenger, Zalo, Telegram, or email often carry temporary one-shot
 * read grants that cannot be re-delegated directly to Samsung Notes. We copy the source
 * bytes into cacheDir/samsung_notes/ and serve them via FileProvider. For Office/rich
 * documents rendered in WebView (DOCX, XLSX, PPTX, ODT, ODS, RTF, MD, HTML, code), we
 * export the rendered WebView to a crisp PDF so Samsung Notes opens it ready for S-Pen markup.
 */
internal object SamsungNotesBridge {
    const val SAMSUNG_NOTES_PACKAGE = "com.samsung.android.app.notes"
    private const val CACHE_DIR_NAME = "samsung_notes"
    private const val MAX_CACHE_AGE_MS = 24L * 60 * 60 * 1000
    private val INVALID_NAME_CHARS = Regex("""[^A-Za-z0-9._\-\s()]""")

    fun isInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(SAMSUNG_NOTES_PACKAGE, 0)
        true
    }.getOrDefault(false)

    private fun cacheDir(context: Context): File = File(context.cacheDir, CACHE_DIR_NAME).apply {
        mkdirs()
        // Prune stale temporary handoff files older than 24h
        val cutoff = System.currentTimeMillis() - MAX_CACHE_AGE_MS
        listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) file.delete()
        }
    }

    private fun sanitizeFileName(raw: String, fallbackExt: String): String {
        val cleaned = raw.replace(INVALID_NAME_CHARS, "_").trim().take(100)
        if (cleaned.isNotEmpty()) return cleaned
        return if (fallbackExt.isNotBlank()) "document.$fallbackExt" else "document"
    }

    /** Formats a safe PDF output filename without double extensions (e.g. report.docx -> report.pdf). */
    internal fun pdfFileNameFor(displayName: String): String {
        val base = displayName.substringBeforeLast('.').ifBlank { displayName }
        return sanitizeFileName("$base.pdf", "pdf")
    }

    /**
     * Copies [sourceUri] into the shareable cache folder and returns a fresh FileProvider URI
     * that external apps such as Samsung Notes can reliably read.
     */
    fun copyToShareableUri(
        context: Context,
        sourceUri: Uri,
        displayName: String,
        ext: String
    ): Uri? = runCatching {
        val safeName = sanitizeFileName(displayName, ext)
        val outFile = File(cacheDir(context), safeName)
        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            outFile.outputStream().use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
        } ?: return null
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
    }.getOrNull()

    fun shouldConvertToPdf(kind: FileKind): Boolean = when (kind) {
        FileKind.DOCX, FileKind.PROSE, FileKind.XLSX, FileKind.PPTX,
        FileKind.MD, FileKind.HTML, FileKind.TEXT -> true
        else -> false
    }

    private fun isDirectSamsungNotesType(kind: FileKind): Boolean = when (kind) {
        FileKind.PDF, FileKind.PDF_SIMPLE, FileKind.IMAGE, FileKind.IMAGE_WEB -> true
        else -> false
    }

    fun openInSamsungNotes(
        activity: Activity,
        sourceUri: Uri,
        displayName: String,
        ext: String,
        mime: String?,
        kind: FileKind,
        webView: WebView?,
        onBusy: (Boolean) -> Unit = {}
    ) {
        if (!isInstalled(activity)) {
            Toast.makeText(activity, R.string.samsung_notes_not_installed, Toast.LENGTH_SHORT).show()
            return
        }
        val main = Handler(Looper.getMainLooper())
        val resolvedMime = mime
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"

        if (shouldConvertToPdf(kind) && webView != null) {
            onBusy(true)
            Toast.makeText(activity, R.string.samsung_notes_converting, Toast.LENGTH_SHORT).show()
            val outFile = File(cacheDir(activity), pdfFileNameFor(displayName))
            val attrs = PrintAttributes.Builder()
                .setMediaSize(
                    if (kind == FileKind.PPTX || kind == FileKind.XLSX) {
                        PrintAttributes.MediaSize.ISO_A4.asLandscape()
                    } else {
                        PrintAttributes.MediaSize.ISO_A4
                    }
                )
                .setResolution(PrintAttributes.Resolution("pdf", "pdf", 300, 300))
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .build()
            val adapter = webView.createPrintDocumentAdapter(pdfFileNameFor(displayName).substringBeforeLast('.'))
            PrintToPdfHelper.exportToFile(
                adapter,
                outFile,
                attrs,
                object : PrintToPdfHelper.Callback {
                    override fun onComplete(file: File) {
                        main.post {
                            onBusy(false)
                            val uri = runCatching {
                                FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
                            }.getOrNull()
                            if (uri != null) {
                                launchSamsungNotes(activity, uri, "application/pdf")
                            } else {
                                fallbackSendOriginal(activity, sourceUri, displayName, ext, resolvedMime, onBusy)
                            }
                        }
                    }

                    override fun onError(message: String) {
                        main.post {
                            Toast.makeText(activity, R.string.samsung_notes_pdf_fallback, Toast.LENGTH_SHORT).show()
                            fallbackSendOriginal(activity, sourceUri, displayName, ext, resolvedMime, onBusy)
                        }
                    }
                }
            )
            return
        }

        // Direct handoff (PDF, images, or any other file via cache copy + FileProvider)
        onBusy(true)
        val app = activity.applicationContext
        val worker = Executors.newSingleThreadExecutor()
        worker.execute {
            val providerUri = copyToShareableUri(app, sourceUri, displayName, ext) ?: sourceUri
            main.post {
                onBusy(false)
                val targetMime = if (isDirectSamsungNotesType(kind) && kind == FileKind.PDF_SIMPLE) {
                    "application/pdf"
                } else {
                    resolvedMime
                }
                launchSamsungNotes(activity, providerUri, targetMime)
            }
        }
        worker.shutdown()
    }

    private fun fallbackSendOriginal(
        activity: Activity,
        sourceUri: Uri,
        displayName: String,
        ext: String,
        mime: String,
        onBusy: (Boolean) -> Unit
    ) {
        val app = activity.applicationContext
        val main = Handler(Looper.getMainLooper())
        val worker = Executors.newSingleThreadExecutor()
        worker.execute {
            val providerUri = copyToShareableUri(app, sourceUri, displayName, ext) ?: sourceUri
            main.post {
                onBusy(false)
                launchSamsungNotes(activity, providerUri, mime)
            }
        }
        worker.shutdown()
    }

    private fun launchSamsungNotes(activity: Activity, uri: Uri, mime: String) {
        val viewIntent = Intent(Intent.ACTION_VIEW)
            .setPackage(SAMSUNG_NOTES_PACKAGE)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            activity.startActivity(viewIntent)
            return
        } catch (_: ActivityNotFoundException) {
            // Fall through to ACTION_SEND import
        } catch (_: SecurityException) {
            // Fall through to ACTION_SEND import
        }

        val sendIntent = Intent(Intent.ACTION_SEND)
            .setPackage(SAMSUNG_NOTES_PACKAGE)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching {
            activity.startActivity(sendIntent)
        }.onFailure {
            Toast.makeText(activity, R.string.samsung_notes_failed, Toast.LENGTH_SHORT).show()
        }
    }
}
