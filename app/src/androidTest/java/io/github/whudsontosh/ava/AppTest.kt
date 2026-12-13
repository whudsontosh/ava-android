package io.github.whudsontosh.ava

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sin

/**
 * The whole app against a stand-in PC on the host (ci/mock-pc.js, with a real Ava Vault behind it): pairing, every tab,
 * then writing a note with a (simulated) S Pen and asking Ava to check it. Screenshots go to the app's files/shots.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AppTest {
    @get:Rule(order = 0) val perm: GrantPermissionRule = GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val host = "http://10.0.2.2:47123"

    /** The emulator's own apps sometimes show "isn't responding" over ours: wait them out. */
    private fun calm() {
        val dev = UiDevice.getInstance(inst)
        repeat(3) { dev.findObject(By.text("Wait"))?.click() ?: dev.findObject(By.text("Close app"))?.click() ?: return; SystemClock.sleep(500) }
    }

    private fun shot(name: String) {
        calm()
        SystemClock.sleep(900)
        inst.waitForIdleSync()
        val b: Bitmap = inst.uiAutomation.takeScreenshot() ?: return
        val dir = File(inst.targetContext.getExternalFilesDir(null), "shots").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Waits for a tag (keeps trying while Ava is coming back to the front: no screen to look at yet). */
    private fun waitTag(tag: String, ms: Long = 15_000) = rule.waitUntil(ms) { calm(); try { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() } catch (_: IllegalStateException) { false } }
    /** Text in Compose, or in a native view (Ava's answers are drawn by a TextView). */
    private fun waitText(t: String, ms: Long = 15_000) = rule.waitUntil(ms) {
        calm()
        (try { rule.onAllNodes(hasText(t, substring = true)).fetchSemanticsNodes().isNotEmpty() } catch (_: IllegalStateException) { false }) || UiDevice.getInstance(inst).findObject(By.textContains(t)) != null
    }

    /** A stroke with the pen: points in screen pixels, pressure rising and falling. */
    private fun pen(points: List<Pair<Float, Float>>, button: Boolean = false) {
        val t0 = SystemClock.uptimeMillis()
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS })
        fun ev(action: Int, i: Int): MotionEvent {
            val (x, y) = points[i]
            val c = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 0.35f + 0.5f * sin(i / points.size.toFloat() * 3.14f); size = 0.01f })
            return MotionEvent.obtain(t0, t0 + i * 8L, action, 1, props, c, 0, if (button) MotionEvent.BUTTON_STYLUS_PRIMARY else 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN, 0)
        }
        inst.uiAutomation.injectInputEvent(ev(MotionEvent.ACTION_DOWN, 0), true)
        for (i in 1 until points.size - 1) inst.uiAutomation.injectInputEvent(ev(MotionEvent.ACTION_MOVE, i), true)
        inst.uiAutomation.injectInputEvent(ev(MotionEvent.ACTION_UP, points.size - 1), true)
    }

    /** A "word" of handwriting: a wavy line from x0 to x1 at y. */
    private fun word(x0: Float, x1: Float, y: Float, h: Float): List<Pair<Float, Float>> =
        (0..60).map { i -> val t = i / 60f; (x0 + (x1 - x0) * t) to (y - h * 0.5f * sin(t * 18f).toFloat()) }

    private fun state(): String = OkHttpClient().newCall(Request.Builder().url("$host/test/state").build()).execute().use { it.body!!.string() }

    @Test fun everything() {
        try { steps() } catch (e: Throwable) { try { shot("99-failure") } catch (_: Throwable) {}; throw e }
    }

    private fun steps() {
        // Pair
        SystemClock.sleep(3000); calm()
        waitTag("pair-link")
        shot("01-pair")
        rule.onNodeWithTag("pair-link").performTextInput("$host/#pair=TESTCODE")
        rule.onNodeWithTag("pair-connect").performClick()
        waitText("MATH 211", 20_000)
        shot("02-home")

        // Ask
        rule.onNodeWithTag("tab-ask").performClick()
        rule.onNodeWithTag("ask-text").performTextInput("How much did I study this week?")
        rule.onNodeWithTag("ask-send").performClick()
        waitText("ready for", 20_000)
        SystemClock.sleep(1500)
        shot("03-ask")

        rule.onNodeWithTag("tab-pc").performClick(); shot("04-pc")
        rule.onNodeWithTag("tab-files").performClick(); waitText("TESTPI"); shot("05-files")

        // Notes: a new note, written with the pen
        rule.onNodeWithTag("tab-notes").performClick()
        waitTag("new-note"); shot("06-library-empty")
        rule.onNodeWithTag("new-note").performClick()
        waitTag("pages")
        SystemClock.sleep(800)
        val b = rule.onNodeWithTag("pages").getUnclippedBoundsInRoot()
        val d: Density = rule.density
        val left = with(d) { b.left.toPx() }; val top = with(d) { b.top.toPx() }; val w = with(d) { (b.right - b.left).toPx() }
        // The page: 14dp padding, then 1000 units wide (capped at 900dp).
        val pad = with(d) { 14f * density }
        val pw = minOf(w - 2 * pad, 900f * d.density); val px0 = left + (w - pw) / 2; val k = pw / 1000f
        for (line in 2..6) {
            val y = top + pad + (110 + (line - 1) * 40 + 28) * k
            pen(word(px0 + 110 * k, px0 + 420 * k, y, 16 * k))
            pen(word(px0 + 450 * k, px0 + (if (line % 2 == 0) 820 else 700) * k, y, 16 * k))
        }
        // A stray line, then erased with the pen's side button.
        pen(word(px0 + 200 * k, px0 + 600 * k, top + pad + 700 * k, 4 * k))
        pen(listOf(px0 + 300 * k to top + pad + 700 * k, px0 + 400 * k to top + pad + 700 * k, px0 + 500 * k to top + pad + 700 * k), button = true)
        shot("07-written")

        // Ask Ava to check it
        rule.onNodeWithTag("ava-btn").performClick()
        rule.onNodeWithText("✓ FIX MISTAKES").performClick()
        waitText("2 marks", 30_000)
        SystemClock.sleep(2500)
        shot("08-marks")
        val st = state()
        println("STATE $st")
        assertTrue("strokes reached the Pi: $st", Regex("\"strokes\":10").containsMatchIn(st))
        assertTrue("pressure kept: $st", Regex("\"pressures\":([2-9]|\\d\\d)").containsMatchIn(st))
        assertTrue("every stroke field sent: $st", st.contains("\"keys\":[\"t\",\"c\",\"w\",\"pts\"]"))
        assertTrue("Ava saw a JPEG page: $st", st.contains("\"jpeg\":true"))

        rule.onNodeWithTag("pane-typed").performClick(); shot("09-typed")
        rule.onNodeWithTag("pane-quiz").performClick()
        rule.onAllNodesWithTag("quiz-card")[0].performClick(); shot("10-quiz")

        // Back to the library
        rule.onNodeWithTag("back").performClick()
        waitTag("note-card"); SystemClock.sleep(1200)
        shot("11-library")

        // ---- Study mode ----
        val pkg = inst.targetContext.packageName
        for (c in listOf("appops set $pkg GET_USAGE_STATS allow", "appops set $pkg SYSTEM_ALERT_WINDOW allow", "appops set $pkg ACTIVATE_VPN allow", "cmd notification allow_dnd $pkg")) sh(c)
        rule.onNodeWithTag("tab-study").performClick()
        waitTag("study-25"); shot("12-study")
        // Block Contacts on this device, picked from the app list.
        val victim = listOf("com.android.contacts", "com.google.android.contacts", "com.android.calendar", "com.android.camera2").first { sh("pm list packages $it").contains("package:$it\n") || sh("pm list packages $it").trim() == "package:$it" }
        val label = if (victim.contains("contacts")) "Contacts" else if (victim.contains("calendar")) "Calendar" else "Camera"
        rule.onNodeWithTag("study-add-app").performClick()
        waitTag("pick-done")
        rule.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog()))[0].performTextInput(label)
        waitTag("pick-$victim"); rule.onNodeWithTag("pick-$victim").performClick()
        rule.onNodeWithTag("pick-done").performClick()
        rule.waitUntil(10_000) { state().contains(victim) }
        // Start a session.
        rule.onNodeWithTag("study-25").performClick()
        waitTag("study-left", 15_000)
        SystemClock.sleep(3000)
        shot("13-study-on")
        // A blocked app is covered and sent home.
        io.github.whudsontosh.ava.study.StudyService.coverShown = null
        sh("monkey -p $victim -c android.intent.category.LAUNCHER 1")
        val covered = (0 until 60).any { SystemClock.sleep(100); io.github.whudsontosh.ava.study.StudyService.coverShown != null }
        if (covered) { SystemClock.sleep(300); inst.uiAutomation.takeScreenshot()?.let { b -> FileOutputStream(File(File(inst.targetContext.getExternalFilesDir(null), "shots"), "14-blocked-app.png")).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
        assertTrue("the blocked app was covered", covered)
        SystemClock.sleep(1500)
        val resumed = sh("dumpsys activity activities").lines().firstOrNull { it.contains("ResumedActivity") } ?: ""
        assertTrue("and isn't on screen: $resumed", !resumed.contains(victim))
        // Blocked sites don't resolve; others do.
        var blocked = false
        for (i in 0 until 20) { try { java.net.InetAddress.getByName("m.youtube.com") } catch (e: java.net.UnknownHostException) { blocked = true; break }; SystemClock.sleep(500) }
        assertTrue("youtube is blocked by name", blocked)
        assertTrue("other sites still work", java.net.InetAddress.getByName("example.com").hostAddress?.isNotEmpty() == true)
        val st2 = state()
        println("STUDY $st2")
        assertTrue("the tries reached the PC: $st2", st2.contains("youtube.com") && st2.contains(label))
        // Ending early takes the delay (back in Ava first: the blocked app was sent to the home screen).
        // Android holds back app switches for a few seconds after going home: try again until Ava is in front.
        for (i in 0 until 8) {
            sh("am start -n $pkg/io.github.whudsontosh.ava.MainActivity")
            SystemClock.sleep(2000)
            if (try { rule.onAllNodesWithTag("tab-study").fetchSemanticsNodes().isNotEmpty() } catch (_: IllegalStateException) { false }) break
        }
        waitTag("tab-study")
        rule.onNodeWithTag("tab-study").performClick()
        rule.onNodeWithTag("study-stop").performClick()
        waitText("UNLOCKS AT", 10_000)
        shot("15-study-ending")
    }

    private fun sh(cmd: String): String {
        val pfd = inst.uiAutomation.executeShellCommand(cmd)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
