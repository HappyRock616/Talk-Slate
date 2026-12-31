package app.talkslate.tts.model

/** The model Talk Slate was built and tested with: Kyutai's Pocket TTS, English, October 2026, as ONNX files. */
object BuiltInModel {
    const val NAME = "english_2026-10_wer_rl"
    private const val REPO = "stephvax/pocket-tts-onnx"
    private const val REVISION = "2e4b52667ad0a0f45de61b0bf5065d320c0bdb28"

    private fun file(name: String, size: Long, sha256: String) = RemoteFile(
        "https://huggingface.co/$REPO/resolve/$REVISION/onnx/$NAME/$name", name, size, sha256,
    )

    /** Turns a recording into a voice; fetched the first time one is made. */
    val ENCODER: RemoteFile =
        file(ModelDir.ENCODER, 39269324, "2f342e34e688bdf302a927ec71cd9410557cf978edc2af794b904e018f89dab5")

    val OFFER = ModelOffer(
        ModelInfo(NAME, REPO, REVISION, builtIn = true),
        listOf(
            file("bundle.json", 716, "d158494a9c77428b34dff1b0d1b924bce13be1d265f29e0da1d52dda6e58e64b"),
            file("bos_before_voice.npy", 4224, "7846ff2c4fc833c7c5826bc89d3d909d569cc92456f06d40e8bffeae2ebee0f7"),
            file("tokenizer.model", 59339, "d461765ae179566678c93091c5fa6f2984c31bbe990bf1aa62d92c64d91bc3f6"),
            file("text_conditioner.onnx", 16388310, "a748930824472f83db87ace5e3af1c5d528689027f938bc9f94a09896c422ce1"),
            file("flow_lm_flow.onnx", 39081891, "91f757089899345b548ed9d99bcf07988fe544cf4e9466a85d9ff4a0fbfd0489"),
            file("mimi_decoder.onnx", 41422037, "4fb0145caba7e554419426a68535e3b411c1ed0e182057186770c924d71ad4d1"),
            file("flow_lm_main_int8.onnx", 75870037, "bbb3bd122e9aded39fda79efcd60b6bb60c5a333324b446f94f2801a0061d658"),
        ),
        ENCODER,
    )
}
