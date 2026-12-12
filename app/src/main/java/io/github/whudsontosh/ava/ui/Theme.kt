package io.github.whudsontosh.ava.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.whudsontosh.ava.R

/** Ava's "lab terminal" look (the same palette as the desktop app's theme.css). */
object C {
    val night = Color(0xFF061113)
    val smoke = Color(0xFF0A1A1C)
    val smoke2 = Color(0xFF0D2022)
    val panel = Color(0xC7061416)
    val line = Color(0xFF1E4A4C)
    val lineHi = Color(0xFF2F6A6C)
    val cyan = Color(0xFF5FD3E0)
    val cyanHi = Color(0xFF8FE6EE)
    val mint = Color(0xFF9FEFC8)
    val amber = Color(0xFFF2C46B)
    val alarm = Color(0xFFFF7A7A)
    val ink = Color(0xFFBFEDE6)
    val inkHi = Color(0xFFE4FFF9)
    val ink2 = Color(0xFF8FC9C2)
    val ink3 = Color(0xFF6FA9A2)
    val accentInk = Color(0xFF04201F)
    val accentSoft = Color(0x145FD3E0)
}

object F {
    val mono = FontFamily(Font(R.font.mono))
    val body = FontFamily(Font(R.font.body, FontWeight.Normal), Font(R.font.body_medium, FontWeight.Medium))
    val numerals = FontFamily(Font(R.font.numerals_light, FontWeight.Light), Font(R.font.numerals, FontWeight.Medium))
}

object T {
    val body = TextStyle(fontFamily = F.body, fontSize = 15.sp, lineHeight = 21.sp, color = C.ink)
    val small = TextStyle(fontFamily = F.body, fontSize = 13.sp, lineHeight = 18.sp, color = C.ink2)
    val label = TextStyle(fontFamily = F.mono, fontSize = 11.sp, letterSpacing = 1.6.sp, color = C.ink3)
    val button = TextStyle(fontFamily = F.mono, fontSize = 12.sp, letterSpacing = 1.4.sp)
    val title = TextStyle(fontFamily = F.body, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = C.inkHi)
}

private val scheme: ColorScheme = darkColorScheme(
    primary = C.cyan, onPrimary = C.accentInk, secondary = C.mint, background = C.night, onBackground = C.ink,
    surface = C.smoke, onSurface = C.ink, surfaceVariant = C.smoke2, onSurfaceVariant = C.ink2, outline = C.line, error = C.alarm,
)

@Composable fun AvaTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)

/** A boxed card with a small capital heading, like the web app's. */
@Composable fun Card(title: String? = null, modifier: Modifier = Modifier, action: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().background(C.panel).border(1.dp, C.line).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (title != null || action != null) Row(verticalAlignment = Alignment.CenterVertically) {
            if (title != null) Text(title, style = T.label, modifier = Modifier.weight(1f))
            action?.invoke(this)
        }
        content()
    }
}

enum class Kind { Primary, Ghost, Danger, Mini }

@Composable fun Btn(text: String, modifier: Modifier = Modifier, kind: Kind = Kind.Ghost, enabled: Boolean = true, onClick: () -> Unit) {
    val (bg, fg, border) = when (kind) {
        Kind.Primary -> Triple(C.cyan, C.accentInk, C.cyan)
        Kind.Danger -> Triple(Color.Transparent, C.alarm, C.alarm)
        Kind.Ghost, Kind.Mini -> Triple(Color.Transparent, C.ink, C.lineHi)
    }
    Box(
        modifier
            .heightIn(min = if (kind == Kind.Mini) 30.dp else 44.dp)
            .background(if (enabled) bg else bg.copy(alpha = .4f))
            .border(BorderStroke(1.dp, border.copy(alpha = if (enabled) 1f else .4f)))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (kind == Kind.Mini) 10.dp else 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = T.button.copy(color = if (enabled) fg else fg.copy(alpha = .5f), fontSize = if (kind == Kind.Mini) 11.sp else 12.sp)) }
}

/** A plain text field in Ava's style. */
@Composable fun Field(
    value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    singleLine: Boolean = true, minLines: Int = 1, maxLines: Int = if (singleLine) 1 else 6,
    keyboard: KeyboardType = KeyboardType.Text, ime: ImeAction = ImeAction.Default, onIme: (() -> Unit)? = null,
) {
    BasicTextField(
        value = value, onValueChange = onChange, singleLine = singleLine, minLines = minLines, maxLines = maxLines,
        textStyle = T.body.copy(color = C.inkHi), cursorBrush = SolidColor(C.cyan),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ime),
        keyboardActions = KeyboardActions(onAny = { onIme?.invoke() }),
        modifier = modifier.background(Color(0xCC040E0F)).border(1.dp, C.lineHi).padding(PaddingValues(horizontal = 12.dp, vertical = 11.dp)),
        decorationBox = { inner -> Box { if (value.isEmpty()) Text(placeholder, style = T.body.copy(color = C.ink3)); inner() } },
    )
}

/** A row in a list: main text, small detail, and something on the right. */
@Composable fun ListRow(text: String, detail: String = "", lead: String = "", onClick: (() -> Unit)? = null, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(interactionSource = MutableInteractionSource(), indication = null, onClick = onClick) else Modifier)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (lead.isNotEmpty()) Text(lead, style = T.small.copy(color = C.cyan, fontFamily = F.mono, fontSize = 12.sp), modifier = Modifier.widthIn72())
        Column(Modifier.weight(1f)) {
            Text(text, style = T.body)
            if (detail.isNotEmpty()) Text(detail, style = T.small.copy(color = C.ink3))
        }
        trailing?.invoke(this)
    }
}

private fun Modifier.widthIn72() = this.widthIn(min = 64.dp)

@Composable fun Empty(text: String) = Text(text, style = T.small.copy(color = C.ink3), modifier = Modifier.padding(vertical = 4.dp))
