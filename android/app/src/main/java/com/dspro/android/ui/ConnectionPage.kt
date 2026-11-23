package com.dspro.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Shared frame; each authentication method retains its required controls. */
@Composable
internal fun ConnectionPage(
    onBack: () -> Unit,
    onMenu: (() -> Unit)? = null,
    title: String = "连接设置",
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Dsh.colors.main)) {
        SimpleTopBar(title, onBack = onBack, onMenu = onMenu)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 780.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp), content = content)
        }
    }
}
