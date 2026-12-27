package com.argoagentic.hex.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.argoagentic.hex.R
import com.argoagentic.hex.useInter
import kotlin.math.roundToInt

/** The keyboard's text correction card: checks the selected text and offers the corrected variant with "Insert text". */
internal class TextFixPanel(context: Context, private val ime: HexKeyboard, private val close: () -> Unit) : ScrollView(context) {
    private val density = resources.displayMetrics.density
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val changed = Color.rgb(200, 230, 201)
    private fun dp(n: Int) = (n * density).roundToInt()
    private fun s(id: Int) = context.getString(id)
    private fun color(id: Int) = context.getColor(id)

    init {
        addView(body)
        isFillViewport = true
    }

    private fun reset() {
        body.removeAllViews()
        scrollTo(0, 0)
    }

    private fun add(view: android.view.View, top: Int = 4) {
        body.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    }

    private fun text(value: CharSequence, size: Float, weight: Int, colorId: Int) = TextView(context).apply {
        text = value; setTextSize(TypedValue.COMPLEX_UNIT_DIP, size); useInter(weight)
        includeFontPadding = false; setTextColor(color(colorId)); setLineSpacing(0f, 1.05f)
    }

    private fun button(label: String, primary: Boolean, action: () -> Unit) = TextView(context).apply {
        text = label; useInter(500); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f); includeFontPadding = false
        gravity = Gravity.CENTER; minHeight = dp(44); setPadding(dp(12), 0, dp(12), 0); isFocusable = true
        setTextColor(color(if (primary) R.color.key else R.color.ink))
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat(); setColor(color(if (primary) R.color.ink else R.color.key))
        }
        setOnClickListener { action() }
    }

    private fun card(content: CharSequence) = TextView(context).apply {
        text = content; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f); useInter(450); includeFontPadding = false
        setTextColor(color(R.color.ink)); setLineSpacing(0f, 1.05f); setPadding(dp(10), dp(7), dp(10), dp(7))
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(color(R.color.key)) }
        setText(text, TextView.BufferType.SPANNABLE)
    }

    private fun title() {
        add(text(s(R.string.text_fix_title), 16f, 600, R.color.ink), 0)
    }

    private fun actionRow(first: TextView, second: TextView) {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(first, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(10) })
        row.addView(second, LinearLayout.LayoutParams(0, dp(44), 1f))
        add(row, 6)
    }

    fun showChecking() {
        reset(); title()
        add(text(s(R.string.text_fix_correcting), 15f, 450, R.color.quiet))
    }

    fun showReview(original: String, corrected: String) {
        reset(); title()
        add(text(s(R.string.text_fix_original), 12f, 600, R.color.quiet), 6)
        add(card(original))
        add(text(s(R.string.text_fix_corrected), 12f, 600, R.color.quiet), 6)
        add(card(highlight(original, corrected)))
        actionRow(
            button(s(R.string.text_fix_cancel), false) { close() },
            button(s(R.string.text_fix_insert), true) { ime.applyTextFix(original, corrected) },
        )
    }

    fun showNoChanges() {
        reset(); title()
        add(text(s(R.string.text_fix_no_changes), 15f, 450, R.color.ink))
        add(button(s(R.string.text_fix_done), true) { close() }, 8)
    }

    fun showNeedDownload(language: com.argoagentic.hex.textfix.FixLanguage, onDownload: () -> Unit) {
        reset(); title()
        val detail = context.getString(
            if (language == com.argoagentic.hex.textfix.FixLanguage.Russian) R.string.text_fix_model_ru_detail else R.string.text_fix_model_en_detail,
            com.argoagentic.hex.textfix.TextFixStore.megabytes(language),
        )
        add(text(detail, 14f, 450, R.color.quiet))
        add(button(s(R.string.text_fix_download), true) { onDownload() }, 8)
        add(button(s(R.string.text_fix_cancel), false) { close() })
    }

    fun showDownloading(percent: Int) {
        reset(); title()
        add(text(context.getString(R.string.text_fix_downloading, percent), 15f, 450, R.color.quiet))
    }

    fun showError(message: String, retry: () -> Unit) {
        reset(); title()
        add(text(message, 15f, 450, R.color.ink))
        add(button(s(R.string.text_fix_retry), true) { retry() }, 8)
        add(button(s(R.string.text_fix_cancel), false) { close() })
    }

    /** The corrected text with the changed words highlighted, as the word-level diff between the two texts. */
    private fun highlight(original: String, corrected: String): CharSequence {
        val words = Regex("\\S+")
        val o = words.findAll(original).map { it.value }.toList()
        val found = words.findAll(corrected).toList()
        val c = found.map { it.value }
        var prefix = 0
        while (prefix < minOf(o.size, c.size) && o[prefix] == c[prefix]) prefix++
        var suffix = 0
        while (suffix < minOf(o.size, c.size) - prefix && o[o.size - 1 - suffix] == c[c.size - 1 - suffix]) suffix++
        val end = c.size - suffix
        val result = SpannableStringBuilder(corrected)
        if (prefix < end && end <= found.size) {
            val start = found[prefix].range.first
            val stop = (found[end - 1].range.last + 1).coerceAtMost(result.length)
            if (start < stop) result.setSpan(BackgroundColorSpan(changed), start, stop, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return result
    }
}
