package io.github.whudsontosh.ava.study

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.whudsontosh.ava.AvaApp
import io.github.whudsontosh.ava.JSON
import io.github.whudsontosh.ava.get
import io.github.whudsontosh.ava.ui.Ui
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import java.util.Calendar

// Study mode on this device. Ava on the PC holds the session (src/main/study.ts); this device keeps the latest copy so
// it stays locked offline, and starts scheduled sessions itself when the PC can't be reached.

@Serializable data class Pomo(val work: Int = 50, val brk: Int = 10, val on: Boolean = false)
@Serializable data class AndroidApp(val pkg: String = "", val label: String = "")
@Serializable data class Sched(val id: String = "", val days: List<Int> = emptyList(), val start: String = "19:00", val end: String = "21:00", val on: Boolean = true)
@Serializable data class StudySettings(
    val sites: List<String> = emptyList(), val apps: List<String> = emptyList(), val android: List<AndroidApp> = emptyList(),
    val delayMin: Int = 5, val pomodoro: Pomo = Pomo(), val schedule: List<Sched> = emptyList(), val mute: Boolean = true,
)
@Serializable data class Session(val id: String = "", val start: Long = 0, val end: Long = 0, val source: String = "button", val pomodoro: Pomo? = null, val endAt: Long? = null, val scheduleKey: String? = null)
@Serializable data class DayStat(val day: String = "", val minutes: Int = 0, val attempts: Int = 0)
@Serializable data class Attempt(val at: Long = 0, val what: String = "", val device: String = "")
@Serializable data class Stats(val today: DayStat = DayStat(), val week: List<DayStat> = emptyList(), val recent: List<Attempt> = emptyList())
@Serializable data class StudyState(
    val session: Session? = null, val settings: StudySettings = StudySettings(), val stats: Stats = Stats(),
    val nextScheduled: Long? = null, val skipped: List<String> = emptyList(),
    /** When this copy came from the PC (0: made on this device). */
    val fetched: Long = 0,
    /** Started on this device while the PC couldn't be reached. */
    val local: Boolean = false,
)

data class Phase(val study: Boolean, val until: Long)

object Study {
    private val _state = MutableStateFlow(StudyState())
    val state: StateFlow<StudyState> = _state
    private val prefs get() = AvaApp.app.getSharedPreferences("ava-study", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        try { prefs.getString("state", null)?.let { _state.value = JSON.decodeFromString(StudyState.serializer(), it) } } catch (_: Exception) {}
        scheduleLocal(ctx)
        StudyService.sync(ctx)
    }

    private fun save(s: StudyState) { _state.value = s; prefs.edit().putString("state", JSON.encodeToString(StudyState.serializer(), s)).apply() }

    /** A state from the PC (GET /api/study or a 'study' event). */
    fun fromPc(ctx: Context, j: JsonElement?) {
        if (j == null || j["settings"] == null) return
        val s = try { JSON.decodeFromJsonElement<StudyState>(j) } catch (_: Exception) { return }
        save(s.copy(fetched = System.currentTimeMillis(), local = false))
        scheduleLocal(ctx)
        StudyService.sync(ctx)
    }

    // ---- the clock (the same rules as the PC) ------------------------------------------------------------------
    fun stopAt(s: Session) = minOf(s.end, s.endAt ?: Long.MAX_VALUE)
    fun active(t: Long = System.currentTimeMillis()): Session? = state.value.session?.takeIf { t < stopAt(it) && t >= it.start - 60_000 }
    fun phase(s: Session, t: Long = System.currentTimeMillis()): Phase {
        val stop = stopAt(s)
        val p = s.pomodoro ?: return Phase(true, stop)
        val cycle = (p.work + p.brk) * 60_000L
        val into = (t - s.start).coerceAtLeast(0) % cycle
        val cycleStart = t - into
        return if (into < p.work * 60_000L) Phase(true, minOf(stop, cycleStart + p.work * 60_000L)) else Phase(false, minOf(stop, cycleStart + cycle))
    }
    fun locked(t: Long = System.currentTimeMillis()): Boolean = active(t)?.let { phase(it, t).study } ?: false
    fun blockedApp(pkg: String) = state.value.settings.android.any { it.pkg == pkg }
    fun blockedSite(host: String): String? {
        val h = host.lowercase().trimEnd('.')
        return state.value.settings.sites.firstOrNull { h == it || h.endsWith(".$it") }
    }

    // ---- actions (through the PC; on this device alone when it can't be reached) ----------------------------------
    suspend fun start(ctx: Context, minutes: Int, pomodoro: Boolean) {
        val app = AvaApp.app
        try { fromPc(ctx, app.pc.post("/api/study/start", io.github.whudsontosh.ava.obj("minutes" to minutes, "pomodoro" to pomodoro))) }
        catch (e: Exception) {
            val t = System.currentTimeMillis(); val st = state.value
            val cur = active(t)
            val end = t + minutes * 60_000L
            save(st.copy(session = if (cur != null) cur.copy(end = maxOf(cur.end, end), endAt = null) else Session(id = "l$t", start = t, end = end, source = "button", pomodoro = if (pomodoro) st.settings.pomodoro else null), local = true))
            StudyService.sync(ctx)
            Ui.toast("Your PC can't be reached: study mode is on for this device only.")
        }
    }

    suspend fun stop(ctx: Context) {
        try { fromPc(ctx, AvaApp.app.pc.post("/api/study/stop")) }
        catch (e: Exception) {
            val s = active() ?: return
            val at = System.currentTimeMillis() + state.value.settings.delayMin * 60_000L
            save(state.value.copy(session = s.copy(endAt = minOf(at, s.endAt ?: Long.MAX_VALUE))))
            StudyService.sync(ctx)
            Ui.toast("Your PC can't be reached: this device unlocks in ${state.value.settings.delayMin} minutes.")
        }
    }

    suspend fun cancelStop(ctx: Context) {
        try { fromPc(ctx, AvaApp.app.pc.post("/api/study/cancel-stop")) } catch (e: Exception) {
            val s = active() ?: return
            save(state.value.copy(session = s.copy(endAt = null))); StudyService.sync(ctx)
        }
    }

    suspend fun settings(ctx: Context, change: (StudySettings) -> StudySettings) {
        val next = change(state.value.settings)
        val r = AvaApp.app.pc.post("/api/study/settings", io.github.whudsontosh.ava.notes.NJ.encodeToJsonElement(StudySettings.serializer(), next))
        r["error"]?.let { e -> val msg = (e as? kotlinx.serialization.json.JsonPrimitive)?.content; if (!msg.isNullOrEmpty()) Ui.toast(msg) }
        fromPc(ctx, r)
    }

    /** Something blocked was tried here: counted on the PC. */
    fun attempt(what: String) {
        AvaApp.app.scope.launch { try { AvaApp.app.pc.post("/api/study/attempt", io.github.whudsontosh.ava.obj("what" to what)) } catch (_: Exception) {} }
    }

    /** Fetches the PC's state (after reconnecting, and in the background check). */
    suspend fun refresh(ctx: Context) { try { fromPc(ctx, AvaApp.app.pc.get("/api/study")) } catch (_: Exception) { checkSchedule(ctx) } }

    // ---- the schedule, on this device too -------------------------------------------------------------------------
    private fun mins(s: String) = s.split(':').let { it[0].toInt() * 60 + it[1].toInt() }
    private fun ymd(c: Calendar) = String.format(java.util.Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))

    /** The scheduled window containing t: its key (as the PC names it) and end. */
    fun window(t: Long): Pair<String, Long>? {
        for (x in state.value.settings.schedule) {
            if (!x.on) continue
            val a = mins(x.start); val b = mins(x.end)
            for (back in 0..1) {
                val c = Calendar.getInstance().apply { timeInMillis = t; add(Calendar.DAY_OF_MONTH, -back); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
                if ((c.get(Calendar.DAY_OF_WEEK) - 1) !in x.days) continue
                val s = c.timeInMillis + a * 60_000L
                val e = c.timeInMillis + (if (b > a) b else b + 1440) * 60_000L
                if (t in s until e) return "${x.id}@${ymd(c)}" to e
            }
        }
        return null
    }

    /** Starts a scheduled session here when the PC couldn't (or hasn't told us yet). */
    fun checkSchedule(ctx: Context) {
        val t = System.currentTimeMillis()
        val w = window(t) ?: return
        val st = state.value
        if (active(t) != null || w.first in st.skipped || st.session?.scheduleKey == w.first) return
        save(st.copy(session = Session(id = "l$t", start = t, end = w.second, source = "schedule", pomodoro = if (st.settings.pomodoro.on) st.settings.pomodoro else null, scheduleKey = w.first), local = true))
        StudyService.sync(ctx)
    }

    /** An alarm at the next scheduled start (a few minutes' leeway: Android groups alarms to save battery). */
    fun scheduleLocal(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(ctx, 41, Intent(ctx, StudyReceiver::class.java).setAction(StudyReceiver.SCHEDULE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.cancel(pi)
        val next = nextStart(System.currentTimeMillis()) ?: return
        am.setWindow(AlarmManager.RTC_WAKEUP, next, 2 * 60_000L, pi)
    }

    private fun nextStart(t: Long): Long? {
        var best: Long? = null
        for (x in state.value.settings.schedule) if (x.on) for (i in 0..7) {
            val c = Calendar.getInstance().apply { timeInMillis = t; add(Calendar.DAY_OF_MONTH, i); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            if ((c.get(Calendar.DAY_OF_WEEK) - 1) !in x.days) continue
            val s = c.timeInMillis + mins(x.start) * 60_000L
            if (s > t && (best == null || s < best)) best = s
        }
        return best
    }
}
