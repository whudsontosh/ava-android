package io.github.whudsontosh.ava.ui

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.whudsontosh.ava.AvaApp
import io.github.whudsontosh.ava.MainActivity
import io.github.whudsontosh.ava.bool
import io.github.whudsontosh.ava.enc
import io.github.whudsontosh.ava.get
import io.github.whudsontosh.ava.list
import io.github.whudsontosh.ava.long
import io.github.whudsontosh.ava.str
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/** An upload in progress (or done). */
class Upload(val name: String) { var progress by mutableFloatStateOf(0f); var state by mutableStateOf("") }

/** Saves a file from the PC (or the Pi, through the PC) to Downloads, with Android's own progress notification. */
fun download(ctx: Context, path: String, name: String) {
    val app = AvaApp.app
    val req = DownloadManager.Request(Uri.parse(app.pc.url(path)))
        .addRequestHeader("Authorization", "Bearer ${app.prefs.token}")
        .setTitle(name)
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
    if (Build.VERSION.SDK_INT >= 29) req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Ava/$name")
    else req.setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_DOWNLOADS, name)
    (ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
    Ui.toast("Downloading $name to ${if (Build.VERSION.SDK_INT >= 29) "Downloads/Ava" else "Ava's folder"}…")
}

private fun nameAndSize(ctx: Context, uri: Uri): Pair<String, Long> {
    var name = "upload"; var size = -1L
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) { name = c.getString(0) ?: name; if (!c.isNull(1)) size = c.getLong(1) }
    }
    return name to size
}

@Composable fun FilesTab(activity: MainActivity) {
    val app = AvaApp.app
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<JsonElement?>(null) }
    var pi by remember { mutableStateOf<JsonElement?>(null) }
    var piPath by remember { mutableStateOf("") }
    var q by remember { mutableStateOf("") }
    val toPc = remember { mutableStateListOf<Upload>() }
    val toPi = remember { mutableStateListOf<Upload>() }

    suspend fun loadFiles() { try { files = app.pc.get("/api/files") } catch (e: Exception) { Ui.toast(e.message ?: "") } }
    suspend fun loadPi(search: String = "") {
        pi = try { app.pc.get("/api/vault?path=${enc(piPath)}${if (search.isNotEmpty()) "&q=${enc(search)}" else ""}") } catch (e: Exception) { io.github.whudsontosh.ava.obj("paired" to true, "error" to (e.message ?: "")) }
    }
    LaunchedEffect(Unit) { loadFiles(); loadPi() }
    LaunchedEffect(piPath) { loadPi() }

    fun send(uris: List<Uri>, list: MutableList<Upload>, path: (String) -> String, done: String, after: suspend () -> Unit) = scope.launch {
        for (u in uris) {
            val (name, len) = nameAndSize(ctx, u)
            val up = Upload(name); list.add(0, up)
            try {
                if (len < 0) throw Exception("Android didn't say how big this file is.")
                app.pc.upload(path(name), len, { ctx.contentResolver.openInputStream(u)!! }) { p -> up.progress = p }
                up.state = done
            } catch (e: Exception) { up.state = "FAILED"; Ui.toast(e.message ?: "Upload failed") }
        }
        after()
    }
    val pickPc = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) send(uris, toPc, { "/api/upload?name=${enc(it)}" }, "ON YOUR PC") { loadFiles() } }
    val into = piPath
    val pickPi = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) send(uris, toPi, { "/api/vault/upload?path=${enc(into)}&name=${enc(it)}" }, "ON THE PI") { loadPi() } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val p = pi
        if (p != null && p["paired"].bool) item { Wrap { Card("ON MY PI" + if (p["name"].str.isNotEmpty()) " · ${p["name"].str.uppercase()}" else "") {
            Field(q, { q = it }, "Find on the Pi…", Modifier.fillMaxWidth(), ime = ImeAction.Search, onIme = { scope.launch { loadPi(q.trim()) } })
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("PI", style = T.button.copy(color = C.cyan), modifier = Modifier.clickable { piPath = ""; q = "" }.padding(4.dp))
                var acc = ""
                for (part in piPath.split('/').filter { it.isNotEmpty() }) {
                    acc = if (acc.isEmpty()) part else "$acc/$part"; val target = acc
                    Text("/", style = T.small); Text(part, style = T.button.copy(color = C.cyan), modifier = Modifier.clickable { piPath = target; q = "" }.padding(4.dp))
                }
            }
            if (p["error"].str.isNotEmpty()) Empty(p["error"].str)
            val items = p["items"].list
            for (it in items) {
                val name = it["name"].str.ifEmpty { it["path"].str.substringAfterLast('/') }
                if (it["type"].str == "dir") ListRow("▸ $name", onClick = { piPath = it["path"].str; q = "" })
                else ListRow(if (p["search"].str.isNotEmpty()) it["path"].str else name, "${size(it["size"].long)}${if (it["mtime"].str.isNotEmpty()) " · ${it["mtime"].str.take(10)}" else ""}",
                    trailing = { Btn("GET", kind = Kind.Mini) { download(ctx, "/api/vault/file?path=${enc(it["path"].str)}", name) } })
            }
            if (items.isEmpty() && p["error"].str.isEmpty()) Empty(if (p["search"].str.isNotEmpty()) "Nothing found." else "This folder is empty.")
            if (p["total"].long > items.size) Empty("…and ${p["total"].long - items.size} more")
            Btn("UPLOAD HERE", Modifier.fillMaxWidth()) { pickPi.launch(arrayOf("*/*")) }
            toPi.forEach { UploadRow(it) }
            if (p["totalBytes"].long > 0) Text("${size(p["free"].long)} free of ${size(p["totalBytes"].long)}", style = T.small.copy(color = C.ink3))
        } } }
        item { Wrap { Card("SEND TO MY PC") {
            Btn("CHOOSE FILES OR PHOTOS", Modifier.fillMaxWidth(), Kind.Primary) { pickPc.launch(arrayOf("*/*")) }
            toPc.forEach { UploadRow(it) }
            files?.let { Text("On your PC: ${it["folder"].str}", style = T.small.copy(color = C.ink3)) }
        } } }
        val all = files?.get("files").list
        val to = all.filter { it["folder"].str != "From phone" }; val from = all.filter { it["folder"].str == "From phone" }
        item { Wrap { Card("FROM MY PC") {
            if (to.isEmpty()) Empty("Ask Ava on your PC to \"send this to my phone\", or drop files into the Ava Share folder.")
            to.take(60).forEach { f -> FileRow(f) { download(ctx, "/api/file?path=${enc(f["path"].str)}", f["name"].str) } }
        } } }
        item { Wrap { Card("SENT FROM THIS DEVICE") {
            if (from.isEmpty()) Empty("Nothing sent yet.")
            from.take(60).forEach { f -> FileRow(f) { download(ctx, "/api/file?path=${enc(f["path"].str)}", f["name"].str) } }
        } } }
    }
}

@Composable private fun FileRow(f: JsonElement, get: () -> Unit) =
    ListRow(f["name"].str, "${size(f["size"].long)} · ${ago(f["mtime"].long)}", trailing = { Btn("GET", kind = Kind.Mini, onClick = get) })

@Composable private fun UploadRow(u: Upload) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(u.name, style = T.small.copy(color = C.ink), modifier = Modifier.weight(1f), maxLines = 1)
        if (u.state.isEmpty()) Box(Modifier.width(90.dp).height(4.dp).background(C.line)) { Box(Modifier.fillMaxWidth(u.progress).height(4.dp).background(C.cyan)) }
        else Tag(u.state, if (u.state == "FAILED") C.alarm else C.mint)
    }
}
