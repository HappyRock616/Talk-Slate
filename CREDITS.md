# Credits

Talk Slate is free software under the GNU Affero General Public License 3.0, without any warranty. Source code: https://github.com/HappyRock616/Talk-Slate

Talk Slate is built on Marmalade TTS by Maxwell Warren (Apache 2.0, https://github.com/maxwhipw/marmalade-tts-android): the engine that runs Pocket TTS, the player, text clean-up, effects and Reader began there. Removed: cloud speech, the other engines and languages, and everything around them. New: the screens, voice making, model updates, and how voices belong to apps.

## Speech

- **Pocket TTS** by Kyutai, https://huggingface.co/kyutai/pocket-tts. Model CC BY 4.0, code MIT. Kyutai asks that it is not used to imitate a voice without its owner's consent, to deceive, or for anything unlawful.
- **ONNX version of the model** by stephvax, https://huggingface.co/stephvax/pocket-tts-onnx, CC BY 4.0. Converted from Kyutai's model, with its largest part reduced to 8 bits.
- **AudioSeal** by Meta, MIT. Marks everything spoken with a signal that can't be heard.

## Voices

- **Kathleen**: Rhasspy voice datasets, https://github.com/rhasspy/dataset-voice-kathleen, CC0.
- **Caro Davy**: LibriVox readings, CC0.
- **Alba**: Alba MacKenna, CC BY 4.0.
- **Anna, Azelma, Eponine, Eve, Fantine, Jane, Mary, Vera**: speakers of the CSTR VCTK Corpus, University of Edinburgh, https://doi.org/10.7488/ds/2645, CC BY 4.0.

Kyutai prepared them for the model, except Kathleen, which Marmalade TTS prepared.

## Libraries

- **ONNX Runtime** by Microsoft, MIT, with the libraries it contains. One of them, Eigen, is under MPL 2.0; its source is at https://gitlab.com/libeigen/eigen.
- **Readability4J** by dankito, Apache 2.0, after Mozilla's Readability (© 2010 Arc90 Inc, © 2010-2026 Mozilla and contributors).
- **jsoup** by Jonathan Hedley, MIT.
- **SLF4J** by QOS.ch, MIT.
- **AndroidX, Jetpack Compose, Kotlin, Dagger Hilt, Okio**, Apache 2.0.
- **Pocket TTS for Android**, MIT: how the model's cache is shortened.
- **Audiowide**, the lettering of the name, by Brian J. Bonislawsky (Astigmatic), SIL Open Font License 1.1.
