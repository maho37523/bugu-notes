package com.dspro.android.media

import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest

internal class BilibiliWbiSigner(imgUrl: String, subUrl: String) {
    internal val mixinKey = (imageKey(imgUrl) + imageKey(subUrl)).let { original ->
        permutation.take(32).joinToString("") { original[it].toString() }
    }

    fun query(params: Map<String, String>, epochSeconds: Long): String {
        val signed = (params - "w_rid" + ("wts" to epochSeconds.toString()))
            .toSortedMap().entries.joinToString("&") { (name, value) ->
                "${encode(name)}=${encode(value.filterNot { it in "!'()*" })}"
            }
        val digest = MessageDigest.getInstance("MD5").digest((signed + mixinKey).toByteArray(Charsets.UTF_8))
        return "$signed&w_rid=${digest.joinToString("") { "%02x".format(it) }}"
    }

    companion object {
        private val permutation = intArrayOf(
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
            37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
            22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52,
        )
        private val keyPattern = Regex("[0-9a-fA-F]{32}")

        private fun imageKey(url: String): String =
            requireNotNull(URI(url).path).substringAfterLast('/').substringBeforeLast('.')
                .also { require(keyPattern.matches(it)) }

        private fun encode(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20").replace("%7E", "~")
    }
}
