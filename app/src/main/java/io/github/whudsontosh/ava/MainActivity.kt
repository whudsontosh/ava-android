package io.github.whudsontosh.ava

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import io.github.whudsontosh.ava.ui.AvaRoot
import io.github.whudsontosh.ava.ui.AvaTheme
import io.github.whudsontosh.ava.ui.Ui

class MainActivity : ComponentActivity() {
    val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) Ui.toast("Notifications are off for Ava: turn them on in Android's settings to hear from her.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        setContent { AvaTheme { AvaRoot(this) } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    private fun handle(i: Intent?) { i?.getStringExtra("tab")?.let { Ui.tab.value = it } }

    fun requestNotifications() { if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
}
