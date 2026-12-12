package io.github.whudsontosh.ava.notes

import android.content.Context
import android.util.Log
import io.github.whudsontosh.ava.AvaApp
import io.github.whudsontosh.ava.Pc
import io.github.whudsontosh.ava.Prefs
import io.github.whudsontosh.ava.await
import io.github.whudsontosh.ava.enc
import io.github.whudsontosh.ava.get
import io.github.whudsontosh.ava.list
import io.github.whudsontosh.ava.obj
import io.github.whudsontosh.ava.str
import io.github.whudsontosh.ava.ui.Ui
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Notes JSON: every field written (the Pi and the web app expect them all). */
val NJ = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false; isLenient = true }

class Offline(message: String) : IOException(message)

/**
 * Notes: kept on this device first (one file per note), synced to the Pi. Straight to the Pi when this device is
 * paired with it (works with the PC off), otherwise through Ava on the PC.
 */
class NotesRepo(ctx: Context, private val prefs: Prefs, private val pc: Pc) {
    private val dir = File(ctx.filesDir, "notes").apply { mkdirs() }
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = LinkedHashMap<String, Note>()
    private var loaded = false

    private val _notes = MutableStateFlow<List<Note>>(emptyList())
    /** Every note on this device (not the deleted ones), newest first. A new list after each change. */
    val notes: StateFlow<List<Note>> = _notes
    val folders = MutableStateFlow<List<String>>(emptyList())
    val route = MutableStateFlow("offline") // direct | pc | offline
    val lastSync = MutableStateFlow(0L)
    val syncError = MutableStateFlow("")
    val piMissing = MutableStateFlow(false)
    val syncing = MutableStateFlow(false)
    /** Bumped when a note changed under the editor (Ava's layer, or a newer version from elsewhere). */
    val changedFromOutside = MutableStateFlow<Pair<String, Long>?>(null)
    /** The note open in the editor: its in-memory copy is the one to update. */
    @Volatile var openId: String? = null

    init {
        io.launch { load() }
        AvaApp.app.scope.launch { pc.events.collect { e -> if (e.type == "note") io.launch { avaLayerChanged(e.data["id"].str) } } }
    }

    // ---- this device -------------------------------------------------------------------------------------------
    @Synchronized private fun load() {
        if (loaded) return
        dir.listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
            try { val n = NJ.decodeFromString(Note.serializer(), f.readText()); cache[n.id] = n } catch (e: Exception) { Log.w("Ava", "bad note file ${f.name}", e) }
        }
        folders.value = (AvaApp.app.getSharedPreferences("ava", 0).getString("noteFolders", "") ?: "").split('\n').filter { it.isNotEmpty() }
        loaded = true
        publish()
    }

    private fun publish() {
        _notes.value = synchronized(this) { cache.values.filter { !it.deleted }.sortedWith(compareByDescending<Note> { it.updated ?: "" }.thenByDescending { it.local }) }
    }

    fun get(id: String): Note? = synchronized(this) { load(); cache[id] }
    fun all(): List<Note> = synchronized(this) { load(); cache.values.toList() }

    /** Saves a note on this device (on a background thread). */
    fun put(n: Note, publishNow: Boolean = true) {
        synchronized(this) { cache[n.id] = n }
        io.launch { val text = NJ.encodeToString(Note.serializer(), n); synchronized(dir) { File(dir, "${n.id}.json.tmp").also { it.writeText(text) }.renameTo(File(dir, "${n.id}.json")) } }
        if (publishNow) publish()
    }

    private fun drop(id: String) { synchronized(this) { cache.remove(id) }; File(dir, "$id.json").delete(); publish() }

    fun setFolders(list: List<String>) {
        folders.value = list.distinct().sorted()
        AvaApp.app.getSharedPreferences("ava", 0).edit().putString("noteFolders", folders.value.joinToString("\n")).apply()
    }

    fun create(folder: String): Note {
        val d = java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault()).format(java.util.Date())
        val n = Note(id = rid("n"), title = "Notes $d", folder = folder, pages = listOf(NPage(rid("p"))), dirty = true, local = System.currentTimeMillis())
        put(n); later(2000)
        return n
    }

    /** The editor changed the note: save here now, send to the Pi a few seconds later. */
    fun changed(n: Note) { n.dirty = true; n.local = System.currentTimeMillis(); put(n, publishNow = false); later(5000) }
    fun flush(n: Note) { put(n) }

    fun delete(n: Note) { n.deleted = true; put(n); later(300) }

    // ---- the route to the Pi -----------------------------------------------------------------------------------
    private val piHttp by lazy { pc.http.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }

    /** Calls the Pi's notes API: straight to it if paired, else through the PC. Throws Offline if neither works. */
    suspend fun pi(method: String, sub: String, query: Map<String, String> = emptyMap(), body: JsonElement? = null): Pair<Int, JsonElement> {
        val qs = query.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        if (prefs.piDirect) {
            try {
                val req = Request.Builder().url("${prefs.piUrl}$sub${if (qs.isNotEmpty()) "?$qs" else ""}")
                    .header("Authorization", "Bearer ${prefs.piToken}")
                    .method(method, body?.toString()?.toRequestBody("application/json".toMediaType()) ?: if (method == "GET") null else ByteArray(0).toRequestBody())
                    .build()
                val r = withContext(Dispatchers.IO) { piHttp.newCall(req).await().use { it.code to Pc.parse(it.body?.string()) } }
                if (r.first == 401) {
                    prefs.forgetPi()
                    Ui.toast("Your Pi no longer knows this device: connect again from the Notes tab.")
                } else { route.value = "direct"; return r }
            } catch (e: IOException) { /* try through the PC */ }
        }
        val (code, j) = try {
            pc.send("/api/notes/via?sub=${enc(sub)}${if (qs.isNotEmpty()) "&$qs" else ""}", method, body ?: if (method == "GET") null else JsonObject(emptyMap()))
        } catch (e: IOException) { route.value = "offline"; throw Offline("Offline") }
        if (code == 409 && sub == "/notes" && Regex("pair it|Pi first", RegexOption.IGNORE_CASE).containsMatchIn(j["error"].str)) { piMissing.value = true; route.value = "offline"; throw Offline(j["error"].str) }
        if (code == 502) { route.value = "offline"; throw Offline(j["error"].str.ifEmpty { "The PC can't reach the Pi." }) }
        route.value = "pc"; piMissing.value = false
        return code to j
    }

    // ---- sync --------------------------------------------------------------------------------------------------
    private val lock = Mutex()
    private var timer: Job? = null
    private var ticker: Job? = null

    fun later(ms: Long) { timer?.cancel(); timer = io.launch { delay(ms); syncNow() } }
    fun onForeground() { ticker?.cancel(); ticker = io.launch { while (true) { syncNow(); delay(30_000) } } }
    fun onBackground() { ticker?.cancel(); io.launch { syncNow() } }

    /** Syncs now. With `wait`, a sync already running is waited for (and this one runs after it) instead of skipped. */
    suspend fun syncNow(wait: Boolean = false) {
        if (!prefs.paired && !prefs.piDirect) return
        if (lock.isLocked && !wait) { later(3000); return }
        lock.withLock {
            syncing.value = true
            try { syncOnce(); lastSync.value = System.currentTimeMillis(); syncError.value = "" }
            catch (e: Offline) { syncError.value = e.message ?: "Offline" }
            catch (e: Exception) { Log.w("Ava", "notes sync", e); syncError.value = e.message ?: e.toString() }
            finally { syncing.value = false; publish() }
        }
    }

    private suspend fun syncOnce() {
        val idx = pi("GET", "/notes").second
        setFolders(idx["folders"].list.map { it.str }.filter { it.isNotEmpty() } + folders.value)
        val sent = HashSet<String>()
        // 1. send what changed here
        for (n in all().filter { it.dirty || it.deleted }) {
            if (n.deleted) { if (n.urev > 0) try { pi("POST", "/notes/delete", body = obj("id" to n.id)) } catch (_: Offline) {}; drop(n.id); continue }
            val sentAt = n.local
            val body = obj("id" to n.id, "title" to n.title, "folder" to n.folder, "tags" to n.tags, "paper" to n.paper, "dark" to n.dark,
                "pages" to NJ.encodeToJsonElement(n.pages), "base_urev" to n.urev)
            val (code, j) = pi("PUT", "/notes/put", body = body)
            if (code == 200) {
                sent.add(n.id)
                val cur = get(n.id) ?: continue
                cur.urev = j["urev"].str.toIntOrNull() ?: cur.urev; cur.arev = j["arev"].str.toIntOrNull() ?: cur.arev; cur.updated = j["updated"].str.ifEmpty { cur.updated }
                if (cur.local <= sentAt) cur.dirty = false
                put(cur, publishNow = false)
            } else if (code == 409 && j["note"] != null) {
                // Changed on another device too: keep both. The other version keeps the note; this one becomes a copy.
                val theirs = NJ.decodeFromJsonElement<Note>(j["note"]!!)
                val mine = Note(id = rid("n"), title = "${n.title} (this device's copy)", folder = n.folder, tags = n.tags, paper = n.paper, dark = n.dark, pages = n.pages, dirty = true, local = System.currentTimeMillis())
                put(theirs); put(mine)
                if (openId == n.id) changedFromOutside.value = n.id to System.nanoTime()
                Ui.toast("\"${n.title}\" was changed on another device too: kept both.")
            } else syncError.value = j["error"].str.ifEmpty { "The Pi answered $code." }
        }
        // 2. take what changed elsewhere (or Ava's marks)
        for (s in idx["notes"].list) {
            val id = s["id"].str
            val l = get(id)
            val urev = s["urev"].str.toIntOrNull() ?: 0; val arev = s["arev"].str.toIntOrNull() ?: 0
            if (l == null || (!l.dirty && (urev > l.urev || arev > l.arev))) {
                val (code, j) = pi("GET", "/notes/get", mapOf("id" to id))
                if (code != 200 || j["id"].str.isEmpty()) continue
                val full = NJ.decodeFromJsonElement<Note>(j)
                if (l != null && openId == id) {
                    // Keep the editor's object; take the new content into it.
                    l.title = full.title; l.folder = full.folder; l.tags = full.tags; l.paper = full.paper; l.dark = full.dark
                    l.pages = full.pages; l.urev = full.urev; l.arev = full.arev; l.ava = full.ava; l.updated = full.updated
                    put(l); changedFromOutside.value = id to System.nanoTime()
                } else put(full, publishNow = false)
            } else if (l.dirty && arev > l.arev) {
                // Unsaved ink here: take only Ava's layer.
                val (code, j) = pi("GET", "/notes/get", mapOf("id" to id))
                if (code == 200) { val full = NJ.decodeFromJsonElement<Note>(j); l.ava = full.ava; l.arev = full.arev; put(l, publishNow = false); if (openId == id) changedFromOutside.value = id to System.nanoTime() }
            }
        }
        // 3. deleted elsewhere (not a note this sync just sent: the list above was fetched before it was there)
        val there = idx["notes"].list.map { it["id"].str }.toHashSet()
        for (l in all()) if (l.id !in there && l.id !in sent && !l.dirty && l.urev > 0) {
            drop(l.id)
            if (openId == l.id) changedFromOutside.value = l.id to System.nanoTime()
        }
    }

    /** Ava changed a note (marks, typed text, diagram, quiz): fetch her layer. */
    private suspend fun avaLayerChanged(id: String) {
        try {
            val (code, j) = pi("GET", "/notes/get", mapOf("id" to id))
            if (code != 200) return
            val l = get(id) ?: return
            val full = NJ.decodeFromJsonElement<Note>(j)
            l.ava = full.ava; l.arev = full.arev
            put(l)
            if (openId == id) changedFromOutside.value = id to System.nanoTime()
        } catch (_: Exception) { /* the next sync */ }
    }

    /** Tick a mark done, or remove marks, diagrams, typed text or quizzes. Shown at once; the Pi is told. */
    suspend fun avaChange(n: Note, done: List<String> = emptyList(), remove: List<String> = emptyList()) {
        val a = n.ava; val gone = remove.toSet()
        a.marks = a.marks.map { if (it.id in done) it.copy(done = true) else it }.filter { it.id !in gone }
        a.diagrams = a.diagrams.filter { it.id !in gone }; a.quizzes = a.quizzes.filter { it.id !in gone }; a.texts = a.texts.filter { it.id !in gone }
        put(n)
        try {
            val (code, j) = pi("POST", "/notes/ava", body = obj("id" to n.id, "done" to done, "remove" to remove))
            if (code == 200) { n.arev = j["arev"].str.toIntOrNull() ?: n.arev; j["ava"]?.let { n.ava = NJ.decodeFromJsonElement<AvaLayer>(it) }; put(n) }
        } catch (_: Offline) { Ui.toast("Saved here; the Pi gets it when it can be reached.") }
    }

    fun newFolder(f: String) {
        setFolders(folders.value + f)
        io.launch { try { pi("POST", "/notes/folder", body = obj("folder" to f)) } catch (_: Exception) {} }
    }

    /** Pairs this device with the Pi itself (a one-time code from the PC, then the Pi's own public address). */
    suspend fun connectDirect() {
        val r = pc.post("/api/notes/direct")
        val url = r["url"].str.trimEnd('/')
        val req = Request.Builder().url("$url/pair").post(obj("code" to r["code"].str, "device" to "${android.os.Build.MODEL} (Ava app)").toString().toRequestBody("application/json".toMediaType())).build()
        val j = withContext(Dispatchers.IO) { piHttp.newCall(req).await().use { resp -> val b = Pc.parse(resp.body?.string()); if (!resp.isSuccessful || b["token"].str.isEmpty()) throw IOException(b["error"].str.ifEmpty { "Your Pi answered ${resp.code}" }); b } }
        prefs.piUrl = url; prefs.piToken = j["token"].str; prefs.piName = j["name"].str.ifEmpty { r["name"].str }
        Ui.toast("Connected straight to ${prefs.piName}: notes now save there even when your PC is off.")
        io.launch { syncNow() }
    }

    /** Makes sure the note is on the Pi (Ava's marks attach to it there). */
    suspend fun ensureOnPi(n: Note) {
        flush(n)
        // Twice at most: a sync already running may have started before the latest strokes.
        for (i in 0 until 2) { val cur = get(n.id); if (cur == null || (!cur.dirty && cur.urev > 0)) break; syncNow(wait = true) }
        val fresh = get(n.id)
        if (fresh == null || fresh.dirty || fresh.urev == 0)
            throw IOException(if (piMissing.value) "Notes need your Pi: set it up in Ava → Settings → Storage." else "This note isn't on your Pi yet (the Pi can't be reached). Try again in a moment.")
    }
}
