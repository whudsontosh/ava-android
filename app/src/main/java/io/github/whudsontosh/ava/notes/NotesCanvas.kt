package io.github.whudsontosh.ava.notes

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RectF
import android.os.Build
import android.util.Log
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.core.content.res.ResourcesCompat
import androidx.graphics.lowlatency.CanvasFrontBufferedRenderer
import com.caverock.androidsvg.SVG
import io.github.whudsontosh.ava.R
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** What the editor tells the canvas, and what the canvas reports back. */
interface CanvasHost {
    val note: Note?
    val tool: String          // pen | hl | erase
    val color: String
    val width: Float
    var fingerDraw: Boolean
    fun penUsed()
    fun strokeAdded(page: Int, s: Stroke)
    fun strokesErased(page: Int, gone: List<Pair<Int, Stroke>>)
    fun markTapped(m: Mark, k: Int, screenX: Int, screenY: Int)
    fun diagramRemoved(id: String)
    fun addPage()
}

/** The wet ink: the stroke being written, drawn straight to the screen's front buffer (Android 10+). */
private class Wet(val stroke: Stroke, val dark: Boolean, val scale: Float, val dx: Float, val dy: Float)

private class WetInk(view: SurfaceView) {
    private var renderer: CanvasFrontBufferedRenderer<Wet>? = null
    val ok get() = renderer != null
    init {
        if (Build.VERSION.SDK_INT >= 29) try { renderer = make(view) } catch (e: Throwable) { Log.w("Ava", "low-latency ink unavailable", e) }
    }

    @RequiresApi(29)
    private fun make(view: SurfaceView) = CanvasFrontBufferedRenderer(view, object : CanvasFrontBufferedRenderer.Callback<Wet> {
        override fun onDrawFrontBufferedLayer(canvas: Canvas, bufferWidth: Int, bufferHeight: Int, param: Wet) {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            canvas.save(); canvas.translate(param.dx, param.dy); canvas.scale(param.scale, param.scale)
            Ink.stroke(canvas, param.stroke, param.dark, live = true)
            canvas.restore()
        }
        override fun onDrawMultiBufferedLayer(canvas: Canvas, bufferWidth: Int, bufferHeight: Int, params: Collection<Wet>) {
            // The finished stroke is on its page by now: this layer stays empty.
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        }
    })

    fun draw(w: Wet) { renderer?.renderFrontBufferedLayer(w) }
    /** Clears the wet ink once the page has drawn the finished stroke (two frames later, so nothing flickers). */
    fun finish() {
        val ch = Choreographer.getInstance()
        ch.postFrameCallback { ch.postFrameCallback { try { renderer?.commit() } catch (_: Throwable) {} } }
    }
    fun cancel() { try { renderer?.cancel(); renderer?.clear() } catch (_: Throwable) {} }
    fun release() { try { renderer?.release(true) } catch (_: Throwable) {}; renderer = null }
}

/** The pages of a note, scrolled with a finger, written on with the pen. */
@SuppressLint("ViewConstructor")
class NotesCanvas(ctx: Context, val host: CanvasHost) : FrameLayout(ctx) {
    val scroll = ScrollView(ctx).apply { isFillViewport = true; overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS; isVerticalScrollBarEnabled = true }
    private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
    private val surface = SurfaceView(ctx).apply {
        setZOrderOnTop(true)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        isClickable = false; isFocusable = false
    }
    private val wet = WetInk(surface)
    val pages = ArrayList<PageView>()
    private val dp = ctx.resources.displayMetrics.density
    private val addBtn = TextView(ctx).apply {
        text = "+ PAGE"; setTextColor(Color.parseColor("#8fc9c2")); textSize = 12f; letterSpacing = .12f; gravity = Gravity.CENTER
        typeface = ResourcesCompat.getFont(ctx, R.font.mono)
        setBackgroundColor(Color.parseColor("#0d2022"))
        setOnClickListener { host.addPage() }
    }

    init {
        setBackgroundColor(Color.parseColor("#0b1416"))
        val pad = (14 * dp).toInt()
        column.setPadding(pad, pad, pad, pad * 3)
        scroll.addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (wet.ok) addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** Builds the pages again (after opening a note, adding a page, or a newer version arriving). */
    fun rebuild() {
        column.removeAllViews(); pages.clear()
        val n = host.note ?: return
        n.pages.forEachIndexed { i, _ ->
            val pv = PageView(context, this, i)
            pages.add(pv)
            column.addView(pv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (16 * dp).toInt() })
        }
        column.addView(addBtn, LinearLayout.LayoutParams((140 * dp).toInt(), (44 * dp).toInt()))
    }

    fun redrawAll() { pages.forEach { it.invalidate() } }

    /** The page mostly on screen (what "this page" means to Ava). */
    fun currentPage(): Int {
        var best = 0; var bestVis = -1
        val top = scroll.scrollY; val bottom = top + scroll.height
        pages.forEachIndexed { i, p -> val vis = min(p.bottom, bottom) - maxOf(p.top, top); if (vis > bestVis) { bestVis = vis; best = i } }
        return best
    }

    fun scrollToPage(i: Int) { pages.getOrNull(i)?.let { p -> scroll.post { scroll.smoothScrollTo(0, p.top) } } }

    // Wet ink, in this view's coordinates.
    internal val lowLatency get() = wet.ok
    internal fun drawWet(page: PageView, s: Stroke) {
        val a = IntArray(2); val b = IntArray(2)
        page.getLocationInWindow(a); getLocationInWindow(b)
        wet.draw(Wet(Stroke(s.t, s.c, s.w, s.pts.copyOf()), host.note?.dark == true, page.width / Page.W, (a[0] - b[0]).toFloat(), (a[1] - b[1]).toFloat()))
    }
    internal fun finishWet() = wet.finish()
    internal fun cancelWet() = wet.cancel()

    override fun onDetachedFromWindow() { wet.release(); super.onDetachedFromWindow() }
}

/** One page: paper, ink, and Ava's marks and diagrams. */
@SuppressLint("ViewConstructor")
class PageView(ctx: Context, private val canvasView: NotesCanvas, val index: Int) : View(ctx) {
    private val host get() = canvasView.host
    private var cur: Stroke? = null
    private var curPts = FloatArray(0); private var curLen = 0
    private var erasing = false
    private var gone = ArrayList<Pair<Int, Stroke>>()
    private var pointer = -1
    private var tapTarget: Any? = null
    private val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pinText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 14f; isFakeBoldText = true }
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1d3557"); textSize = 13f }
    private val pnoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, ctx.resources.displayMetrics); textAlign = Paint.Align.RIGHT }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val max = (900 * resources.displayMetrics.density).toInt()
        val w = min(MeasureSpec.getSize(widthMeasureSpec), max)
        setMeasuredDimension(w, (w * Page.H / Page.W).roundToInt())
    }

    private val k get() = width / Page.W

    override fun onDraw(cv: Canvas) {
        val n = host.note ?: return
        val page = n.pages.getOrNull(index) ?: return
        cv.save(); cv.scale(k, k)
        Ink.page(cv, n, page)
        cur?.let { if (!canvasView.lowLatency || it.t == "hl") Ink.stroke(cv, Stroke(it.t, it.c, it.w, curPts.copyOf(curLen)), n.dark, live = true) }
        drawAva(cv, n)
        cv.restore()
        pnoPaint.color = if (n.dark) Color.argb(77, 255, 255, 255) else Color.argb(89, 0, 0, 0)
        cv.drawText("${index + 1} / ${n.pages.size}", width - 8f * resources.displayMetrics.density, height - 6f * resources.displayMetrics.density, pnoPaint)
    }

    // ---- Ava's layer -------------------------------------------------------------------------------------------
    private class PinHit(val m: Mark, val k: Int, val r: RectF)
    private class DiagramHit(val id: String, val x: RectF)
    private val hits = ArrayList<Any>()

    private fun markColor(kind: String) = when (kind) { "fix" -> Color.parseColor("#d93636"); "gap" -> Color.parseColor("#e09a12"); else -> Color.parseColor("#1f7fb8") }

    private fun drawAva(cv: Canvas, n: Note) {
        hits.clear()
        n.ava.marks.filter { it.page == index + 1 }.forEachIndexed { i, m ->
            val top = Page.TOP + (m.from - 1) * Page.ROW; val bottom = Page.TOP + m.to * Page.ROW
            val cx = Page.W * 0.97f
            pinPaint.color = markColor(m.kind); pinPaint.alpha = if (m.done) 77 else 255
            cv.drawRoundRect(RectF(cx - 2.2f, top + 10, cx + 2.2f, bottom), 2f, 2f, pinPaint)
            cv.drawCircle(cx, top + 12, 14f, pinPaint)
            pinText.alpha = if (m.done) 120 else 255
            cv.drawText((i + 1).toString(), cx, top + 17, pinText)
            hits.add(PinHit(m, i + 1, RectF(cx - 26, top - 12, cx + 26, top + 38)))
        }
        for (g in n.ava.diagrams.filter { it.page == index + 1 }) {
            val svg = Svgs.get(g) ?: continue
            val left = Page.W * 0.42f; val right = Page.W * 0.94f; val top = Page.TOP + (g.line - 1) * Page.ROW
            val innerW = right - left - 10
            val aspect = svg.second
            val h = innerW / aspect
            val capH = if (g.caption.isNullOrEmpty()) 0f else 22f
            val box = RectF(left, top, right, top + h + 10 + capH)
            boxPaint.style = Paint.Style.FILL; boxPaint.color = if (n.dark) Color.argb(242, 230, 240, 238) else Color.argb(230, 255, 255, 255)
            cv.drawRoundRect(box, 4f, 4f, boxPaint)
            boxPaint.style = Paint.Style.STROKE; boxPaint.strokeWidth = 1.2f; boxPaint.color = Color.argb(115, 31, 127, 184)
            cv.drawRoundRect(box, 4f, 4f, boxPaint)
            try { svg.first.renderToCanvas(cv, RectF(left + 5, top + 5, right - 5, top + 5 + h)) } catch (_: Exception) {}
            if (capH > 0) cv.drawText(g.caption!!, left + 8, top + h + 10 + 15, capPaint)
            capPaint.textSize = 16f; cv.drawText("✕", right - 18, top + 18, capPaint); capPaint.textSize = 13f
            hits.add(DiagramHit(g.id, RectF(right - 34, top, right, top + 30)))
        }
    }

    private fun hitAt(x: Float, y: Float): Any? {
        val px = x / k; val py = y / k
        return hits.firstOrNull { (it is PinHit && it.r.contains(px, py)) || (it is DiagramHit && it.x.contains(px, py)) }
    }

    // ---- input -------------------------------------------------------------------------------------------------
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val n = host.note ?: return false
        val idx = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (pointer != -1) return true // already writing: ignore other touches (a resting palm)
                val tool = e.getToolType(idx)
                val pen = tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER
                val x = e.getX(idx); val y = e.getY(idx)
                hitAt(x, y)?.let { tapTarget = it; pointer = e.getPointerId(idx); parent.requestDisallowInterceptTouchEvent(true); return true }
                if (pen) { host.penUsed(); lastPen = System.currentTimeMillis() }
                else if (!host.fingerDraw || System.currentTimeMillis() - lastPen < 600) return false // fingers scroll; a palm is ignored
                pointer = e.getPointerId(idx)
                parent.requestDisallowInterceptTouchEvent(true)
                requestUnbufferedDispatch(e)
                // The S Pen's side button (or a pen's eraser end) erases.
                val button = (e.buttonState and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_SECONDARY)) != 0 || tool == MotionEvent.TOOL_TYPE_ERASER
                erasing = host.tool == "erase" || button
                if (erasing) { gone = ArrayList(); erase(n, x, y); return true }
                val hl = host.tool == "hl"
                cur = Stroke(if (hl) "hl" else "pen", host.color, if (hl) 22f else host.width)
                curPts = FloatArray(600); curLen = 0
                add(x, y, pressure(e, idx, pen))
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pointer == -1 || tapTarget != null) return pointer != -1
                val i = e.findPointerIndex(pointer); if (i < 0) return true
                val pen = e.getToolType(i) != MotionEvent.TOOL_TYPE_FINGER
                if (pen) lastPen = System.currentTimeMillis()
                for (h in 0 until e.historySize) step(n, e.getHistoricalX(i, h), e.getHistoricalY(i, h), if (pen) e.getHistoricalPressure(i, h) else .5f)
                step(n, e.getX(i), e.getY(i), pressure(e, i, pen))
                val s = cur
                if (s != null) { if (canvasView.lowLatency && s.t != "hl") { s.pts = curPts.copyOf(curLen); canvasView.drawWet(this, s) } else invalidate() }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (pointer == -1 || e.getPointerId(idx) != pointer) return true
                pointer = -1
                tapTarget?.let { t ->
                    tapTarget = null
                    if (e.actionMasked != MotionEvent.ACTION_CANCEL) {
                        val loc = IntArray(2); getLocationInWindow(loc)
                        when (t) {
                            is PinHit -> host.markTapped(t.m, t.k, loc[0] + (t.r.left * k).toInt(), loc[1] + (t.r.bottom * k).toInt())
                            is DiagramHit -> host.diagramRemoved(t.id)
                        }
                    }
                    return true
                }
                if (erasing) { erasing = false; if (gone.isNotEmpty()) host.strokesErased(index, gone); return true }
                val s = cur ?: return true
                cur = null
                // A palm flagged by Android while it was writing: drop the stroke.
                val palm = e.actionMasked == MotionEvent.ACTION_CANCEL && Build.VERSION.SDK_INT >= 33 && (e.flags and MotionEvent.FLAG_CANCELED) != 0
                if (palm) { canvasView.cancelWet(); invalidate(); return true }
                s.pts = curPts.copyOf(curLen)
                host.strokeAdded(index, s)
                invalidate()
                if (canvasView.lowLatency) canvasView.finishWet()
                return true
            }
        }
        return true
    }

    private fun pressure(e: MotionEvent, i: Int, pen: Boolean) = if (pen) e.getPressure(i).coerceIn(0.05f, 1f) else 0.5f

    private fun step(n: Note, x: Float, y: Float, p: Float) {
        if (erasing) { erase(n, x, y); return }
        if (cur == null || curLen < 3) return
        val px = x / k; val py = y / k
        if (hypot(px - curPts[curLen - 3], py - curPts[curLen - 2]) < 0.8f) return
        add(x, y, p)
    }

    private fun add(x: Float, y: Float, p: Float) {
        if (curLen + 3 > curPts.size) curPts = curPts.copyOf(curPts.size * 2)
        curPts[curLen++] = ((x / k) * 10).roundToInt() / 10f
        curPts[curLen++] = ((y / k) * 10).roundToInt() / 10f
        curPts[curLen++] = (p * 100).roundToInt() / 100f
    }

    private fun erase(n: Note, x: Float, y: Float) {
        val page = n.pages.getOrNull(index) ?: return
        val px = x / k; val py = y / k; val r = 14f
        val keep = ArrayList<Stroke>(page.strokes.size)
        var removed = false
        page.strokes.forEachIndexed { i, s ->
            var hit = false
            var j = 0
            while (j + 1 < s.pts.size) { if (abs(s.pts[j] - px) < r + s.w && abs(s.pts[j + 1] - py) < r + s.w) { hit = true; break }; j += 3 }
            if (hit) { gone.add(i to s); removed = true } else keep.add(s)
        }
        if (removed) { page.strokes = keep; invalidate() }
    }

    companion object { @Volatile var lastPen = 0L }
}

/** Ava's diagrams, parsed once. */
object Svgs {
    private val cache = HashMap<String, Pair<SVG, Float>?>()
    fun get(g: Diagram): Pair<SVG, Float>? = synchronized(cache) {
        cache.getOrPut(g.id + ":" + g.svg.hashCode()) {
            try {
                val svg = SVG.getFromString(g.svg)
                val vb = svg.documentViewBox
                val aspect = when {
                    vb != null && vb.height() > 0 -> vb.width() / vb.height()
                    svg.documentAspectRatio > 0 -> svg.documentAspectRatio
                    else -> 1.4f
                }
                svg to aspect.coerceIn(0.4f, 4f)
            } catch (e: Exception) { null }
        }
    }
}
