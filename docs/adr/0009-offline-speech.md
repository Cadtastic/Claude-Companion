# ADR-0009: Offline speech with Vosk and the platform text-to-speech API

- **Status:** Accepted
- **Date:** 2026-12-18

## Context

The walkie-talkie (F1) needs speech-to-text (STT) and text-to-speech (TTS).
The R1 runs a vanilla, de-Googled LineageOS GSI (ADR-0006), so Android's
`SpeechRecognizer` has no recognition service behind it, and the ARD left the
engine open (ARD §10, question 4). The Claude API takes text and images, not
audio, so speech has to become text before it reaches Claude.

Constraints:

- No Google Play services or Google speech service.
- Permissively licensed, redistributable dependencies (ADR-0005).
- Runs on a Helio P35 with 4 GB of RAM, and works without a proxy.
- Private by default: no third-party cloud receives the user's voice.
- Configurable, so a fork can change language or engine without code changes.

## Decision

**Speech-to-text: [Vosk](https://alphacephei.com/vosk/) on the device.**

- `com.alphacephei:vosk-android` (Apache 2.0, on Maven Central, Kaldi-based)
  behind the existing `SpeechToText` port. Audio is captured with
  `AudioRecord` at 16 kHz mono and never leaves the device.
- The model is not bundled in the APK. `config/speech.json` names a model URL
  and its SHA-256; on first use the launcher downloads it over HTTPS, rejects
  it unless the hash matches, unpacks it with Zip Slip and size checks, and
  keeps it in no-backup storage. The default is the 40 MB
  `vosk-model-small-en-us-0.15` (Apache 2.0).
- The port's `listen(awaitStop)` captures until PTT is released and then
  emits the final transcript, so the last words are not cut off.
  `prepare()` loads the model ahead of the first press.

**Text-to-speech: Android's `TextToSpeech` API with an engine from F-Droid.**

- The launcher speaks through whatever TTS engine is installed, or the one
  named in `config/speech.json`. The de-Googled OS ships none, so the setup
  guide installs an open-source engine (RHVoice or eSpeak NG) from F-Droid.
- With no engine, answers are shown but not spoken.

**Flow:** the `WalkieTalkie` use case in `:domain` ties PTT, STT, `AskClaude`
and TTS together, speaking each sentence as soon as it has streamed in.

```mermaid
flowchart LR
    PTT(["PTT held"]) --> Mic["AudioRecord<br/>16 kHz PCM"]
    Mic --> Vosk["Vosk recogniser<br/>(on device)"]
    Model[("Model<br/>SHA-256 pinned")] --> Vosk
    Vosk -- transcript --> WT["WalkieTalkie<br/>use case"]
    WT --> Claude["AskClaude → Claude API"]
    Claude -- streamed text --> Chunker["SentenceChunker"]
    Chunker --> TTS["Android TTS<br/>(F-Droid engine)"]
```

## Consequences

- Speech works offline and stays private; only the transcript goes to Claude.
- Vosk's small models are less accurate than large cloud or Whisper-class
  models, especially with accents or noise. The port keeps a better engine a
  configuration change plus one adapter away.
- The APK grows by Vosk's native libraries; the model (about 40 MB) is
  downloaded once, which needs network on first run.
- Model integrity relies on the pinned hash: changing the model URL means
  changing the hash too (`sha256sum model.zip`).
- One more F-Droid app (a TTS engine) in the hardening baseline.

## Alternatives considered

- **Android `SpeechRecognizer` with a third-party recognition service:**
  works only if the user installs one, and quality and privacy depend on that
  app. Could be added later as another `sttEngine` value.
- **whisper.cpp or sherpa-onnx (Whisper, Zipformer):** better accuracy, but
  Whisper-class models are slow on a Helio P35 for interactive use, and
  sherpa-onnx's Android library is not published on Maven Central by its
  authors, which complicates reproducible builds. Revisit if Vosk's accuracy
  is not good enough on the device.
- **Cloud STT through the optional proxy (ADR-0004):** best accuracy but
  sends voice to a third party and needs the proxy, which F1 should not
  depend on.
- **Bundling the model in the APK:** simpler first run, but a 40 MB+ APK per
  language, and forks could not change language without a rebuild.
