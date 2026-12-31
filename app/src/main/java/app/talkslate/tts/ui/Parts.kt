package app.talkslate.tts.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.talkslate.tts.voice.ReadyVoices
import app.talkslate.tts.voice.Voice

private val CardShape = RoundedCornerShape(16.dp)
private val ControlShape = RoundedCornerShape(12.dp)

/** Plain text in the theme's colour. */
@Composable
fun Label(
    text: String,
    modifier: Modifier = Modifier,
    size: Int = 16,
    color: Color = Slate.colors.text,
    weight: FontWeight? = null,
    maxLines: Int = Int.MAX_VALUE,
) = Text(
    text, modifier, color = color, fontSize = size.sp, lineHeight = (size * 1.3f).sp, fontWeight = weight,
    maxLines = maxLines, overflow = TextOverflow.Ellipsis,
)

@Composable
fun Glyph(icon: ImageVector, modifier: Modifier = Modifier, tint: Color = Slate.colors.text, size: Int = 22) =
    Icon(icon, contentDescription = null, modifier = modifier.size(size.dp), tint = tint)

@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, backLabel: String = "", end: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = if (onBack == null) 18.dp else 8.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (onBack != null) PlainButton(Icons.Back, backLabel, onClick = onBack)
        Label(title, Modifier.weight(1f).semantics { heading() }, size = 23, weight = FontWeight.SemiBold, maxLines = 1)
        end()
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, padding: Int = 14, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(CardShape).background(Slate.colors.surface).padding(horizontal = 14.dp, vertical = padding.dp),
    content = content,
)

/** A card that folds open. It remembers whether it was open. */
@Composable
fun Section(
    icon: ImageVector,
    title: String,
    tint: Color = Slate.colors.accent,
    end: String = "",
    open: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    var isOpen by rememberSaveable(title) { mutableStateOf(open) }
    val turn by animateFloatAsState(if (isOpen) 180f else 0f, label = "fold")
    val c = Slate.colors
    Column(Modifier.fillMaxWidth().clip(CardShape).background(c.surface)) {
        Row(
            Modifier.fillMaxWidth().toggleable(isOpen, role = Role.Button) { isOpen = it }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Glyph(icon, tint = tint)
            Label(title, Modifier.weight(1f).semantics { heading() }, weight = FontWeight.SemiBold)
            if (end.isNotEmpty()) Label(end, size = 14, color = c.muted)
            Glyph(Icons.Down, Modifier.rotate(turn), c.muted, 20)
        }
        AnimatedVisibility(isOpen) { Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp), content = content) }
    }
}

@Composable
fun Line() = Box(Modifier.fillMaxWidth().height(1.dp).background(Slate.colors.control))

@Composable
fun Entry(
    title: String,
    sub: String = "",
    lead: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    end: @Composable RowScope.() -> Unit = {},
) = Row(
    Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .heightIn(min = 52.dp).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(11.dp),
) {
    lead?.invoke()
    Column(Modifier.weight(1f)) {
        Label(title, maxLines = 2)
        if (sub.isNotEmpty()) Label(sub, size = 13, color = Slate.colors.muted, maxLines = 2)
    }
    end()
}

@Composable
fun SwitchEntry(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = Slate.colors
    val at by animateFloatAsState(if (on) 20f else 0f, label = "switch")
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(title, Modifier.weight(1f))
        Box(Modifier.size(46.dp, 26.dp).clip(CircleShape).background(if (on) c.accent else c.control).padding(3.dp)) {
            Box(Modifier.offset(x = at.dp).size(20.dp).clip(CircleShape).background(if (on) Color.White else c.muted))
        }
    }
}

/** One of a few choices, side by side. */
@Composable
fun <T> Segments(choices: List<Pair<T, String>>, chosen: T, icons: List<ImageVector> = emptyList(), onChoose: (T) -> Unit) {
    val c = Slate.colors
    Row(Modifier.fillMaxWidth().clip(ControlShape).background(c.control).padding(3.dp).selectableGroup()) {
        choices.forEachIndexed { i, (value, label) ->
            val on = value == chosen
            val ink = if (on) c.onAccent else c.text
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (on) c.accent else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { onChoose(value) }.heightIn(min = 38.dp).padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                icons.getOrNull(i)?.let {
                    Glyph(it, tint = ink, size = 18)
                    Spacer(Modifier.width(7.dp))
                }
                Label(label, size = 14, color = ink, weight = if (on) FontWeight.SemiBold else null, maxLines = 1)
            }
        }
    }
}

@Composable
fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    val c = Slate.colors
    Label(
        label,
        Modifier.clip(CircleShape).background(if (on) c.accent else c.control).selectable(on, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 9.dp),
        size = 14, color = if (on) c.onAccent else c.text, weight = if (on) FontWeight.SemiBold else null,
    )
}

/** A round button; the touch area is larger than the disc. */
@Composable
fun RoundButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    size: Int = 36,
    outlined: Boolean = false,
    enabled: Boolean = true,
    busy: Boolean = false,
    background: Color = Slate.colors.control,
    tint: Color = Slate.colors.text,
    onClick: () -> Unit,
) = Box(
    modifier.size(maxOf(size, 44).dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }.alpha(if (enabled) 1f else 0.4f),
    contentAlignment = Alignment.Center,
) {
    val disc = Modifier.size(size.dp).clip(CircleShape)
    Box(
        if (outlined) disc.border(1.5.dp, Slate.colors.second, CircleShape) else disc.background(background),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size((size / 2).dp), color = tint, strokeWidth = 2.dp)
        else Glyph(icon, tint = tint, size = size * 19 / 36)
    }
}

@Composable
fun PlainButton(icon: ImageVector, label: String, tint: Color = Slate.colors.text, enabled: Boolean = true, onClick: () -> Unit) = Box(
    Modifier.size(44.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }.alpha(if (enabled) 1f else 0.4f),
    contentAlignment = Alignment.Center,
) { Glyph(icon, tint = tint) }

/** The large button of a screen. */
@Composable
fun BigButton(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    main: Boolean = true,
    enabled: Boolean = true,
    busy: Boolean = false,
    onClick: () -> Unit,
) {
    val c = Slate.colors
    val ink = if (main) c.onAccent else c.text
    Row(
        modifier.heightIn(min = 54.dp).alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(if (main) c.accent else c.control)
            .clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = ink, strokeWidth = 2.5.dp)
        else if (icon != null) Glyph(icon, tint = ink)
        Label(label, size = 18, color = ink, weight = FontWeight.Bold, maxLines = 1)
    }
}

/** A small button in the top bar or a card. */
@Composable
fun SmallButton(label: String, icon: ImageVector? = null, main: Boolean = true, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Slate.colors
    val ink = if (main) c.onAccent else c.text
    Row(
        Modifier.heightIn(min = 40.dp).alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(if (main) c.accent else c.control)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Glyph(icon, tint = ink, size = 19)
        Label(label, size = 14, color = ink, weight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun TextLink(label: String, icon: ImageVector? = null, onClick: () -> Unit) = Row(
    Modifier.heightIn(min = 48.dp).clip(ControlShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 5.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) Glyph(icon, tint = Slate.colors.link)
    Label(label, size = 15, color = Slate.colors.link, weight = FontWeight.SemiBold)
}

/** An initial on a round colour. */
@Composable
fun Avatar(name: String, color: Color, size: Int = 32) = Box(
    Modifier.size(size.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center,
) { Label(name.trim().take(1).uppercase(), size = size * 15 / 32, color = Color(0xFF1E2124), weight = FontWeight.Bold) }

/** A voice keeps its colour, whatever happens to the list. */
fun colorOf(sound: String): Color {
    val ready = ReadyVoices.all.indexOfFirst { it.key == sound }
    return VoiceColors[if (ready >= 0) ready % VoiceColors.size else Math.floorMod(sound.hashCode(), VoiceColors.size)]
}

/** Shows [voice] and opens a menu of [voices]. */
@Composable
fun VoicePick(voice: Voice?, voices: List<Voice>, label: String, extra: Pair<String, () -> Unit>? = null, onPick: (Voice) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val c = Slate.colors
    Box {
        Row(
            Modifier.clip(CircleShape).background(c.control).clickable(role = Role.DropdownList) { open = true }
                .semantics { contentDescription = "$label: ${voice?.name.orEmpty()}" }
                .heightIn(min = 40.dp).padding(start = 6.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (voice != null) Avatar(voice.name, colorOf(voice.sound), 25)
            Label(voice?.name.orEmpty(), Modifier.widthIn(max = 110.dp), size = 15, maxLines = 1)
            Glyph(Icons.Down, tint = c.muted, size = 20)
        }
        VoiceMenu(open, voice, voices, extra, { open = false }, onPick)
    }
}

@Composable
fun VoiceMenu(
    open: Boolean,
    chosen: Voice?,
    voices: List<Voice>,
    extra: Pair<String, () -> Unit>?,
    onClose: () -> Unit,
    onPick: (Voice) -> Unit,
) = DropdownMenu(open, onClose) {
    for (v in voices) {
        DropdownMenuItem(
            text = { Label(v.name, weight = if (v.id == chosen?.id) FontWeight.Bold else null) },
            leadingIcon = { Avatar(v.name, colorOf(v.sound), 25) },
            onClick = {
                onClose()
                onPick(v)
            },
        )
    }
    if (extra != null) {
        DropdownMenuItem(text = { Label(extra.first, color = Slate.colors.link) }, onClick = {
            onClose()
            extra.second()
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlateSlider(value: Float, range: ClosedFloatingPointRange<Float>, label: String, onDone: () -> Unit = {}, onChange: (Float) -> Unit) {
    val c = Slate.colors
    val part = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    Slider(
        value = value,
        onValueChange = onChange,
        onValueChangeFinished = onDone,
        valueRange = range,
        modifier = Modifier.semantics { contentDescription = label },
        thumb = { Box(Modifier.size(22.dp).clip(CircleShape).background(c.accent)) },
        track = {
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.control)) {
                Box(Modifier.fillMaxWidth(part).height(6.dp).background(c.accent))
            }
        },
    )
}

@Composable
fun ProgressBar(part: Float, modifier: Modifier = Modifier) = Box(
    modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Slate.colors.control),
) { Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).height(5.dp).clip(CircleShape).background(Slate.colors.second)) }

/** A one-line text field on a card. */
@Composable
fun Field(
    value: String,
    label: String,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    onDone: () -> Unit = {},
    end: @Composable () -> Unit = {},
    background: Color = Slate.colors.surface,
    onChange: (String) -> Unit,
) {
    val c = Slate.colors
    Row(
        Modifier.fillMaxWidth().clip(CardShape).background(background).padding(start = 14.dp, end = 8.dp).heightIn(min = 60.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Label(label, size = 13, color = c.muted)
            BasicTextField(
                value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label },
                textStyle = TextStyle(color = c.text, fontSize = 16.sp),
                cursorBrush = SolidColor(c.accent),
                singleLine = true,
                keyboardOptions = keyboard,
                keyboardActions = KeyboardActions(onAny = { onDone() }),
            )
        }
        end()
    }
}

/** Swallows nothing and shows nothing when pressed. */
@Composable
fun Modifier.quietClick(onClick: () -> Unit): Modifier =
    clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
