package io.github.whudsontosh.ava.study

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.whudsontosh.ava.MainActivity
import io.github.whudsontosh.ava.ui.Btn
import io.github.whudsontosh.ava.ui.C
import io.github.whudsontosh.ava.ui.Card
import io.github.whudsontosh.ava.ui.Empty
import io.github.whudsontosh.ava.ui.F
import io.github.whudsontosh.ava.ui.Field
import io.github.whudsontosh.ava.ui.Kind
import io.github.whudsontosh.ava.ui.ListRow
import io.github.whudsontosh.ava.ui.T
import io.github.whudsontosh.ava.ui.Ui
import io.github.whudsontosh.ava.ui.Wrap
import io.github.whudsontosh.ava.ui.clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private val DAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
private fun left(ms: Long): String { val m = ((ms + 59_999) / 60_000).coerceAtLeast(1); return if (m >= 60) "${m / 60} h ${String.format(java.util.Locale.US, "%02d", m % 60)}" else "$m min" }

@Composable fun StudyTab(activity: MainActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by Study.state.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var perms by remember { mutableStateOf(listOf(false, false, false, false)) }
    var picking by remember { mutableStateOf(false) }
    var site by remember { mutableStateOf("") }
    var pom by remember(st.settings.pomodoro.on) { mutableStateOf(st.settings.pomodoro.on) }
    LaunchedEffect(Unit) { Study.refresh(ctx) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            perms = listOf(StudyPerms.usage(ctx), StudyPerms.overlay(ctx), StudyPerms.vpn(ctx), StudyPerms.dnd(ctx))
            delay(1500)
        }
    }
    val vpnAsk = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { StudyService.sync(ctx) }
    fun open(i: Intent) { try { activity.startActivity(i) } catch (_: Exception) { Ui.toast("Open Android's Settings to allow this.") } }
    val s = Study.active(now)
    val ph = s?.let { Study.phase(it, now) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        item { Wrap { Card("STUDY MODE") {
            if (s == null) {
                Text("Shuts out the apps and sites you block, here and on your PC and other devices with Ava. Ending early takes ${st.settings.delayMin} min.", style = T.small)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((m, l) in listOf(25 to "25 MIN", 50 to "50 MIN", 90 to "90 MIN", 120 to "2 H")) Btn(l, Modifier.weight(1f).testTag("study-$m"), Kind.Primary) { scope.launch { Study.start(ctx, m, pom) } }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Pomodoro breaks", style = T.body)
                        Text("${st.settings.pomodoro.work} min study, ${st.settings.pomodoro.brk} min break with everything open", style = T.small.copy(color = C.ink3))
                    }
                    Switch(pom, { pom = it; scope.launch { try { Study.settings(ctx) { x -> x.copy(pomodoro = x.pomodoro.copy(on = it)) } } catch (_: Exception) {} } }, colors = sw())
                }
                st.nextScheduled?.let { Text("Next scheduled: ${java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.getDefault()).format(java.util.Date(it))}", style = T.small.copy(color = C.ink3)) }
            } else {
                Text(left(ph!!.until - now), style = T.body.copy(fontFamily = F.numerals, fontWeight = FontWeight.Light, fontSize = 54.sp, lineHeight = 56.sp, color = C.inkHi), modifier = Modifier.testTag("study-left"))
                Text(when {
                    s.endAt != null && ph.study -> "ENDING EARLY · UNLOCKS AT ${clock(s.endAt)}"
                    !ph.study -> "BREAK · EVERYTHING IS OPEN UNTIL ${clock(ph.until)}"
                    s.pomodoro != null -> "STUDYING · BREAK AT ${clock(ph.until)}"
                    else -> "LEFT · UNTIL ${clock(Study.stopAt(s))}"
                }, style = T.label.copy(color = if (ph.study) C.cyan else C.mint))
                if (st.local) Text("Your PC couldn't be reached: this device is keeping study mode by itself.", style = T.small.copy(color = C.amber))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Btn("+30 MIN", Modifier.weight(1f)) { scope.launch { Study.start(ctx, ((Study.stopAt(s) - System.currentTimeMillis()) / 60_000 + 30).toInt(), s.pomodoro != null) } }
                    if (s.endAt == null) Btn("END EARLY", Modifier.weight(1f).testTag("study-stop"), Kind.Danger) { scope.launch { Study.stop(ctx) } }
                    else Btn("KEEP STUDYING", Modifier.weight(1f), Kind.Primary) { scope.launch { Study.cancelStop(ctx) } }
                }
                if (perms.take(3).any { !it }) Text("Some blocking is off on this device: allow it below.", style = T.small.copy(color = C.amber))
            }
        } } }

        item { Wrap { Card("ON THIS DEVICE") {
            PermRow("Usage access", "To see when a blocked app opens", perms[0]) { open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).setData(Uri.parse("package:${ctx.packageName}"))) }
            PermRow("Show over other apps", "To cover a blocked app and say why", perms[1]) { open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))) }
            PermRow("Block sites", "A local filter for site names, in Android's VPN slot (nothing is sent anywhere)", perms[2]) { VpnService.prepare(ctx)?.let { vpnAsk.launch(it) } }
            PermRow("Do Not Disturb", "To mute notifications while you study", perms[3]) { open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
        } } }

        item { Wrap { Card("BLOCKED APPS ON THIS DEVICE", action = { Btn("+ ADD", kind = Kind.Mini, modifier = Modifier.testTag("study-add-app")) { picking = true } }) {
            if (st.settings.android.isEmpty()) Empty("None yet: add the apps that pull you away (calls, alarms and Ava always stay open).")
            st.settings.android.forEach { a -> ListRow(a.label, a.pkg, trailing = { Btn("✕", kind = Kind.Mini) { scope.launch { try { Study.settings(ctx) { x -> x.copy(android = x.android.filter { it.pkg != a.pkg }) } } catch (e: Exception) { Ui.toast(e.message ?: "") } } } }) }
        } } }

        item { Wrap { Card("BLOCKED SITES (EVERY DEVICE)") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Field(site, { site = it }, "e.g. youtube.com", Modifier.weight(1f))
                Btn("ADD", enabled = site.isNotBlank()) { val v = site.trim(); site = ""; scope.launch { try { Study.settings(ctx) { x -> x.copy(sites = x.sites + v) } } catch (e: Exception) { Ui.toast(e.message ?: "") } } }
            }
            st.settings.sites.forEach { d -> ListRow(d, trailing = { Btn("✕", kind = Kind.Mini) { scope.launch { try { Study.settings(ctx) { x -> x.copy(sites = x.sites - d) } } catch (e: Exception) { Ui.toast(e.message ?: "") } } } }) }
            Text("Subdomains are blocked too. Programs on your PC are set in Ava on the PC.", style = T.small.copy(color = C.ink3))
        } } }

        item { Wrap { Card("SCHEDULE") {
            val sch = st.settings.schedule.filter { it.on && it.days.isNotEmpty() }
            if (sch.isEmpty()) Empty("No times set. Add them in Ava on your PC (Home → Study mode) and study mode starts by itself.")
            sch.forEach { x -> ListRow(x.days.sorted().joinToString(" ") { DAYS[it] }, "${x.start} to ${x.end}") }
        } } }

        item { Wrap { Card("THIS WEEK") {
            val week = st.stats.week
            val max = maxOf(60, week.maxOfOrNull { it.minutes } ?: 0)
            Row(Modifier.fillMaxWidth().height(90.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                for (d in week) Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight((d.minutes.toFloat() / max).coerceIn(0.02f, 1f) * 0.8f).background(C.cyan.copy(alpha = .75f)))
                    Text(try { DAYS[LocalDate.parse(d.day).dayOfWeek.value % 7].take(1) } catch (_: Exception) { "" }, style = T.label.copy(fontSize = 9.sp))
                }
            }
            Text("Today ${st.stats.today.minutes} min · ${st.stats.today.attempts} blocked tries · week ${week.sumOf { it.minutes }} min", style = T.small)
            st.stats.recent.take(5).forEach { a -> ListRow(a.what, "${a.device} · ${clock(a.at)}") }
        } } }
    }

    if (picking) AppPicker(st.settings.android.map { it.pkg }.toSet(), { picking = false }) { chosen ->
        picking = false
        scope.launch { try { Study.settings(ctx) { x -> x.copy(android = x.android + chosen) } } catch (e: Exception) { Ui.toast(e.message ?: "Your PC can't be reached: the blocklist is kept there.") } }
    }
}

@Composable private fun sw() = SwitchDefaults.colors(checkedThumbColor = C.accentInk, checkedTrackColor = C.cyan, uncheckedTrackColor = C.smoke2, uncheckedBorderColor = C.lineHi)

@Composable private fun PermRow(name: String, why: String, ok: Boolean, allow: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (ok) "✓" else "○", style = T.body.copy(color = if (ok) C.mint else C.amber, fontSize = 18.sp), modifier = Modifier.width(22.dp))
        Column(Modifier.weight(1f)) { Text(name, style = T.body); Text(why, style = T.small.copy(color = C.ink3)) }
        if (!ok) Btn("ALLOW", kind = Kind.Mini, onClick = allow)
    }
}

/** Installed apps with a launcher icon, to pick from. */
@Composable private fun AppPicker(already: Set<String>, close: () -> Unit, pick: (List<AndroidApp>) -> Unit) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf<List<AndroidApp>?>(null) }
    var q by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
                .map { AndroidApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
                .filter { it.pkg != ctx.packageName && it.pkg !in already }
                .distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
        }
    }
    AlertDialog(
        onDismissRequest = close, containerColor = C.smoke,
        title = { Text("Block apps", style = T.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(q, { q = it }, "Search apps…", Modifier.fillMaxWidth())
                val list = apps?.filter { q.isBlank() || it.label.contains(q, true) } ?: emptyList()
                if (apps == null) Text("Loading…", style = T.small)
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(list, key = { it.pkg }) { a ->
                        val on = a.pkg in chosen
                        Row(Modifier.fillMaxWidth().clickable { chosen = if (on) chosen - a.pkg else chosen + a.pkg }.background(if (on) C.accentSoft else C.smoke).border(if (on) 1.dp else 0.dp, if (on) C.cyan else C.smoke).padding(10.dp).testTag("pick-${a.pkg}")) {
                            Text(a.label, style = T.body, modifier = Modifier.weight(1f)); if (on) Text("✓", style = T.body.copy(color = C.cyan))
                        }
                    }
                }
            }
        },
        confirmButton = { Btn("BLOCK ${chosen.size}", kind = Kind.Primary, enabled = chosen.isNotEmpty(), modifier = Modifier.testTag("pick-done")) { pick(apps!!.filter { it.pkg in chosen }) } },
        dismissButton = { Btn("CANCEL", onClick = close) },
    )
}
