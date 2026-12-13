package io.github.whudsontosh.ava

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ApplicationInfo
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.whudsontosh.ava.notes.NotesRepo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The app's one-of-a-kind pieces: settings, the PC connection, notes. */
class AvaApp : Application() {
    lateinit var prefs: Prefs
    lateinit var pc: Pc
    lateinit var notes: NotesRepo
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** True while the app is on screen. */
    @Volatile var visible = false

    override fun onCreate() {
        super.onCreate()
        app = this
        BuildConfigHelper.debug = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        prefs = Prefs(this)
        pc = Pc(prefs)
        notes = NotesRepo(this, prefs, pc)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(Notify.CH_AVA, "From Ava", NotificationManager.IMPORTANCE_HIGH).apply { description = "Reminders, heads-ups, answers and questions from Ava" })
        nm.createNotificationChannel(NotificationChannel(io.github.whudsontosh.ava.study.StudyService.CH, "Study mode", NotificationManager.IMPORTANCE_LOW).apply { description = "Time left while study mode is on" })
        nm.createNotificationChannel(NotificationChannel(Notify.CH_LIVE, "Staying connected", NotificationManager.IMPORTANCE_MIN).apply { description = "Shown while the app keeps its connection to your PC open" })

        // Notifications: live over the event stream, shown when the app isn't on screen.
        scope.launch { pc.events.collect { e -> if (e.type == "notify" && e.data != null) Notify.show(this@AvaApp, e.data) else if (e.type == "confirm" && !visible && e.data != null) Notify.confirm(this@AvaApp, e.data) } }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { visible = true; pc.want(); notes.onForeground() }
            override fun onStop(owner: LifecycleOwner) { visible = false; pc.release(); notes.onBackground() }
        })
        // Missed notices while the stream was down.
        scope.launch { pc.connected.collect { up -> if (up) { try { Notify.catchUp(this@AvaApp) } catch (_: Exception) {}; io.github.whudsontosh.ava.study.Study.refresh(this@AvaApp) } } }
        // Study mode: the PC's session, kept here so it holds offline.
        io.github.whudsontosh.ava.study.Study.init(this)
        scope.launch { pc.events.collect { e -> if (e.type == "study") io.github.whudsontosh.ava.study.Study.fromPc(this@AvaApp, e.data) } }
        io.github.whudsontosh.ava.ui.Chat.start(scope)
        Notify.schedule(this)
        if (prefs.stayConnected && prefs.paired) LiveService.start(this)
    }

    companion object { lateinit var app: AvaApp }
}
