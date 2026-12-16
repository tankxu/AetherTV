package com.tankxu.aethertv

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.app.AlertDialog
import android.content.res.Configuration
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import java.net.URLEncoder
import java.util.Locale
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

class MainActivity : Activity(), RemoteServer.Listener {

    companion object {
        private const val TAG = "AetherTV"
        private const val DOUBLE_BACK_WINDOW_MS = 2000L
        private const val LONG_PRESS_MS = 500L
    }

    private lateinit var webView: WebView
    private lateinit var cursor: CursorView
    private lateinit var menu: QuickMenu
    private var lastBackAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var remote: RemoteServer

    private val assetLoader by lazy {
        WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        useChineseLocale()

        webView = try {
            WebView(this)
        } catch (e: Exception) {
            // 系统 WebView 正在更新或被禁用时会抛异常
            Log.e(TAG, "WebView unavailable", e)
            Toast.makeText(this, R.string.webview_missing, Toast.LENGTH_LONG).show()
            finish()
            return
        }

        webView.apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            // debug 包可用 --es ua "<UA>" 临时试别的 UA，release 固定
            userAgentString = (if (BuildConfig.DEBUG) intent?.getStringExtra("ua") else null) ?: Sites.YOUTUBE_TV_UA
            loadWithOverviewMode = true
            useWideViewPort = true
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }

        webView.webViewClient = object : WebViewClient() {
            // 所有跳转都留在本 WebView 里（含登录页 accounts.google.com）
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                assetLoader.shouldInterceptRequest(request.url)

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                // WebView 太旧、不支持 document-start 注入时的退路（可能晚于页面脚本，效果打折扣）
                if (!documentStartSupported) {
                    scriptsFor(url).forEach { view.evaluateJavascript(it, null) }
                    view.evaluateJavascript(mediaStateScript, null)
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = syncCursorForSite(url)
        }
        webView.webChromeClient = object : WebChromeClient() {
            // 去掉视频加载前 WebView 默认的灰色播放图标
            override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        webView.addJavascriptInterface(Bridge(), "AetherTV")

        Sites.touchUserAgent = Sites.chromeLike(WebSettings.getDefaultUserAgent(this))
        injectDocumentStartScripts()

        cursor = CursorView(this)
        menu = QuickMenu(this)
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(webView)
            addView(cursor, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(menu, FrameLayout.LayoutParams((340 * resources.displayMetrics.density).toInt(), FrameLayout.LayoutParams.MATCH_PARENT))
        })
        enterImmersive()

        remote = RemoteServer(assets, this).also { it.start() }

        val start = (if (BuildConfig.DEBUG) intent?.getStringExtra("url") else null) ?: Sites.HOME_URL
        if (intent?.hasExtra("ua") != true) Sites.forUrl(start)?.let { webView.settings.userAgentString = it.userAgent(remoteFirst) }
        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
            webView.loadUrl(start)
        }
        webView.requestFocus()
    }

    private val assetScripts = HashMap<String, String>()
    private fun asset(name: String) = assetScripts.getOrPut(name) { assets.open(name).bufferedReader().use { it.readText() } }

    private fun scriptsFor(url: String?): List<String> = when {
        Sites.isHome(url) -> listOf(asset("spatial.js"))
        else -> Sites.forUrl(url)?.scripts?.map(::asset) ?: emptyList()
    }

    private val documentStartSupported: Boolean by lazy {
        WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    }

    /** 监听 <video> 播放状态以控制屏幕常亮；拦截 window.close 以便网页自己的"退出"也能关掉 App。 */
    private val mediaStateScript = """
        (() => {
          if (window.__aetherTvMedia) return; window.__aetherTvMedia = true;
          const report = () => {
            const v = Array.from(document.querySelectorAll('video'));
            const playing = v.some(x => !x.paused && !x.ended && x.readyState > 2);
            try { AetherTV.setPlaying(playing); } catch (_) {}
          };
          ['play','playing','pause','ended','emptied'].forEach(t => document.addEventListener(t, report, true));
          try { window.close = () => { try { AetherTV.exitApp(); } catch (_) {} }; } catch (_) {}
        })();
    """.trimIndent()

    private fun injectDocumentStartScripts() {
        if (!documentStartSupported) return
        try {
            WebViewCompat.addDocumentStartJavaScript(webView, mediaStateScript, setOf("*"))
            WebViewCompat.addDocumentStartJavaScript(webView, asset("spatial.js"), setOf(Sites.ASSET_ORIGIN))
            for (site in Sites.all) for (name in site.scripts) {
                WebViewCompat.addDocumentStartJavaScript(webView, asset(name), site.origins)
            }
        } catch (e: Exception) {
            Log.w(TAG, "addDocumentStartJavaScript failed", e)
        }
    }

    // ------------------------------------------------------------------ 遥控器

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::webView.isInitialized) return super.dispatchKeyEvent(event)
        if (okLongPressed && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER)) {
            // 长按打开菜单后，这次按键剩下的重复和松开不能落到菜单第一项上
            if (event.action == KeyEvent.ACTION_UP) okLongPressed = false
            return true
        }
        if (menu.isOpen) {
            val k = event.keyCode
            if (k == KeyEvent.KEYCODE_MENU || k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) closeMenu()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_MENU -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) openMenu()
                return true
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) handleBack()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK ->
                return forwardKey(event, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            // 其余媒体键（PLAY/PAUSE/FAST_FORWARD/REWIND/NEXT/PREVIOUS/STOP）由 WebView 转成
            // 网页能识别的 keyCode 250/19/228/227/176/177/178（与 Cobalt 一致）；见 forwardKey 说明
        }
        if (cursor.active && handleCursorKey(event)) return true
        // 方向键、确认键、媒体键直接交给 WebView；先确保它有焦点，第一下就有反应
        if (!webView.hasFocus()) webView.requestFocus()
        return super.dispatchKeyEvent(event)
    }

    /** 以指定 keyCode 把按键送进 WebView（Chromium 会生成可信的 DOM keydown/keyup）。 */
    private fun forwardKey(event: KeyEvent, keyCode: Int): Boolean {
        if (!webView.hasFocus()) webView.requestFocus()
        val ev = KeyEvent(event.downTime, event.eventTime, event.action, keyCode, event.repeatCount, event.metaState)
        webView.dispatchKeyEvent(ev)
        return true
    }

    /**
     * 返回键：
     * - Aether 首页：连按两次退出
     * - YouTube：TV 页面把 Escape（keyCode 27）当返回；在它的首页时回到 Aether 首页
     * - 其他网站：先问适配脚本（退出全屏、关弹窗），没处理就后退，退到头回 Aether 首页
     */
    private fun handleBack() {
        val url = webView.url
        if (Sites.isHome(url) || url == null) {
            val now = SystemClock.uptimeMillis()
            if (now - lastBackAt < DOUBLE_BACK_WINDOW_MS) {
                finish()
            } else {
                lastBackAt = now
                Toast.makeText(this, R.string.press_back_again, Toast.LENGTH_SHORT).show()
            }
            return
        }
        lastBackAt = 0L
        // 只有电视界面要把返回转成 Escape；触屏模式的 m.youtube.com / music.youtube.com 走普通网页的后退
        if (url.contains("youtube.com/tv")) {
            if (isYouTubeHome(url)) { goHome(); return }
            val now = SystemClock.uptimeMillis()
            webView.requestFocus()
            webView.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, 0))
            webView.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, 0))
            return
        }
        webView.evaluateJavascript("(()=>{try{return !!(window.__aetherBack&&window.__aetherBack())}catch(e){return false}})()") {
            if (it != "true") {
                if (webView.canGoBack()) webView.goBack() else goHome()
            }
        }
    }

    private fun isYouTubeHome(url: String): Boolean {
        if (!url.contains("youtube.com/tv")) return false
        if (url == Sites.YOUTUBE_MUSIC_TV_URL) return true // 从首页的 YouTube Music 进来的
        val hash = url.substringAfter('#', "")
        return hash.isEmpty() || hash == "/" || hash.startsWith("/?") || hash.startsWith("/browse") && !hash.contains("c=")
    }

    /** 回到 Aether 首页：优先沿历史退回去，不让历史无限变长。 */
    private fun goHome() {
        val list = webView.copyBackForwardList()
        for (i in list.currentIndex - 1 downTo 0) {
            if (Sites.isHome(list.getItemAtIndex(i).url)) {
                webView.goBackOrForward(i - list.currentIndex)
                return
            }
        }
        webView.loadUrl(Sites.HOME_URL)
    }

    private fun openSite(site: Site) {
        webView.settings.userAgentString = site.userAgent(remoteFirst)
        webView.loadUrl(site.url(remoteFirst))
    }

    /**
     * 遥控优先（默认开）：YouTube 用电视界面，B 站默认开飞鼠。
     * 关掉后按触屏设备用：YouTube / YouTube Music 开移动版网页，能用手指滑动，也不自动出光标。
     */
    private var remoteFirst: Boolean
        get() = prefs.getBoolean("remoteFirst", true)
        set(value) {
            prefs.edit().putBoolean("remoteFirst", value).apply()
            if (!value && cursor.active) { cursor.active = false; remoteCursor = false }
        }

    /**
     * 网页语言跟随 App 的默认 Locale（Accept-Language、navigator.language）。
     * Fire TV 系统多半是英文，B 站会因此把标题机翻成英文，所以固定成简体中文。
     */
    private fun useChineseLocale() {
        val zh = Locale.SIMPLIFIED_CHINESE
        Locale.setDefault(zh)
        LocaleList.setDefault(LocaleList(zh, Locale.ENGLISH))
        @Suppress("DEPRECATION")
        resources.updateConfiguration(Configuration(resources.configuration).apply { setLocales(LocaleList(zh, Locale.ENGLISH)) }, resources.displayMetrics)
    }

    // ------------------------------------------------------------------ 快捷菜单

    private fun openMenu() = menu.open(menuSections())

    /** 电视上的快捷菜单和手机遥控器上的快捷按钮用同一份列表 */
    private fun menuSections(): List<QuickMenu.Section> {
        val site = Sites.forUrl(webView.url)
        val sections = mutableListOf<QuickMenu.Section>()
        if (site == Sites.bilibili) sections += QuickMenu.Section("哔哩哔哩", bilibiliItems())
        sections += QuickMenu.Section("通用", listOf(
            QuickMenu.Item(if (cursor.active && !remoteCursor) "关闭飞鼠模式" else "飞鼠模式") { toggleCursor() },
            QuickMenu.Item("刷新页面") { webView.reload() },
            QuickMenu.Item("回到 Aether 首页") { goHome() },
            QuickMenu.Item("手机遥控") { showRemoteQr() },
        ))
        return sections
    }

    private fun closeMenu() {
        menu.close()
        webView.requestFocus()
    }

    private fun bilibiliItems(): List<QuickMenu.Item> {
        val go = { url: String -> { webView.loadUrl(url) } }
        val items = mutableListOf(
            QuickMenu.Item("首页推荐", go("https://www.bilibili.com/")),
            QuickMenu.Item("搜索…") { promptSearch() },
            QuickMenu.Item("热门", go("https://www.bilibili.com/v/popular/all")),
            QuickMenu.Item("动态", go("https://t.bilibili.com/")),
            QuickMenu.Item("历史记录", go("https://www.bilibili.com/history")),
            QuickMenu.Item("稍后再看", go("https://www.bilibili.com/watchlater/#/list")),
            QuickMenu.Item("我的收藏") {
                // 收藏夹地址要带用户 mid；没登录就去登录页
                webView.evaluateJavascript(
                    "fetch('https://api.bilibili.com/x/web-interface/nav',{credentials:'include'}).then(r=>r.json()).then(j=>{" +
                        "location.href=j.data&&j.data.isLogin?'https://space.bilibili.com/'+j.data.mid+'/favlist':'https://passport.bilibili.com/login'})" +
                        ".catch(()=>{location.href='https://passport.bilibili.com/login'})", null)
            },
            QuickMenu.Item("登录 / 切换账号", go("https://passport.bilibili.com/login")),
        )
        if (Regex("bilibili\\.com/(video|bangumi/play|list|medialist/play)/").containsMatchIn(webView.url ?: "")) {
            items.add(1, QuickMenu.Item("弹幕 开 / 关") {
                webView.evaluateJavascript("window.__aetherBili&&__aetherBili.toggleDanmaku()", null)
            })
        }
        return items
    }

    private fun promptSearch() {
        val input = EditText(this).apply {
            hint = "搜索哔哩哔哩"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("搜索")
            .setView(input)
            .setPositiveButton("搜索") { _, _ -> search(Sites.bilibili, input.text.toString()) }
            .setNegativeButton("取消", null)
            .create()
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH || id == EditorInfo.IME_ACTION_DONE) {
                dialog.dismiss(); search(Sites.bilibili, input.text.toString()); true
            } else false
        }
        dialog.setOnDismissListener { webView.requestFocus() }
        dialog.show()
        input.requestFocus()
    }

    private fun search(site: Site, q: String) {
        if (q.isBlank()) return
        val enc = URLEncoder.encode(q.trim(), "UTF-8")
        openUrl(when {
            site == Sites.youtubeMusic && !remoteFirst -> "https://music.youtube.com/search?q=$enc"
            site == Sites.youtube || site == Sites.youtubeMusic ->
                if (remoteFirst) "https://www.youtube.com/tv#/search?q=$enc" else "https://m.youtube.com/results?search_query=$enc"
            else -> "https://search.bilibili.com/all?keyword=$enc"
        })
    }

    /** 打开某个已适配网站的地址，User-Agent 跟着网站换 */
    private fun openUrl(url: String) {
        Sites.forUrl(url)?.let { webView.settings.userAgentString = it.userAgent(remoteFirst) }
        webView.loadUrl(url)
    }

    // ------------------------------------------------------------------ 飞鼠模式

    private val prefs by lazy { getSharedPreferences("aethertv", MODE_PRIVATE) }
    private var cursorSite: Site? = null

    /** 换了网站才动光标：进 B 站这类默认飞鼠的站自动打开（用户关过就记住），离开时收起 */
    private fun syncCursorForSite(url: String?) {
        val site = if (Sites.isHome(url)) null else Sites.forUrl(url)
        if (site == cursorSite) return
        cursorSite = site
        remoteCursor = false
        val want = site != null && site.cursorByDefault && remoteFirst && prefs.getBoolean("cursor:${site.id}", true)
        if (want == cursor.active) return
        cursor.active = want
        if (want) { cursor.center(); hover() }
    }

    private fun toggleCursor() {
        cursor.active = !(cursor.active && !remoteCursor)
        remoteCursor = false
        cursorSite?.takeIf { it.cursorByDefault }?.let { prefs.edit().putBoolean("cursor:${it.id}", cursor.active).apply() }
        if (cursor.active) {
            cursor.center()
            hover()
        }
        Toast.makeText(this, if (cursor.active) R.string.cursor_on else R.string.cursor_off, Toast.LENGTH_SHORT).show()
    }

    private fun handleCursorKey(event: KeyEvent): Boolean {
        val dx = when (event.keyCode) { KeyEvent.KEYCODE_DPAD_LEFT -> -1; KeyEvent.KEYCODE_DPAD_RIGHT -> 1; else -> 0 }
        val dy = when (event.keyCode) { KeyEvent.KEYCODE_DPAD_UP -> -1; KeyEvent.KEYCODE_DPAD_DOWN -> 1; else -> 0 }
        if (dx != 0 || dy != 0) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                // 按住越久越快
                val step = resources.displayMetrics.density * 10f * minOf(1f + event.repeatCount * 0.3f, 6f)
                val overflow = cursor.move(dx * step, dy * step)
                if (overflow) scrollAtCursor(dx * step * 4, dy * step * 4)
                hover()
            }
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) {
            // 短按点击，长按打开快捷菜单
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                okLongPressed = false
                handler.postDelayed(okLongPress, LONG_PRESS_MS)
            } else if (event.action == KeyEvent.ACTION_UP) {
                handler.removeCallbacks(okLongPress)
                if (!okLongPressed) tap(cursor.cx, cursor.cy)
            }
            return true
        }
        return false
    }

    private var okLongPressed = false
    private val okLongPress = Runnable { okLongPressed = true; openMenu() }

    private fun hover() {
        val now = SystemClock.uptimeMillis()
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val coords = MotionEvent.PointerCoords().apply { x = cursor.cx; y = cursor.cy }
        val ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, 1, arrayOf(props), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        webView.dispatchGenericMotionEvent(ev)
        ev.recycle()
    }

    /** 在屏幕坐标 (x, y) 模拟一次手指点击，网页收到的是可信事件。 */
    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        for ((action, t) in listOf(MotionEvent.ACTION_DOWN to down, MotionEvent.ACTION_UP to down + 40)) {
            val ev = MotionEvent.obtain(down, t, action, x, y, 0)
            ev.source = InputDevice.SOURCE_TOUCHSCREEN
            webView.dispatchTouchEvent(ev)
            ev.recycle()
        }
    }

    /** 光标顶到屏幕边缘还继续推：滚动光标下面那块可滚动区域（没有就滚整页）。 */
    private fun scrollAtCursor(dx: Float, dy: Float) {
        @Suppress("DEPRECATION") val scale = webView.scale
        webView.evaluateJavascript(
            "((x,y,dx,dy)=>{let el=document.elementFromPoint(x,y);while(el&&el!==document.body&&el!==document.documentElement){" +
                "const s=getComputedStyle(el);if((/(auto|scroll)/.test(s.overflowY)&&el.scrollHeight>el.clientHeight+4&&dy)||" +
                "(/(auto|scroll)/.test(s.overflowX)&&el.scrollWidth>el.clientWidth+4&&dx)){el.scrollBy({left:dx,top:dy,behavior:'smooth'});return}" +
                "el=el.parentElement}window.scrollBy({left:dx,top:dy,behavior:'smooth'})})" +
                "(${cursor.cx / scale},${cursor.cy / scale},${dx / scale},${dy / scale})", null)
    }

    // ------------------------------------------------------------------ 手机遥控

    /** 由手机触控板临时打开的光标：停手几秒自动收起，按方向键也会收起 */
    private var remoteCursor = false
    private val hideRemoteCursor = Runnable { if (remoteCursor) { remoteCursor = false; cursor.active = false } }
    private var lastState = ""

    override fun onClientConnected(client: RemoteServer.Client) = runOnUiThread {
        lastState = "" // 让新连上的手机立刻收到一份状态
        pollState()
    }

    override fun onRemoteMessage(msg: JSONObject, client: RemoteServer.Client) = runOnUiThread {
        if (!::webView.isInitialized) return@runOnUiThread
        when (msg.optString("t")) {
            "key" -> remoteKey(msg.optString("k"), msg.optInt("r"))
            "move" -> remoteMove(msg.optDouble("dx", 0.0).toFloat(), msg.optDouble("dy", 0.0).toFloat())
            "tap" -> { remoteMove(0f, 0f); tap(cursor.cx, cursor.cy) }
            "scroll" -> {
                val d = resources.displayMetrics.density
                if (!cursor.active) cursor.center()
                scrollAtCursor(msg.optDouble("dx", 0.0).toFloat() * d, msg.optDouble("dy", 0.0).toFloat() * d)
            }
            "text" -> insertText(msg.optString("s"), client)
            "search" -> search(Sites.byId(msg.optString("site")) ?: Sites.forUrl(webView.url) ?: Sites.bilibili, msg.optString("s"))
            "open" -> openLink(msg.optString("s"), client)
            "seek" -> webView.evaluateJavascript(
                "(t=>{const v=[...document.querySelectorAll('video')].find(x=>x.duration>0);if(v)v.currentTime=t})(${msg.optDouble("to", 0.0)})", null)
            "menu" -> menuSections().getOrNull(msg.optInt("s"))?.items?.getOrNull(msg.optInt("i"))?.let {
                if (menu.isOpen) closeMenu()
                it.action()
            }
        }
        handler.postDelayed({ pollState() }, 300)
    }

    private fun remoteKey(k: String, repeat: Int) {
        val code = when (k) {
            "up" -> KeyEvent.KEYCODE_DPAD_UP
            "down" -> KeyEvent.KEYCODE_DPAD_DOWN
            "left" -> KeyEvent.KEYCODE_DPAD_LEFT
            "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
            "ok" -> KeyEvent.KEYCODE_DPAD_CENTER
            "back" -> KeyEvent.KEYCODE_BACK
            "menu" -> KeyEvent.KEYCODE_MENU
            "playpause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "rew" -> KeyEvent.KEYCODE_MEDIA_REWIND
            "ff" -> KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
            "home" -> { if (menu.isOpen) closeMenu(); goHome(); return }
            else -> return
        }
        // 手机方向键是用来走焦点的，不该去推触控板留下的光标
        if (remoteCursor) hideRemoteCursor.run()
        val now = SystemClock.uptimeMillis()
        dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, repeat))
        dispatchKeyEvent(KeyEvent(now, now + 30, KeyEvent.ACTION_UP, code, 0))
    }

    /** 手机触控板移动光标；参数是手机上的 CSS 像素（已在手机端做过加速） */
    private fun remoteMove(dx: Float, dy: Float) {
        if (!cursor.active) {
            cursor.active = true
            cursor.center()
            remoteCursor = true
        }
        val d = resources.displayMetrics.density
        if (cursor.move(dx * d, dy * d)) scrollAtCursor(dx * d * 4, dy * d * 4)
        hover()
        if (remoteCursor) {
            handler.removeCallbacks(hideRemoteCursor)
            handler.postDelayed(hideRemoteCursor, 5000)
        }
    }

    /** 把手机上打的字填进网页当前的输入框（中文也行，不经过电视输入法） */
    private fun insertText(s: String, client: RemoteServer.Client) {
        if (s.isEmpty()) return
        webView.evaluateJavascript(
            "(s=>{const el=document.activeElement;if(!el||!(el.isContentEditable||/^(INPUT|TEXTAREA)$/.test(el.tagName)))return false;" +
                "el.focus();if(!document.execCommand('insertText',false,s)){el.value+=s;el.dispatchEvent(new Event('input',{bubbles:true}))}return true})" +
                "(${JSONObject.quote(s)})") {
            if (it != "true") client.send(toast("电视上没有选中的输入框，可以直接点「搜索」"))
        }
    }

    /** 手机分享过来的链接 / BV 号：只打开已适配的网站 */
    private fun openLink(text: String, client: RemoteServer.Client) {
        val url = Regex("https?://[^\\s]+").find(text)?.value
        val bv = Regex("BV[0-9A-Za-z]{10}").find(text)?.value
        val target = when {
            url != null && (Sites.forUrl(url) == Sites.youtube || Sites.forUrl(url) == Sites.youtubeMusic && remoteFirst) ||
                url != null && Uri.parse(url).host == "youtu.be" -> {
                val u = Uri.parse(url)
                val id = when {
                    u.host == "youtu.be" -> u.pathSegments.firstOrNull()
                    u.pathSegments.firstOrNull() in setOf("shorts", "live", "embed") -> u.pathSegments.getOrNull(1)
                    else -> u.getQueryParameter("v")
                }
                when {
                    id == null -> null
                    remoteFirst -> "https://www.youtube.com/tv#/watch?v=$id"
                    else -> "https://m.youtube.com/watch?v=$id"
                }
            }
            url != null && Sites.forUrl(url) != null -> url
            bv != null -> "https://www.bilibili.com/video/$bv"
            else -> null
        }
        if (target == null) { client.send(toast("暂时只支持 YouTube、YouTube Music 和哔哩哔哩的链接")); return }
        if (menu.isOpen) closeMenu()
        openUrl(target)
    }

    private fun toast(s: String) = JSONObject().put("t", "toast").put("s", s).toString()

    /** 每秒把当前网站、标题、播放进度推给手机；没有手机连着就不跑 */
    private val pollRunnable = Runnable { pollState() }
    private fun pollState() {
        handler.removeCallbacks(pollRunnable)
        if (!::remote.isInitialized || remote.clientCount == 0) return
        handler.postDelayed(pollRunnable, 1000)
        webView.evaluateJavascript(
            "(()=>{const v=[...document.querySelectorAll('video')].find(x=>x.duration>0);" +
                "return JSON.stringify({title:document.title,cur:v?v.currentTime:0,dur:v&&isFinite(v.duration)?v.duration:0,paused:v?v.paused:true})})()") { raw ->
            val page = try { JSONObject(JSONTokener(raw).nextValue() as String) } catch (_: Exception) { JSONObject() }
            val url = webView.url
            val menuJson = JSONArray(menuSections().map { sec ->
                JSONObject().put("title", sec.title).put("items", JSONArray(sec.items.map { it.label }))
            })
            val state = JSONObject()
                .put("t", "state")
                .put("site", if (Sites.isHome(url)) "home" else Sites.forUrl(url)?.id ?: "")
                .put("title", if (Sites.isHome(url)) "" else page.optString("title"))
                .put("cur", page.optDouble("cur", 0.0).toInt())
                .put("dur", page.optDouble("dur", 0.0).toInt())
                .put("paused", page.optBoolean("paused", true))
                .put("menu", menuJson)
                .toString()
            if (state != lastState) {
                lastState = state
                remote.broadcast(state)
            }
        }
    }

    private fun showRemoteQr() {
        val url = remote.url
        if (url == null) { Toast.makeText(this, "电视没有连上局域网", Toast.LENGTH_SHORT).show(); return }
        val d = resources.displayMetrics.density
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            setPadding((24 * d).toInt(), (24 * d).toInt(), (24 * d).toInt(), (16 * d).toInt())
            addView(ImageView(this@MainActivity).apply { setImageBitmap(Qr.bitmap(url)) },
                LinearLayout.LayoutParams((220 * d).toInt(), (220 * d).toInt()))
            addView(TextView(this@MainActivity).apply {
                text = "手机和电视连同一个 Wi-Fi，扫码或在浏览器打开\n$url"
                gravity = android.view.Gravity.CENTER
                setPadding(0, (14 * d).toInt(), 0, 0)
                textSize = 16f
            })
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("手机遥控")
            .setView(view)
            .setPositiveButton("好", null)
            .setOnDismissListener { webView.requestFocus() }
            .show()
    }

    // ------------------------------------------------------------------ JS 桥

    private inner class Bridge {
        @JavascriptInterface
        fun setPlaying(playing: Boolean) = runOnUiThread {
            if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        @JavascriptInterface
        fun exitApp() = runOnUiThread { finish() }

        /** 首页打开某个网站 */
        @JavascriptInterface
        fun open(id: String) = runOnUiThread { Sites.byId(id)?.let(::openSite) }

        /** spatial.js 按确认时用真实触摸点击元素中心；参数是 CSS 像素 */
        /** 首页显示手机遥控地址和二维码：{"url": ..., "qr": "data:image/png;base64,..."} */
        /** 首页的「遥控优先」开关 */
        @JavascriptInterface
        fun remoteFirst(): Boolean = remoteFirst

        @JavascriptInterface
        fun setRemoteFirst(on: Boolean) = runOnUiThread { this@MainActivity.remoteFirst = on }

        @JavascriptInterface
        fun remoteInfo(): String {
            val url = remote.url ?: return "{}"
            return JSONObject().put("url", url).put("qr", Qr.dataUrl(url)).toString()
        }

        @JavascriptInterface
        fun tap(cssX: Float, cssY: Float) = runOnUiThread {
            @Suppress("DEPRECATION") val scale = webView.scale
            this@MainActivity.tap(cssX * scale, cssY * scale)
        }
    }

    /** 飞鼠模式的光标，画在 WebView 上面，不拦截任何输入。 */
    private class CursorView(context: Context) : View(context) {
        var active = false
            set(value) { field = value; visibility = if (value) VISIBLE else GONE; invalidate() }
        var cx = 0f; private set
        var cy = 0f; private set
        private val r = context.resources.displayMetrics.density * 11f
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC000000.toInt(); style = Paint.Style.STROKE; strokeWidth = r * 0.35f
        }
        private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x44FFFFFF }

        init { isFocusable = false; isClickable = false; visibility = GONE }

        // 不用时 GONE，不在视频上面多叠一层；尺寸取父布局的（GONE 时自己的宽高可能还是 0）
        private val w get() = (parent as View).width.toFloat()
        private val h get() = (parent as View).height.toFloat()

        fun center() { cx = w / 2f; cy = h / 2f; invalidate() }

        /** 移动光标；返回 true 表示已经顶到边缘还在往外推 */
        fun move(dx: Float, dy: Float): Boolean {
            val nx = (cx + dx).coerceIn(0f, w - 1f)
            val ny = (cy + dy).coerceIn(0f, h - 1f)
            val overflow = (dx != 0f && nx == cx) || (dy != 0f && ny == cy)
            cx = nx; cy = ny
            invalidate()
            return overflow
        }

        override fun onDraw(canvas: Canvas) {
            if (!active) return
            canvas.drawCircle(cx, cy, r * 1.9f, halo)
            canvas.drawCircle(cx, cy, r, fill)
            canvas.drawCircle(cx, cy, r, edge)
        }
    }

    // ------------------------------------------------------------------ 生命周期 / 全屏

    @Suppress("DEPRECATION")
    private fun enterImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enterImmersive()
            if (::webView.isInitialized) webView.requestFocus()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) {
            webView.onResume()
            webView.resumeTimers()
            webView.requestFocus()
        }
    }

    override fun onPause() {
        if (::webView.isInitialized) {
            webView.onPause() // 暂停视频解码，切回桌面不在后台继续播
        }
        super.onPause()
    }

    override fun onStop() {
        if (::webView.isInitialized) webView.pauseTimers()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::webView.isInitialized) webView.saveState(outState)
    }

    override fun onDestroy() {
        if (::remote.isInitialized) remote.stop()
        handler.removeCallbacksAndMessages(null)
        if (::webView.isInitialized) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        super.onDestroy()
    }
}
