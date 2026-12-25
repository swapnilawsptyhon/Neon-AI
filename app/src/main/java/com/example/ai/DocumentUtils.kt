package com.example.ai

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale

data class AttachedDocument(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val textContent: String? = null,
    val pdfBytes: ByteArray? = null
) {
    val isPdf: Boolean get() = pdfBytes != null && mimeType == "application/pdf"
    val readableSizeLabel: String
        get() = when {
            sizeBytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", sizeBytes / 1_048_576.0)
            sizeBytes >= 1_024L -> "${sizeBytes / 1_024L} KB"
            else -> "$sizeBytes B"
        }
}

sealed interface DocumentReadResult {
    data class Success(val document: AttachedDocument) : DocumentReadResult
    data class Error(val message: String) : DocumentReadResult
}

object DocumentAttachmentReader {
    const val MAX_PDF_BYTES = 4 * 1024 * 1024 // 4 MB cap for inline multimodal PDF
    const val MAX_TEXT_BYTES = 120 * 1024 // 120 KB cap for inline UTF-8 text/code files

    val SUPPORTED_PICKER_MIME_TYPES: Array<String> = arrayOf(
        "application/pdf",
        "text/plain",
        "text/markdown",
        "text/csv",
        "application/json",
        "text/xml",
        "text/html"
    )

    fun isPdfMimeOrName(mimeType: String, displayName: String): Boolean =
        mimeType.equals("application/pdf", ignoreCase = true) ||
            displayName.endsWith(".pdf", ignoreCase = true)

    fun isAllowedTextMimeOrName(mimeType: String, displayName: String): Boolean {
        val lowerMime = mimeType.lowercase(Locale.US)
        val lowerName = displayName.lowercase(Locale.US)
        return lowerMime.startsWith("text/") ||
            lowerMime == "application/json" ||
            lowerMime == "application/xml" ||
            lowerName.endsWith(".txt") ||
            lowerName.endsWith(".md") ||
            lowerName.endsWith(".csv") ||
            lowerName.endsWith(".json") ||
            lowerName.endsWith(".kt") ||
            lowerName.endsWith(".java") ||
            lowerName.endsWith(".js") ||
            lowerName.endsWith(".mjs") ||
            lowerName.endsWith(".ts") ||
            lowerName.endsWith(".tsx") ||
            lowerName.endsWith(".py") ||
            lowerName.endsWith(".xml") ||
            lowerName.endsWith(".gradle") ||
            lowerName.endsWith(".kts")
    }

    suspend fun readDocument(context: Context, uri: Uri): DocumentReadResult =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val displayName = resolveDisplayName(context, uri)
            val mimeType = resolver.getType(uri)?.trim().orEmpty().ifBlank { "application/octet-stream" }
            val isPdf = isPdfMimeOrName(mimeType, displayName)
            val isText = !isPdf && isAllowedTextMimeOrName(mimeType, displayName)

            if (!isPdf && !isText) {
                return@withContext DocumentReadResult.Error(
                    "Unsupported file type. Attach a PDF, TXT, MD, CSV, JSON, or source code file."
                )
            }

            val maxBytes = if (isPdf) MAX_PDF_BYTES else MAX_TEXT_BYTES
            val bytes = try {
                resolver.openInputStream(uri)?.use { input ->
                    readBoundedBytes(input, maxBytes)
                } ?: return@withContext DocumentReadResult.Error("Unable to open the selected file.")
            } catch (_: FileTooLargeException) {
                val limitLabel = if (isPdf) "4 MB" else "120 KB"
                return@withContext DocumentReadResult.Error(
                    "\"$displayName\" exceeds the $limitLabel limit. Choose a smaller file."
                )
            } catch (e: Exception) {
                return@withContext DocumentReadResult.Error(
                    e.localizedMessage ?: "Failed to read the selected document."
                )
            }

            if (bytes.isEmpty()) {
                return@withContext DocumentReadResult.Error("\"$displayName\" is empty.")
            }

            if (isPdf) {
                DocumentReadResult.Success(
                    AttachedDocument(
                        uri = uri,
                        displayName = displayName,
                        mimeType = "application/pdf",
                        sizeBytes = bytes.size.toLong(),
                        pdfBytes = bytes
                    )
                )
            } else {
                DocumentReadResult.Success(
                    AttachedDocument(
                        uri = uri,
                        displayName = displayName,
                        mimeType = mimeType,
                        sizeBytes = bytes.size.toLong(),
                        textContent = bytes.toString(Charsets.UTF_8)
                    )
                )
            }
        }

    fun formatTextDocumentPrompt(userPrompt: String, document: AttachedDocument): String {
        val text = document.textContent ?: return userPrompt
        val effectiveQuestion = userPrompt.ifBlank { "Summarize this document and highlight key takeaways." }
        return buildString {
            append("ATTACHED FILE: ")
            append(document.displayName)
            append(" (")
            append(document.readableSizeLabel)
            append(")\n---\n")
            append(text)
            append("\n---\n\nUSER REQUEST:\n")
            append(effectiveQuestion)
        }
    }

    internal fun readBoundedBytes(
        input: java.io.InputStream,
        maxBytes: Int
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count <= 0) break
            total += count
            if (total > maxBytes) {
                throw FileTooLargeException()
            }
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)?.trim()
                            if (!name.isNullOrEmpty()) return name.take(80)
                        }
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.take(80).orEmpty().ifBlank { "document" }
    }

    private class FileTooLargeException : RuntimeException()
}
