package io.github.whudsontosh.ava.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AColor
import android.graphics.Typeface
import android.text.method.LinkMovementMethod
import android.util.TypedValue
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import io.github.whudsontosh.ava.AvaApp
import io.github.whudsontosh.ava.R
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.latex.JLatexMathPlugin
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.inlineparser.MarkwonInlineParserPlugin
import kotlinx.serialization.json.JsonElement

/** Markdown with maths ($…$ and $$…$$) and tables, drawn natively. */
object Md {
    private var markwon: Markwon? = null
    private var mathColor = 0

    fun get(ctx: Context, color: Int): Markwon {
        markwon?.let { if (mathColor == color) return it }
        val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, ctx.resources.displayMetrics)
        mathColor = color
        return Markwon.builder(ctx)
            .usePlugin(MarkwonInlineParserPlugin.create())
            .usePlugin(JLatexMathPlugin.create(px) { b -> b.inlinesEnabled(true); b.theme().textColor(color) })
            .usePlugin(TablePlugin.create(ctx))
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureTheme(builder: MarkwonTheme.Builder) {
                    builder.linkColor(C.cyan.toArgb()).codeBackgroundColor(0xFF0A1A1C.toInt()).codeTextColor(C.inkHi.toArgb())
                        .blockQuoteColor(C.lineHi.toArgb()).headingBreakHeight(0).thematicBreakColor(C.line.toArgb())
                        .bulletWidth(10).blockMargin(36)
                }
            })
            .build().also { markwon = it }
    }

    private val single = Regex("(?<![\\\\$])\\$(?!\\$)([^$\\n]+?)(?<![\\\\$])\\$(?!\\$)")
    /** Markwon's maths uses $$…$$ for both; single-dollar maths (what Ava writes inline) becomes that. */
    fun prepare(md: String): String = single.replace(md) { "\$\$${it.groupValues[1]}\$\$" }
}

@Composable fun Markdown(text: String, modifier: Modifier = Modifier, color: androidx.compose.ui.graphics.Color = C.ink, sizeSp: Float = 15f) {
    AndroidView(
        factory = { ctx ->
            TextView(ctx).apply {
                setTextColor(color.toArgb()); setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
                typeface = ResourcesCompat.getFont(ctx, R.font.body) ?: Typeface.DEFAULT
                setLineSpacing(0f, 1.25f)
                movementMethod = LinkMovementMethod.getInstance()
                setTextIsSelectable(true)
                setLinkTextColor(C.cyan.toArgb())
            }
        },
        update = { tv ->
            if (tv.tag != text) { tv.tag = text; Md.get(tv.context, color.toArgb()).setMarkdown(tv, Md.prepare(text)) }
        },
        modifier = modifier,
    )
}

/** One of Ava's visuals (chart, mind map, diagram…), drawn by the PC's own visuals code in a small web view. */
@SuppressLint("SetJavaScriptEnabled")
@Composable fun VisualCard(visual: JsonElement, modifier: Modifier = Modifier) {
    var h by remember { mutableIntStateOf(220) }
    val base = AvaApp.app.prefs.base
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(AColor.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                isVerticalScrollBarEnabled = false
                addJavascriptInterface(object {
                    @JavascriptInterface fun height(px: Int) { post { if (px in 40..4000 && px != h) h = px } }
                }, "AvaNative")
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        val css = (view.width / resources.displayMetrics.density).toInt().coerceAtLeast(240)
                        view.evaluateJavascript("window.showVisual(${visual}, $css)", null)
                    }
                    // Links in a visual open nothing inside the card.
                    override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) = true
                }
                loadUrl("$base/ui/visual.html")
            }
        },
        modifier = modifier.fillMaxWidth().height(h.dp).border(1.dp, C.line).padding(6.dp),
    )
}
