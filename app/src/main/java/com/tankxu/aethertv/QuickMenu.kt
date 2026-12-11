package com.tankxu.aethertv

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** 菜单键呼出的左侧抽屉：当前网站的常用入口 + 通用操作，遥控器上下选、确认执行。 */
class QuickMenu(context: Context) : LinearLayout(context) {

    data class Item(val label: String, val action: () -> Unit)
    data class Section(val title: String, val items: List<Item>)

    private val dp = context.resources.displayMetrics.density
    private val list = LinearLayout(context).apply { orientation = VERTICAL }
    var isOpen = false
        private set

    init {
        orientation = VERTICAL
        visibility = GONE
        background = ColorDrawable(0xF2121419.toInt())
        setPadding(px(20), px(28), px(20), px(28))
        addView(ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private fun px(v: Int) = (v * dp).toInt()

    fun open(sections: List<Section>) {
        list.removeAllViews()
        var first: View? = null
        for (section in sections) {
            list.addView(TextView(context).apply {
                text = section.title
                setTextColor(0xFF8A90A0.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                letterSpacing = 0.08f
                setPadding(px(14), px(if (list.childCount == 0) 0 else 18), px(14), px(6))
            })
            for (item in section.items) {
                val row = itemView(item)
                list.addView(row)
                if (first == null) first = row
            }
        }
        isOpen = true
        visibility = VISIBLE
        translationX = -width.toFloat().coerceAtLeast(px(320).toFloat())
        animate().translationX(0f).setDuration(160).start()
        first?.requestFocus()
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        animate().translationX(-width.toFloat()).setDuration(140).withEndAction { visibility = GONE }.start()
    }

    private fun itemView(item: Item) = TextView(context).apply {
        text = item.label
        isFocusable = true
        isClickable = true
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(14), px(10), px(14), px(10))
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(Color.BLACK, 0xFFF2F3F5.toInt()),
        ))
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                cornerRadius = 10 * dp
                setColor(Color.WHITE)
            })
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
        setOnClickListener {
            close()
            item.action()
        }
    }
}
