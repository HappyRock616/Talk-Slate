package app.talkslate.tts.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.talkslate.tts.R
import app.talkslate.tts.audio.Effect
import app.talkslate.tts.data.SentencePause
import app.talkslate.tts.model.JobState
import app.talkslate.tts.model.Problem
import app.talkslate.tts.voice.AppRoute
import app.talkslate.tts.voice.ReadyVoice
import app.talkslate.tts.voice.ReadyVoices
import app.talkslate.tts.voice.Voice
import app.talkslate.tts.voice.VoiceLibrary

@Composable
fun Page(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 16.dp),
    verticalArrangement = Arrangement.spacedBy(11.dp),
) { content() }

@Composable
fun VoicesScreen(vm: VoicesViewModel, onOptions: (Voice) -> Unit, onMake: () -> Unit, onAddApp: () -> Unit) {
    val library by vm.voices.collectAsStateWithLifecycle()
    val trying by vm.trying.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val model by vm.model.collectAsStateWithLifecycle()
    val sample = stringResource(R.string.sample_text)
    val c = Slate.colors
    var removing by remember { mutableStateOf<Voice?>(null) }

    Column {
        TopBar(stringResource(R.string.tab_voices)) {
            SmallButton(stringResource(R.string.make_voice), Icons.Mic, enabled = model.model != null, onClick = onMake)
        }
        Page {
            Section(Icons.Apps, stringResource(R.string.apps)) {
                for (route in library.routes) {
                    AppEntry(vm, route, library.byId(route.voiceId), library.voices)
                    Line()
                }
                val other = stringResource(R.string.other_apps)
                Entry(other, lead = { Tile { Glyph(Icons.Apps, size = 20) } }) {
                    VoicePick(library.default, library.voices, other) { vm.setDefault(it) }
                }
                Line()
                TextLink(stringResource(R.string.add_app), Icons.Plus, onAddApp)
            }
            Section(Icons.Phone, stringResource(R.string.on_this_phone), c.second) {
                library.voices.forEachIndexed { i, voice ->
                    if (i > 0) Line()
                    val made = ReadyVoices.byKey(voice.sound)
                    Entry(
                        voice.name, made?.about ?: stringResource(R.string.made_here),
                        lead = { Avatar(voice.name, colorOf(voice.sound)) }, onClick = { onOptions(voice) },
                    ) {
                        TryButton(voice, trying == voice.id) { vm.tryOut(voice, sample) }
                        VoiceMore(
                            canRemove = library.voices.size > 1,
                            onOptions = { onOptions(voice) }, onDuplicate = { onOptions(vm.duplicate(voice)) }, onRemove = { removing = voice },
                        )
                    }
                }
            }
            val more = vm.more(library)
            if (more.isNotEmpty() && model.model != null) {
                Section(Icons.Download, stringResource(R.string.more_voices), end = "${more.size}") {
                    more.forEachIndexed { i, voice ->
                        if (i > 0) Line()
                        DownloadEntry(voice, downloads[voice.key], { vm.download(voice) }, { vm.cancelDownload(voice) })
                    }
                }
            }
        }
    }
    removing?.let { voice ->
        Confirm(stringResource(R.string.remove_voice, voice.name), stringResource(R.string.remove), { removing = null }) { vm.remove(voice) }
    }
}

@Composable
fun Confirm(question: String, yes: String, onClose: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Label(question, size = 19) },
    confirmButton = {
        TextLink(yes) {
            onClose()
            onYes()
        }
    },
    dismissButton = { TextLink(stringResource(R.string.cancel), onClick = onClose) },
)

@Composable
private fun Tile(content: @Composable () -> Unit) = Box(
    Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(Slate.colors.control), Alignment.Center,
) { content() }

@Composable
private fun AppIcon(vm: VoicesViewModel, packageName: String) {
    val icon by produceState<ImageBitmap?>(null, packageName) { value = vm.appIcon(packageName) }
    icon?.let { Image(it, null, Modifier.size(32.dp).clip(RoundedCornerShape(9.dp))) } ?: Tile { Glyph(Icons.Apps, size = 20) }
}

@Composable
private fun AppEntry(vm: VoicesViewModel, route: AppRoute, voice: Voice?, voices: List<Voice>) =
    Entry(route.label, lead = { AppIcon(vm, route.packageName) }) {
        VoicePick(voice, voices, route.label, stringResource(R.string.remove_app) to { vm.removeApp(route) }) { vm.setVoice(route, it) }
    }

@Composable
fun TryButton(voice: Voice, playing: Boolean, onClick: () -> Unit) = RoundButton(
    if (playing) Icons.Stop else Icons.Play,
    stringResource(if (playing) R.string.stop_voice else R.string.play_voice, voice.name), onClick = onClick,
)

@Composable
private fun VoiceMore(canRemove: Boolean, onOptions: () -> Unit, onDuplicate: () -> Unit, onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    @Composable
    fun item(label: Int, enabled: Boolean = true, onClick: () -> Unit) =
        DropdownMenuItem({ Label(stringResource(label), color = if (enabled) Slate.colors.text else Slate.colors.muted) }, {
            open = false
            onClick()
        }, enabled = enabled)
    Box {
        PlainButton(Icons.More, stringResource(R.string.more), Slate.colors.muted) { open = true }
        DropdownMenu(open, { open = false }) {
            item(R.string.voice_options, onClick = onOptions)
            item(R.string.duplicate, onClick = onDuplicate)
            item(R.string.remove, canRemove, onRemove)
        }
    }
}

@Composable
private fun DownloadEntry(voice: ReadyVoice, job: JobState?, onGet: () -> Unit, onCancel: () -> Unit) {
    val problem = job?.problem?.let { problemText(it) }
    val size = if (voice.size > 0) formatBytes(voice.size) else voice.about
    Entry(voice.name, problem ?: listOf(size, voice.about).filter { it.isNotEmpty() }.distinct().joinToString(" · "), lead = {
        Avatar(voice.name, androidx.compose.ui.graphics.Color(0xFF7A8591))
    }) {
        val progress = job?.progress
        if (progress != null) {
            Box(Modifier.size(44.dp), Alignment.Center) {
                progress.part?.let { part -> CircularProgressIndicator({ part }, Modifier.size(36.dp), Slate.colors.second, 2.dp, Slate.colors.control) }
                    ?: CircularProgressIndicator(Modifier.size(36.dp), Slate.colors.second, 2.dp)
                PlainButton(Icons.Clear, stringResource(R.string.cancel), onClick = onCancel)
            }
        } else {
            RoundButton(Icons.Download, stringResource(R.string.download_voice, voice.name), outlined = true, onClick = onGet)
        }
    }
}

@Composable
fun problemText(problem: Problem): String = stringResource(
    when (problem) {
        Problem.Network -> R.string.problem_network
        Problem.Space -> R.string.problem_space
        Problem.NoModel -> R.string.problem_no_model
        Problem.NoVoice -> R.string.problem_no_voice
        Problem.Silent -> R.string.problem_silent
        Problem.Damaged -> R.string.problem_damaged
    },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceOptionsScreen(vm: VoicesViewModel, id: String, onBack: () -> Unit) {
    val library by vm.voices.collectAsStateWithLifecycle()
    val trying by vm.trying.collectAsStateWithLifecycle()
    val voice = library.byId(id)
    LaunchedEffect(voice == null) { if (voice == null) onBack() }
    voice ?: return
    val sample = stringResource(R.string.options_sample)
    var name by rememberSaveable(id) { mutableStateOf(voice.name) }
    var speed by remember(id, voice.speed) { mutableFloatStateOf(voice.speed) }

    Column {
        TopBar(voice.name, onBack, stringResource(R.string.back)) {
            TryButton(voice, trying == voice.id) { vm.tryOut(voice, sample) }
        }
        Page {
            Field(name, stringResource(R.string.name)) {
                name = it
                if (it.isNotBlank()) vm.save(voice.copy(name = it))
            }
            Card {
                val label = stringResource(R.string.speed)
                Row {
                    Label(label)
                    Spacer(Modifier.weight(1f))
                    Label(times(speed), weight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                }
                SlateSlider(speed, VoiceLibrary.MIN_SPEED..2f, label, { vm.save(voice.copy(speed = speed)) }) { speed = roundSpeed(it) }
                Label(stringResource(R.string.pause_between), Modifier.padding(top = 4.dp, bottom = 9.dp))
                Segments(
                    listOf(
                        SentencePause.NATURAL to stringResource(R.string.pauses_natural),
                        SentencePause.SHORT to stringResource(R.string.pauses_short),
                        SentencePause.MEDIUM to stringResource(R.string.pauses_medium),
                        SentencePause.LONG to stringResource(R.string.pauses_long),
                    ),
                    SentencePause.fromMs(voice.pauseMs),
                ) { vm.save(voice.copy(pauseMs = it.sentenceMs)) }
            }
            val chosen = Effect.byId(voice.effectId)
            Section(Icons.Wave, stringResource(R.string.effect), Slate.colors.second) {
                var all by rememberSaveable { mutableStateOf(false) }
                val shown = Effect.entries.filterIndexed { i, e -> all || i < Effect.SHOWN_FIRST || e == chosen }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip(stringResource(R.string.effect_none), chosen == null) { vm.save(voice.copy(effectId = null)) }
                    for (e in shown) Chip(stringResource(e.label), e == chosen) { vm.save(voice.copy(effectId = e.id)) }
                    if (!all) Chip(stringResource(R.string.more), false) { all = true }
                }
                Spacer(Modifier.height(6.dp))
            }
            ReadyVoices.byKey(voice.sound)?.credit?.let { Label(it, Modifier.padding(horizontal = 6.dp), size = 13, color = Slate.colors.muted) }
        }
    }
}

@Composable
fun AddAppScreen(vm: VoicesViewModel, onBack: () -> Unit) {
    val apps by vm.apps.collectAsStateWithLifecycle()
    var find by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.loadApps() }
    Column(Modifier.imePadding()) {
        TopBar(stringResource(R.string.add_app), onBack, stringResource(R.string.back))
        LazyColumn(Modifier.padding(horizontal = 14.dp)) {
            item { Field(find, stringResource(R.string.search)) { find = it } }
            items(apps.orEmpty().filter { find.isBlank() || it.label.contains(find.trim(), ignoreCase = true) }, { it.packageName }) { app ->
                Entry(app.label, lead = { AppIcon(vm, app.packageName) }, onClick = {
                    vm.addApp(app)
                    onBack()
                })
            }
        }
    }
}
