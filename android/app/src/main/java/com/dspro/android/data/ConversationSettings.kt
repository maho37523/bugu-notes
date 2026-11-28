package com.dspro.android.data

import org.json.JSONObject

internal data class ConversationSettings(
    val includeHistory: Boolean = true,
    val instructions: String = "",
    val temperature: Double? = null,
) {
    fun encode(): String? = if (this == ConversationSettings()) null else JSONObject()
        .put("includeHistory", includeHistory)
        .put("instructions", instructions)
        .put("temperature", temperature)
        .toString()

    companion object {
        fun decode(raw: String?): ConversationSettings {
            if (raw == null) return ConversationSettings()
            val json = JSONObject(raw)
            val instructions = json.optString("instructions")
            require(instructions.length <= 4000)
            val temperature = if (json.isNull("temperature")) null else json.getString("temperature").toDouble()
            require(temperature == null || temperature.isFinite() && temperature in 0.0..2.0)
            return ConversationSettings(!json.has("includeHistory") || json.optBoolean("includeHistory"), instructions, temperature)
        }
    }
}

