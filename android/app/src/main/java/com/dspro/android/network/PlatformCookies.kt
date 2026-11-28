package com.dspro.android.network

import android.webkit.CookieManager

internal fun platformCookies(platform: SocialPlatform, cookieFor: (String) -> String?): Map<String, String> {
    val urls = when (platform) {
        SocialPlatform.BILIBILI -> listOf(platform.homeUrl, "https://bilibili.com/")
        SocialPlatform.DOUYIN -> listOf(platform.homeUrl, "https://douyin.com/", "https://www.iesdouyin.com/")
        SocialPlatform.XHS -> listOf(platform.homeUrl, "https://xiaohongshu.com/")
        SocialPlatform.YOUTUBE -> return emptyMap()
    }
    return buildMap {
        for (url in urls) {
            for (cookie in cookieFor(url).orEmpty().split(';')) {
                val name = cookie.substringBefore('=').trim()
                val value = cookie.substringAfter('=', "").trim()
                if (name.isNotEmpty() && value.isNotEmpty() && name !in this) put(name, value)
            }
        }
    }
}

internal fun SocialPlatform.hasLoginCookie(cookies: Map<String, String>): Boolean = when (this) {
    SocialPlatform.BILIBILI -> cookies["SESSDATA"]?.isNotBlank() == true || cookies["DedeUserID"]?.isNotBlank() == true
    SocialPlatform.DOUYIN -> listOf("sessionid", "sessionid_ss", "sid_tt", "uid_tt", "s_v_web_id")
        .any { cookies[it]?.isNotBlank() == true }
    SocialPlatform.XHS -> cookies["web_session"]?.isNotBlank() == true
    SocialPlatform.YOUTUBE -> false
}

internal fun clearPlatformWebSession(
    platform: SocialPlatform,
    cookieManager: CookieManager = CookieManager.getInstance(),
) {
    val urls = when (platform) {
        SocialPlatform.BILIBILI -> listOf("https://www.bilibili.com/", "https://bilibili.com/")
        SocialPlatform.DOUYIN -> listOf(
            "https://www.douyin.com/", "https://douyin.com/", "https://www.iesdouyin.com/",
        )
        SocialPlatform.XHS -> listOf("https://www.xiaohongshu.com/", "https://xiaohongshu.com/")
        SocialPlatform.YOUTUBE -> return
    }
    for (url in urls) {
        cookieManager.getCookie(url)?.split(';')?.forEach { segment ->
            val name = segment.substringBefore('=').trim()
            if (name.isNotEmpty()) cookieManager.setCookie(url, "$name=; Max-Age=0; Path=/")
        }
    }
    cookieManager.flush()
}