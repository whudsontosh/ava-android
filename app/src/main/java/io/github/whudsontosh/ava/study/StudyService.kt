package io.github.whudsontosh.ava.study

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import io.github.whudsontosh.ava.MainActivity
import io.github.whudsontosh.ava.R

/** What study mode needs from Android, and whether each is allowed. */
object StudyPerms {
    fun usage(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
            else @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }
    fun overlay(ctx: Context) = Settings.canDrawOverlays(ctx)
    fun vpn(ctx: Context) = VpnService.prepare(ctx) == null
    fun dnd(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
}

/**
 * Keeps study mode on this device: covers blocked apps the moment they open, blocks sites (through StudyVpn), turns on
 * Do Not Disturb, and shows the time left. Runs for the whole session, including breaks (when nothing is blocked).
 */
class StudyService : Service() {
    private val h = Handler(Looper.getMainLooper())
    private var lastQuery = 0L
    private var fg = ""
    private var lastBlock = 0L to ""
    private var overlay: View? = null
    private var shownPhase = ""
    private var notifiedAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        foreground("Study mode", "Starting…")
        running = true; shownPhase = ""
        h.removeCallbacks(loop); h.post(loop)
        return START_STICKY
    }

    private val loop = object : Runnable {
        override fun run() {
            try { step() } catch (e: Exception) { android.util.Log.w("Ava", "study", e) }
            if (running) h.postDelayed(this, 500)
        }
    }
    private var running = true

    private fun step() {
        val t = System.currentTimeMillis()
        val s = Study.active(t)
        if (s == null) { finish(); return }
        val ph = Study.phase(s, t)
        val st = Study.state.value.settings
        // The time left, refreshed now and then (and on every change of phase).
        val key = "${s.id}:${ph.study}:${s.endAt}"
        if (key != shownPhase || t - notifiedAt > 30_000) {
            shownPhase = key; notifiedAt = t
            val left = ((ph.until - t + 59_999) / 60_000).coerceAtLeast(1)
            val what = when {
                s.endAt != null && ph.study -> "Ending early: unlocks in $left min"
                !ph.study -> "Break: $left min, everything is open"
                s.pomodoro != null -> "Studying: break in $left min"
                else -> "$left min left"
            }
            foreground("Study mode", what)
        }
        // Sites
        val wantVpn = ph.study && st.sites.isNotEmpty() && StudyPerms.vpn(this)
        if (wantVpn != StudyVpn.running) { if (wantVpn) StudyVpn.start(this) else StudyVpn.stop(this) }
        // Do Not Disturb while studying
        if (st.mute) Dnd.set(this, ph.study) else Dnd.set(this, false)
        // Apps
        if (ph.study && st.android.isNotEmpty() && StudyPerms.usage(this)) {
            val now = foreground(t)
            if (now.isNotEmpty() && Study.blockedApp(now)) block(now, ph.until)
        }
    }

    /** The app on screen now, from Android's usage events. */
    private fun foreground(t: Long): String {
        val usm = getSystemService(UsageStatsManager::class.java)
        val ev = usm.queryEvents(if (lastQuery == 0L) t - 10_000 else lastQuery - 2_000, t)
        lastQuery = t
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) fg = e.packageName
        }
        return fg
    }

    private fun label(pkg: String) = Study.state.value.settings.android.firstOrNull { it.pkg == pkg }?.label ?: try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    /** A blocked app came up: back to the home screen, with a cover saying why. */
    private fun block(pkg: String, until: Long) {
        val t = System.currentTimeMillis()
        if (lastBlock.second == pkg && t - lastBlock.first < 1500) return
        lastBlock = t to pkg
        try { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        fg = ""
        val name = label(pkg)
        showCover(name, until)
        Study.attempt(name)
    }

    @SuppressLint("SetTextI18n")
    private fun showCover(name: String, until: Long) {
        if (!StudyPerms.overlay(this)) return
        hideCover()
        val dp = resources.displayMetrics.density
        val mono = ResourcesCompat.getFont(this, R.font.mono)
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#F2061113"))
            setPadding((32 * dp).toInt(), 0, (32 * dp).toInt(), 0)
            addView(TextView(context).apply { text = "AVA · STUDY MODE"; typeface = mono; letterSpacing = .3f; setTextColor(Color.parseColor("#5fd3e0")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f); gravity = Gravity.CENTER })
            addView(TextView(context).apply { text = "$name is blocked"; setTextColor(Color.parseColor("#e4fff9")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f); gravity = Gravity.CENTER; setPadding(0, (14 * dp).toInt(), 0, (8 * dp).toInt()) })
            val left = ((until - System.currentTimeMillis() + 59_999) / 60_000).coerceAtLeast(1)
            addView(TextView(context).apply { text = "Back to work: $left min to go."; setTextColor(Color.parseColor("#8fc9c2")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); gravity = Gravity.CENTER })
            addView(TextView(context).apply { text = "TAP TO CLOSE"; typeface = mono; letterSpacing = .2f; setTextColor(Color.parseColor("#6fa9a2")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f); gravity = Gravity.CENTER; setPadding(0, (36 * dp).toInt(), 0, 0) })
            setOnClickListener { hideCover() }
            contentDescription = "$name is blocked by study mode"
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        )
        try { getSystemService(WindowManager::class.java).addView(v, lp); overlay = v; coverShown = name; h.postDelayed({ hideCover() }, 4000) } catch (_: Exception) {}
    }

    private fun hideCover() { overlay?.let { try { getSystemService(WindowManager::class.java).removeView(it) } catch (_: Exception) {} }; overlay = null }

    private fun foreground(title: String, text: String) {
        val n = NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title).setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setContentIntent(PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java).putExtra("tab", "study").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        try { if (Build.VERSION.SDK_INT >= 34) startForeground(8, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(8, n) } catch (_: Exception) {}
    }

    private fun finish() {
        running = false
        h.removeCallbacks(loop)
        hideCover()
        StudyVpn.stop(this)
        Dnd.set(this, false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { running = false; h.removeCallbacks(loop); hideCover(); super.onDestroy() }

    companion object {
        /** The last app covered (the emulator test reads it). */
        @Volatile var coverShown: String? = null
        const val CH = "study"
        /** Starts or stops the service to match the session. */
        fun sync(ctx: Context) {
            if (Study.active() != null) {
                try { ContextCompat.startForegroundService(ctx, Intent(ctx, StudyService::class.java)) } catch (e: Exception) { android.util.Log.w("Ava", "study start", e) }
            } else {
                ctx.stopService(Intent(ctx, StudyService::class.java)); StudyVpn.stop(ctx); Dnd.set(ctx, false)
            }
        }
    }
}

/** Do Not Disturb during study, put back as it was afterwards. */
object Dnd {
    fun set(ctx: Context, on: Boolean) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) return
        val sp = ctx.getSharedPreferences("ava-study", Context.MODE_PRIVATE)
        val ours = sp.getBoolean("dndOurs", false)
        if (on && !ours) {
            sp.edit().putInt("dndBefore", nm.currentInterruptionFilter).putBoolean("dndOurs", true).apply()
            if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL) nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        } else if (!on && ours) {
            if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY) nm.setInterruptionFilter(sp.getInt("dndBefore", NotificationManager.INTERRUPTION_FILTER_ALL))
            sp.edit().putBoolean("dndOurs", false).apply()
        }
    }
}
