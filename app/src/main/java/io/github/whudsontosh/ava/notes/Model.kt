package io.github.whudsontosh.ava.notes

import android.graphics.Path
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

// The same format as the Pi's .avanote files and the web app (src/renderer/notes.ts), so notes move between them.

/** Page geometry (src/main/notesTools.ts PAGE): lines from y = 110, 40 apart, 32 of them, margin at x = 80. */
object Page { const val W = 1000f; const val H = 1414f; const val TOP = 110f; const val ROW = 40f; const val ROWS = 32; const val MARGIN = 80f }

@Serializable
class Stroke(val t: String = "pen", val c: String = "#1b1b1f", val w: Float = 3.6f, var pts: FloatArray = FloatArray(0)) {
    /** The stroke as a few paths, one per width band (drawing hundreds of tiny pieces is slow). */
    @Transient var cache: List<Pair<Path, Float>>? = null
}

/** Lists are replaced, never changed in place, so a sync can read them while the pen writes. */
@Serializable class NPage(val id: String, var strokes: List<Stroke> = emptyList())

@Serializable data class Mark(val id: String = "", val page: Int = 1, val from: Int = 1, val to: Int = 1, val kind: String = "note", val text: String = "", var done: Boolean = false)
@Serializable data class Diagram(val id: String = "", val page: Int = 1, val line: Int = 1, val svg: String = "", val caption: String? = null)
@Serializable data class AvaText(val id: String = "", val kind: String = "tidy", val page: Int? = null, val markdown: String = "", val at: String? = null)
@Serializable data class QuizItem(val q: String = "", val a: String = "")
@Serializable data class Quiz(val id: String = "", val items: List<QuizItem> = emptyList(), val at: String? = null)
@Serializable data class AvaLayer(
    var marks: List<Mark> = emptyList(), var diagrams: List<Diagram> = emptyList(),
    var texts: List<AvaText> = emptyList(), var quizzes: List<Quiz> = emptyList(),
)

@Serializable
class Note(
    val id: String,
    var title: String = "Untitled",
    var folder: String = "",
    var tags: List<String> = emptyList(),
    var paper: String = "lined",
    var dark: Boolean = false,
    var pages: List<NPage> = emptyList(),
    var created: String? = null,
    var updated: String? = null,
    var urev: Int = 0,
    var arev: Int = 0,
    var ava: AvaLayer = AvaLayer(),
    // On this device only:
    var dirty: Boolean = false,
    var deleted: Boolean = false,
    var local: Long = 0,
)

fun rid(prefix: String): String {
    val a = "0123456789abcdefghijklmnopqrstuvwxyz"
    val r = java.security.SecureRandom()
    return prefix + (1..6).map { a[r.nextInt(36)] }.joinToString("") + java.lang.Long.toString(System.currentTimeMillis(), 36).takeLast(4)
}

const val PEN_INK = "#1b1b1f"
val PEN_COLORS = listOf(PEN_INK, "#1d4ed8", "#c62828", "#15803d", "#7c3aed")
val HL_COLORS = listOf("#ffe14d", "#7CFC9a", "#ff8fd0", "#7fd3ff")
val WIDTHS = listOf(2.2f, 3.6f, 6f)
