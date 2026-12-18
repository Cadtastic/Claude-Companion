package dev.companion.domain.model

/** What the walkie-talkie (F1) is doing, for the talk screen. */
public data class TalkState(
    val phase: TalkPhase = TalkPhase.IDLE,
    /** Words heard so far, including the current partial guess. */
    val transcript: String = "",
    /** Claude's answer so far. Kept after a failure so a partial answer stays readable. */
    val answer: String = "",
    val error: TalkError? = null,
    /** The tool waiting for the person's yes or no, while [phase] is [TalkPhase.CONFIRMING]. */
    val approval: ToolApproval? = null,
    /** The latest tool Claude used in this answer, for a one-line status. */
    val tool: ToolProgress? = null,
    /** The answer is to a question queued while offline (F7), not to the last press. */
    val fromQueue: Boolean = false,
)

/** A tool's name and how far it got. */
public data class ToolProgress(val title: String, val stage: ToolStage)

public enum class TalkPhase {
    IDLE,

    /** PTT is held and speech is being captured. */
    LISTENING,

    /** The question was sent; waiting for the first words of the answer. */
    THINKING,

    /** The answer is streaming in (and may be spoken as it arrives). */
    ANSWERING,

    /** The answer is complete and the last sentences are being spoken. */
    SPEAKING,

    /** Claude wants to use a tool that needs approval: PTT allows it, the wheel declines (ADR-0016). */
    CONFIRMING,
}

/** Why a walkie-talkie exchange ended early. */
public sealed interface TalkError {
    /** Capture ended without any recognised words. */
    public data object NothingHeard : TalkError

    public data class Speech(val error: SpeechError) : TalkError

    public data class Llm(val error: LlmError) : TalkError

    public data class Refused(val category: String?) : TalkError

    /** No connection: the question was kept and will be asked once back online (F7). */
    public data object Queued : TalkError
}
