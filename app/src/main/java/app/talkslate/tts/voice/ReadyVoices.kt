package app.talkslate.tts.voice

import app.talkslate.tts.model.RemoteFile

/** A voice made by Kyutai for this model, downloaded one at a time. */
data class ReadyVoice(
    val key: String,
    val name: String,
    val about: String,
    /** Whom to credit, from the voice's own licence. */
    val credit: String,
    val size: Long = 0,
    val sha256: String? = null,
)

/**
 * The ready-made voices: English, women's, and free to use. Cosette is left
 * out because its licence is non-commercial.
 */
object ReadyVoices {

    /** Comes with the app, so there is a voice as soon as the model is there. */
    val KATHLEEN = ReadyVoice("kathleen", "Kathleen", "Included", "Rhasspy voice datasets, CC0")

    val downloads: List<ReadyVoice> = listOf(
        ReadyVoice("caro_davy", "Caro Davy", "Audiobook reader", "LibriVox, CC0", 5064504, "2bf1d29772c2fc66c96b4c3b4f2f73c81d9ac54c624744ee7438f36615cc622c"),
        ReadyVoice("eve", "Eve", "", VCTK, 6145848, "27f7bec5353e802a6530131418d8dd9bbaf4b512bdbee901d75fd2e8d5741e77"),
        ReadyVoice("alba", "Alba", "", "Alba MacKenna, CC BY 4.0", 6244152, "6582faf5e7293dbd8e32a9f65230fe57043ea2af5051935ff9f26df6b864c5b7"),
        ReadyVoice("anna", "Anna", "", VCTK, 7620408, "01bbaaa0702344ebb513fdbf0064421c4d7cf1b1ba2328b64f8fbf08d208e6bc"),
        ReadyVoice("azelma", "Azelma", "", VCTK, 7178040, "2c1ac14efcfce809bbec74f3754044207b772020c9607a857fa61d1502f1655a"),
        ReadyVoice("eponine", "Eponine", "", VCTK, 6932280, "4ad50ef34ed41699c2be10e49e8c758eeb68093faef997eefe1c85de682ec493"),
        ReadyVoice("fantine", "Fantine", "", VCTK, 6440760, "b422cd4c8da1112be696b11b0b94f88a1768b1639eb31fb40b1b96b0726a2712"),
        ReadyVoice("jane", "Jane", "", VCTK, 7325496, "94a866b278b90b9626d923b3da13cefe355a7425ed85ecbf6a2e890fc9a056bb"),
        ReadyVoice("mary", "Mary", "", VCTK, 5949240, "28db39ccfb4bc9f0b4b784fa06e9147d7dfe5dd50f439f2ba3640e03f35a440a"),
        ReadyVoice("vera", "Vera", "", VCTK, 6686520, "7d8a862a14def0a04aae624958afdac0628714fd69f6e4eb36a3a2a6caf046a7"),
    )

    val all: List<ReadyVoice> = listOf(KATHLEEN) + downloads

    fun byKey(key: String): ReadyVoice? = all.firstOrNull { it.key == key }

    private const val REPO = "kyutai/pocket-tts-without-voice-cloning"
    private const val REVISION = "0fc18535ef60b43603130f82832a2b6dbbe6b04b"

    /** [voice]'s file for the model [modelName]; the checksum is known for the built-in one only. */
    fun file(voice: ReadyVoice, modelName: String, builtIn: Boolean): RemoteFile = RemoteFile(
        url = "https://huggingface.co/$REPO/resolve/${if (builtIn) REVISION else "main"}/languages/$modelName/embeddings/${voice.key}.safetensors",
        name = "${voice.key}.safetensors",
        size = voice.size.takeIf { builtIn } ?: 0,
        sha256 = voice.sha256.takeIf { builtIn },
    )
}

private const val VCTK = "VCTK corpus, CC BY 4.0"
