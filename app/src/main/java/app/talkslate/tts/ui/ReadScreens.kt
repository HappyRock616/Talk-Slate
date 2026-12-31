package app.talkslate.tts.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.talkslate.tts.R
import app.talkslate.tts.data.SentencePause
import app.talkslate.tts.playback.FailureKind
import app.talkslate.tts.reader.ReadingSource
import app.talkslate.tts.reader.ReadingState
import app.talkslate.tts.reader.ReadingStatus
import app.talkslate.tts.voice.Voice
import app.talkslate.tts.voice.VoiceLibrary
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SpeakScreen(vm: ReadViewModel, onVoiceOptions: (Voice) -> Unit) {
    val text by vm.text.collectAsStateWithLifecycle()
    val spoken by vm.spoken.collectAsStateWithLifecycle()
    val playing by vm.playing.collectAsStateWithLifecycle()
    val library by vm.voices.collectAsStateWithLifecycle()
    val mine = playing.source == ReadingSource.Speak && playing.key == spoken?.first
    val reading = mine && playing.active
    val c = Slate.colors
    val focus = LocalFocusManager.current
    val clipboard = LocalClipboardManager.current

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(painterResource(R.drawable.logo), null, Modifier.size(38.dp).clip(RoundedCornerShape(9.dp)))
            androidx.compose.material3.Text(stringResource(R.string.app_name), color = c.text, fontFamily = Brand, fontSize = 25.sp)
        }
        Column(
            Modifier.weight(1f).padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface)) {
                if (reading) {
                    ReadingText(
                        spoken!!.second, playing, vm::sentences, size = 19, modifier = Modifier.fillMaxSize(),
                        onTap = vm::playFrom,
                    )
                } else {
                    val hint = stringResource(R.string.speak_hint)
                    BasicTextField(
                        text, vm::setText,
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                            .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 60.dp).semantics { contentDescription = hint },
                        textStyle = TextStyle(color = c.text, fontSize = 19.sp, lineHeight = 28.sp),
                        cursorBrush = SolidColor(c.accent),
                    )
                    if (text.isEmpty()) Label(hint, Modifier.padding(18.dp), size = 19, color = c.muted)
                    Row(Modifier.align(Alignment.BottomEnd).padding(6.dp)) {
                        PlainButton(Icons.Paste, stringResource(R.string.paste), c.muted) {
                            clipboard.getText()?.text?.takeIf { it.isNotBlank() }?.let(vm::setText)
                        }
                        PlainButton(Icons.Clear, stringResource(R.string.clear), c.muted, enabled = text.isNotEmpty()) { vm.setText("") }
                    }
                }
            }
            VoiceRow(library.own, library.voices, vm::useVoice, onVoiceOptions)
            Problems(playing, mine)
            if (reading) {
                ProgressBar(progress(playing, spoken!!.second))
                Row(horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically) {
                    PauseButton(playing, vm::toggle)
                    BigButton(stringResource(R.string.stop), Modifier.weight(1f), Icons.Stop, onClick = vm::stop)
                }
            } else {
                BigButton(
                    stringResource(R.string.speak), Modifier.fillMaxWidth(), Icons.Speak,
                    enabled = text.isNotBlank() && library.voices.isNotEmpty(),
                ) {
                    focus.clearFocus()
                    vm.speak()
                }
            }
        }
    }
}

@Composable
private fun VoiceRow(own: Voice?, voices: List<Voice>, onPick: (Voice) -> Unit, onOptions: (Voice) -> Unit) {
    var open by remember { mutableStateOf(false) }
    own ?: return
    Card(padding = 0) {
        Entry(
            own.name, describe(own), lead = { Avatar(own.name, colorOf(own.sound)) }, onClick = { open = true },
            end = { Glyph(Icons.Down, tint = Slate.colors.muted, size = 20) },
        )
        VoiceMenu(open, own, voices, stringResource(R.string.voice_options) to { onOptions(own) }, { open = false }, onPick)
    }
}

/** "1.1× · Natural pauses", and the effect if there is one. */
@Composable
fun describe(voice: Voice): String {
    val pause = stringResource(
        when (SentencePause.fromMs(voice.pauseMs)) {
            SentencePause.NATURAL -> R.string.pauses_natural
            SentencePause.SHORT -> R.string.pauses_short
            SentencePause.MEDIUM -> R.string.pauses_medium
            SentencePause.LONG -> R.string.pauses_long
        },
    )
    val effect = app.talkslate.tts.audio.Effect.byId(voice.effectId)?.let { stringResource(it.label) }
    return listOfNotNull(times(voice.speed), pause, effect).joinToString(" · ")
}

fun times(speed: Float): String = String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.') + "×"

private fun progress(state: ReadingState, paragraphs: List<ShownParagraph>): Float {
    val total = paragraphs.sumOf { it.text.length }.coerceAtLeast(1)
    val before = paragraphs.take(state.index).sumOf { it.text.length }
    return (before + state.at * (paragraphs.getOrNull(state.index)?.text?.length ?: 0)) / total
}

@Composable
private fun PauseButton(state: ReadingState, onClick: () -> Unit) {
    val paused = state.status == ReadingStatus.Paused
    RoundButton(
        if (paused) Icons.Play else Icons.Pause, stringResource(if (paused) R.string.resume else R.string.pause),
        size = 54, busy = state.status == ReadingStatus.Preparing, onClick = onClick,
    )
}

@Composable
private fun Problems(state: ReadingState, mine: Boolean) {
    val error = state.error?.takeIf { mine } ?: return
    Label(
        stringResource(
            when (error) {
                FailureKind.FOCUS_DENIED -> R.string.error_call
                FailureKind.MODEL_MISSING -> R.string.error_no_voice
                FailureKind.FAILED, FailureKind.HOST_REFUSED -> R.string.error_speaking
            },
        ),
        Modifier.padding(horizontal = 4.dp), size = 14, color = Slate.colors.link,
    )
}

@Composable
fun ReaderScreen(vm: ReadViewModel) {
    val ui by vm.reader.collectAsStateWithLifecycle()
    val playing by vm.playing.collectAsStateWithLifecycle()
    val size by vm.textSize.collectAsStateWithLifecycle()
    val article = ui.article
    val c = Slate.colors

    Column(Modifier.fillMaxSize().imePadding()) {
        if (article == null) {
            TopBar(stringResource(R.string.tab_reader))
            OpenLink(ui, vm::openLink)
            return@Column
        }
        TopBar(stringResource(R.string.tab_reader), vm::closeArticle, stringResource(R.string.back)) { TextSizeButton(size, vm::setTextSize) }
        val mine = playing.source == ReadingSource.Reader && playing.key == article.url
        val state = if (mine) playing else ReadingState()
        Column(
            Modifier.weight(1f).padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            ReadingText(
                article.paragraphs, state, vm::sentences, size,
                Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface),
                PaddingValues(18.dp), vm::readArticleFrom,
            )
            Problems(playing, mine)
            ProgressBar(if (state.status == ReadingStatus.Finished) 1f else progress(state, article.paragraphs))
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                SpeedButton(state, enabled = state.active, vm::setSpeed)
                RoundButton(Icons.Previous, stringResource(R.string.previous), size = 44, enabled = state.active, onClick = vm::previous)
                val going = state.status == ReadingStatus.Playing || state.status == ReadingStatus.Preparing
                RoundButton(
                    if (going) Icons.Pause else Icons.Play, stringResource(if (going) R.string.pause else R.string.play), size = 60,
                    busy = state.status == ReadingStatus.Preparing, background = c.accent, tint = c.onAccent, onClick = vm::toggleArticle,
                )
                RoundButton(Icons.Next, stringResource(R.string.next), size = 44, enabled = state.active, onClick = vm::next)
                RoundButton(Icons.Stop, stringResource(R.string.stop), size = 44, enabled = state.active, onClick = vm::stop)
            }
        }
    }
}

@Composable
private fun OpenLink(ui: ReaderUi, onOpen: (String) -> Unit) {
    var link by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    val c = Slate.colors
    fun open() {
        focus.clearFocus()
        onOpen(link)
    }
    Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Field(
            link, stringResource(R.string.web_page),
            KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), ::open,
            end = {
                PlainButton(Icons.Paste, stringResource(R.string.paste), c.muted) {
                    clipboard.getText()?.text?.let { link = it.trim() }
                }
            },
        ) { link = it }
        ui.problem?.let {
            Label(
                stringResource(
                    when (it) {
                        ReaderProblem.NoLink -> R.string.reader_no_link
                        ReaderProblem.Network -> R.string.reader_network
                        ReaderProblem.Refused -> R.string.reader_refused
                        ReaderProblem.NotAPage -> R.string.reader_not_a_page
                        ReaderProblem.NoText -> R.string.reader_no_text
                        ReaderProblem.NotPublic -> R.string.reader_not_public
                    },
                ),
                Modifier.padding(horizontal = 4.dp), size = 14, color = c.link,
            )
        }
        if (ui.loading != null) {
            Box(Modifier.fillMaxWidth().padding(20.dp), Alignment.Center) { CircularProgressIndicator(color = c.accent) }
        } else {
            BigButton(stringResource(R.string.read), Modifier.fillMaxWidth(), Icons.Reader, enabled = link.isNotBlank(), onClick = ::open)
        }
    }
}

@Composable
private fun TextSizeButton(size: Int, onChange: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.text_size)
    Box {
        PlainButton(Icons.TextSize, label) { open = true }
        DropdownMenu(open, { open = false }) {
            Column(Modifier.size(240.dp, 76.dp).padding(horizontal = 16.dp)) {
                Label("$label  $size", size = 14)
                SlateSlider(size.toFloat(), 14f..30f, label) { onChange(it.roundToInt()) }
            }
        }
    }
}

@Composable
private fun SpeedButton(state: ReadingState, enabled: Boolean, onChange: (Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var speed by remember(state.speed) { mutableFloatStateOf(state.speed) }
    val label = stringResource(R.string.speed)
    Box {
        SmallButton(times(state.speed), main = false, enabled = enabled) { open = true }
        DropdownMenu(open, { open = false }) {
            Column(Modifier.size(260.dp, 76.dp).padding(horizontal = 16.dp)) {
                Row {
                    Label(label, size = 14)
                    Spacer(Modifier.weight(1f))
                    Label(times(speed), size = 14)
                }
                SlateSlider(speed, VoiceLibrary.MIN_SPEED..2f, label, { onChange(speed) }) { speed = roundSpeed(it) }
            }
        }
    }
}

/** To the nearest 0.05. */
fun roundSpeed(speed: Float): Float = (speed * 20).roundToInt() / 20f
