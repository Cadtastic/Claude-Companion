package dev.companion.domain.model

/** Output of a speech-to-text session. */
public sealed interface SpeechResult {
    /** Best guess for the words heard so far in the current segment; replaced by the next partial or final. */
    public data class Partial(val text: String) : SpeechResult

    /** A finished segment. A session can emit several; together they form the transcript. */
    public data class Final(val text: String) : SpeechResult

    public data class Error(val reason: SpeechError) : SpeechResult
}

/** Why speech capture failed, so the UI can show a short, specific message. */
public sealed interface SpeechError {
    /** The user has not granted microphone access. */
    public data object MicrophonePermission : SpeechError

    /** The microphone could not be opened, for example because another app holds it. */
    public data object MicrophoneUnavailable : SpeechError

    /** Speech-to-text is turned off in configuration. */
    public data object Disabled : SpeechError

    /** The recognition model is not installed yet; see [SpeechModelState]. */
    public data class ModelNotReady(val state: SpeechModelState) : SpeechError

    public data class Engine(val detail: String) : SpeechError

    /**
     * The microphone is off inside a place marked sensitive (F16, ADR-0022).
     * [placeName] is null when the location is unknown and the policy blocks.
     */
    public data class BlockedHere(val placeName: String?) : SpeechError
}

/** On-device speech-to-text engines (docs/configuration.md#speech, ADR-0009). */
public enum class SttEngine {
    /** Vosk (Kaldi) offline recognition with a downloadable model. */
    VOSK,

    /** No speech input; the walkie-talkie reports that speech is disabled. */
    NONE,
}

/**
 * Speech settings (docs/configuration.md#speech).
 *
 * The model archive is pinned by [modelSha256]: an archive whose hash differs is
 * rejected, so a compromised or swapped download is never loaded.
 */
public data class SpeechSettings(
    val sttEngine: SttEngine = SttEngine.NONE,
    /** HTTPS URL of a zipped model for [sttEngine]. */
    val modelUrl: String = "",
    /** Lowercase hex SHA-256 of the archive at [modelUrl]. */
    val modelSha256: String = "",
    /** Longest single capture; a stuck PTT never records forever. */
    val maxListenMs: Long = DEFAULT_MAX_LISTEN_MS,
    /** Package of the text-to-speech engine to use; `null` uses the system default. */
    val ttsEngine: String? = null,
    /** Speech rate, where 1.0 is the engine's normal speed. */
    val ttsRate: Float = 1.0f,
) {
    init {
        require(maxListenMs > 0) { "maxListenMs must be positive" }
        require(ttsRate in MIN_TTS_RATE..MAX_TTS_RATE) { "ttsRate must be between $MIN_TTS_RATE and $MAX_TTS_RATE" }
        require(ttsEngine == null || ttsEngine.isNotBlank()) { "ttsEngine must be null or a package name" }
        if (sttEngine != SttEngine.NONE) {
            require(modelUrl.startsWith("https://")) { "modelUrl must be an https URL" }
            require(SHA256_HEX.matches(modelSha256)) { "modelSha256 must be 64 lowercase hex characters" }
        }
    }

    public companion object {
        public const val DEFAULT_MAX_LISTEN_MS: Long = 60_000
        public const val MIN_TTS_RATE: Float = 0.25f
        public const val MAX_TTS_RATE: Float = 4.0f
        private val SHA256_HEX = Regex("[0-9a-f]{64}")
    }
}

/** Whether the on-device recognition model is ready to use. */
public sealed interface SpeechModelState {
    /** The configured engine needs no model. */
    public data object NotRequired : SpeechModelState

    /** Not installed and no install is running. */
    public data object Missing : SpeechModelState

    /**
     * Not installed, and the download waits for Wi-Fi (or any unmetered
     * network) because the device is offline or saving data (F7).
     */
    public data object WaitingForWifi : SpeechModelState

    /** Downloading; [percent] is null while the size is unknown. */
    public data class Downloading(val percent: Int?) : SpeechModelState

    /** Checking the hash and unpacking. */
    public data object Installing : SpeechModelState

    /** Installed at [path], a directory on the device. */
    public data class Ready(val path: String) : SpeechModelState

    public data class Failed(val reason: String) : SpeechModelState
}
