package app.talkslate.tts.audio

/** [blocks] over a finished clip: one chunk, then the tail. The app itself only streams. */
fun EffectChain.applyChain(pcm: ShortArray, sampleRate: Int, blocks: List<EffectBlock>): ShortArray {
    if (blocks.isEmpty()) return pcm
    val chain = StreamingEffectChain(blocks, sampleRate)
    return chain.process(pcm) + chain.flush()
}
