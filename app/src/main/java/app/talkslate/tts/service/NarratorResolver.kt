package app.talkslate.tts.service

import app.talkslate.tts.audio.Effect
import app.talkslate.tts.data.SettingsRepository
import app.talkslate.tts.engine.PocketEngine
import app.talkslate.tts.playback.NoVoiceException
import app.talkslate.tts.playback.OneShotVoice
import app.talkslate.tts.playback.ResolveTarget
import app.talkslate.tts.playback.ResolvedVoice
import app.talkslate.tts.playback.SegmentPreparer
import app.talkslate.tts.playback.SessionResolver
import app.talkslate.tts.playback.VoiceChoice
import app.talkslate.tts.preprocessing.CleanUp
import app.talkslate.tts.preprocessing.Preprocessor
import app.talkslate.tts.voice.VoiceLibrary
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Which voice reads in the app, and with which clean-up. */
class NarratorResolver @Inject constructor(
    private val library: VoiceLibrary,
    private val settings: SettingsRepository,
) : SessionResolver {

    override suspend fun resolve(target: ResolveTarget): ResolvedVoice {
        val rules = CleanUp.rules(settings.cleanUp.first())
        val choice = when (target) {
            is ResolveTarget.Article -> target.choice
            is ResolveTarget.OneShot -> when (val v = target.request.voice) {
                is OneShotVoice.Explicit ->
                    return ResolvedVoice(PocketEngine.ENGINE_NAME, v.sound, v.effectBlocks, v.speed, rules, v.sentencePauseMs)
                is OneShotVoice.Routed -> v.choice
            }
        }
        val saved = library.now
        val voice = when (choice) {
            VoiceChoice.Own -> saved.own
            is VoiceChoice.Saved -> saved.byId(choice.voiceId) ?: saved.own
        } ?: throw NoVoiceException()
        return ResolvedVoice(
            engine = PocketEngine.ENGINE_NAME,
            voiceId = voice.sound,
            effectBlocks = Effect.blocksFor(voice.effectId),
            aliasSpeed = voice.speed,
            rules = rules,
            sentencePauseMs = voice.pauseMs,
        )
    }
}

/** The text clean-up, off the main thread. */
class NarratorPreparer @Inject constructor(private val preprocessor: Preprocessor) : SegmentPreparer {
    override suspend fun prepare(text: String, voice: ResolvedVoice): String =
        withContext(Dispatchers.Default) { preprocessor.prepare(text, voice.rules).text }
}
