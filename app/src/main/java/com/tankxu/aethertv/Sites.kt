package com.tankxu.aethertv

import android.net.Uri

/**
 * 一个视频网站的适配：起始地址、User-Agent、在哪些源上注入哪些脚本。
 * 加网站 = 在 [Sites.all] 里加一项，再在 assets/sites/ 下放适配脚本，并在 home.html 加个入口。
 */
data class Site(
    val id: String,
    val url: String,
    val userAgent: String,
    /** 主机名后缀，用来判断当前页面属于哪个站 */
    val hosts: List<String>,
    /** 注入脚本的源（addDocumentStartJavaScript 的 allowedOriginRules） */
    val origins: Set<String>,
    /** assets 下的脚本，按顺序在 document-start 注入 */
    val scripts: List<String>,
    /** 进站默认开飞鼠模式（桌面版网页用光标点比走焦点顺手） */
    val cursorByDefault: Boolean = false,
)

object Sites {
    /** 首页由 WebViewAssetLoader 以 https 源提供，和普通网页一样有历史记录、能注入脚本 */
    const val ASSET_ORIGIN = "https://appassets.androidplatform.net"
    const val HOME_URL = "$ASSET_ORIGIN/assets/home.html"

    /**
     * 伪装成 Fire TV Stick 4K 上的 YouTube 官方客户端（Cobalt）。
     * youtube.com/tv 只对电视 UA 显示 TV 界面，普通浏览器 / WebView UA 会被重定向回桌面版。
     */
    const val YOUTUBE_TV_UA =
        "Mozilla/5.0 (Linux armeabi-v7a; Android 9) Cobalt/25.lts.30.1034943-gold (unlike Gecko) " +
            "v8/8.8.278.17-jit gles Starboard/15, Amazon_ATV_mt8695_2019/NS6294 (Amazon, AFTMM, Wireless) " +
            "com.amazon.firetv.youtube/25.3.30.1034943"

    /** 没有电视版网页的网站用桌面版：内容最全、画质最高，遥控器靠 spatial.js 适配 */
    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/118.0.0.0 Safari/537.36"

    val youtube = Site(
        id = "youtube",
        url = "https://www.youtube.com/tv",
        userAgent = YOUTUBE_TV_UA,
        hosts = listOf("youtube.com"),
        origins = setOf("https://www.youtube.com", "https://m.youtube.com", "https://youtube.com"),
        scripts = listOf("adblock.js"),
    )

    val bilibili = Site(
        id = "bilibili",
        url = "https://www.bilibili.com/",
        userAgent = DESKTOP_UA,
        hosts = listOf("bilibili.com", "b23.tv"), // b23.tv 是分享短链
        origins = setOf("https://*.bilibili.com", "https://bilibili.com"),
        scripts = listOf("spatial.js", "sites/bilibili.js"),
        cursorByDefault = true,
    )

    val all = listOf(youtube, bilibili)

    fun byId(id: String) = all.firstOrNull { it.id == id }

    fun forUrl(url: String?): Site? {
        val host = url?.let { Uri.parse(it).host } ?: return null
        return all.firstOrNull { site -> site.hosts.any { host == it || host.endsWith(".$it") } }
    }

    fun isHome(url: String?) = url != null && url.startsWith(HOME_URL)
}
