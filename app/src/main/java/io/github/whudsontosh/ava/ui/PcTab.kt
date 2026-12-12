package io.github.whudsontosh.ava.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.whudsontosh.ava.AvaApp
import io.github.whudsontosh.ava.get
import io.github.whudsontosh.ava.list
import io.github.whudsontosh.ava.obj
import io.github.whudsontosh.ava.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable fun PcTab() {
    val app = AvaApp.app
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var shot by remember { mutableStateOf<ImageBitmap?>(null) }
    var shotMsg by remember { mutableStateOf("Tap refresh to see your PC's screen.") }
    var full by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var clip by remember { mutableStateOf("") }
    var lockSure by remember { mutableStateOf(false) }
    val home = HomeCache.data
    fun refresh() = scope.launch {
        shotMsg = "Getting your screen…"
        try {
            val b = app.pc.bytes("/api/screen?t=${System.currentTimeMillis()}")
            shot = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }
            shotMsg = if (shot == null) "Couldn't read the picture." else ""
        } catch (e: Exception) { shotMsg = e.message ?: "No screen" }
    }
    LaunchedEffect(lockSure) { if (lockSure) { delay(3000); lockSure = false } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        item { Wrap { Card("SCREEN", action = { Btn("REFRESH", kind = Kind.Mini) { refresh() } }) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color(0xFF020809)).border(1.dp, C.line).clickable { if (shot != null) full = true else refresh() }, contentAlignment = Alignment.Center) {
                shot?.let { Image(it, "Your PC's screen", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                if (shotMsg.isNotEmpty()) Text(shotMsg, style = T.small)
            }
        } } }
        item { Wrap { Card("WORKFLOWS") {
            val flows = home?.get("workflows").list
            if (flows.isEmpty()) Empty("Ask Ava to save a routine as a workflow.")
            flows.forEach { f -> ListRow(f["name"].str, f["description"].str, trailing = { Btn("RUN", kind = Kind.Mini) { scope.launch { try { app.pc.post("/api/workflow", obj("id" to f["id"].str)); Ui.toast("Starting ${f["name"].str}…") } catch (e: Exception) { Ui.toast(e.message ?: "") } } } }) }
        } } }
        item { Wrap { Card("OPEN ON MY PC") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(url, { url = it }, "https://…", Modifier.weight(1f), keyboard = androidx.compose.ui.text.input.KeyboardType.Uri)
                Btn("OPEN", enabled = url.isNotBlank()) { scope.launch { try { app.pc.post("/api/open", obj("url" to url.trim())); url = ""; Ui.toast("Opened on your PC") } catch (e: Exception) { Ui.toast(e.message ?: "") } } }
            }
        } } }
        item { Wrap { Card("CLIPBOARD") {
            Field(clip, { clip = it }, "Text to put on your PC's clipboard, or get what's on it.", Modifier.fillMaxWidth(), singleLine = false, minLines = 3)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("GET FROM PC", Modifier.weight(1f)) { scope.launch { try { clip = app.pc.get("/api/clipboard")["text"].str; Ui.toast(if (clip.isEmpty()) "Your PC's clipboard is empty" else "Got your PC clipboard") } catch (e: Exception) { Ui.toast(e.message ?: "") } } }
                Btn("SEND TO PC", Modifier.weight(1f)) { scope.launch { try { app.pc.post("/api/clipboard", obj("text" to clip)); Ui.toast("On your PC clipboard: paste with Ctrl+V") } catch (e: Exception) { Ui.toast(e.message ?: "") } } }
                Btn("COPY HERE", Modifier.weight(1f)) { (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Ava", clip)); Ui.toast("Copied on this device") }
            }
        } } }
        item { Wrap { Card("PC") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn(if (lockSure) "TAP AGAIN TO LOCK" else "LOCK MY PC", Modifier.weight(1f), Kind.Danger) {
                    if (!lockSure) lockSure = true else { lockSure = false; scope.launch { try { app.pc.post("/api/lock"); Ui.toast("Your PC is locked") } catch (e: Exception) { Ui.toast(e.message ?: "") } } }
                }
                Btn("TEST NOTIFICATION", Modifier.weight(1f)) { scope.launch { try { app.pc.post("/api/push-test"); Ui.toast("Sent: you'll see it when the app is in the background") } catch (e: Exception) { Ui.toast(e.message ?: "") } } }
            }
            if (home != null) Text("Ava ${home["version"].str} · ${home["system"]["monitors"].list.joinToString(", ") { it.str }}", style = T.small.copy(color = C.ink3))
            Btn("PAIR WITH A DIFFERENT PC", Modifier.fillMaxWidth()) { Ui.unpair() }
        } } }
    }
    if (full && shot != null) Dialog({ full = false }, DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var off by remember { mutableStateOf(Offset.Zero) }
        Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTransformGestures { _, pan, zoom, _ -> scale = (scale * zoom).coerceIn(1f, 6f); off += pan } }.clickable { full = false }) {
            Image(shot!!, "Your PC's screen, full size", Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = off.x, translationY = off.y), contentScale = ContentScale.Fit)
        }
    }
}
