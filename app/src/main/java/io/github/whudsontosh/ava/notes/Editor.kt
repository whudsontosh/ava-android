package io.github.whudsontosh.ava.notes

import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.whudsontosh.ava.ApiError
import io.github.whudsontosh.ava.AvaApp
import io.github.whudsontosh.ava.MainActivity
import io.github.whudsontosh.ava.get
import io.github.whudsontosh.ava.obj
import io.github.whudsontosh.ava.str
import io.github.whudsontosh.ava.ui.AnswerView
import io.github.whudsontosh.ava.ui.Btn
import io.github.whudsontosh.ava.ui.C
import io.github.whudsontosh.ava.ui.Chat
import io.github.whudsontosh.ava.ui.F
import io.github.whudsontosh.ava.ui.Field
import io.github.whudsontosh.ava.ui.Kind
import io.github.whudsontosh.ava.ui.Markdown
import io.github.whudsontosh.ava.ui.Msg
import io.github.whudsontosh.ava.ui.Picker
import io.github.whudsontosh.ava.ui.T
import io.github.whudsontosh.ava.ui.Ui
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** The open note: tools, undo, and the link between the pages and the panels around them. */
class EditorState(n: Note) : CanvasHost {
    override var note: Note? by mutableStateOf(n)
    override var tool by mutableStateOf("pen")
    var penColor by mutableStateOf(PEN_INK)
    var hlColor by mutableStateOf(HL_COLORS[0])
    override var width by mutableStateOf(WIDTHS[1])
    override val color get() = if (tool == "hl") hlColor else penColor
    override var fingerDraw: Boolean
        get() = AvaApp.app.prefs.fingerDraw
        set(v) { AvaApp.app.prefs.fingerDraw = v }
    /** Bumped on every change, so panels that show the note redraw. */
    var version by mutableIntStateOf(0)
    var canvas: NotesCanvas? = null
    var pop by mutableStateOf<Triple<Mark, Int, IntOffset>?>(null)

    private sealed class Op { class Add(val page: Int, val s: Stroke) : Op(); class Erase(val page: Int, val gone: List<Pair<Int, Stroke>>) : Op() }
    private val undo = ArrayList<Op>(); private val redo = ArrayList<Op>()
    var canUndo by mutableStateOf(false); var canRedo by mutableStateOf(false)

    fun changed() { note?.let { AvaApp.app.notes.changed(it) }; version++ ; canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty() }

    override fun penUsed() {
        val p = AvaApp.app.prefs
        if (!p.penSeen) { p.penSeen = true; version++ }
    }
    override fun strokeAdded(page: Int, s: Stroke) { val n = note ?: return; val pg = n.pages[page]; pg.strokes = pg.strokes + s; undo.add(Op.Add(page, s)); redo.clear(); changed() }
    override fun strokesErased(page: Int, gone: List<Pair<Int, Stroke>>) { undo.add(Op.Erase(page, gone)); redo.clear(); changed() }
    override fun markTapped(m: Mark, k: Int, screenX: Int, screenY: Int) { pop = Triple(m, k, IntOffset(screenX, screenY)) }
    override fun diagramRemoved(id: String) { val n = note ?: return; AvaApp.app.scope.launch { AvaApp.app.notes.avaChange(n, remove = listOf(id)); canvas?.redrawAll(); version++ } }
    override fun addPage() { val n = note ?: return; n.pages = n.pages + NPage(rid("p")); changed(); canvas?.rebuild(); canvas?.scrollToPage(n.pages.lastIndex) }

    fun step(back: Boolean) {
        val n = note ?: return
        val from = if (back) undo else redo; val to = if (back) redo else undo
        val op = from.removeLastOrNull() ?: return
        val page = n.pages.getOrNull(when (op) { is Op.Add -> op.page; is Op.Erase -> op.page }) ?: return
        when (op) {
            is Op.Add -> page.strokes = if (back) page.strokes.filter { it !== op.s } else page.strokes + op.s
            is Op.Erase -> page.strokes = if (back) page.strokes.toMutableList().also { l -> op.gone.sortedBy { it.first }.forEach { (i, s) -> l.add(i.coerceAtMost(l.size), s) } }
                else page.strokes.filter { s -> op.gone.none { it.second === s } }
        }
        to.add(op)
        canvas?.pages?.getOrNull(n.pages.indexOf(page))?.invalidate()
        changed()
    }
}

@Composable fun Editor(id: String, activity: MainActivity) {
    val repo = AvaApp.app.notes
    val scope = rememberCoroutineScope()
    val first = remember(id) { repo.get(id) }
    if (first == null) { LaunchedEffect(id) { NotesUi.open.value = null }; return }
    val st = remember(id) { EditorState(first) }
    var more by remember { mutableStateOf(false) }
    var ava by remember { mutableStateOf(false) }
    var title by remember(id) { mutableStateOf(first.title) }
    var rootPos by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

    fun close() { st.note?.let { repo.flush(it) }; repo.openId = null; NotesUi.open.value = null; repo.later(500) }
    BackHandler { close() }
    DisposableEffect(id) { repo.openId = id; onDispose { if (repo.openId == id) repo.openId = null } }
    // A newer version from elsewhere, or Ava's layer changed.
    LaunchedEffect(id) {
        repo.changedFromOutside.collect { ch ->
            if (ch?.first != id) return@collect
            val fresh = repo.get(id)
            if (fresh == null) { NotesUi.open.value = null; return@collect }
            val pagesBefore = st.note?.pages?.size
            if (fresh !== st.note) { st.note = fresh; st.canvas?.rebuild() }
            else if (pagesBefore != fresh.pages.size) st.canvas?.rebuild() else st.canvas?.redrawAll()
            if (!fresh.dirty) title = fresh.title
            st.version++
        }
    }

    Column(Modifier.fillMaxSize().onGloballyPositioned { rootPos = it.positionInWindow() }) {
        Toolbar(st, title, { title = it; st.note?.title = it.trim().ifEmpty { "Untitled" }; st.changed() }, ::close, { more = !more }, ava) { ava = !ava; st.canvas?.redrawAll() }
        if (more) MorePanel(st) { close() }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 760.dp
            val panelH = maxHeight * 0.48f
            val pages: @Composable (Modifier) -> Unit = { mod ->
                AndroidView(factory = { ctx -> NotesCanvas(ctx, st).also { st.canvas = it; it.rebuild() } }, modifier = mod.testTag("pages"))
            }
            if (wide) Row(Modifier.fillMaxSize()) {
                pages(Modifier.weight(1f).fillMaxHeight())
                if (ava) AvaPanel(st, Modifier.width(380.dp).fillMaxHeight()) { ava = false }
            } else Column(Modifier.fillMaxSize()) {
                pages(Modifier.weight(1f).fillMaxWidth())
                if (ava) AvaPanel(st, Modifier.fillMaxWidth().height(panelH)) { ava = false }
            }
        }
    }
    st.pop?.let { (m, k, at) -> MarkPop(st, m, k, IntOffset(at.x - rootPos.x.toInt(), at.y - rootPos.y.toInt())) }
}

// ---- toolbar -------------------------------------------------------------------------------------------------------
@Composable private fun Toolbar(st: EditorState, title: String, onTitle: (String) -> Unit, back: () -> Unit, more: () -> Unit, avaOn: Boolean, ava: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Color(0xF5040E0F)).border(1.dp, C.line).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon("‹", "Back to notes", Modifier.testTag("back")) { back() }
        BasicTextField(title, onTitle, singleLine = true, textStyle = T.title.copy(fontSize = 15.sp), cursorBrush = SolidColor(C.cyan), modifier = Modifier.widthIn(min = 100.dp, max = 260.dp).weight(1f).padding(horizontal = 6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for ((t, label) in listOf("pen" to "✎", "hl" to "▮", "erase" to "⌫")) Tool(label, st.tool == t) { st.tool = t }
            Box(Modifier.width(6.dp))
            for (c in if (st.tool == "hl") HL_COLORS else PEN_COLORS) {
                val on = (if (st.tool == "hl") st.hlColor else st.penColor) == c
                Box(Modifier.size(28.dp).background(Color(Ink.color(c)), CircleShape).border(2.dp, if (on) C.inkHi else Color.Transparent, CircleShape).clickable { if (st.tool == "hl") st.hlColor = c else { st.penColor = c; st.tool = "pen" } })
            }
            Box(Modifier.width(6.dp))
            for (w in WIDTHS) Box(Modifier.size(32.dp).border(1.dp, if (w == st.width) C.lineHi else Color.Transparent).clickable { st.width = w; if (st.tool == "erase") st.tool = "pen" }, contentAlignment = Alignment.Center) {
                Box(Modifier.size((w * 2).dp).background(C.ink2, CircleShape))
            }
            Icon("↶", "Undo", enabled = st.canUndo) { st.step(true) }
            Icon("↷", "Redo", enabled = st.canRedo) { st.step(false) }
        }
        Icon("⋯", "Note settings") { more() }
        Box(Modifier.height(38.dp).background(if (avaOn) C.cyanHi else C.mint).clickable { ava() }.padding(horizontal = 14.dp).testTag("ava-btn"), contentAlignment = Alignment.Center) {
            Text("AVA", style = T.button.copy(color = C.accentInk, letterSpacing = 2.sp))
        }
    }
}

@Composable private fun Icon(text: String, desc: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Box(modifier.size(40.dp).clickable(enabled = enabled, onClickLabel = desc, onClick = onClick), contentAlignment = Alignment.Center) { Text(text, style = T.body.copy(fontSize = 20.sp, color = if (enabled) C.ink2 else C.ink3.copy(alpha = .4f))) }

@Composable private fun Tool(text: String, on: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(width = 42.dp, height = 38.dp).background(if (on) C.accentSoft else Color.Transparent).border(1.dp, if (on) C.cyan else Color.Transparent).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, style = T.body.copy(fontSize = 18.sp, color = if (on) C.cyan else C.ink2))
    }

@Composable private fun MorePanel(st: EditorState, closed: () -> Unit) {
    val repo = AvaApp.app.notes
    val n = st.note ?: return
    val folders by repo.folders.collectAsState()
    var tags by remember(n.id) { mutableStateOf(n.tags.joinToString(", ")) }
    var sure by remember { mutableStateOf(false) }
    LaunchedEffect(sure) { if (sure) { delay(3000); sure = false } }
    Row(Modifier.fillMaxWidth().background(Color(0xF5061416)).border(1.dp, C.line).horizontalScroll(rememberScrollState()).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("FOLDER", style = T.label)
        Picker(n.folder.ifEmpty { "No folder" }, listOf("" to "No folder") + (folders + n.folder).filter { it.isNotEmpty() }.distinct().sorted().map { it to it }, Modifier.width(200.dp)) { n.folder = it; st.changed() }
        Text("TAGS", style = T.label)
        Field(tags, { tags = it; n.tags = it.split(',').map { t -> t.trim().removePrefix("#") }.filter { t -> t.isNotEmpty() }.distinct().take(30); st.changed() }, "exam, week 3", Modifier.width(200.dp))
        Text("PAPER", style = T.label)
        Picker(mapOf("lined" to "Lined", "grid" to "Grid", "blank" to "Blank")[n.paper] ?: "Lined", listOf("lined" to "Lined", "grid" to "Grid", "blank" to "Blank"), Modifier.width(120.dp)) { n.paper = it; st.changed(); st.canvas?.redrawAll() }
        Check("Dark page", n.dark) { n.dark = it; st.changed(); st.canvas?.redrawAll(); st.canvas?.setBackgroundColor(android.graphics.Color.parseColor("#0b1416")) }
        Check("Draw with finger", st.fingerDraw) { st.fingerDraw = it; st.version++ }
        Btn(if (sure) "TAP AGAIN TO DELETE" else "DELETE NOTE", kind = Kind.Danger) {
            if (!sure) sure = true else { repo.delete(n); Ui.toast("Deleted (it stays in the Pi's trash for 30 days)."); closed() }
        }
    }
}

@Composable private fun Check(label: String, on: Boolean, change: (Boolean) -> Unit) {
    var v by remember(on) { mutableStateOf(on) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { v = !v; change(v) }) {
        Checkbox(v, { v = it; change(it) }, colors = CheckboxDefaults.colors(checkedColor = C.cyan, checkmarkColor = C.accentInk, uncheckedColor = C.lineHi))
        Text(label, style = T.small.copy(color = C.ink))
    }
}

// ---- a mark's popover ----------------------------------------------------------------------------------------------
@Composable private fun MarkPop(st: EditorState, m: Mark, k: Int, at: IntOffset) {
    val n = st.note ?: return
    val density = LocalDensity.current
    val widthPx = with(density) { 340.dp.roundToPx() }
    Box(Modifier.fillMaxSize().clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { st.pop = null }) {
        Column(
            Modifier.offset { IntOffset((at.x - widthPx + 60).coerceAtLeast(16), at.y + 8) }.width(340.dp).background(Color(0xFA0B1D20)).border(1.dp, C.lineHi).padding(12.dp)
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {}.testTag("mark-pop"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val kind = mapOf("fix" to "MISTAKE", "gap" to "MISSING / UNCLEAR")[m.kind] ?: "NOTE"
            Text("$kind · LINE${if (m.to > m.from) "S ${m.from}–${m.to}" else " ${m.from}"}", style = T.label.copy(color = if (m.kind == "fix") C.alarm else if (m.kind == "gap") C.amber else C.cyan))
            Markdown(m.text, Modifier.fillMaxWidth(), C.inkHi)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!m.done) Btn("✓ DONE", kind = Kind.Primary) { st.pop = null; AvaApp.app.scope.launch { AvaApp.app.notes.avaChange(n, done = listOf(m.id)); st.canvas?.redrawAll(); st.version++ } }
                Btn("REMOVE") { st.pop = null; AvaApp.app.scope.launch { AvaApp.app.notes.avaChange(n, remove = listOf(m.id)); st.canvas?.redrawAll(); st.version++ } }
            }
        }
    }
}

// ---- Ava's panel ---------------------------------------------------------------------------------------------------
private val QUICK = listOf("fix" to "✓ FIX MISTAKES", "gaps" to "+ FILL GAPS", "tidy" to "¶ TIDY", "quiz" to "? QUIZ ME", "diagram" to "◇ DIAGRAM")
private val ASKED = mapOf("fix" to "Check this page for mistakes", "gaps" to "What is missing or unclear?", "tidy" to "Tidy this note into text", "quiz" to "Quiz me on this note", "diagram" to "Add a diagram")

/** The notes chat, kept per note while the app runs. */
private object NoteChats { val logs = HashMap<String, androidx.compose.runtime.snapshots.SnapshotStateList<Msg>>() }

@Composable private fun AvaPanel(st: EditorState, modifier: Modifier, close: () -> Unit) {
    val n = st.note ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = AvaApp.app.prefs
    var pane by remember { mutableStateOf("ask") }
    var text by remember { mutableStateOf("") }
    var all by remember { mutableStateOf(false) }
    var speak by remember { mutableStateOf(prefs.speakNotes) }
    val log = remember(n.id) { NoteChats.logs.getOrPut(n.id) { mutableStateListOf() } }
    val list = rememberLazyListState()
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(Unit) { onDispose { tts?.shutdown() } }
    LaunchedEffect(log.size) { if (log.isNotEmpty()) list.animateScrollToItem(log.lastIndex) }

    fun say(t: String) {
        val clean = t.replace(Regex("[#*_`>$\\\\]"), "").take(1500)
        val e = tts
        if (e != null) { e.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "ava"); return }
        var made: TextToSpeech? = null
        made = TextToSpeech(ctx) { ok -> if (ok == TextToSpeech.SUCCESS) { made?.language = Locale.getDefault(); made?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "ava") } }
        tts = made
    }

    fun ask(mode: String, q: String) {
        pane = "ask"
        log.add(Msg.Q(q.ifEmpty { ASKED[mode] ?: mode }))
        val a = Msg.A("pending"); log.add(a)
        scope.launch {
            try {
                AvaApp.app.notes.ensureOnPi(n)
                val c = st.canvas
                val p = c?.currentPage() ?: 0
                val which = if (all || mode == "tidy" || mode == "quiz") n.pages.indices.take(6) else listOf(p)
                val imgs = withContext(Dispatchers.Default) { which.map { i -> obj("page" to i + 1, "data" to Ink.jpegBase64(Ink.bitmap(n, n.pages[i], 1000, forAva = true))) } }
                val r = AvaApp.app.pc.post("/api/notes/ask", obj("id" to n.id, "title" to n.title, "folder" to n.folder, "page" to p + 1, "pageCount" to n.pages.size, "mode" to mode, "text" to q, "pages" to imgs))
                val live = Msg.A(r["id"].str)
                log[log.indexOf(a)] = live
                Chat.track(live)
                snapshotFlow { live.thinking }.filter { !it }.first()
                if (speak && live.text().isNotBlank()) say(live.text())
            } catch (e: Exception) {
                a.thinking = false
                a.error = if (e is ApiError || e.message?.contains("Pi") == true) e.message ?: "Something went wrong." else "Ava needs your PC: it seems to be off or unreachable. Your notes are still saving."
            }
        }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (!said.isNullOrEmpty()) ask("chat", said)
    }

    Column(modifier.background(Color(0xF7061416)).border(1.dp, C.line)) {
        Row(Modifier.fillMaxWidth().border(1.dp, C.line), verticalAlignment = Alignment.CenterVertically) {
            for ((id, label) in listOf("ask" to "ASK", "typed" to "TYPED", "quiz" to "QUIZ")) {
                Box(Modifier.weight(1f).height(42.dp).background(if (pane == id) C.accentSoft else Color.Transparent).clickable { pane = id }.testTag("pane-$id"), contentAlignment = Alignment.Center) {
                    Text(label, style = T.button.copy(color = if (pane == id) C.cyan else C.ink3, fontSize = 11.sp))
                }
            }
            Icon("✕", "Close Ava's panel") { close() }
        }
        val v = st.version // redraw when the note changes
        when (pane) {
            "ask" -> Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((mode, label) in QUICK) Btn(label, kind = Kind.Mini) { ask(mode, "") }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Check("Whole note (not just this page)", all) { all = it }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (log.isEmpty()) item { Text("Ava sees the page you're on (with line numbers) and adds marks beside the lines. Ask anything about your notes.", style = T.small.copy(color = C.ink3)) }
                    items(log) { m ->
                        when (m) {
                            is Msg.Q -> Text(m.text, style = T.small.copy(color = C.inkHi), modifier = Modifier.fillMaxWidth().background(C.accentSoft).border(1.dp, C.cyan.copy(alpha = .4f)).padding(8.dp))
                            is Msg.A -> AnswerView(m)
                            else -> {}
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(text, { text = it }, "Ask about this note…", Modifier.weight(1f).testTag("note-ask"), ime = androidx.compose.ui.text.input.ImeAction.Send, onIme = { val t = text.trim(); if (t.isNotEmpty()) { text = ""; ask("chat", t) } })
                    Icon("🎙", "Speak to Ava") {
                        try { mic.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask Ava about this note")) }
                        catch (e: Exception) { Ui.toast("This device has no speech recognition.") }
                    }
                    Btn("SEND", kind = Kind.Primary, enabled = text.isNotBlank()) { val t = text.trim(); text = ""; ask("chat", t) }
                }
                Check("Read answers aloud", speak) { speak = it; prefs.speakNotes = it }
            }
            "typed" -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val texts = n.ava.texts.sortedWith(compareBy<AvaText> { if (it.kind == "tidy") 0 else 1 }.thenBy { it.page ?: 0 })
                if (texts.isEmpty()) Text("Nothing typed yet. Ask Ava to ¶ TIDY this note.", style = T.small.copy(color = C.ink3))
                for (t in texts) Column(Modifier.fillMaxWidth().border(1.dp, C.line).padding(10.dp)) {
                    Text(if (t.kind == "tidy") "TYPED VERSION" else "PAGE ${t.page ?: 1} · AS AVA READ IT", style = T.label.copy(fontSize = 9.sp))
                    Markdown(t.markdown, Modifier.fillMaxWidth(), C.ink)
                }
            }
            else -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (n.ava.quizzes.isEmpty()) Text("No quiz yet. Ask Ava for a ? QUIZ from this note.", style = T.small.copy(color = C.ink3))
                for (qz in n.ava.quizzes.reversed()) qz.items.forEachIndexed { i, it ->
                    var open by remember(qz.id, i) { mutableStateOf(false) }
                    Column(Modifier.fillMaxWidth().border(1.dp, C.line).clickable { open = !open }.padding(10.dp).testTag("quiz-card"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("QUESTION ${i + 1} OF ${qz.items.size} · TAP FOR THE ANSWER", style = T.label.copy(fontSize = 9.sp))
                        Markdown(it.q, Modifier.fillMaxWidth(), C.inkHi)
                        if (open) { Box(Modifier.fillMaxWidth().height(1.dp).background(C.line)); Markdown(it.a, Modifier.fillMaxWidth(), C.mint) }
                    }
                }
            }
        }
        if (v < 0) Text("") // keeps `v` read
    }
}
