package com.dspro.android.ui

import org.junit.Assert.assertEquals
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
        assertEquals(true, PaperOverlayRouteLogic.shouldShowOverlayContent(0.2f, routeIsOverlay = false))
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