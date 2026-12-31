package app.talkslate.tts.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.talkslate.tts.R
import app.talkslate.tts.model.Progress
import app.talkslate.tts.voice.VoiceClip
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun MakeVoiceScreen(vm: VoicesViewModel, onBack: () -> Unit) {
    val m by vm.making.collectAsStateWithLifecycle()
    val trying by vm.trying.collectAsStateWithLifecycle()
    var importing by rememberSaveable { mutableStateOf(false) }
    var allowed by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val c = Slate.colors
    val myVoice = stringResource(R.string.my_voice)
    val sample = stringResource(R.string.options_sample)
    val busy = m.progress != null

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::import) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) vm.record() }
    fun record() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) vm.record() else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }
    fun openFile() = pick.launch(arrayOf("audio/*", "video/*", "application/ogg"))

    Column {
        TopBar(stringResource(R.string.make_voice), onBack, stringResource(R.string.back))
        Page {
            Segments(
                listOf(false to stringResource(R.string.record), true to stringResource(R.string.import_audio)),
                importing, listOf(Icons.Mic, Icons.File),
            ) {
                if (it != importing) vm.clear()
                importing = it
            }
            Permission(allowed) { allowed = it }
            if (importing) {
                Card(padding = 4) {
                    val label = stringResource(if (m.fileName == null) R.string.choose_file else R.string.change)
                    Entry(
                        m.fileName?.ifEmpty { null } ?: stringResource(R.string.audio_file), if (m.fileName != null) clock(m.length) else "",
                        lead = { Glyph(Icons.File) },
                    ) { SmallButton(label, main = false, enabled = allowed && !busy && !m.reading) { openFile() } }
                }
            } else {
                Card {
                    Label(stringResource(R.string.read_aloud), size = 13, color = c.muted)
                    Label(stringResource(R.string.read_aloud_text), Modifier.padding(top = 4.dp), size = 18)
                }
            }
            if (!importing || m.audio != null || m.reading) {
                Card(padding = 8) {
                    Waves(m, vm::choose)
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) {
                        val time = when {
                            m.recording -> clock(m.seconds)
                            m.audio == null -> clock(0f)
                            else -> "${clock(m.from)} – ${clock(m.to)}"
                        }
                        Label(time, size = 20, weight = FontWeight.SemiBold)
                        Label(if (m.audio == null) stringResource(R.string.seconds_range) else "${m.chosen.roundToInt()} s", size = 13, color = c.muted)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp),
                        Arrangement.spacedBy(30.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
                    ) {
                        val idle = m.audio != null && !busy
                        RoundButton(
                            if (m.playing) Icons.Stop else Icons.Play, stringResource(if (m.playing) R.string.stop else R.string.play),
                            size = 44, enabled = idle, onClick = vm::hear,
                        )
                        if (!importing) {
                            RecordButton(m.recording, enabled = allowed && !busy, ::record)
                            RoundButton(Icons.Clear, stringResource(R.string.clear), size = 44, enabled = idle, onClick = vm::clear)
                        }
                    }
                }
            }
            Field(name, stringResource(R.string.name)) { name = it }
            Status(m, vm.encoderBytes)
            Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                val can = m.ready && allowed
                BigButton(
                    stringResource(if (trying != null) R.string.stop else R.string.preview), Modifier.weight(1f),
                    if (trying != null) Icons.Stop else Icons.Play, main = false, enabled = can || busy, busy = busy,
                ) { vm.preview(sample) }
                BigButton(stringResource(R.string.save), Modifier.weight(1f), enabled = can) {
                    vm.stopTrying()
                    vm.saveVoice(name.ifBlank { myVoice }, onBack)
                }
            }
        }
    }
}

@Composable
private fun Status(m: Making, encoderBytes: Long) {
    val progress = m.progress
    val text = when {
        m.problem != null -> stringResource(
            when (m.problem) {
                MakingProblem.Microphone -> R.string.making_microphone
                MakingProblem.File -> R.string.making_file
                MakingProblem.TooShort -> R.string.making_short
                MakingProblem.Network -> R.string.problem_network
                MakingProblem.Space -> R.string.problem_space
                MakingProblem.Failed -> R.string.making_failed
            },
        )
        progress?.stage == Progress.Stage.Downloading -> stringResource(R.string.making_download, formatBytes(encoderBytes))
        progress != null -> stringResource(R.string.making_voice)
        encoderBytes > 0 && m.audio != null -> stringResource(R.string.making_needs, formatBytes(encoderBytes))
        else -> return
    }
    Label(text, Modifier.padding(horizontal = 6.dp), size = 14, color = if (m.problem != null) Slate.colors.link else Slate.colors.muted)
    progress?.part?.let { ProgressBar(it) }
}

@Composable
private fun Permission(on: Boolean, onChange: (Boolean) -> Unit) {
    val c = Slate.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface)
            .toggleable(on, role = Role.Checkbox, onValueChange = onChange).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val box = Modifier.size(26.dp).clip(RoundedCornerShape(7.dp))
        Box(
            if (on) box.background(c.accent) else box.border(2.dp, c.muted, RoundedCornerShape(7.dp)), Alignment.Center,
        ) { if (on) Glyph(Icons.Check, tint = c.onAccent, size = 19) }
        Label(stringResource(R.string.permission), size = 15)
    }
}

@Composable
private fun RecordButton(on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = Slate.colors
    val label = stringResource(if (on) R.string.stop_recording else R.string.record)
    Box(
        Modifier.size(66.dp).clip(CircleShape).border(4.dp, if (enabled) c.text else c.control, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        Alignment.Center,
    ) {
        Box(
            Modifier.size(if (on) 28.dp else 48.dp).clip(if (on) RoundedCornerShape(6.dp) else CircleShape)
                .background(if (enabled) c.accent else c.control),
        )
    }
}

private enum class Grip { From, To, Whole }

/** The sound as bars, with a frame around the part to use; drag its ends, or all of it. */
@Composable
private fun Waves(m: Making, onChoose: (Float, Float) -> Unit) {
    val c = Slate.colors
    val now by rememberUpdatedState(m)
    var grip by remember { mutableStateOf<Grip?>(null) }
    val label = stringResource(R.string.part_to_use)
    val drag = if (m.audio == null || m.progress != null) Modifier else Modifier.pointerInput(m.audio) {
        val perPixel = { now.length / size.width }
        detectDragGestures(
            onDragStart = { at ->
                val x = at.x * perPixel()
                val reach = 28.dp.toPx() * perPixel()
                val toFrom = abs(x - now.from)
                val toTo = abs(x - now.to)
                grip = when {
                    minOf(toFrom, toTo) < reach && (x < now.from || x > now.to || minOf(toFrom, toTo) < now.chosen / 3) ->
                        if (toFrom < toTo) Grip.From else Grip.To
                    x in now.from..now.to -> Grip.Whole
                    else -> null
                }
            },
            onDragEnd = { grip = null },
            onDragCancel = { grip = null },
        ) { change, by ->
            change.consume()
            val d = by.x * perPixel()
            val least = minOf(VoiceClip.MIN_SECONDS, now.length)
            when (grip) {
                Grip.From -> onChoose(
                    (now.from + d).coerceIn(maxOf(0f, now.to - VoiceClip.MAX_SECONDS), maxOf(0f, now.to - least)), now.to,
                )
                Grip.To -> onChoose(
                    now.from, (now.to + d).coerceIn(minOf(now.length, now.from + least), minOf(now.length, now.from + VoiceClip.MAX_SECONDS)),
                )
                Grip.Whole -> {
                    val from = (now.from + d).coerceIn(0f, maxOf(0f, now.length - now.chosen))
                    onChoose(from, from + now.chosen)
                }
                null -> Unit
            }
        }
    }
    Canvas(Modifier.fillMaxWidth().height(84.dp).then(drag).semantics { contentDescription = label }) {
        val bars = if (m.recording) m.levels.takeLast(BARS).toFloatArray() else m.levels
        val step = size.width / BARS
        val top = bars.maxOrNull()?.coerceAtLeast(0.05f) ?: 1f
        for (i in 0 until BARS) {
            val h = maxOf(4.dp.toPx(), (bars.getOrNull(i) ?: 0f) / top * (size.height - 14.dp.toPx()))
            val at = (i + 0.5f) / BARS * m.length
            val inside = m.recording && i < bars.size || m.audio != null && at in m.from..m.to
            drawRoundRect(
                if (inside) c.second else c.control, Offset(i * step + step * 0.2f, (size.height - h) / 2), Size(step * 0.6f, h), CornerRadius(step),
            )
        }
        if (m.audio != null && m.length > 0) {
            val x1 = m.from / m.length * size.width
            val x2 = m.to / m.length * size.width
            val line = 2.dp.toPx()
            val side = 7.dp.toPx()
            drawRoundRect(
                c.accent, Offset(x1 + line / 2, line / 2), Size(x2 - x1 - line, size.height - line), CornerRadius(9.dp.toPx()), Stroke(line),
            )
            drawRoundRect(c.accent, Offset(x1, 0f), Size(side, size.height), CornerRadius(4.dp.toPx()))
            drawRoundRect(c.accent, Offset(x2 - side, 0f), Size(side, size.height), CornerRadius(4.dp.toPx()))
        }
    }
    Spacer(Modifier.height(4.dp))
}

private const val BARS = 58

/** "0:19" */
fun clock(seconds: Float): String = seconds.toInt().let { String.format(Locale.US, "%d:%02d", it / 60, it % 60) }
