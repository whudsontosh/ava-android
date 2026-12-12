package io.github.whudsontosh.ava.notes

import android.graphics.Bitmap
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.whudsontosh.ava.AvaApp
import io.github.whudsontosh.ava.MainActivity
import io.github.whudsontosh.ava.ui.Btn
import io.github.whudsontosh.ava.ui.C
import io.github.whudsontosh.ava.ui.Empty
import io.github.whudsontosh.ava.ui.F
import io.github.whudsontosh.ava.ui.Field
import io.github.whudsontosh.ava.ui.Kind
import io.github.whudsontosh.ava.ui.T
import io.github.whudsontosh.ava.ui.Ui
import io.github.whudsontosh.ava.ui.ago
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which note is open (null: the library). */
object NotesUi { val open = mutableStateOf<String?>(null) }

@Composable fun NotesTab(activity: MainActivity) {
    val id = NotesUi.open.value
    LaunchedEffect(id) { Ui.focus.value = id != null }
    if (id == null) Library() else Editor(id, activity)
}

// ---- library -------------------------------------------------------------------------------------------------------
private object Thumbs {
    private val cache = object : android.util.LruCache<String, Bitmap>(24 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    fun key(n: Note) = "${n.id}:${n.urev}:${n.local}:${n.dark}:${n.paper}"
    fun get(n: Note): Bitmap? = cache.get(key(n))
    fun make(n: Note): Bitmap = Ink.bitmap(n, n.pages.firstOrNull(), 340).also { cache.put(key(n), it) }
}

@Composable private fun Library() {
    val repo = AvaApp.app.notes
    val prefs = AvaApp.app.prefs
    val scope = rememberCoroutineScope()
    val notes by repo.notes.collectAsState()
    val folders by repo.folders.collectAsState()
    val route by repo.route.collectAsState()
    val last by repo.lastSync.collectAsState()
    val err by repo.syncError.collectAsState()
    val missing by repo.piMissing.collectAsState()
    var folderSel by remember { mutableStateOf<String?>(null) }
    val tagSel = remember { mutableStateOf(setOf<String>()) }
    var q by remember { mutableStateOf("") }
    var newFolder by remember { mutableStateOf<String?>(null) }
    var connecting by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { repo.syncNow() }

    fun inside(f: String, n: Note) = n.folder == f || n.folder.startsWith("$f/")
    val allFolders = (folders + notes.map { it.folder }.filter { it.isNotEmpty() }).flatMap { f -> val parts = f.split('/'); (1..parts.size).map { parts.take(it).joinToString("/") } }.distinct().sorted()
    val tags = notes.flatMap { it.tags }.distinct().sorted()
    val words = q.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val shown = notes.filter { n ->
        (folderSel == null || (if (folderSel == "") n.folder.isEmpty() else inside(folderSel!!, n))) && tagSel.value.all { it in n.tags } &&
            words.all { w -> "${n.title} ${n.folder} ${n.tags.joinToString(" ") { "#$it" }} ${n.ava.texts.joinToString(" ") { it.markdown }}".lowercase().contains(w) }
    }
    val waiting = notes.count { it.dirty }
    val syncLine = when {
        missing -> "Notes are kept on your Pi: set it up in Ava → Settings → Storage on your PC. Until then they stay on this device."
        route == "direct" -> "Saved straight to ${prefs.piName.ifEmpty { "your Pi" }}${if (last > 0) " · synced ${ago(last)}" else ""}"
        route == "pc" -> "Saved to your Pi through your PC${if (last > 0) " · synced ${ago(last)}" else ""}"
        else -> "Offline: notes are saved on this device${if (waiting > 0) " ($waiting waiting)" else ""} and go to your Pi when it can be reached.${if (err.isNotEmpty() && err != "Offline") " ($err)" else ""}"
    }
    fun newNote() { val n = repo.create(folderSel ?: ""); NotesUi.open.value = n.id }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 700.dp
        val side: @Composable (Modifier) -> Unit = { mod ->
            Column(mod.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(q, { q = it }, "Search notes…", Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) { Text("FOLDERS", style = T.label, modifier = Modifier.weight(1f)); Btn("+", kind = Kind.Mini) { newFolder = folderSel ?: "" } }
                val row: @Composable (String, String?, Int, Int) -> Unit = { label, value, depth, count ->
                    Row(Modifier.fillMaxWidth().background(if (folderSel == value) C.accentSoft else C.night.copy(alpha = 0f)).border(if (folderSel == value) 1.dp else 0.dp, if (folderSel == value) C.cyan else C.night.copy(alpha = 0f))
                        .clickable { folderSel = value }.padding(start = (8 + depth * 14).dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
                        Text(label, style = T.body, modifier = Modifier.weight(1f), maxLines = 1); Text(count.toString(), style = T.small.copy(color = C.ink3))
                    }
                }
                row("All notes", null, 0, notes.size)
                row("Not in a folder", "", 0, notes.count { it.folder.isEmpty() })
                for (f in allFolders) row(f.substringAfterLast('/'), f, f.count { it == '/' }, notes.count { inside(f, it) })
                Text("TAGS", style = T.label)
                if (tags.isEmpty()) Text("Add tags in a note's ⋯ menu.", style = T.small.copy(color = C.ink3))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (t in tags) { val on = t in tagSel.value; Text("#$t", style = T.small.copy(color = if (on) C.accentInk else C.ink2), modifier = Modifier.background(if (on) C.cyan else C.smoke2).clickable { tagSel.value = if (on) tagSel.value - t else tagSel.value + t }.padding(horizontal = 8.dp, vertical = 4.dp)) }
                }
                Text(syncLine, style = T.small.copy(color = if (route == "offline") C.amber else C.ink3, fontSize = 12.sp), modifier = Modifier.testTag("sync-line"))
                if (!prefs.piDirect && !missing) Btn(if (connecting) "CONNECTING…" else "CONNECT STRAIGHT TO MY PI", Modifier.fillMaxWidth().testTag("connect-pi"), enabled = !connecting) {
                    connecting = true
                    scope.launch { try { repo.connectDirect() } catch (e: Exception) { Ui.toast(e.message ?: "Couldn't connect to the Pi.") } finally { connecting = false } }
                }
            }
        }
        if (wide) Row(Modifier.fillMaxSize()) {
            side(Modifier.width(260.dp).fillMaxHeight().verticalScroll(rememberScrollState()).border(1.dp, C.line))
            Grid(shown, folderSel, q, Modifier.weight(1f), ::newNote)
        } else Column(Modifier.fillMaxSize()) {
            var showSide by remember { mutableStateOf(false) }
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { Btn(if (showSide) "HIDE FOLDERS" else "FOLDERS · TAGS · SEARCH", Modifier.fillMaxWidth()) { showSide = !showSide } }
            if (showSide) side(Modifier.fillMaxWidth().height(320.dp).verticalScroll(rememberScrollState()))
            else Text(syncLine, style = T.small.copy(color = if (route == "offline") C.amber else C.ink3, fontSize = 12.sp), modifier = Modifier.padding(horizontal = 14.dp))
            Grid(shown, folderSel, q, Modifier.weight(1f), ::newNote)
        }
    }
    newFolder?.let { start ->
        var name by remember { mutableStateOf(start) }
        AlertDialog(
            onDismissRequest = { newFolder = null }, containerColor = C.smoke,
            title = { Text("New folder", style = T.title) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("Use / for a folder inside another, e.g. Courses/MATH 201", style = T.small); Field(name, { name = it }, "Folder name", Modifier.fillMaxWidth()) } },
            confirmButton = { Btn("MAKE", kind = Kind.Primary) {
                val f = name.split('/').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("/").take(120)
                if (f.isNotEmpty()) { repo.newFolder(f); folderSel = f }
                newFolder = null
            } },
            dismissButton = { Btn("CANCEL") { newFolder = null } },
        )
    }
}

@Composable private fun Grid(shown: List<Note>, folderSel: String?, q: String, modifier: Modifier, newNote: () -> Unit) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text((if (folderSel == null) "ALL NOTES" else if (folderSel == "") "NOT IN A FOLDER" else folderSel.uppercase()) + if (q.isNotBlank()) " · “$q”" else "", style = T.label.copy(color = C.ink, fontSize = 12.sp), modifier = Modifier.weight(1f))
            Btn("+ NOTE", Modifier.testTag("new-note"), Kind.Primary) { newNote() }
        }
        if (shown.isEmpty()) Empty("  No notes here yet. Tap + NOTE and start writing.")
        LazyVerticalGrid(GridCells.Adaptive(180.dp), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shown, key = { it.id }) { n -> NoteCard(n) }
        }
    }
}

@Composable private fun NoteCard(n: Note) {
    val thumb by produceState(Thumbs.get(n), Thumbs.key(n)) { if (value == null) value = withContext(Dispatchers.Default) { Thumbs.make(n) } }
    Column(Modifier.border(1.dp, C.line).background(C.panel).clickable { NotesUi.open.value = n.id }.testTag("note-card")) {
        Box(Modifier.fillMaxWidth().aspectRatio(340f / 238f).background(if (n.dark) C.smoke else androidx.compose.ui.graphics.Color(0xFFFBFAF6))) {
            thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter) }
        }
        Column(Modifier.padding(10.dp)) {
            Text(n.title.ifEmpty { "Untitled" }, style = T.body.copy(color = C.inkHi), maxLines = 1)
            Text("${n.folder.ifEmpty { "No folder" }} · ${n.pages.size} page${if (n.pages.size == 1) "" else "s"}", style = T.small.copy(color = C.ink3, fontFamily = F.mono, fontSize = 10.sp), maxLines = 1)
            val open = n.ava.marks.count { !it.done }
            val extra = listOfNotNull(n.tags.takeIf { it.isNotEmpty() }?.joinToString(" ") { "#$it" }, if (open > 0) "$open mark${if (open == 1) "" else "s"}" else null, if (n.dirty) "not on the Pi yet" else null)
            if (extra.isNotEmpty()) Text(extra.joinToString(" · "), style = T.small.copy(color = if (n.dirty) C.amber else C.alarm.copy(alpha = .85f), fontFamily = F.mono, fontSize = 10.sp), maxLines = 1)
        }
    }
}
