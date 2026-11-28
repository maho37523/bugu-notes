package com.dspro.android.ai

import java.security.MessageDigest

internal fun String.firstCharacters(count: Int): String =
    substring(0, offsetByCodePoints(0, minOf(count, codePointCount(0, length))))

internal fun stripJsonFence(value: String): String = value.trim().let { trimmed ->
    if (trimmed.startsWith("```") && trimmed.endsWith("```")) trimmed.substringAfter('\n', "").dropLast(3).trim()
    else trimmed
}

internal fun contentDigest(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.trim().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
