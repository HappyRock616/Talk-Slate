package app.talkslate.tts.di

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import app.talkslate.tts.audio.watermark.Watermark
import app.talkslate.tts.data.SettingsCorruptionHandler
import app.talkslate.tts.engine.PocketEngine
import app.talkslate.tts.engine.TtsEngine
import app.talkslate.tts.playback.EngineLookup
import app.talkslate.tts.playback.KeepalivePort
import app.talkslate.tts.playback.Narrator
import app.talkslate.tts.playback.NarratorConfig
import app.talkslate.tts.playback.NarratorControl
import app.talkslate.tts.playback.WatermarkPort
import app.talkslate.tts.service.AudioFocusPort
import app.talkslate.tts.service.AudioTrackOutput
import app.talkslate.tts.service.EngineResidency
import app.talkslate.tts.service.KeepaliveCoordinator
import app.talkslate.tts.service.NarratorPreparer
import app.talkslate.tts.service.NarratorResolver
import app.talkslate.tts.service.NarratorStats
import app.talkslate.tts.service.NarratorWakeLock
import app.talkslate.tts.service.PlaybackHost
import app.talkslate.tts.service.ServiceHost
import app.talkslate.tts.service.ServicePlaybackHost
import app.talkslate.tts.service.TopAppHold
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideSettingsStore(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(corruptionHandler = SettingsCorruptionHandler) {
            context.preferencesDataStoreFile("settings")
        }

    @Provides
    fun provideEngine(engine: PocketEngine): TtsEngine = engine

    /**
     * The one [Narrator], which owns all speech inside the app. Speech for
     * other apps ([app.talkslate.tts.service.TalkSlateTtsService]) doesn't go
     * through it.
     */
    @Provides
    @Singleton
    fun provideNarrator(
        engine: TtsEngine,
        resolver: NarratorResolver,
        preparer: NarratorPreparer,
        output: AudioTrackOutput,
        focus: AudioFocusPort,
        host: ServiceHost,
        residency: EngineResidency,
        keepalive: KeepaliveCoordinator,
        stats: NarratorStats,
        wakeLock: NarratorWakeLock,
        topApp: TopAppHold,
        watermark: Watermark,
    ): Narrator = Narrator(
        engines = EngineLookup { engine },
        resolver = resolver,
        preparer = preparer,
        output = output,
        focus = focus,
        host = host,
        residency = residency,
        keepalive = KeepalivePort { keepalive.onSynthCompleted() },
        stats = stats,
        clock = SystemClock::elapsedRealtime,
        loopDispatcher = Narrator.newLoopDispatcher(),
        workDispatcher = Dispatchers.Default,
        // Deeper read-ahead would keep the engine from other apps for longer.
        config = NarratorConfig(todaysDepthOnly = true),
        log = { Log.d("Narrator", it) },
        watermark = object : WatermarkPort {
            override fun warmUp() = watermark.warmUpAsync()
            override fun delay() = watermark.delayIfOn()
        },
    ).also {
        focus.shell = it
        wakeLock.follow(it.state)
        topApp.follow(it.state)
    }

    @Provides
    fun provideNarratorControl(narrator: Narrator): NarratorControl = narrator

    @Provides
    fun providePlaybackHost(impl: ServicePlaybackHost): PlaybackHost = impl
}
