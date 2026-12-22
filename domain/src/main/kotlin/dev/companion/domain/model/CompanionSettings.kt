package dev.companion.domain.model

/** The resolved configuration after all layers are merged (docs/configuration.md#layers). */
public data class CompanionSettings(
    val keyMap: KeyMap,
    val modes: List<Mode>,
    val defaultModeId: String,
    val integrations: Integrations,
    val history: HistorySettings = HistorySettings(),
    val camera: CameraSettings = CameraSettings(),
    val look: LookSettings = LookSettings(),
    val speech: SpeechSettings = SpeechSettings(),
    val dock: DockSettings = DockSettings(),
    val gestures: GestureSettings = GestureSettings(),
    val capture: CaptureSettings = CaptureSettings(),
    val devPager: DevPagerSettings = DevPagerSettings(),
    val network: NetworkSettings = NetworkSettings(),
    val reminders: ReminderSettings = ReminderSettings(),
    val tools: ToolSettings = ToolSettings(),
    val power: PowerSettings = PowerSettings(),
    val guard: GuardSettings = GuardSettings(),
    val cameraReport: CameraReportSettings = CameraReportSettings(),
    val roomCheck: RoomCheckSettings = RoomCheckSettings(),
    val trackers: TrackerSettings = TrackerSettings(),
    val alpr: AlprSettings = AlprSettings(),
    val panic: PanicSettings = PanicSettings(),
    val privacy: PrivacyGuardSettings = PrivacyGuardSettings(),
    val display: DisplaySettings = DisplaySettings(),
) {
    init {
        require(modes.isNotEmpty()) { "at least one mode is required" }
        require(modes.map { it.id }.toSet().size == modes.size) { "mode ids must be unique" }
        require(modes.any { it.id == defaultModeId }) { "defaultMode '$defaultModeId' is not a defined mode" }
        require(look.modeId == null || modes.any { it.id == look.modeId }) {
            "look modeId '${look.modeId}' is not a defined mode"
        }
        require(dock.brief.modeId == null || modes.any { it.id == dock.brief.modeId }) {
            "dock brief modeId '${dock.brief.modeId}' is not a defined mode"
        }
        require(capture.modeId == null || modes.any { it.id == capture.modeId }) {
            "capture modeId '${capture.modeId}' is not a defined mode"
        }
        require(devPager.ask.modeId == null || modes.any { it.id == devPager.ask.modeId }) {
            "devPager ask modeId '${devPager.ask.modeId}' is not a defined mode"
        }
        require(network.saver.modeId == null || modes.any { it.id == network.saver.modeId }) {
            "network saver modeId '${network.saver.modeId}' is not a defined mode"
        }
        require(reminders.modeId == null || modes.any { it.id == reminders.modeId }) {
            "reminders modeId '${reminders.modeId}' is not a defined mode"
        }
        require(cameraReport.modeId == null || modes.any { it.id == cameraReport.modeId }) {
            "cameraReport modeId '${cameraReport.modeId}' is not a defined mode"
        }
        require(roomCheck.modeId == null || modes.any { it.id == roomCheck.modeId }) {
            "roomCheck modeId '${roomCheck.modeId}' is not a defined mode"
        }
    }

    public val defaultMode: Mode get() = modes.first { it.id == defaultModeId }

    public fun mode(id: String): Mode? = modes.firstOrNull { it.id == id }
}

/** Integration settings (docs/configuration.md#integrations). */
public data class Integrations(
    /** Browser that opens Duet and whose notifications the pager reads (F5, ADR-0007). */
    val duetBrowserPackage: String,
    /** Page opened by the Duet handoff. */
    val duetUrl: String,
    /** Only browser notifications from this site become pager cards. */
    val duetNotificationOrigin: String,
    /** Optional self-hosted proxy (ADR-0004). `null` means call the Claude API directly. */
    val proxyBaseUrl: String? = null,
    /** How the Duet handoff shows the page (ADR-0029). */
    val duetOpenAs: DuetOpenAs = DuetOpenAs.PANEL,
) {
    init {
        require(duetBrowserPackage.isNotBlank()) { "duetBrowserPackage is required" }
        require(duetUrl.startsWith("https://")) { "duetUrl must be an https URL" }
        require(duetNotificationOrigin.isNotBlank()) { "duetNotificationOrigin is required" }
    }
}

/** How the Duet handoff opens the configured browser (ADR-0029), named in config by [id]. */
public enum class DuetOpenAs(public val id: String) {
    /**
     * A Custom Tab: the browser's own page in a panel over the launcher, with
     * the browser's sign-in, push and site isolation. Back returns to the
     * launcher. A browser without Custom Tabs opens the page normally.
     */
    PANEL("panel"),

    /** The full browser, as before ADR-0029. */
    BROWSER("browser"),
    ;

    public companion object {
        public fun fromId(id: String): DuetOpenAs? = entries.firstOrNull { it.id == id.trim().lowercase() }
    }
}
