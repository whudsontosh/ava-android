package io.github.whudsontosh.ava.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.whudsontosh.ava.AvaApp
import io.github.whudsontosh.ava.LiveService
import io.github.whudsontosh.ava.MainActivity
import io.github.whudsontosh.ava.bool
import io.github.whudsontosh.ava.get
import io.github.whudsontosh.ava.isNull
import io.github.whudsontosh.ava.list
import io.github.whudsontosh.ava.long
import io.github.whudsontosh.ava.num
import io.github.whudsontosh.ava.obj
import io.github.whudsontosh.ava.str
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** The latest Home data, kept between visits so the tab opens instantly. */
object HomeCache { var data: JsonElement? = null }

fun parseTime(s: String): Long = try { OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (_: Exception) {
    try { Instant.parse(s).toEpochMilli() } catch (_: Exception) {
        try { LocalDateTime.parse(s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (_: Exception) {
            try { LocalDate.parse(s.take(10)).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (_: Exception) { 0L }
        }
    }
}
fun clock(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))
fun dayName(ms: Long, long: Boolean = false): String = SimpleDateFormat(if (long) "EEEE, MMM d" else "EEE", Locale.getDefault()).format(Date(ms))
fun ago(ms: Long): String {
    val m = ((System.currentTimeMillis() - ms) / 60_000).toInt()
    return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 1440 -> "${(m / 60.0).roundToInt()} h ago"; m < 2880 -> "yesterday"; else -> "${m / 1440} days ago" }
}
fun size(n: Long): String = when {
    n < 1024 -> "$n B"; n < 1024L * 1024 -> "${n / 1024} KB"
    n < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", n / 1048576.0)
    else -> String.format(Locale.US, "%.2f GB", n / 1073741824.0)
}
private fun sameDay(a: Long, b: Long): Boolean {
    val z = ZoneId.systemDefault()
    return Instant.ofEpochMilli(a).atZone(z).toLocalDate() == Instant.ofEpochMilli(b).atZone(z).toLocalDate()
}

private data class Ev(val title: String, val s: Long, val e: Long, val allDay: Boolean, val where: String)

@Composable fun HomeTab(activity: MainActivity) {
    val app = AvaApp.app
    val scope = rememberCoroutineScope()
    var d by remember { mutableStateOf(HomeCache.data) }
    var err by remember { mutableStateOf("") }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    suspend fun load() { try { d = app.pc.get("/api/home"); HomeCache.data = d; err = "" } catch (e: Exception) { if (d == null) err = e.message ?: "Can't reach your PC." } }
    LaunchedEffect(Unit) { while (true) { load(); now = System.currentTimeMillis(); delay(60_000) } }

    val evs = d?.get("week").list.map { Ev(it["title"].str, parseTime(it["start"].str), parseTime(it["end"].str.ifEmpty { it["start"].str }), it["allDay"].bool, it["location"].str) }
    val w = d?.get("weather")
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(vertical = 10.dp)) {
                Text(clock(now), style = T.body.copy(fontFamily = F.numerals, fontWeight = FontWeight.Light, fontSize = 64.sp, lineHeight = 64.sp, color = C.inkHi))
                if (w != null && !w.isNull) Row(verticalAlignment = Alignment.Bottom) {
                    Text("${w["now"]["temp"].num.roundToInt()}°", style = T.body.copy(fontFamily = F.numerals, fontSize = 30.sp, color = C.cyan))
                    Text("  ${w["now"]["text"].str} · feels ${w["now"]["feels"].num.roundToInt()}°", style = T.small)
                } else if (d != null) Text(if (d["city"].str.isEmpty()) "Set your city on the PC: Home → weather" else "Weather unavailable", style = T.small)
                val next = evs.firstOrNull { !it.allDay && it.s > now }
                Text(
                    if (next != null) "Next: ${next.title} · ${if (sameDay(next.s, now)) clock(next.s) else dayName(next.s) + " " + clock(next.s)}"
                    else if (d != null) "Nothing else on your calendar this week." else err.ifEmpty { "Connecting to your PC…" },
                    style = T.body.copy(color = if (err.isNotEmpty() && d == null) C.amber else C.ink2),
                )
            }
        }
        item { NotificationsCard(activity) }
        val home = d ?: return@LazyColumn
        item {
            Wrap { Card("TODAY") {
                val sod = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(); val eod = sod + 86_400_000
                val today = evs.filter { it.s < eod && it.e > sod }
                if (today.isEmpty()) Empty("Nothing today.")
                today.forEach { ListRow(it.title + if (it.where.isNotEmpty()) " · ${it.where}" else "", lead = if (it.allDay) "All day" else clock(it.s)) }
            } }
        }
        item {
            Wrap { Card("INBOX", action = { Btn("SYNC", kind = Kind.Mini, enabled = !home["syncing"].bool) { scope.launch { try { app.pc.post("/api/sync"); Ui.toast("Syncing your calendar and inbox…"); delay(2500); load() } catch (e: Exception) { Ui.toast(e.message ?: "") } } } }) {
                val inbox = home["inbox"]
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(if (inbox.isNull) "–" else inbox["unread"].long.toString(), style = T.body.copy(fontFamily = F.numerals, fontSize = 34.sp, color = C.cyan))
                    Text(if (inbox.isNull) "  Sync to check your inbox" else "  unread", style = T.small)
                }
                inbox["items"].list.forEach { m -> ListRow(m["subject"].str, m["from"].str, trailing = { if (m["needs"].str.isNotEmpty()) Tag(m["needs"].str) }) }
                val synced = when { home["syncing"].bool -> "Syncing…"; home["syncError"].str.isNotEmpty() -> "Sync failed: ${home["syncError"].str}"; !home["syncedAt"].isNull -> "Synced ${ago(home["syncedAt"].long)}"; else -> "Not synced yet." }
                Text(synced, style = T.small.copy(color = C.ink3))
            } }
        }
        item {
            Wrap { Card("THIS WEEK") {
                val days = w["days"].list
                for (i in 0 until 7) {
                    val day = LocalDate.now().plusDays(i.toLong())
                    val d0 = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(); val d1 = d0 + 86_400_000
                    val list = evs.filter { it.s < d1 && it.e > d0 }
                    val f = days.firstOrNull { it["date"].str == day.toString() }
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row { Text(if (i == 0) "Today" else dayName(d0, true), style = T.body.copy(color = if (i == 0) C.cyan else C.inkHi), modifier = Modifier.weight(1f))
                            if (f != null) Text("${f["text"].str}, ${f["hi"].num.roundToInt()}° / ${f["lo"].num.roundToInt()}°", style = T.small.copy(color = C.ink3)) }
                        if (list.isEmpty()) Text("Free", style = T.small.copy(color = C.ink3))
                        list.forEach { Row { Text(if (it.allDay) "All day" else clock(it.s), style = T.small.copy(color = C.cyan, fontFamily = F.mono), modifier = Modifier.width(76.dp)); Text(it.title, style = T.small.copy(color = C.ink)) } }
                    }
                }
            } }
        }
        item {
            Wrap { Card("REMINDERS") {
                val rems = home["reminders"].list
                if (rems.isEmpty()) Empty("No reminders.")
                rems.forEach { r -> val due = parseTime(r["due"].str); ListRow(r["text"].str, lead = if (sameDay(due, now)) clock(due) else "${dayName(due)} ${clock(due)}", trailing = { if (r["repeat"].str.isNotEmpty()) Tag(r["repeat"].str) }) }
            } }
        }
        item {
            Wrap { Card("FORECAST") {
                w["days"].list.forEachIndexed { i, x ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (i == 0) "Today" else dayName(LocalDate.parse(x["date"].str).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()), style = T.small.copy(color = C.inkHi), modifier = Modifier.width(64.dp))
                        Text(x["text"].str + if (x["pop"].num >= 20) " · ${x["pop"].num.roundToInt()}%" else "", style = T.small, modifier = Modifier.weight(1f))
                        Text("${x["lo"].num.roundToInt()}°", style = T.small.copy(color = C.ink3), modifier = Modifier.width(40.dp))
                        Text("${x["hi"].num.roundToInt()}°", style = T.small.copy(color = C.inkHi), modifier = Modifier.width(40.dp))
                    }
                }
                Text("Weather from Open-Meteo (CC BY 4.0)", style = T.small.copy(color = C.ink3, fontSize = 11.sp))
            } }
        }
        item {
            Wrap { Card("NOTES") {
                var note by remember { mutableStateOf("") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(note, { note = it.take(120) }, "Quick note…", Modifier.weight(1f))
                    Btn("SAVE", enabled = note.isNotBlank()) { val t = note.trim(); scope.launch { try { app.pc.post("/api/note", obj("text" to t)); note = ""; Ui.toast("Note saved"); load() } catch (e: Exception) { Ui.toast(e.message ?: "") } } }
                }
                val notes = home["notes"].list
                if (notes.isEmpty()) Empty("No notes yet.")
                notes.forEach { ListRow(it.str) }
            } }
        }
    }
}

@Composable fun Wrap(content: @Composable () -> Unit) = Column(Modifier.widthIn(max = 760.dp).fillMaxWidth()) { content() }

@Composable fun Tag(t: String, color: Color = C.amber) =
    Text(t.uppercase(), style = T.label.copy(color = color, fontSize = 10.sp), modifier = Modifier.border(1.dp, color.copy(alpha = .6f)).padding(horizontal = 6.dp, vertical = 2.dp))

@Composable private fun NotificationsCard(activity: MainActivity) {
    val app = AvaApp.app
    var live by remember { mutableStateOf(app.prefs.stayConnected) }
    var granted by remember { mutableStateOf(Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) }
    LaunchedEffect(Unit) { while (true) { delay(2000); granted = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED } }
    Wrap { Card("NOTIFICATIONS") {
        if (!granted) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Get reminders, heads-ups and answers as notifications.", style = T.small, modifier = Modifier.weight(1f))
            Btn("TURN ON", kind = Kind.Primary) { activity.requestNotifications() }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Stay connected", style = T.body)
                Text(if (live) "Notifications arrive at once. Uses a little more battery." else "Off: Ava's notifications arrive within about 15 minutes when the app isn't open.", style = T.small.copy(color = C.ink3))
            }
            Switch(live, { on -> live = on; app.prefs.stayConnected = on; if (on) LiveService.start(activity) else LiveService.stop(activity) },
                colors = SwitchDefaults.colors(checkedThumbColor = C.accentInk, checkedTrackColor = C.cyan, uncheckedTrackColor = C.smoke2, uncheckedBorderColor = C.lineHi),
                modifier = Modifier.testTag("live"))
        }
    } }
}
