package com.pocketflow.dictation

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import kotlin.math.roundToInt

internal class TypingPad(
    context: Context,
    private val insert: (String) -> Boolean,
    private val erase: () -> Unit,
) : LinearLayout(context) {
    private var shifted = false
    private var symbols = false
    private val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    private val ink = if (dark) 0xffe9f4df.toInt() else 0xff193620.toInt()
    private val keyColor = if (dark) 0xff304531.toInt() else 0xfff7f1d7.toInt()
    private val optionColor = if (dark) 0xff506444.toInt() else 0xffe9edcb.toInt()

    init {
        orientation = VERTICAL
        setBackgroundColor(if (dark) 0xff142318.toInt() else 0xfffff9e8.toInt())
        setPadding(dp(2), 0, dp(2), dp(4))
        render()
    }

    fun resetKeys() {
        if (!shifted && !symbols) return
        shifted = false
        symbols = false
        render()
    }

    private fun render() {
        removeAllViews()
        if (symbols) {
            row { characters("1234567890") }
            row { characters("@#£%&-+()") }
            row {
                characters("/!?\u0027\"\u003a;")
                key("⌫", "Backspace", weight = 1.5f, option = true, click = erase)
            }
        } else {
            row { characters("qwertyuiop") }
            row { characters("asdfghjkl") }
            row {
                key(if (shifted) "⬆" else "⇧", "Shift", weight = 1.5f, option = true,
                    selected = shifted) {
                    shifted = !shifted
                    render()
                }
                characters("zxcvbnm")
                key("⌫", "Backspace", weight = 1.5f, option = true, click = erase)
            }
        }
        row {
            key(if (symbols) "ABC" else "?123", "Letters and symbols", weight = 1.5f, option = true) {
                symbols = !symbols
                shifted = false
                render()
            }
            key(",", "Comma") { insert(",") }
            key("Space", "Space", weight = 5f) { insert(" ") }
            key(".", "Period") { insert(".") }
        }
    }

    private fun row(content: LinearLayout.() -> Unit) {
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            content()
        })
    }

    private fun LinearLayout.characters(chars: String) {
        for (char in chars) {
            val label = (if (shifted) char.uppercaseChar() else char).toString()
            key(label, label) {
                if (insert(label) && shifted) {
                    shifted = false
                    render()
                }
            }
        }
    }

    private fun LinearLayout.key(
        label: String,
        description: String,
        weight: Float = 1f,
        option: Boolean = false,
        selected: Boolean = false,
        click: () -> Unit,
    ) {
        val fill = if (option) optionColor else keyColor
        val face = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(7).toFloat()
        }
        addView(Button(context).apply {
            text = label
            contentDescription = description
            isSelected = selected
            textSize = if (option) 14f else 17f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(0, 0, 0, 0)
            setTextColor(ink)
            background = RippleDrawable(ColorStateList.valueOf(if (dark) 0x36ffffff else 0x22000000), face, null)
            setOnClickListener { click() }
        }, LayoutParams(0, dp(44), weight).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
