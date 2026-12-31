package app.talkslate.tts.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.talkslate.tts.BuildConfig
import app.talkslate.tts.R
import app.talkslate.tts.data.AccentColor
import app.talkslate.tts.data.SettingsRepository
import app.talkslate.tts.data.ThemeMode
import app.talkslate.tts.model.BuiltInModel
import app.talkslate.tts.model.JobState
import app.talkslate.tts.model.ModelManager
import app.talkslate.tts.model.ModelOffer
import app.talkslate.tts.model.ModelStore
import app.talkslate.tts.model.NoModelException
import app.talkslate.tts.model.Problem
import app.talkslate.tts.model.Progress
import app.talkslate.tts.preprocessing.CleanUp
import app.talkslate.tts.service.KeepaliveCoordinator
import app.talkslate.tts.service.KeepaliveMode
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What a link led to. */
data class Found(val looking: Boolean = false, val offers: List<ModelOffer> = emptyList(), val problem: Problem? = null)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val settings: SettingsRepository,
    private val keepalive: KeepaliveCoordinator,
    private val manager: ModelManager,
    private val store: ModelStore,
) : ViewModel() {
    /** Null until read, so the first frame doesn't flash the wrong look. */
    val theme: StateFlow<ThemeMode?> = settings.theme.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val accent: StateFlow<AccentColor?> = settings.accent.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val setupDone: StateFlow<Boolean?> = settings.setupDone.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val keepReady: StateFlow<KeepaliveMode> = settings.keepaliveMode.stateIn(viewModelScope, SharingStarted.Eagerly, KeepaliveMode.Smart)
    val cleanUp: StateFlow<Set<CleanUp>> = settings.cleanUp.stateIn(viewModelScope, SharingStarted.Eagerly, CleanUp.entries.toSet())
    val model = store.state
    val install: StateFlow<JobState> = manager.install

    /** What all models take, in bytes. */
    val bytes: StateFlow<Long> = store.state.map { listOfNotNull(it.model, it.previous).sumOf { m -> m.bytes() } }.let { flow ->
        MutableStateFlow(0L).also { out -> viewModelScope.launch(Dispatchers.IO) { flow.collect { out.value = it } } }
    }

    private val _found = MutableStateFlow(Found())
    val found: StateFlow<Found> = _found.asStateFlow()
    private var looking: Job? = null

    fun setTheme(value: ThemeMode) = save { settings.setTheme(value) }
    fun setAccent(value: AccentColor) = save { settings.setAccent(value) }
    fun setCleanUp(group: CleanUp, on: Boolean) = save { settings.setCleanUp(group, on) }
    fun finishSetup() = save { settings.setSetupDone() }
    fun setKeepReady(value: KeepaliveMode) = save {
        settings.setKeepaliveMode(value)
        keepalive.onSynthCompleted()
    }

    private fun save(change: suspend () -> Unit) {
        viewModelScope.launch { change() }
    }

    fun find(link: String) {
        looking?.cancel()
        manager.clearProblem()
        _found.value = Found(looking = true)
        looking = viewModelScope.launch {
            _found.value = try {
                Found(offers = manager.find(link))
            } catch (e: NoModelException) {
                Found(problem = Problem.NoModel)
            } catch (e: IOException) {
                Found(problem = Problem.Network)
            } catch (e: org.json.JSONException) {
                Found(problem = Problem.NoModel)
            }
        }
    }

    fun install(offer: ModelOffer) {
        _found.value = Found()
        manager.install(offer)
    }

    fun installFile(uri: Uri) {
        _found.value = Found()
        manager.installZip(uri)
    }

    fun installBuiltIn() = manager.installBuiltIn()
    fun cancelInstall() = manager.cancelInstall()
    fun goBack() = manager.goBack()
    fun removePrevious() {
        viewModelScope.launch(Dispatchers.IO) { store.removePrevious() }
    }

    private val assets = context.assets

    val licenses: List<String> by lazy { assets.list("licenses").orEmpty().toList() }

    fun document(name: String): List<String> =
        runCatching { assets.open(name).bufferedReader().readText() }.getOrDefault("").split(Regex("\n\\s*\n")).filter { it.isNotBlank() }
}

/** Whether Android speaks with this app. Read again each time the screen comes back. */
@Composable
private fun isDefaultEngine(): Boolean {
    val context = LocalContext.current
    fun ask() = SystemSettings.Secure.getString(context.contentResolver, SystemSettings.Secure.TTS_DEFAULT_SYNTH) == context.packageName
    var now by remember { mutableStateOf(ask()) }
    LifecycleResumeEffect(Unit) {
        now = ask()
        onPauseOrDispose { }
    }
    return now
}

fun openTtsSettings(context: Context) {
    for (action in listOf("com.android.settings.TTS_SETTINGS", SystemSettings.ACTION_ACCESSIBILITY_SETTINGS, SystemSettings.ACTION_SETTINGS)) {
        if (runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}

@Composable
fun SettingsScreen(vm: SettingsViewModel, onDocument: (String) -> Unit) {
    val context = LocalContext.current
    val theme by vm.theme.collectAsStateWithLifecycle()
    val accent by vm.accent.collectAsStateWithLifecycle()
    val keep by vm.keepReady.collectAsStateWithLifecycle()
    val cleanUp by vm.cleanUp.collectAsStateWithLifecycle()
    val bytes by vm.bytes.collectAsStateWithLifecycle()
    val c = Slate.colors
    Column {
        TopBar(stringResource(R.string.tab_settings))
        Page {
            Section(Icons.Palette, stringResource(R.string.appearance)) {
                Segments(
                    listOf(
                        ThemeMode.Dark to stringResource(R.string.dark), ThemeMode.Light to stringResource(R.string.light),
                        ThemeMode.System to stringResource(R.string.system),
                    ),
                    theme, onChoose = { it?.let(vm::setTheme) },
                )
                Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 9.dp, bottom = 2.dp), Arrangement.SpaceBetween) {
                    for (a in AccentColor.entries) AccentDot(a, a == accent) { vm.setAccent(a) }
                }
            }
            Section(Icons.Speak, stringResource(R.string.speech_engine), c.second) {
                Entry(stringResource(R.string.default_engine), onClick = { openTtsSettings(context) }) {
                    Label(stringResource(if (isDefaultEngine()) R.string.yes else R.string.no), color = c.muted)
                    Glyph(Icons.Right, tint = c.muted, size = 20)
                }
                Line()
                Label(stringResource(R.string.keep_ready), Modifier.padding(top = 12.dp, bottom = 8.dp))
                Segments(
                    listOf(
                        KeepaliveMode.Off to stringResource(R.string.off), KeepaliveMode.Smart to stringResource(R.string.ten_minutes),
                        KeepaliveMode.Persistent to stringResource(R.string.always),
                    ),
                    keep, onChoose = vm::setKeepReady,
                )
                Spacer(Modifier.height(6.dp))
            }
            Section(Icons.Text, stringResource(R.string.clean_up)) {
                CleanUp.entries.forEachIndexed { i, group ->
                    if (i > 0) Line()
                    val label = when (group) {
                        CleanUp.Numbers -> R.string.clean_numbers
                        CleanUp.Links -> R.string.clean_links
                        CleanUp.Symbols -> R.string.clean_symbols
                        CleanUp.Emoji -> R.string.clean_emoji
                    }
                    SwitchEntry(stringResource(label), group in cleanUp) { vm.setCleanUp(group, it) }
                }
            }
            Section(Icons.Box, stringResource(R.string.model_storage), c.second, end = formatBytes(bytes), open = false) { ModelPart(vm) }
            Section(Icons.Info, stringResource(R.string.about), open = false) {
                Entry(stringResource(R.string.app_name)) { Label(BuildConfig.VERSION_NAME, color = c.muted) }
                Line()
                Entry(stringResource(R.string.privacy), onClick = { onDocument("PRIVACY.md") }) { Glyph(Icons.Right, tint = c.muted, size = 20) }
                Line()
                Entry(stringResource(R.string.credits), onClick = { onDocument("CREDITS.md") }) { Glyph(Icons.Right, tint = c.muted, size = 20) }
                Line()
                Entry(stringResource(R.string.licenses), onClick = { onDocument("licenses") }) { Glyph(Icons.Right, tint = c.muted, size = 20) }
            }
        }
    }
}

@Composable
private fun AccentDot(accent: AccentColor, on: Boolean, onClick: () -> Unit) {
    val (first, second) = accent.colors()
    Box(
        Modifier.size(50.dp).clip(CircleShape).selectable(on, role = Role.RadioButton, onClick = onClick).semantics { contentDescription = accent.name }
            .then(if (on) Modifier.border(3.dp, Slate.colors.text, CircleShape) else Modifier),
        Alignment.Center,
    ) { Box(Modifier.size(38.dp).clip(CircleShape).background(Brush.linearGradient(0.5f to first, 0.5f to second))) }
}

@Composable
private fun ModelPart(vm: SettingsViewModel) {
    val state by vm.model.collectAsStateWithLifecycle()
    val install by vm.install.collectAsStateWithLifecycle()
    val found by vm.found.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val c = Slate.colors
    var updating by rememberSaveable { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::installFile) }

    Entry(state.model?.info?.name ?: stringResource(R.string.no_model), state.model?.info?.repo.orEmpty())
    if (install.running) {
        InstallProgress(install, vm::cancelInstall)
        return
    }
    install.problem?.let { Label(problemText(it), Modifier.padding(bottom = 6.dp), size = 14, color = c.link) }
    if (!updating) {
        Row(Modifier.padding(bottom = 6.dp), Arrangement.spacedBy(8.dp)) {
            if (state.model == null) {
                SmallButton(stringResource(R.string.download_size, formatBytes(BuiltInModel.OFFER.bytes)), Icons.Download, onClick = vm::installBuiltIn)
            } else {
                SmallButton(stringResource(R.string.update_model), Icons.Download) { updating = true }
            }
            if (state.previous != null) SmallButton(stringResource(R.string.go_back), main = false, onClick = vm::goBack)
        }
        state.previous?.let { old ->
            Line()
            Entry(old.info.name, stringResource(R.string.model_before)) { TextLink(stringResource(R.string.remove), onClick = vm::removePrevious) }
        }
        return
    }
    var link by rememberSaveable { mutableStateOf("huggingface.co/" + (state.model?.info?.repo?.ifEmpty { null } ?: BuiltInModel.OFFER.info.repo)) }
    fun find() {
        focus.clearFocus()
        vm.find(link)
    }
    Field(
        link, stringResource(R.string.model_link), KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Search), ::find,
        background = c.control,
    ) { link = it }
    Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        SmallButton(stringResource(R.string.look), enabled = link.isNotBlank() && !found.looking, onClick = ::find)
        SmallButton(stringResource(R.string.from_file), Icons.File, main = false) { pick.launch(arrayOf("application/zip")) }
        if (found.looking) CircularProgressIndicator(Modifier.size(22.dp), c.second, 2.dp)
    }
    found.problem?.let { Label(problemText(it), size = 14, color = c.link) }
    for (offer in found.offers) {
        Line()
        val now = state.model?.info?.let { it.name == offer.info.name && it.revision == offer.info.revision } == true
        Entry(offer.info.name, if (now) stringResource(R.string.in_use) else formatBytes(offer.bytes)) {
            if (!now) RoundButton(Icons.Download, stringResource(R.string.download_voice, offer.info.name), outlined = true) {
                updating = false
                vm.install(offer)
            }
        }
    }
}

@Composable
private fun InstallProgress(install: JobState, onCancel: () -> Unit) {
    val view = LocalView.current
    // Android stops a download when the screen goes off.
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    val p = install.progress ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            Label(
                when (p.stage) {
                    Progress.Stage.Downloading ->
                        if (p.total > 0) stringResource(R.string.downloading_of, formatBytes(p.done), formatBytes(p.total))
                        else stringResource(R.string.downloading)
                    Progress.Stage.Unpacking -> stringResource(R.string.unpacking)
                    Progress.Stage.Checking -> stringResource(R.string.trying_model)
                },
                size = 14, color = Slate.colors.muted,
            )
            ProgressBar(p.part ?: 0f)
        }
        PlainButton(Icons.Clear, stringResource(R.string.cancel), onClick = onCancel)
    }
}

/** The first start: fetch the model, then choose Talk Slate in Android's settings. */
@Composable
fun SetupScreen(vm: SettingsViewModel) {
    val state by vm.model.collectAsStateWithLifecycle()
    val install by vm.install.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val c = Slate.colors
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp),
        Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.logo), null, Modifier.size(112.dp).clip(RoundedCornerShape(26.dp)))
        Text(stringResource(R.string.app_name), color = c.text, fontFamily = Brand, fontSize = 34.sp)
        Spacer(Modifier.height(12.dp))
        when {
            state.ready -> {
                val chosen = isDefaultEngine()
                if (!chosen) {
                    Label(stringResource(R.string.setup_choose), color = c.muted)
                    BigButton(stringResource(R.string.setup_open), Modifier.fillMaxWidth(), Icons.Speak) { openTtsSettings(context) }
                }
                BigButton(stringResource(if (chosen) R.string.setup_start else R.string.setup_later), Modifier.fillMaxWidth(), main = chosen, onClick = vm::finishSetup)
            }
            install.running -> InstallProgress(install, vm::cancelInstall)
            else -> {
                install.problem?.let { Label(problemText(it), size = 15, color = c.link) }
                Label(stringResource(R.string.setup_model), color = c.muted)
                BigButton(
                    stringResource(R.string.download_size, formatBytes(BuiltInModel.OFFER.bytes)), Modifier.fillMaxWidth(), Icons.Download,
                    onClick = vm::installBuiltIn,
                )
            }
        }
    }
}

@Composable
fun LicensesScreen(files: List<String>, onOpen: (String) -> Unit, onBack: () -> Unit) = Column {
    TopBar(stringResource(R.string.licenses), onBack, stringResource(R.string.back))
    Page {
        Card(padding = 4) {
            files.forEachIndexed { i, file ->
                if (i > 0) Line()
                Entry(file.removeSuffix(".txt"), onClick = { onOpen("licenses/$file") }) { Glyph(Icons.Right, tint = Slate.colors.muted, size = 20) }
            }
        }
    }
}

/** One of the app's own documents, plainly laid out. */
@Composable
fun DocumentScreen(title: String, paragraphs: List<String>, onBack: () -> Unit) = Column {
    TopBar(title, onBack, stringResource(R.string.back))
    LazyColumn(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(paragraphs) { p ->
            val heading = p.startsWith("#")
            val text = p.trimStart('#', ' ').replace(Regex("\\[([^]]+)]\\(([^)]+)\\)"), "$1 ($2)").replace("**", "").replace("`", "")
                .replace(Regex("(?m)^[-*] "), "• ").let { if (heading || "\n• " in it || it.startsWith("• ")) it else it.trim().replace(Regex("\\s*\n\\s*"), " ") }
            Label(text, Modifier.padding(top = if (heading) 8.dp else 0.dp), size = if (heading) 19 else 15, weight = if (heading) FontWeight.SemiBold else null)
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
}
