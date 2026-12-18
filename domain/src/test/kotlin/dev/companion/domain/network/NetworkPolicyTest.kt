package dev.companion.domain.network

import dev.companion.domain.fake.FakeConnectivityMonitor
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.InMemoryOutbox
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.CameraSettings
import dev.companion.domain.model.Connectivity
import dev.companion.domain.model.DataSaverMode
import dev.companion.domain.model.Message
import dev.companion.domain.model.NetworkSettings
import dev.companion.domain.model.NetworkStatus
import dev.companion.domain.model.OutboxEntry
import dev.companion.domain.model.OutboxPayload
import dev.companion.domain.model.QuestionOrigin
import dev.companion.domain.model.SaverSettings
import dev.companion.domain.model.Transport
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NetworkPolicyTest {
    private val auto = NetworkSettings()

    @Test
    fun `online needs internet and, by default, a passed connectivity check`() {
        assertTrue(NetworkPolicy.isOnline(Connectivity.WIFI, auto))
        assertFalse(NetworkPolicy.isOnline(Connectivity.OFFLINE, auto))
        val portal = Connectivity(Transport.WIFI, validated = false)
        assertFalse(NetworkPolicy.isOnline(portal, auto))
        assertTrue(NetworkPolicy.isOnline(portal, auto.copy(requireValidated = false)))
    }

    @Test
    fun `auto saves data on metered, roaming or system data saver, never on plain Wi-Fi`() {
        assertFalse(NetworkPolicy.isSavingData(Connectivity.WIFI, auto))
        assertTrue(NetworkPolicy.isSavingData(Connectivity.CELLULAR, auto))
        assertTrue(NetworkPolicy.isSavingData(Connectivity(Transport.WIFI, metered = true), auto))
        assertTrue(NetworkPolicy.isSavingData(Connectivity(Transport.CELLULAR, metered = false, roaming = true), auto))
        assertTrue(NetworkPolicy.isSavingData(Connectivity(Transport.WIFI, systemDataSaver = true), auto))
    }

    @Test
    fun `always and never override the network`() {
        assertTrue(NetworkPolicy.isSavingData(Connectivity.WIFI, auto.copy(dataSaver = DataSaverMode.ALWAYS)))
        assertFalse(NetworkPolicy.isSavingData(Connectivity.CELLULAR, auto.copy(dataSaver = DataSaverMode.NEVER)))
    }

    @Test
    fun `large downloads wait for an unmetered network unless allowed`() {
        assertTrue(NetworkPolicy.allowsLargeDownload(Connectivity.WIFI, auto))
        assertFalse(NetworkPolicy.allowsLargeDownload(Connectivity.CELLULAR, auto))
        assertFalse(NetworkPolicy.allowsLargeDownload(Connectivity.OFFLINE, auto))
        val allowed = auto.copy(saver = SaverSettings(downloadSpeechModel = true))
        assertTrue(NetworkPolicy.allowsLargeDownload(Connectivity.CELLULAR, allowed))
        assertFalse(NetworkPolicy.allowsLargeDownload(Connectivity.OFFLINE, allowed))
    }

    @Test
    fun `saver shrinks photos and swaps the default mode only while saving`() {
        val settings =
            testSettings(
                camera = CameraSettings(maxLongEdgePx = 1568, jpegQuality = 85),
                network = NetworkSettings(
                    saver = SaverSettings(maxLongEdgePx = 800, jpegQuality = 60, modeId = "deep"),
                ),
            )

        assertSame(settings, NetworkPolicy.effectiveSettings(settings, Connectivity.WIFI))
        val saving = NetworkPolicy.effectiveSettings(settings, Connectivity.CELLULAR)
        assertEquals(800, saving.camera.maxLongEdgePx)
        assertEquals(60, saving.camera.jpegQuality)
        assertEquals("deep", saving.defaultModeId)
    }

    @Test
    fun `saver never enlarges photos that are already smaller`() {
        val settings = testSettings(camera = CameraSettings(maxLongEdgePx = 512, jpegQuality = 50))
        val saving = NetworkPolicy.effectiveSettings(settings, Connectivity.CELLULAR)
        assertEquals(512, saving.camera.maxLongEdgePx)
        assertEquals(50, saving.camera.jpegQuality)
        assertEquals("quick", saving.defaultModeId)
    }

    @Test
    fun `an unknown saver mode is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            testSettings(network = NetworkSettings(saver = SaverSettings(modeId = "nope")))
        }
    }

    @Test
    fun `settings follow the network`() = runTest {
        val monitor = FakeConnectivityMonitor(Connectivity.WIFI)
        val repository = DataSaverSettingsRepository(FakeSettingsRepository(), monitor)
        assertEquals(CameraSettings.DEFAULT_MAX_LONG_EDGE_PX, repository.settings.first().camera.maxLongEdgePx)

        monitor.connectivity.value = Connectivity.CELLULAR

        assertEquals(SaverSettings.DEFAULT_MAX_LONG_EDGE_PX, repository.settings.first().camera.maxLongEdgePx)
    }

    @Test
    fun `status combines connection, saver and queue length`() = runTest {
        val outbox = InMemoryOutbox()
        outbox.add(
            OutboxEntry(
                "1",
                0,
                OutboxPayload.Question("c", Message.user("hi"), null, QuestionOrigin.TALK),
            ),
        )
        val status = networkStatus(FakeSettingsRepository(), FakeConnectivityMonitor(Connectivity.OFFLINE), outbox)

        assertEquals(NetworkStatus(Connectivity.OFFLINE, online = false, dataSaver = false, queued = 1), status.first())
    }
}
