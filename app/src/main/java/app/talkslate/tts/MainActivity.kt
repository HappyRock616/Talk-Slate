package app.talkslate.tts

import android.app.Application
import android.content.Intent
import android.graphics.Color as SystemColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.talkslate.tts.model.ModelManager
import app.talkslate.tts.reader.ReadingController
import app.talkslate.tts.reader.ReadingSource
import app.talkslate.tts.reader.SharedUrlDetector
import app.talkslate.tts.service.EngineResidency
import app.talkslate.tts.service.KeepaliveCoordinator
import app.talkslate.tts.ui.AddAppScreen
import app.talkslate.tts.ui.DocumentScreen
import app.talkslate.tts.ui.Glyph
import app.talkslate.tts.ui.Icons
import app.talkslate.tts.ui.Label
import app.talkslate.tts.ui.LicensesScreen
import app.talkslate.tts.ui.MakeVoiceScreen
import app.talkslate.tts.ui.ReadViewModel
import app.talkslate.tts.ui.ReaderScreen
import app.talkslate.tts.ui.SettingsScreen
import app.talkslate.tts.ui.SettingsViewModel
import app.talkslate.tts.ui.SetupScreen
import app.talkslate.tts.ui.Slate
import app.talkslate.tts.ui.SlateTheme
import app.talkslate.tts.ui.SpeakScreen
import app.talkslate.tts.ui.VoiceOptionsScreen
import app.talkslate.tts.ui.VoicesScreen
import app.talkslate.tts.ui.VoicesViewModel
import app.talkslate.tts.ui.isDark
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import javax.inject.Provider
import kotlinx.coroutines.flow.MutableStateFlow

@HiltAndroidApp
class TalkSlateApp : Application() {
    @Inject lateinit var residency: Provider<EngineResidency>
    @Inject lateinit var keepalive: KeepaliveCoordinator

    override fun onCreate() {
        super.onCreate()
        keepalive.onProcessStart()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Asked first: this comes often, and building the engine for it would be a waste.
        if (EngineResidency.isMemoryPressure(level)) residency.get().onTrimMemory(level)
    }
}

enum class Tab(val label: Int, val icon: ImageVector) {
    Speak(R.string.tab_speak, Icons.Speak),
    Voices(R.string.tab_voices, Icons.Voices),
    Reader(R.string.tab_reader, Icons.Reader),
    Settings(R.string.tab_settings, Icons.Settings),
}

@AndroidEntryPoint
open class MainActivity : ComponentActivity() {

    @Inject lateinit var reading: ReadingController
    @Inject lateinit var manager: ModelManager

    private val read: ReadViewModel by viewModels()
    private val voices: VoicesViewModel by viewModels()
    private val settings: SettingsViewModel by viewModels()

    /** A tab asked for from outside, until it is shown. */
    private val wanted = MutableStateFlow<Tab?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            manager.tidy()
            handle(intent)
        }
        setContent {
            val theme by settings.theme.collectAsStateWithLifecycle()
            val accent by settings.accent.collectAsStateWithLifecycle()
            val setupDone by settings.setupDone.collectAsStateWithLifecycle()
            val dark = (theme ?: return@setContent).isDark()
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(SystemColor.TRANSPARENT) else SystemBarStyle.light(SystemColor.TRANSPARENT, SystemColor.BLACK)
                enableEdgeToEdge(bars, bars)
            }
            SlateTheme(dark, accent ?: return@setContent) {
                Box(Modifier.fillMaxSize().background(Slate.colors.background)) {
                    when (setupDone) {
                        true -> Main()
                        false -> Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) { SetupScreen(settings) }
                        null -> Unit
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SEND -> share(intent.getStringExtra(Intent.EXTRA_TEXT))
            Intent.ACTION_PROCESS_TEXT -> share(intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString())
            ACTION_CONFIGURE_ENGINE -> wanted.value = Tab.Settings
            ACTION_SHOW_READING -> wanted.value = if (reading.state.value.source == ReadingSource.Reader) Tab.Reader else Tab.Speak
        }
    }

    /** A link opens in the Reader; any other text is spoken. */
    private fun share(text: String?) {
        if (text.isNullOrBlank()) return
        val link = SharedUrlDetector.findLinkShare(text)
        if (link != null) {
            wanted.value = Tab.Reader
            read.openLink(link)
        } else {
            wanted.value = Tab.Speak
            read.setText(text)
            read.speak()
        }
    }

    @Composable
    private fun Main() {
        var tab by rememberSaveable { mutableStateOf(Tab.Speak) }
        // The screen over the tab: "voice:<id>", "make", "app", or a document's name.
        var over by rememberSaveable { mutableStateOf<String?>(null) }
        val asked by wanted.collectAsStateWithLifecycle()
        LaunchedEffect(asked) {
            asked?.let {
                tab = it
                over = null
                wanted.value = null
            }
        }
        fun close() {
            if (over == "make") voices.clear()
            voices.stopTrying()
            over = if (over?.startsWith("licenses/") == true) "licenses" else null
        }
        BackHandler(over != null) { close() }
        BackHandler(over == null && tab != Tab.Speak) { tab = Tab.Speak }
        val kept = rememberSaveableStateHolder()
        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .consumeWindowInsets(WindowInsets.navigationBars),
            ) {
                val page = over
                kept.SaveableStateProvider(page ?: tab.name) {
                    when {
                        page == null -> when (tab) {
                            Tab.Speak -> SpeakScreen(read) { over = "voice:${it.id}" }
                            Tab.Voices -> VoicesScreen(voices, { over = "voice:${it.id}" }, { over = "make" }, { over = "app" })
                            Tab.Reader -> ReaderScreen(read)
                            Tab.Settings -> SettingsScreen(settings) { over = it }
                        }
                        page == "make" -> MakeVoiceScreen(voices, ::close)
                        page == "app" -> AddAppScreen(voices, ::close)
                        page.startsWith("voice:") -> VoiceOptionsScreen(voices, page.removePrefix("voice:"), ::close)
                        page == "licenses" -> LicensesScreen(settings.licenses, { over = it }, ::close)
                        else -> DocumentScreen(
                            when (page) {
                                "PRIVACY.md" -> stringResource(R.string.privacy)
                                "CREDITS.md" -> stringResource(R.string.credits)
                                else -> page.substringAfter('/').removeSuffix(".txt")
                            }, settings.document(page), ::close,
                        )
                    }
                }
            }
            Tabs(tab) {
                close()
                over = null
                tab = it
            }
        }
    }

    @Composable
    private fun Tabs(chosen: Tab, onChoose: (Tab) -> Unit) {
        val c = Slate.colors
        Row(
            Modifier.fillMaxWidth().background(c.surface).windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 6.dp).selectableGroup(),
        ) {
            for (t in Tab.entries) {
                val on = t == chosen
                Column(
                    Modifier.weight(1f).selectable(on, role = Role.Tab) { onChoose(t) }.padding(top = 8.dp, bottom = 9.dp),
                    Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(58.dp, 30.dp).clip(CircleShape).background(if (on) c.accent else Color.Transparent), Alignment.Center,
                    ) { Glyph(t.icon, tint = if (on) c.onAccent else c.muted) }
                    Label(stringResource(t.label), size = 12, color = if (on) c.text else c.muted, weight = if (on) FontWeight.SemiBold else null)
                }
            }
        }
    }

    companion object {
        /** From the playback notification: back to the text being read. */
        const val ACTION_SHOW_READING = "app.talkslate.tts.action.SHOW_READING"
        private const val ACTION_CONFIGURE_ENGINE = "android.speech.tts.engine.CONFIGURE_ENGINE"
    }
}
