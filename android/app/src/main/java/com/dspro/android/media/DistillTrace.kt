package com.dspro.android.media

internal object DistillTrace {
    const val TAG = "SujianDistill"

    fun shortNoteId(noteId: String?): String = noteId?.take(8).orEmpty().ifBlank { "-" }

    fun i(event: String, fields: Map<String, Any?> = emptyMap()) {
        runCatching {
            android.util.Log.i(TAG, format(event, fields))
        }
    }

    fun w(event: String, fields: Map<String, Any?> = emptyMap()) {
        runCatching {
            android.util.Log.w(TAG, format(event, fields))
        }
    }

    private fun format(event: String, fields: Map<String, Any?>): String = buildString {
        append(event)
        fields.forEach { (key, value) ->
            if (!value.toString().isNullOrBlank()) append(' ').append(key).append('=').append(value)
        }
    }
}