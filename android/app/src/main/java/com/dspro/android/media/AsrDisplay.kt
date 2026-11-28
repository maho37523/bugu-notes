package com.dspro.android.media

import java.util.Locale

internal fun formatModelMb(bytes: Long): String = String.format(Locale.ROOT, "%.1f MB", bytes / 1_000_000.0)
