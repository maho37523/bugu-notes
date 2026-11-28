package com.dspro.android.data

import java.io.DataInputStream
import java.io.File
import java.util.Base64

internal fun readMediaFile(file: File, limit: Int): ByteArray {
    val size = file.length()
    require(size in 1..limit.toLong()) { "媒体超出大小限制或无法读取" }
    return DataInputStream(file.inputStream().buffered()).use { input ->
        val bytes = ByteArray(size.toInt())
        input.readFully(bytes)
        check(input.read() == -1) { "媒体文件已更改" }
        bytes
    }
}

internal fun encodeFile(file: File, limit: Int): String = Base64.getEncoder().encodeToString(readMediaFile(file, limit))
