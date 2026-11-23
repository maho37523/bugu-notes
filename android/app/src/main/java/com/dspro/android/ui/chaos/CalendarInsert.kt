package com.dspro.android.ui.chaos

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.widget.Toast
import com.dspro.android.ai.InlineBusParser

internal fun insertCalendarEvent(context: Context, text: String, start: Long? = InlineBusParser.calendarTime(text)) {
    runCatching {
        val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, text.lineSequence().firstOrNull()?.take(160).orEmpty())
        if (start != null) intent.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 60 * 60 * 1000L)
        context.startActivity(intent)
    }.onFailure {
        Toast.makeText(context, "未找到可用的日历应用", Toast.LENGTH_SHORT).show()
    }
}
