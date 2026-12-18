package ai.personalai.app.ui

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import androidx.core.content.ContextCompat
import ai.personalai.app.R

/**
 * Pragmatic Markdown → CharSequence renderer for chat bubbles.
 * Handles what the assistant actually emits: fenced/inline code, bold,
 * italic, links, headings, lists, blockquotes and horizontal rules.
 *
 * In-place marker removal is processed match-by-match back-to-front so
 * earlier offsets stay valid.
 */
object Markdown {

    private var appCtx: Context? = null

    fun init(context: Context) {
        appCtx = context.applicationContext
    }

    private fun ctx(): Context =
        appCtx ?: throw IllegalStateException("Markdown.init not called")

    private fun color(id: Int): Int = ContextCompat.getColor(ctx(), id)

    fun render(src: String): CharSequence {
        var text = src.replace("\r\n", "\n")

        // 1) Extract fenced code blocks → placeholders.
        val codeBlocks = mutableListOf<String>()
        text = Regex("```[\\w+-]*\\n?([\\s\\S]*?)```").replace(text) { m ->
            codeBlocks.add(m.groupValues[1].trimEnd('\n'))
            "\u0000CB${codeBlocks.size - 1}\u0000"
        }

        val sb = SpannableStringBuilder(text)

        // 2) Links: "[label](url)" → label with URLSpan.
        reverseMatches(sb, Regex("\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)")) { m, s ->
            val label = m.groupValues[1]
            val url = m.groupValues[2]
            val start = m.range.first
            s.replace(m.range.first, m.range.last + 1, label)
            val end = start + label.length
            s.setSpan(URLSpan(url), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.setSpan(
                ForegroundColorSpan(color(R.color.accent_light)),
                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }

        // 3) Bold ***x*** then **x**.
        reverseMatches(sb, Regex("\\*\\*\\*([^*]+)\\*\\*\\*")) { m, s ->
            val inner = m.groupValues[1]
            val start = m.range.first
            s.replace(m.range.last + 1, m.range.last + 1, "***")
            s.replace(start, start + 3, "")
            val end = start + inner.length
            s.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        reverseMatches(sb, Regex("\\*\\*([^*\\n]+)\\*\\*")) { m, s ->
            val inner = m.groupValues[1]
            val start = m.range.first
            s.replace(m.range.last + 1 - 2, m.range.last + 1, "")
            s.replace(start, start + 2, "")
            val end = start + inner.length
            s.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        // 4) Italic *x* (lead guard so "**" pairs never re-match here).
        reverseMatches(sb, Regex("(^|[\\s(])\\*([^*\\n]+)\\*")) { m, s ->
            val lead = m.groupValues[1]
            val inner = m.groupValues[2]
            val star = m.range.first + lead.length
            s.replace(star + 1 + inner.length, star + 1 + inner.length + 1, "")
            s.replace(star, star + 1, "")
            val end = star + inner.length
            s.setSpan(StyleSpan(Typeface.ITALIC), star, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        // 5) Inline code `x`.
        reverseMatches(sb, Regex("`([^`\\n]+)`")) { m, s ->
            val inner = m.groupValues[1]
            val start = m.range.first
            s.replace(m.range.last + 1, m.range.last + 1, "")
            s.replace(start, start + 1, "")
            val end = start + inner.length
            s.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.setSpan(
                ForegroundColorSpan(color(R.color.accent_light)),
                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }

        // 6) Line-based formatting: headings, lists, quotes, hr.
        val lined = lineFormat(sb)

        // 7) Restore code blocks with mono + tint spans.
        val final = SpannableStringBuilder(lined)
        val matches = Regex("\u0000CB(\\d+)\u0000").findAll(final).toList().asReversed()
        for (m in matches) {
            val code = codeBlocks.getOrElse(m.groupValues[1].toInt()) { "" }
            val start = m.range.first
            val end = m.range.last + 1
            final.replace(start, end, code)
            val spanEnd = start + code.length
            final.setSpan(TypefaceSpan("monospace"), start, spanEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            final.setSpan(
                ForegroundColorSpan(color(R.color.accent_light)),
                start, spanEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            final.setSpan(
                BackgroundColorSpan(color(R.color.card)),
                start, spanEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        return final
    }

    /** Apply fn to every match, back-to-front (keeps earlier offsets valid). */
    private fun reverseMatches(
        sb: SpannableStringBuilder,
        regex: Regex,
        fn: (MatchResult, SpannableStringBuilder) -> Unit,
    ) {
        val matches = regex.findAll(sb).toList().asReversed()
        for (m in matches) {
            try {
                fn(m, sb)
            } catch (e: Exception) {
                // Skip a malformed match rather than crash the bubble.
            }
        }
    }

    private fun lineFormat(text: CharSequence): CharSequence {
        val lines = text.split('\n')
        val out = SpannableStringBuilder()
        var listMode = false
        for (raw in lines) {
            val lineStart = out.length
            val trimmed = raw.trim()
            val heading = Regex("^(#{1,6})\\s+(.*)$").find(raw)
            val bullet = Regex("^\\s*[-*+]\\s+(.*)$").find(raw)
            val quote = raw.startsWith(">")

            when {
                trimmed == "---" || trimmed == "***" -> {
                    out.append("────────────────")
                    out.append("\n")
                    listMode = false
                }
                heading != null -> {
                    if (out.isNotEmpty()) out.append("\n")
                    val level = heading.groupValues[1].length
                    val content = heading.groupValues[2]
                    out.append(content)
                    val end = out.length
                    val size = when {
                        level == 1 -> 21f
                        level == 2 -> 18f
                        else -> 16f
                    }
                    out.setSpan(
                        AbsoluteSizeSpan((size * ctx().resources.displayMetrics.scaledDensity).toInt()),
                        lineStart, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    out.setSpan(
                        StyleSpan(Typeface.BOLD),
                        lineStart, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    out.append("\n")
                    listMode = false
                }
                bullet != null -> {
                    if (!listMode && out.isNotEmpty()) out.append("\n")
                    listMode = true
                    out.append("•  ")
                    out.append(bullet.groupValues[1])
                    out.append("\n")
                }
                quote -> {
                    listMode = false
                    out.append("▎")
                    out.append(raw.trimStart('>', ' '))
                    out.setSpan(
                        ForegroundColorSpan(color(R.color.muted)),
                        lineStart, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    out.append("\n")
                }
                raw.isBlank() -> {
                    if (out.isNotEmpty() && out[out.length - 1] != '\n') out.append("\n")
                    listMode = false
                }
                else -> {
                    listMode = false
                    out.append(raw)
                    out.append("\n")
                }
            }
        }
        while (out.isNotEmpty() && out[out.length - 1] == '\n') {
            out.delete(out.length - 1, out.length)
        }
        return out
    }
}
