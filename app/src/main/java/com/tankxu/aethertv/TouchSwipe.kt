package com.tankxu.aethertv

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.webkit.WebView
import kotlin.math.abs
import kotlin.math.min

/**
 * YouTube 电视界面（youtube.com/tv）只认方向键，手指在上面滑不动。
 * 这里在电视界面上接管单指滑动：按滑过的距离连发方向键，像拖着内容走（手指往左滑 = 往右翻）；
 * 松手时按速度再补几下，甩一下能翻得远一点。轻点不拦，照常交给网页当点击。
 */
class TouchSwipe(
    private val webView: WebView,
    /** 当前页面是否需要把滑动转成方向键 */
    private val enabledFor: (String?) -> Boolean,
) : View.OnTouchListener {

    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(webView.context).scaledTouchSlop.toFloat()
    private var tracker: VelocityTracker? = null

    private var active = false      // 这一次触摸归我们管（在电视界面上、单指）
    private var swiping = false     // 已经超过 slop，确定是滑动
    private var horizontal = false
    private var startX = 0f
    private var startY = 0f
    private var anchor = 0f         // 上一次发键时手指在滑动轴上的位置
    private val pending = ArrayDeque<Int>()

    /** 每发一个方向键需要滑过的距离：大约一张卡片宽 / 一行高 */
    private val stepX get() = webView.width / 6f
    private val stepY get() = webView.height / 4.5f

    override fun onTouch(v: View, ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                active = enabledFor(webView.url)
                swiping = false
                if (!active) return false
                startX = ev.x; startY = ev.y
                tracker?.recycle()
                tracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                return false // 按下照常给网页，轻点才能变成点击
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 多指不处理：已经在滑就吞掉，否则放手给网页
                if (!swiping) active = false
                return swiping
            }
        }
        if (!active) return false
        tracker?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!swiping) {
                    val dx = ev.x - startX
                    val dy = ev.y - startY
                    if (abs(dx) < slop && abs(dy) < slop) return false
                    swiping = true
                    horizontal = abs(dx) > abs(dy)
                    anchor = if (horizontal) startX else startY
                    cancelInWebView(ev)
                }
                val pos = if (horizontal) ev.x else ev.y
                val step = if (horizontal) stepX else stepY
                while (abs(pos - anchor) >= step) {
                    val forward = pos < anchor // 手指往左 / 往上 = 往右 / 往下翻
                    queue(key(forward), 1)
                    anchor += if (forward) -step else step
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (swiping) {
                    tracker?.computeCurrentVelocity(1000)
                    val vel = (if (horizontal) tracker?.xVelocity else tracker?.yVelocity) ?: 0f
                    val step = if (horizontal) stepX else stepY
                    // 甩得快：每秒滑过 3 格以上开始补，最多补 8 下
                    val extra = min(((abs(vel) / step) / 3f).toInt(), 8)
                    if (extra > 0) queue(key(vel < 0), extra)
                }
                finish()
                return swiping.also { swiping = false }
            }
            MotionEvent.ACTION_CANCEL -> {
                finish()
                return swiping.also { swiping = false }
            }
        }
        return swiping
    }

    private fun finish() {
        active = false
        tracker?.recycle()
        tracker = null
    }

    private fun key(forward: Boolean) = when {
        horizontal && forward -> KeyEvent.KEYCODE_DPAD_RIGHT
        horizontal -> KeyEvent.KEYCODE_DPAD_LEFT
        forward -> KeyEvent.KEYCODE_DPAD_DOWN
        else -> KeyEvent.KEYCODE_DPAD_UP
    }

    /** 网页已经收到了按下，确定是滑动后补一个取消，免得松手时被当成点击 */
    private fun cancelInWebView(ev: MotionEvent) {
        val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
        webView.onTouchEvent(cancel)
        cancel.recycle()
    }

    /** 方向键排队发，间隔一点，网页的焦点动画跟得上 */
    private fun queue(code: Int, count: Int) {
        val idle = pending.isEmpty()
        repeat(count) { pending.addLast(code) }
        if (idle) handler.post(drain)
    }

    private val drain = object : Runnable {
        override fun run() {
            val code = pending.removeFirstOrNull() ?: return
            if (!webView.hasFocus()) webView.requestFocus()
            val now = SystemClock.uptimeMillis()
            webView.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
            webView.dispatchKeyEvent(KeyEvent(now, now + 10, KeyEvent.ACTION_UP, code, 0))
            if (pending.isNotEmpty()) handler.postDelayed(this, 70)
        }
    }

    /** 换页面时清掉还没发完的键 */
    fun reset() {
        pending.clear()
        handler.removeCallbacks(drain)
    }
}
