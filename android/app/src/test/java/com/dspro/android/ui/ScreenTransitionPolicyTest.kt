package com.dspro.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTransitionPolicyTest {
    @Test
    fun libraryArchiveTrashShareWorkspace() {
        listOf(Screen.Library, Screen.Archive, Screen.Trash).forEach { screen ->
            assertEquals(TopRouteKey.Workspace, ScreenTransitionPolicy.routeKey(chatLoaded = true, screen))
        }
    }

    @Test
    fun loadingRouteAndTransitions() {
        assertEquals(TopRouteKey.Loading, ScreenTransitionPolicy.routeKey(chatLoaded = false, Screen.Library))
        assertEquals(
            TopTransitionKind.None,
            ScreenTransitionPolicy.transitionKind(TopRouteKey.Loading, TopRouteKey.Workspace),
        )
        assertEquals(
            TopTransitionKind.None,
            ScreenTransitionPolicy.transitionKind(TopRouteKey.Workspace, TopRouteKey.Loading),
        )
    }

    @Test
    fun overlayRouteClassification() {
        assertEquals(false, PaperOverlayRouteLogic.isOverlayRoute(TopRouteKey.Workspace))
        assertEquals(false, PaperOverlayRouteLogic.isOverlayRoute(TopRouteKey.Loading))
        assertEquals(true, PaperOverlayRouteLogic.isOverlayRoute(TopRouteKey.NoteEditor))
        assertEquals(0f, PaperOverlayRouteLogic.baseLayerAlpha(1f, overlayFullyVisible = true), 0.001f)
        assertEquals(1f, PaperOverlayRouteLogic.baseLayerAlpha(0f, overlayFullyVisible = false), 0.001f)
    }

    @Test
    fun zeroFboOpaqueOverlayPolicy() {
        val midProgress = listOf(0.05f, 0.25f, 0.5f, 0.85f)
        midProgress.forEach { progress ->
            assertEquals(1f, PaperOverlayRouteLogic.baseLayerAlpha(progress, overlayFullyVisible = true), 0.001f)
            assertEquals(1f, PaperOverlayRouteLogic.overlayAlpha(progress), 0.001f)
        }
        assertEquals(0f, PaperOverlayRouteLogic.baseLayerAlpha(0.999f, overlayFullyVisible = true), 0.001f)
        midProgress.forEach { progress ->
            val scrim = PaperOverlayRouteLogic.scrimAlpha(progress)
            assertTrue("scrim $scrim at $progress", scrim in 0f..0.08f)
        }
    }

    @Test
    fun shouldAwaitFrameBeforePush() {
        assertTrue(PaperOverlayRouteLogic.shouldAwaitFrameBeforePush(true, 0f, 190))
        assertTrue(PaperOverlayRouteLogic.shouldAwaitFrameBeforePush(true, 0.009f, 160))
        assertFalse(PaperOverlayRouteLogic.shouldAwaitFrameBeforePush(false, 0f, 190))
        assertFalse(PaperOverlayRouteLogic.shouldAwaitFrameBeforePush(true, 0.02f, 190))
        assertFalse(PaperOverlayRouteLogic.shouldAwaitFrameBeforePush(true, 0f, 0))
    }

    @Test
    fun shouldBlockBottomLayerImeWhenOverlayMounted() {
        assertTrue(ScreenTransitionPolicy.shouldBlockBottomLayerIme(TopRouteKey.Settings))
        assertTrue(ScreenTransitionPolicy.shouldBlockBottomLayerIme(TopRouteKey.NoteEditor))
        assertFalse(ScreenTransitionPolicy.shouldBlockBottomLayerIme(null))
        assertFalse(ScreenTransitionPolicy.shouldBlockBottomLayerIme(TopRouteKey.Workspace))
    }

    @Test
    fun coreNavigationDirections() {
        fun kind(from: TopRouteKey, to: TopRouteKey) = ScreenTransitionPolicy.transitionKind(from, to)

        assertEquals(TopTransitionKind.Push, kind(TopRouteKey.Workspace, TopRouteKey.NoteEditor))
        assertEquals(TopTransitionKind.Pop, kind(TopRouteKey.NoteEditor, TopRouteKey.Workspace))

        assertEquals(TopTransitionKind.Push, kind(TopRouteKey.Workspace, TopRouteKey.Settings))
        assertEquals(TopTransitionKind.Push, kind(TopRouteKey.Settings, TopRouteKey.Api))
        assertEquals(TopTransitionKind.Pop, kind(TopRouteKey.Api, TopRouteKey.Settings))
        assertEquals(TopTransitionKind.Pop, kind(TopRouteKey.Settings, TopRouteKey.Workspace))

        assertEquals(TopTransitionKind.Push, kind(TopRouteKey.Workspace, TopRouteKey.StandaloneChat))
        assertEquals(TopTransitionKind.Push, kind(TopRouteKey.StandaloneChat, TopRouteKey.NoteEditor))
        assertEquals(TopTransitionKind.Pop, kind(TopRouteKey.NoteEditor, TopRouteKey.StandaloneChat))
        assertEquals(TopTransitionKind.Pop, kind(TopRouteKey.StandaloneChat, TopRouteKey.Workspace))

        assertEquals(TopTransitionKind.Push, kind(TopRouteKey.NoteEditor, TopRouteKey.Settings))
        assertEquals(TopTransitionKind.Pop, kind(TopRouteKey.Settings, TopRouteKey.NoteEditor))

        assertEquals(TopTransitionKind.Push, kind(TopRouteKey.Search, TopRouteKey.NoteEditor))
        assertEquals(TopTransitionKind.Pop, kind(TopRouteKey.NoteEditor, TopRouteKey.Search))
    }
}