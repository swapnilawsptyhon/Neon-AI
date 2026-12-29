package com.example.ai

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DocumentAttachmentReaderTest {

    @Test
    fun detectsPdfAndAllowedTextOrCodeFiles() {
        assertTrue(DocumentAttachmentReader.isPdfMimeOrName("application/pdf", "notes.bin"))
        assertTrue(DocumentAttachmentReader.isPdfMimeOrName("application/octet-stream", "Itinerary.PDF"))
        assertFalse(DocumentAttachmentReader.isPdfMimeOrName("text/plain", "notes.txt"))

        assertTrue(DocumentAttachmentReader.isAllowedTextMimeOrName("text/plain", "notes.txt"))
        assertTrue(DocumentAttachmentReader.isAllowedTextMimeOrName("application/json", "config.json"))
        assertTrue(DocumentAttachmentReader.isAllowedTextMimeOrName("application/octet-stream", "MainActivity.kt"))
        assertFalse(DocumentAttachmentReader.isAllowedTextMimeOrName("application/octet-stream", "archive.zip"))
    }

    @Test
    fun readBoundedBytes_returnsWithinLimitAndRejectsOversize() {
        val ok = DocumentAttachmentReader.readBoundedBytes(ByteArrayInputStream("hello world".toByteArray()), 32)
        assertEquals("hello world", ok.toString(Charsets.UTF_8))

        val threw = runCatching {
            DocumentAttachmentReader.readBoundedBytes(ByteArrayInputStream(ByteArray(64)), 32)
        }.isFailure
        assertTrue(threw)
    }

    @Test
    fun formatTextDocumentPrompt_wrapsFileMetadataAndDefaultQuestion() {
        val doc = AttachedDocument(
            uri = Uri.parse("content://docs/notes.md"),
            displayName = "notes.md",
            mimeType = "text/markdown",
            sizeBytes = 2048,
            textContent = "# Title\nKey point"
        )
        val formatted = DocumentAttachmentReader.formatTextDocumentPrompt("", doc)
        assertTrue(formatted.contains("notes.md"))
        assertTrue(formatted.contains("2 KB"))
        assertTrue(formatted.contains("# Title"))
        assertTrue(formatted.contains("Summarize this document"))
    }
}
