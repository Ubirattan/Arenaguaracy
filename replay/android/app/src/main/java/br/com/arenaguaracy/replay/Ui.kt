package br.com.arenaguaracy.replay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Pequenos construtores de tela (sem XML), com cores da Arena Guaracy. */
object Ui {
    const val NAVY = 0xFF0B2545.toInt()
    const val GREEN = 0xFF12B76A.toInt()
    const val LIGHT = 0xFFEEF3FA.toInt()

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun column(c: Context) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(c, 24), dp(c, 20), dp(c, 24), dp(c, 20))
    }

    fun title(c: Context, t: String) = TextView(c).apply {
        text = t; setTextColor(Color.WHITE); textSize = 26f; typeface = Typeface.DEFAULT_BOLD
    }

    fun label(c: Context, t: String, size: Float = 16f, color: Int = LIGHT) = TextView(c).apply {
        text = t; setTextColor(color); textSize = size; setPadding(0, dp(c, 6), 0, dp(c, 2))
    }

    fun button(c: Context, t: String, primary: Boolean = true, onClick: () -> Unit) = Button(c).apply {
        text = t; isAllCaps = false; textSize = 16f
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(c, 10).toFloat()
            setColor(if (primary) GREEN else 0xFF1F4078.toInt())
            setStroke(dp(c, 3), Color.TRANSPARENT)
        }
        // destaque de foco para o controle remoto
        setOnFocusChangeListener { v, f -> (v.background as GradientDrawable).setStroke(dp(c, 3), if (f) Color.WHITE else Color.TRANSPARENT) }
        isFocusable = true
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, dp(c, 6), dp(c, 10), dp(c, 6)) }
    }

    fun input(c: Context, value: String, hint: String, password: Boolean = false) = EditText(c).apply {
        setText(value); this.hint = hint; setSingleLine()
        setTextColor(Color.WHITE); setHintTextColor(0x88FFFFFF.toInt())
        inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
    }

    fun row(c: Context, vararg views: View) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it) }
    }
}
