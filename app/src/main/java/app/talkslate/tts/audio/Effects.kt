package app.talkslate.tts.audio

import androidx.annotation.StringRes
import app.talkslate.tts.R

/** A sound effect a voice can have. The [id]s are stored with the voices: don't change one. */
enum class Effect(val id: String, @StringRes val label: Int, val blocks: List<EffectBlock>) {
    Audiobook("audiobook", R.string.effect_audiobook, EffectChain.AUDIOBOOK_BLOCKS),
    Podcast("podcast", R.string.effect_podcast, EffectChain.PODCAST_BLOCKS),
    Broadcaster("broadcaster", R.string.effect_broadcaster, EffectChain.BROADCASTER_BLOCKS),
    Deep("deep", R.string.effect_deep, EffectChain.DEEP_BLOCKS),
    Cave("cave", R.string.effect_cave, EffectChain.CAVE_BLOCKS),
    Telephone("telephone", R.string.effect_telephone, EffectChain.TELEPHONE_BLOCKS),
    VintageRadio("vintage_radio", R.string.effect_vintage_radio, EffectChain.VINTAGE_RADIO_BLOCKS),
    Trailer("trailer", R.string.effect_trailer, EffectChain.TRAILER_BLOCKS),
    Megaphone("megaphone", R.string.effect_megaphone, EffectChain.MEGAPHONE_BLOCKS),
    Underwater("underwater", R.string.effect_underwater, EffectChain.UNDERWATER_BLOCKS),
    Intercom("intercom", R.string.effect_intercom, EffectChain.INTERCOM_BLOCKS),
    Stadium("stadium", R.string.effect_stadium, EffectChain.STADIUM_BLOCKS),

    // Behind "More".
    WalkieTalkie("walkie_talkie", R.string.effect_walkie_talkie, EffectChain.WALKIE_TALKIE_BLOCKS),
    Ethereal("ethereal", R.string.effect_ethereal, EffectChain.ETHEREAL_BLOCKS),
    Ai("ai", R.string.effect_ai, EffectChain.AI_BLOCKS),
    Cyborg("cyborg", R.string.effect_cyborg, EffectChain.CYBORG_BLOCKS),
    EightBit("eight_bit", R.string.effect_eight_bit, EffectChain.EIGHT_BIT_BLOCKS),
    Glitch("glitch", R.string.effect_glitch, EffectChain.GLITCH_BLOCKS),
    Chipmunk("chipmunk", R.string.effect_chipmunk, EffectChain.CHIPMUNK_BLOCKS),
    Dragon("dragon", R.string.effect_dragon, EffectChain.DRAGON_BLOCKS);

    companion object {
        const val SHOWN_FIRST = 12
        fun byId(id: String?): Effect? = id?.let { entries.firstOrNull { e -> e.id == it } }
        fun blocksFor(id: String?): List<EffectBlock> = byId(id)?.blocks.orEmpty()
    }
}
