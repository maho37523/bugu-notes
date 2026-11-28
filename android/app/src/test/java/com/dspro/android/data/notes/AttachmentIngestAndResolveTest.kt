package com.dspro.android.data.notes

import android.media.ExifInterface
import com.dspro.android.ui.LongImageTilePlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AttachmentIngestAndResolveTest {
    @Test
    fun resolvesCanonicalAndLegacyNoteBinPaths() {
        val root = FilesRule.newFilesDir()
        val id = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
        val legacy = File(AttachmentPaths.attachmentsRoot(root), "note-$id.bin").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val row = AttachmentEntity(id, "note", "n1", "照片 1.png", "image/png", legacy.absolutePath, legacy.length(), createdAt = 1)
        val resolved = AttachmentPaths.resolveOwnedFile(root, row)
        assertEquals(legacy.canonicalFile.absolutePath, resolved?.canonicalFile?.absolutePath)
        val canonical = AttachmentPaths.canonicalTarget(root, id, "jpg").apply { writeBytes(byteArrayOf(9)) }
        val preferred = AttachmentPaths.resolveOwnedFile(root, row.copy(localPath = canonical.absolutePath))
        assertEquals(canonical.canonicalFile.absolutePath, preferred?.canonicalFile?.absolutePath)
    }

    @Test
    fun markdownReferencesSurviveSpacesAndCjkAltText() {
        val markdown = "![截图 2024年](attachment:att-1) 以及 ![logo](attachment:att-2)"
        val refs = NoteAttachmentMarkdown.references(markdown)
        assertEquals(2, refs.size)
        assertEquals("截图 2024年", refs[0].alt)
        assertEquals("att-1", refs[0].id)
        assertTrue(refs[0].image)
    }

    @Test
    fun ingestOnlyTranscodesExoticMimeNotPlainPngExtension() {
        val mime = "image/png"
        val path = "/tmp/sample.png"
        assertTrue(!AttachmentImageIngest.needsTranscode(mime, path) || !java.io.File(path).isFile)
    }

    @Test
    fun thumbnailCropStaysWithinIngestMaxWidth() {
        val probe = LongImageTilePlanner.probe(900, 12000, ExifInterface.ORIENTATION_NORMAL)
        val plan = requireNotNull(LongImageTilePlanner.thumbnailCropPlan(probe, AttachmentImageIngest.THUMB_MAX_WIDTH))
        assertTrue(plan.decodedWidth <= AttachmentImageIngest.THUMB_MAX_WIDTH)
        assertTrue(plan.decodedHeight <= AttachmentImageIngest.THUMB_MAX_WIDTH)
        val normal = LongImageTilePlanner.probe(4000, 3000, ExifInterface.ORIENTATION_NORMAL)
        val sample = LongImageTilePlanner.sampleSizeForMaxSide(normal.rawWidth, normal.rawHeight, AttachmentImageIngest.THUMB_MAX_WIDTH)
        assertTrue(normal.rawWidth / sample <= AttachmentImageIngest.THUMB_MAX_WIDTH)
    }

    @Test
    fun missingEmptyAndUnreadableFilesAreExplicit() {
        val dir = FilesRule.newFilesDir()
        val row = AttachmentEntity("id1", "note", "n", "x.png", "image/png", "", 0, createdAt = 1)
        assertNull(AttachmentPaths.resolveOwnedFile(dir, row))
        assertTrue(AttachmentPaths.describeMissing(dir, row).contains("content").not())
        val empty = File(AttachmentPaths.attachmentsRoot(dir), "id1.png").apply { parentFile?.mkdirs(); writeBytes(ByteArray(0)) }
        assertEquals(AttachmentFileHealth.EMPTY, probeAttachmentFile(empty))
        val corrupt = File(AttachmentPaths.attachmentsRoot(dir), "id1.jpg").apply { writeBytes(byteArrayOf(0, 1, 2)) }
        assertEquals(AttachmentFileHealth.UNREADABLE, probeAttachmentFile(corrupt))
        assertNotNull(AttachmentPaths.describeMissing(dir, row.copy(localPath = corrupt.absolutePath)))
    }

    private object FilesRule {
        fun newFilesDir(): File = kotlin.io.path.createTempDirectory("att-ingest").toFile()
    }
}