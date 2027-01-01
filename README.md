# Talk Slate

![Talk Slate: text-to-speech for Android. Give your apps a natural voice. Keep every word on your phone.](docs/images/hero.png)

Text-to-speech for Android that runs on the phone. It works as the phone's
speech engine, so every app that reads aloud can use it, and each app can have
a voice of its own.

- **One engine**: Kyutai's Pocket TTS, English, through ONNX Runtime.
- **Private**: no account, no cloud speech, no analytics. What is read never leaves the phone.
- **Voices**: ready-made ones, or your own, made on the phone from 5 to 15 seconds of speech.
- **Reader**: open or share a web page and have it read, with the sentence marked.
- **Updatable model**: install a newer Pocket TTS export from a Hugging Face link or a zip file, and go back if it sounds worse.

Android 9 or later, 64-bit ARM. The model is a 173 MB download on the first start.

## Building

JDK 21 and the Android SDK (platform and build-tools 36), then:

    ./gradlew :app:assembleDebug
    ./gradlew :app:testDebugUnitTest

`app/manifest-allowlist.txt` names every permission and component the app may
have; the build stops at anything else. `tools/phone-check` measures speed on a
connected phone, and `tools/watermark` checks a recording for the watermark.

## Where things are

| Folder in `app/src/main/java/app/talkslate/tts` | |
|---|---|
| `engine` | Runs the model, sentence by sentence |
| `model` | Downloads, checks and switches models and voices |
| `voice` | The user's voices, which app has which, samples |
| `service` | Android's speech engine, playback in the background |
| `playback`, `audio` | The player, effects, loudness, the watermark |
| `preprocessing` | Numbers, links and symbols into words |
| `reader` | Text out of web pages |
| `ui` | The screens |

## License

[GNU AGPL 3.0](LICENSE). A fork of Marmalade TTS, whose parts stay under Apache 2.0; see [NOTICE](NOTICE) and [CREDITS](CREDITS.md).
The speech model and the voices have licenses of their own, listed there.
