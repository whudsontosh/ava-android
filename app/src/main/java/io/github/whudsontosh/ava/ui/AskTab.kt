package io.github.whudsontosh.ava.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.whudsontosh.ava.AvaApp
import io.github.whudsontosh.ava.bool
import io.github.whudsontosh.ava.enc
import io.github.whudsontosh.ava.get
import io.github.whudsontosh.ava.list
import io.github.whudsontosh.ava.long
import io.github.whudsontosh.ava.obj
import io.github.whudsontosh.ava.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/** A line in the chat. */
sealed class Msg {
    class Hello(val text: String) : Msg()
    class Q(val text: String, val fromPc: Boolean = false) : Msg()
    class A(val id: String) : Msg() {
        /** Text and visuals in order: String or JsonElement (a visual). */
        val parts: SnapshotStateList<Any> = mutableStateListOf("")
        var thinking by mutableStateOf(true)
        var error by mutableStateOf("")
        var stopped by mutableStateOf(false)
        fun text() = parts.filterIsInstance<String>().joinToString("\n\n")
    }
    class Confirm(val id: String, val title: String, val detail: String) : Msg() { var done by mutableStateOf(false) }
}

/** The chat, kept while the app runs (answers keep arriving on other tabs). */
object Chat {
    val log = mutableStateListOf<Msg>(Msg.Hello("Ask anything. Ava can use your PC while you're away, and asks you here first."))
    private val quickLog = mutableListOf<Msg>()
    private val live = HashMap<String, Msg.A>()
    var busy by mutableStateOf<String?>(null)
    var status by mutableStateOf<String?>(null)
    var project by mutableStateOf("")
    var thread by mutableStateOf("")
    val projects = mutableStateListOf<JsonElement>()

    fun start(scope: CoroutineScope) {
        val pc = AvaApp.app.pc
        scope.launch {
            pc.events.collect { e ->
                val d = e.data
                when (e.type) {
                    "chat" -> onChat(d)
                    "confirm" -> if (d != null && log.none { it is Msg.Confirm && it.id == d["id"].str }) { log.add(Msg.Confirm(d["id"].str, d["title"].str, d["detail"].str)); Ui.tab.value = "ask" }
                    "confirm-done" -> log.filterIsInstance<Msg.Confirm>().filter { it.id == d["id"].str }.forEach { it.done = true }
                    "status" -> status = d.str.ifEmpty { null }
                    "toast" -> if (d.str.isNotEmpty()) Ui.toast(d.str)
                }
            }
        }
    }

    private fun onChat(e: JsonElement?) {
        val a = live[e["id"].str] ?: return
        when (e["type"].str) {
            "delta" -> { val i = a.parts.lastIndex; val last = a.parts[i]; if (last is String) a.parts[i] = last + e["text"].str else a.parts.add(e["text"].str) }
            "visuals" -> { e["visuals"].list.forEach { a.parts.add(it) }; a.parts.add("") }
            "done", "error" -> {
                a.thinking = false
                if (e["type"].str == "error") a.error = e["message"].str.ifEmpty { "Something went wrong." }
                if (e["stopped"].bool) a.stopped = true
                live.remove(a.id)
                if (busy == a.id) busy = null
                status = null
            }
        }
    }

    /** Answers the Notes tab is waiting for also arrive as "chat" events; it registers them here. */
    fun track(a: Msg.A) { live[a.id] = a }

    suspend fun ask(q: String) {
        val pc = AvaApp.app.pc
        log.removeAll { it is Msg.Hello }
        log.add(Msg.Q(q))
        try {
            val r = pc.post("/api/ask", if (project.isNotEmpty()) obj("text" to q, "project" to project, "thread" to thread) else obj("text" to q))
            val a = Msg.A(r["id"].str); live[a.id] = a; log.add(a); busy = a.id
        } catch (ex: Exception) { val a = Msg.A("x"); a.thinking = false; a.error = ex.message ?: "Can't reach your PC."; log.add(a) }
    }

    suspend fun stop() { try { AvaApp.app.pc.post("/api/stop") } catch (_: Exception) {} }

    suspend fun fresh() {
        val pc = AvaApp.app.pc
        if (project.isNotEmpty()) {
            try { thread = pc.post("/api/project-chat", obj("project" to project))["thread"].str; loadProjects(); showProject() } catch (e: Exception) { Ui.toast(e.message ?: "") }
            return
        }
        try { pc.post("/api/reset") } catch (_: Exception) {}
        log.clear(); log.add(Msg.Hello("New conversation. Ask anything.")); live.clear(); busy = null
    }

    suspend fun loadProjects() {
        try { val r = AvaApp.app.pc.get("/api/projects"); projects.clear(); projects.addAll(r["projects"].list) } catch (_: Exception) {}
    }

    suspend fun pick(p: String) {
        if (project.isEmpty()) { quickLog.clear(); quickLog.addAll(log) }
        project = p; thread = ""
        if (p.isEmpty()) { log.clear(); log.addAll(quickLog); if (log.isEmpty()) log.add(Msg.Hello("Ask anything.")); busy = null; return }
        showProject()
    }

    suspend fun showProject() {
        val pc = AvaApp.app.pc
        try {
            val r = pc.get("/api/project-chat?project=${enc(project)}&thread=${enc(thread)}")
            thread = r["thread"].str
            log.clear(); live.clear(); busy = null
            val msgs = r["messages"].list
            val name = projects.firstOrNull { it["id"].str == project }?.get("name").str
            if (msgs.isEmpty()) log.add(Msg.Hello("A fresh chat in $name. Ava knows the project's instructions, notes, files and memory."))
            for (m in msgs) {
                if (m["role"].str == "user") { log.add(Msg.Q(m["text"].str, m["from"].str == "pc")); continue }
                val a = Msg.A("old"); a.thinking = false; a.parts.clear()
                val text = m["text"].str
                val vis = m["visuals"].list
                val at = if (vis.isNotEmpty()) m["visualsAt"].long.toInt().coerceIn(0, text.length) else text.length
                a.parts.add(text.substring(0, at)); vis.forEach { a.parts.add(it) }; a.parts.add(text.substring(at))
                log.add(a)
            }
        } catch (e: Exception) { Ui.toast(e.message ?: "") }
    }
}

@Composable fun AskTab() {
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var text by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { Chat.loadProjects() }
    val lastSize = Chat.log.size + ((Chat.log.lastOrNull() as? Msg.A)?.text()?.length ?: 0)
    LaunchedEffect(lastSize) { if (Chat.log.isNotEmpty()) list.animateScrollToItem(Chat.log.lastIndex, 100_000) }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 820.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val pName = Chat.projects.firstOrNull { it["id"].str == Chat.project }?.get("name").str
            Picker(if (Chat.project.isEmpty()) "Quick chat" else "▣ $pName", listOf("" to "Quick chat") + Chat.projects.map { it["id"].str to "▣ ${it["name"].str}" }, Modifier.weight(1f)) { scope.launch { Chat.pick(it) } }
            if (Chat.project.isNotEmpty()) {
                val threads = Chat.projects.firstOrNull { it["id"].str == Chat.project }?.get("threads").list
                Picker(threads.firstOrNull { it["id"].str == Chat.thread }?.get("title").str.ifEmpty { "Chat" }, threads.map { it["id"].str to it["title"].str }, Modifier.weight(1f)) { Chat.thread = it; scope.launch { Chat.showProject() } }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("chat-log"), state = list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            items(Chat.log) { m -> Box(Modifier.widthIn(max = 820.dp).fillMaxWidth()) { Line(m) } }
        }
        Chat.status?.let { Text(it, style = T.small.copy(color = C.amber), modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) }
        Row(Modifier.widthIn(max = 820.dp).fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            Field(text, { text = it }, "Ask Ava…", Modifier.weight(1f).testTag("ask-text"), singleLine = false, maxLines = 6)
            Btn("NEW") { scope.launch { Chat.fresh() } }
            val busy = Chat.busy != null
            Btn(if (busy) "STOP" else "SEND", Modifier.testTag("ask-send"), if (busy) Kind.Danger else Kind.Primary, enabled = busy || text.isNotBlank()) {
                if (busy) scope.launch { Chat.stop() } else { val q = text.trim(); text = ""; scope.launch { Chat.ask(q) } }
            }
        }
    }
}

@Composable private fun Line(m: Msg) {
    val scope = rememberCoroutineScope()
    when (m) {
        is Msg.Hello -> Text(m.text, style = T.small.copy(color = C.ink3), modifier = Modifier.padding(8.dp))
        is Msg.Q -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Column(Modifier.widthIn(max = 600.dp).background(C.accentSoft).border(1.dp, C.cyan.copy(alpha = .5f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (m.fromPc) Text("FROM YOUR PC", style = T.label.copy(fontSize = 9.sp))
                Text(m.text, style = T.body.copy(color = C.inkHi))
            }
        }
        is Msg.A -> AnswerView(m)
        is Msg.Confirm -> Column(Modifier.fillMaxWidth().border(1.dp, if (m.done) C.line else C.amber).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(m.title, style = T.body.copy(color = C.amber, fontWeight = FontWeight.Medium))
            Text(m.detail, style = T.small)
            if (!m.done) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("DON'T") { m.done = true; scope.launch { try { AvaApp.app.pc.post("/api/confirm", obj("id" to m.id, "yes" to false)) } catch (_: Exception) {} } }
                Btn("ALLOW", kind = Kind.Primary) { m.done = true; scope.launch { try { AvaApp.app.pc.post("/api/confirm", obj("id" to m.id, "yes" to true)) } catch (_: Exception) {} } }
            } else Text("Answered", style = T.small.copy(color = C.ink3))
        }
    }
}

@Composable fun AnswerView(a: Msg.A) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (p in a.parts) {
            if (p is String) { if (p.isNotBlank()) Markdown(p, Modifier.fillMaxWidth(), C.mint) }
            else if (p is JsonElement) VisualCard(p)
        }
        if (a.thinking && a.parts.all { it is String && it.isBlank() }) Text("Thinking…", style = T.small.copy(color = C.ink3))
        if (a.error.isNotEmpty()) Text(a.error, style = T.small.copy(color = C.alarm))
        if (a.stopped) Text("Stopped.", style = T.small.copy(color = C.ink3))
    }
}

@Composable fun Picker(label: String, options: List<Pair<String, String>>, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Text("$label  ▾", style = T.small.copy(color = C.inkHi), maxLines = 1, modifier = Modifier.fillMaxWidth().border(1.dp, C.lineHi).clickable { open = true }.padding(horizontal = 12.dp, vertical = 10.dp))
        DropdownMenu(open, { open = false }, Modifier.background(C.smoke)) {
            for ((id, name) in options) DropdownMenuItem(text = { Text(name, style = T.body) }, onClick = { open = false; onPick(id) })
        }
    }
}
