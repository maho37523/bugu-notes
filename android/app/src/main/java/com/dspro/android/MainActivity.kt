package com.dspro.android

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.dspro.android.background.AppNotifications
import com.dspro.android.ui.DshApp
import com.dspro.android.ui.DshTheme
import com.dspro.android.ui.palette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal data class ContentDestination(val kind: String, val id: String, val request: Long = 0L)

class MainActivity : ComponentActivity() {
    private val destination = MutableStateFlow<ContentDestination?>(null)
    private var nextRequest = 0L
    private var appliedWindowBackground: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) captureDestination(intent)
        else {
            nextRequest = savedInstanceState.getLong("contentRequest")
            val kind = savedInstanceState.getString("contentKind")
            val id = savedInstanceState.getString("contentId")
            if (kind != null && id != null) destination.value = ContentDestination(kind, id, nextRequest)
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        val container = (application as DsApplication).container
        val initialTheme = container.appearance.value
        val systemDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val initialDark = initialTheme.darkMode.isDark(systemDark)
        applyWindowAppearance(initialDark, initialTheme.style.palette(initialDark).background.toArgb())
        com.dspro.android.ui.PaperFontPrewarmer.prewarmFontsAsync(applicationContext, lifecycleScope)
        setContent {
            val requested by destination.collectAsStateWithLifecycle()
            val theme by container.appearance.collectAsStateWithLifecycle()
            val dark = theme.darkMode.isDark(isSystemInDarkTheme())
            val background = theme.style.palette(dark).background.toArgb()
            SideEffect { applyWindowAppearance(dark, background) }
            DshTheme(theme.style, dark, theme.fontStyle) {
                DshApp(container, theme, requested) { if (destination.value == requested) destination.value = null }
            }
        }
    }

    private fun applyWindowAppearance(dark: Boolean, background: Int) {
        if (appliedWindowBackground != background) {
            window.setBackgroundDrawable(ColorDrawable(background))
            appliedWindowBackground = background
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        captureDestination(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("contentRequest", nextRequest)
        destination.value?.let {
            outState.putString("contentKind", it.kind)
            outState.putString("contentId", it.id)
        }
    }

    override fun onResume() {
        super.onResume()
        (application as DsApplication).container.chaos.resumePending()
        (application as DsApplication).container.noteReminders.start()
        lifecycleScope.launch { runCatching { (application as DsApplication).container.noteReminders.reconcile(force = true) } }
    }

    private fun captureChaos(intent: Intent) {
        val text = runCatching {
            intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.take(30_000)?.toString().orEmpty()
        }.getOrDefault("")
        if (text.isBlank()) return
        val engine = (application as DsApplication).container.chaos
        engine.capture(text) {
            runOnUiThread { android.widget.Toast.makeText(applicationContext, "无法保存黑洞条目", android.widget.Toast.LENGTH_SHORT).show() }
        }
        destination.value = ContentDestination("chaos", "", ++nextRequest)
    }

    private fun captureDestination(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_PROCESS_TEXT) {
            captureChaos(intent)
            return
        }
        if (intent.action != AppNotifications.ACTION_OPEN) return
        val uri = intent.data ?: return
        if (uri.scheme != "bugu" || uri.authority !in setOf("chat", "note")) return
        val id = uri.pathSegments.singleOrNull()?.takeIf { it.isNotBlank() && it.length <= 80 } ?: return
        destination.value = ContentDestination(requireNotNull(uri.authority), id, ++nextRequest)
    }
}
