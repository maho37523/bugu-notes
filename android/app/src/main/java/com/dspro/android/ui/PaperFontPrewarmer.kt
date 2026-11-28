package com.dspro.android.ui

import android.content.Context
import android.util.Log
import androidx.annotation.FontRes
import androidx.core.content.res.ResourcesCompat
import com.dspro.android.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

object PaperFontPrewarmer {
    private const val TAG = "PaperFontPrewarmer"
    private val started = AtomicBoolean(false)

    @FontRes
    private val bundledFonts = intArrayOf(
        R.font.lxgw_wenkai_regular,
        R.font.noto_serif_sc_regular,
    )

    fun prewarmFontsAsync(context: Context, scope: CoroutineScope) {
        if (!started.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            delay(600)
            for (fontResId in bundledFonts) {
                try {
                    ResourcesCompat.getFont(appContext, fontResId)
                } catch (error: Exception) {
                    Log.w(TAG, "Font prewarm failed for res=$fontResId", error)
                }
            }
        }
    }
}