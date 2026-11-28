package com.dspro.android.ui

internal enum class TopRouteKey {
    Loading,
    Workspace,
    Search,
    Projects,
    Settings,
    Api,
    Memory,
    NoteEditor,
    StandaloneChat,
}

internal enum class TopTransitionKind {
    None,
    Push,
    Pop,
    Crossfade,
}

internal object ScreenTransitionPolicy {
    fun shouldBlockBottomLayerIme(mountedOverlay: TopRouteKey?): Boolean =
        mountedOverlay != null && PaperOverlayRouteLogic.isOverlayRoute(mountedOverlay)

    fun routeKey(chatLoaded: Boolean, screen: Screen): TopRouteKey {
        if (!chatLoaded) return TopRouteKey.Loading
        return when (screen) {
            Screen.Library, Screen.Archive, Screen.Trash -> TopRouteKey.Workspace
            Screen.Search -> TopRouteKey.Search
            Screen.Projects -> TopRouteKey.Projects
            Screen.Settings -> TopRouteKey.Settings
            Screen.Api -> TopRouteKey.Api
            Screen.Memory -> TopRouteKey.Memory
            Screen.NoteEditor -> TopRouteKey.NoteEditor
            Screen.StandaloneChat -> TopRouteKey.StandaloneChat
        }
    }

    fun transitionKind(from: TopRouteKey, to: TopRouteKey): TopTransitionKind {
        if (from == TopRouteKey.Loading || to == TopRouteKey.Loading || from == to) {
            return TopTransitionKind.None
        }
        if (from == TopRouteKey.NoteEditor && to == TopRouteKey.Settings) return TopTransitionKind.Push
        if (from == TopRouteKey.Settings && to == TopRouteKey.NoteEditor) return TopTransitionKind.Pop
        val fromDepth = depth(from)
        val toDepth = depth(to)
        return when {
            fromDepth < toDepth -> TopTransitionKind.Push
            fromDepth > toDepth -> TopTransitionKind.Pop
            else -> TopTransitionKind.Crossfade
        }
    }

    private fun depth(key: TopRouteKey): Int = when (key) {
        TopRouteKey.Workspace -> 0
        TopRouteKey.Search, TopRouteKey.Projects, TopRouteKey.Settings, TopRouteKey.StandaloneChat -> 1
        TopRouteKey.NoteEditor, TopRouteKey.Api, TopRouteKey.Memory -> 2
        TopRouteKey.Loading -> -1
    }
}