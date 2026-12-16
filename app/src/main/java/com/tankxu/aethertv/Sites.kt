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
    /** 关掉「遥控优先」（平板触屏）时改开的地址；null 表示和遥控模式一样 */
    val touchUrl: String? = null,
    /** 触屏模式的 User-Agent；null 表示用 [Sites.touchUserAgent]（像手机 / 平板上的 Chrome） */
    val touchUserAgent: String? = null,
) {
    fun url(remoteFirst: Boolean) = if (remoteFirst) url else touchUrl ?: url
    fun userAgent(remoteFirst: Boolean) = if (remoteFirst) userAgent else touchUserAgent ?: Sites.touchUserAgent
}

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

    /**
     * 触屏模式的 UA：系统 WebView 的默认 UA 去掉 "; wv" 和 "Version/4.0"，看起来就是本机的 Chrome。
     * 平板上不带 "Mobile"，网站会给平板布局；Google 登录也不会因为是 WebView 被拦。由 MainActivity 启动时填入。
     */
    var touchUserAgent: String = DESKTOP_UA

    fun chromeLike(webViewUa: String) =
        webViewUa.replace("; wv)", ")").replace(Regex("Version/\\d+(\\.\\d+)* "), "")

    val youtube = Site(
        id = "youtube",
        url = "https://www.youtube.com/tv",
        userAgent = YOUTUBE_TV_UA,
        hosts = listOf("youtube.com"),
        origins = setOf("https://www.youtube.com", "https://m.youtube.com", "https://youtube.com"),
        scripts = listOf("adblock.js"),
        // 电视界面（leanback）只认方向键，手指滑不动；触屏用移动版
        touchUrl = "https://m.youtube.com/",
    )

    /**
     * YouTube Music 没有单独的电视网页：电视上就是 YouTube 电视界面左侧的「音乐」标签
     * （Android TV 上的 YouTube Music 图标打开的也是它）。触屏模式打开 music.youtube.com。
     */
    const val YOUTUBE_MUSIC_TV_URL = "https://www.youtube.com/tv#/browse?c=FEtopics_music"

    val youtubeMusic = Site(
        id = "ytmusic",
        url = YOUTUBE_MUSIC_TV_URL,
        userAgent = YOUTUBE_TV_UA,
        hosts = listOf("music.youtube.com"),
        origins = setOf("https://music.youtube.com"),
        scripts = listOf("adblock.js"),
        touchUrl = "https://music.youtube.com/",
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

    // music.youtube.com 也是 youtube.com 的子域名，要排在 youtube 前面才能先匹配到
    val all = listOf(youtubeMusic, youtube, bilibili)

    fun byId(id: String) = all.firstOrNull { it.id == id }

    fun forUrl(url: String?): Site? {
        val host = url?.let { Uri.parse(it).host } ?: return null
        return all.firstOrNull { site -> site.hosts.any { host == it || host.endsWith(".$it") } }
    }

    fun isHome(url: String?) = url != null && url.startsWith(HOME_URL)
}
