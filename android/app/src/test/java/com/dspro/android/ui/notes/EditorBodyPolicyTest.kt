package com.dspro.android.ui.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorBodyPolicyTest {
    @Test
    fun plainMarkdownUsesCompose() {
        assertEquals(EditorBodyKind.ComposeMarkdown, EditorBodyRoute.resolve("你好\n\n# 标题").kind)
        assertFalse(EditorBodyRoute.resolve("**粗体**").requiresNativeWhileEditing)
    }

    @Test
    fun tableOrNonImageAttachmentUsesLiveNative() {
        val table = "| A | B |\n| --- | --- |\n| 1 | 2 |"
        assertEquals(EditorBodyKind.LiveNative, EditorBodyRoute.resolve(table).kind)
        assertTrue(EditorBodyRoute.resolve(table).requiresNativeWhileEditing)
        val file = "说明\n\n[资料](attachment:abc00001-0000-4000-8000-000000000001)"
        assertEquals(EditorBodyKind.LiveNative, EditorBodyRoute.resolve(file).kind)
    }

    @Test
    fun imageWithoutTableUsesBlockFlow() {
        val image = "文前\n\n![图](attachment:abc00001-0000-4000-8000-000000000001)\n\n文后"
        val route = EditorBodyRoute.resolve(image)
        assertEquals(EditorBodyKind.BlockFlow, route.kind)
        assertFalse(route.requiresNativeWhileEditing)
    }

    @Test
    fun tableWithImageStaysOnLiveNotBlockFlow() {
        val mixed = "| A | B |\n| --- | --- |\n| 1 | 2 |\n\n![i](attachment:abc00001-0000-4000-8000-000000000001)"
        val route = EditorBodyRoute.resolve(mixed)
        assertEquals(EditorBodyKind.LiveNative, route.kind)
        assertTrue(route.requiresNativeWhileEditing)
    }

    @Test
    fun imageNoteGainsTableRoutesToLiveNative() {
        val imageOnly = "![块](attachment:abc00001-0000-4000-8000-000000000001)"
        assertEquals(EditorBodyKind.BlockFlow, EditorBodyRoute.resolve(imageOnly).kind)
        val mixed = imageOnly + "\n\n| RT04B-切 | Y |\n| --- | --- |\n| 1 | 2 |"
        assertEquals(EditorBodyKind.LiveNative, EditorBodyRoute.resolve(mixed).kind)
    }

    @Test
    fun nativeLatchOnlyWhileEditingRichContent() {
        val table = EditorBodyRoute.resolve("| A | B |\n| --- | --- |\n| 1 | 2 |")
        assertEquals(EditorBodyKind.LiveNative, table.activeKind(isEditing = false, latchedNativeEdit = true))
        val plain = EditorBodyRoute.resolve("段落")
        assertEquals(EditorBodyKind.ComposeMarkdown, plain.activeKind(isEditing = true, latchedNativeEdit = false))
        assertEquals(EditorBodyKind.LiveNative, plain.activeKind(isEditing = true, latchedNativeEdit = true))
    }
}