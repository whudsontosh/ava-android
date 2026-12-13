package io.github.whudsontosh.ava.study

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** After a restart, and at scheduled start times: puts study mode back in force. */
class StudyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        // AvaApp.onCreate has already loaded the saved session and started the guard if one is on.
        Study.checkSchedule(ctx)
        Study.scheduleLocal(ctx)
        StudyService.sync(ctx)
    }
    companion object { const val SCHEDULE = "io.github.whudsontosh.ava.STUDY_SCHEDULE" }
}
