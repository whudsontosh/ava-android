package io.github.whudsontosh.ava.notes

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.Build
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.floor

/** Draws pages exactly like the web app (src/renderer/notes.ts paintPage/drawStroke), in page units (1000 × 1414). */
object Ink {
    private val fill = Paint()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 22f }

    fun color(hex: String, fallback: Int = Color.BLACK): Int = try { Color.parseColor(hex) } catch (_: Exception) { fallback }
    fun inkColor(c: String, dark: Boolean): Int = if (dark && c.equals(PEN_INK, true)) Color.parseColor("#eaf2f0") else color(c)

    fun paper(cv: Canvas, n: Note, forAva: Boolean) {
        fill.color = if (n.dark) Color.parseColor("#11181a") else Color.parseColor("#fbfaf6")
        cv.drawRect(0f, 0f, Page.W, Page.H, fill)
        val lc = if (n.dark) Color.argb(56, 120, 200, 210) else Color.argb(56, 60, 120, 200)
        line.strokeWidth = 1.5f; line.color = lc
        when (n.paper) {
            "lined" -> {
                for (i in 0..Page.ROWS) { val y = Page.TOP + i * Page.ROW; cv.drawLine(0f, y, Page.W, y, line) }
                line.color = if (n.dark) Color.argb(64, 255, 120, 120) else Color.argb(77, 220, 60, 60)
                cv.drawLine(Page.MARGIN, 0f, Page.MARGIN, Page.H, line)
            }
            "grid" -> {
                line.strokeWidth = 1f
                var y = Page.TOP % Page.ROW; while (y <= Page.H) { cv.drawLine(0f, y, Page.W, y, line); y += Page.ROW }
                var x = 0f; while (x <= Page.W) { cv.drawLine(x, 0f, x, Page.H, line); x += Page.ROW }
            }
        }
        if (forAva) {
            // Line numbers in the left margin, for Ava's marks only.
            num.color = if (n.dark) Color.argb(230, 255, 200, 120) else Color.argb(217, 200, 40, 40)
            for (i in 1..Page.ROWS) cv.drawText(i.toString(), 8f, Page.TOP + (i - 1) * Page.ROW + 29f, num)
        }
    }

    fun page(cv: Canvas, n: Note, p: NPage?, forAva: Boolean = false) {
        paper(cv, n, forAva)
        if (p == null) return
        for (s in p.strokes) if (s.t == "hl") stroke(cv, s, n.dark)
        for (s in p.strokes) if (s.t != "hl") stroke(cv, s, n.dark)
    }

    /** One stroke. `live` skips the cache (the stroke is still being written). */
    fun stroke(cv: Canvas, s: Stroke, dark: Boolean, live: Boolean = false) {
        val p = s.pts
        if (p.size < 3) return
        if (s.t == "hl") {
            ink.color = color(s.c); ink.alpha = 84; ink.strokeWidth = s.w
            if (Build.VERSION.SDK_INT >= 29) ink.blendMode = if (dark) BlendMode.SCREEN else BlendMode.MULTIPLY
            else ink.xfermode = PorterDuffXfermode(if (dark) PorterDuff.Mode.SCREEN else PorterDuff.Mode.MULTIPLY)
            val path = Path(); path.moveTo(p[0], p[1])
            var i = 3; while (i < p.size) { path.lineTo(p[i], p[i + 1]); i += 3 }
            if (p.size == 3) path.lineTo(p[0] + 0.1f, p[1])
            cv.drawPath(path, ink)
            if (Build.VERSION.SDK_INT >= 29) ink.blendMode = null else ink.xfermode = null
            ink.alpha = 255
            return
        }
        val c = inkColor(s.c, dark)
        if (p.size <= 3) { dot.color = c; cv.drawCircle(p[0], p[1], s.w * (0.4f + 0.9f * p[2]) / 2f, dot); return }
        ink.color = c
        val parts = if (live) null else s.cache
        for ((path, w) in parts ?: build(s).also { if (!live) s.cache = it }) { ink.strokeWidth = w; cv.drawPath(path, ink) }
    }

    /** Smooth curve through the midpoints, cut into a few paths by width (the width follows the pen's pressure). */
    private fun build(s: Stroke): List<Pair<Path, Float>> {
        val p = s.pts
        val out = ArrayList<Pair<Path, Float>>()
        var cur: Path? = null; var band = -1f
        var i = 3
        while (i < p.size) {
            val x0 = p[i - 3]; val y0 = p[i - 2]; val x1 = p[i]; val y1 = p[i + 1]
            val xm0 = if (i >= 6) (p[i - 6] + x0) / 2 else x0; val ym0 = if (i >= 6) (p[i - 5] + y0) / 2 else y0
            val xm1 = (x0 + x1) / 2; val ym1 = (y0 + y1) / 2
            val w = s.w * (0.4f + 0.9f * (p[i - 1] + p[i + 2]) / 2)
            val b = floor(w * 4) / 4 + 0.125f
            if (cur == null || b != band) { cur = Path(); band = b; out.add(cur to b); cur.moveTo(xm0, ym0) }
            cur.quadTo(x0, y0, xm1, ym1)
            i += 3
        }
        return out
    }

    /** A page as a picture: thumbnails, and what Ava sees (with line numbers). */
    fun bitmap(n: Note, p: NPage?, width: Int, forAva: Boolean = false): Bitmap {
        val h = (width * Page.H / Page.W).toInt()
        val b = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        cv.scale(width / Page.W, width / Page.W)
        page(cv, n, p, forAva)
        return b
    }

    fun jpegBase64(b: Bitmap, quality: Int = 82): String {
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
