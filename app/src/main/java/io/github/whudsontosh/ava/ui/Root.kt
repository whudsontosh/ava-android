package io.github.whudsontosh.ava.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import io.github.whudsontosh.ava.AvaApp
import io.github.whudsontosh.ava.LiveService
import io.github.whudsontosh.ava.MainActivity
import io.github.whudsontosh.ava.Pc
import io.github.whudsontosh.ava.R
import io.github.whudsontosh.ava.notes.NotesTab
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** App-wide UI state: which tab is showing, the toast line. */
object Ui {
    val tab = mutableStateOf("home")
    val toastText = mutableStateOf<String?>(null)
    private var toastAt = 0L
    fun toast(t: String) { toastText.value = t; toastAt = System.currentTimeMillis() }
    internal fun toastAge() = System.currentTimeMillis() - toastAt
    /** Set while the notes editor is open: hides Ava's header so the page gets the room. */
    val focus = mutableStateOf(false)
    /** Paired with a PC (false shows the pairing screen). */
    val paired = mutableStateOf(AvaApp.app.prefs.paired)
    fun unpair() { AvaApp.app.prefs.unpair(); LiveService.stop(AvaApp.app); AvaApp.app.pc.reconnect(); paired.value = false }
}

val TABS = listOf("home" to "HOME", "ask" to "ASK", "study" to "STUDY", "pc" to "PC", "files" to "FILES", "notes" to "NOTES")

@Composable fun AvaRoot(activity: MainActivity) {
    val app = AvaApp.app
    val paired = Ui.paired.value
    LaunchedEffect(Unit) {
        app.pc.unpaired.collect {
            Ui.unpair()
            Ui.toast("Your PC no longer knows this phone. Pair again from Ava → Settings → Phone.")
        }
    }
    Box(Modifier.fillMaxSize().background(C.night)) {
        GridBackground()
        if (!paired) PairScreen(activity) { Ui.paired.value = true } else AppShell(activity)
        Toast()
    }
}

@Composable private fun GridBackground() {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val step = 40.dp.toPx(); val c = Color(0x0F6EDCD2)
        var x = 0f; while (x < size.width) { drawLine(c, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 1f); x += step }
        var y = 0f; while (y < size.height) { drawLine(c, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1f); y += step }
    }
}

@Composable private fun Toast() {
    val t = Ui.toastText.value
    LaunchedEffect(t) { if (t != null) { delay(4200); if (Ui.toastAge() >= 4000) Ui.toastText.value = null } }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = 76.dp), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(t != null, enter = fadeIn(), exit = fadeOut()) {
            Text(t ?: "", style = T.small.copy(color = C.inkHi), modifier = Modifier.padding(horizontal = 18.dp).widthIn(max = 520.dp)
                .background(Color(0xF00A1A1C)).border(1.dp, C.lineHi).clickable { Ui.toastText.value = null }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("toast"))
        }
    }
}

// ---- pairing -------------------------------------------------------------------------------------------------------
@Composable private fun PairScreen(activity: MainActivity, onPaired: () -> Unit) {
    val app = AvaApp.app
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(Build.MODEL.take(40).ifEmpty { "Android phone" }) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    fun pair(l: String) {
        if (busy) return
        busy = true; err = ""
        scope.launch {
            try {
                val (base, token, pc) = Pc.pair(l, name.trim().ifEmpty { "Android phone" })
                app.prefs.base = base; app.prefs.token = token; app.prefs.pcName = pc; app.prefs.noticeSeq = 0
                app.pc.reconnect(); app.pc.want(); app.pc.release()
                activity.requestNotifications()
                onPaired()
            } catch (e: Exception) { err = e.message ?: "Pairing failed." } finally { busy = false }
        }
    }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.ic_notification), null, Modifier.size(56.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(C.cyan))
        Text("AVA", style = T.title.copy(fontFamily = F.mono, fontSize = 22.sp, letterSpacing = 6.sp))
        Text("On your PC, open Ava → Settings → Phone and press PAIR A PHONE. Then scan the code it shows.", style = T.body.copy(color = C.ink2, textAlign = TextAlign.Center), modifier = Modifier.widthIn(max = 380.dp))
        Column(Modifier.widthIn(max = 380.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("NAME THIS DEVICE", style = T.label)
            Field(name, { name = it.take(40) }, "Android phone", Modifier.fillMaxWidth())
            Btn(if (busy) "PAIRING…" else "SCAN PAIRING CODE", Modifier.fillMaxWidth(), Kind.Primary, enabled = !busy) {
                val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
                GmsBarcodeScanning.getClient(activity, opts).startScan()
                    .addOnSuccessListener { b -> b.rawValue?.let { pair(it) } }
                    .addOnFailureListener { err = "Couldn't scan. Try again, or paste the link instead." }
            }
            Spacer(Modifier.height(6.dp))
            Text("OR PASTE THE PAIRING LINK", style = T.label)
            Field(link, { link = it }, "https://…/#pair=…", Modifier.fillMaxWidth().testTag("pair-link"))
            Btn("CONNECT", Modifier.fillMaxWidth().testTag("pair-connect"), enabled = !busy && link.isNotBlank()) { pair(link) }
            if (err.isNotEmpty()) Text(err, style = T.small.copy(color = C.alarm))
        }
    }
}

// ---- the app -------------------------------------------------------------------------------------------------------
@Composable private fun AppShell(activity: MainActivity) {
    val app = AvaApp.app
    val connected by app.pc.connected.collectAsState()
    val tab = Ui.tab.value
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 720.dp
        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            if (!(Ui.focus.value && tab == "notes")) Header(connected, app.prefs.pcName)
            Row(Modifier.weight(1f)) {
                if (wide) Rail(tab)
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (tab) {
                        "home" -> HomeTab(activity)
                        "ask" -> AskTab()
                        "pc" -> PcTab()
                        "files" -> FilesTab(activity)
                        "notes" -> NotesTab(activity)
                        "study" -> io.github.whudsontosh.ava.study.StudyTab(activity)
                    }
                }
            }
            if (!wide) BottomTabs(tab)
        }
    }
}

@Composable private fun Header(connected: Boolean, pc: String) {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) { while (true) { now = Date(); delay(15_000) } }
    Row(Modifier.fillMaxWidth().background(C.cyan).padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(if (connected) C.accentInk else Color(0xFFB0303A), CircleShape).testTag(if (connected) "dot-on" else "dot-off"))
        Spacer(Modifier.width(10.dp))
        Text("AVA", style = T.button.copy(color = C.accentInk, letterSpacing = 4.sp))
        Spacer(Modifier.width(10.dp))
        Text(pc, style = T.button.copy(color = C.accentInk.copy(alpha = .7f)), modifier = Modifier.weight(1f))
        Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(now), style = T.button.copy(color = C.accentInk))
    }
}

@Composable private fun BottomTabs(tab: String) {
    Row(Modifier.fillMaxWidth().background(Color(0xF0040E0F)).border(1.dp, C.line).navigationBarsPadding().height(56.dp)) {
        for ((id, label) in TABS) TabButton(id, label, tab == id, Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable private fun Rail(tab: String) {
    Column(Modifier.width(92.dp).fillMaxHeight().background(Color(0xF0040E0F)).border(1.dp, C.line).navigationBarsPadding()) {
        for ((id, label) in TABS) TabButton(id, label, tab == id, Modifier.fillMaxWidth().height(64.dp))
    }
}

@Composable private fun TabButton(id: String, label: String, on: Boolean, modifier: Modifier) {
    Box(modifier.background(if (on) C.cyanHi else Color.Transparent).clickable { Ui.tab.value = id }.testTag("tab-$id"), contentAlignment = Alignment.Center) {
        Text(label, style = T.button.copy(color = if (on) C.accentInk else C.ink2, fontSize = 11.sp))
    }
}
