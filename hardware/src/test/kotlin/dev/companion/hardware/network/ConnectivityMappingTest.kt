package dev.companion.hardware.network

import dev.companion.domain.model.Connectivity
import dev.companion.domain.model.Transport
import kotlin.test.Test
import kotlin.test.assertEquals

class ConnectivityMappingTest {
    private val homeWifi =
        NetworkFacts(
            wifi = true,
            cellular = false,
            ethernet = false,
            internet = true,
            validated = true,
            notMetered = true,
            notRoaming = true,
        )

    @Test
    fun `no network is offline`() {
        assertEquals(Connectivity.OFFLINE, connectivityOf(null, systemDataSaver = false))
    }

    @Test
    fun `home Wi-Fi is unmetered and validated`() {
        assertEquals(Connectivity.WIFI, connectivityOf(homeWifi, systemDataSaver = false))
    }

    @Test
    fun `mobile data is metered, and roaming is reported`() {
        val cell = homeWifi.copy(wifi = false, cellular = true, notMetered = false, notRoaming = false)
        assertEquals(
            Connectivity(Transport.CELLULAR, metered = true, roaming = true),
            connectivityOf(cell, systemDataSaver = false),
        )
    }

    @Test
    fun `a captive portal has internet but is not validated`() {
        val portal = connectivityOf(homeWifi.copy(validated = false), systemDataSaver = true)
        assertEquals(Connectivity(Transport.WIFI, validated = false, metered = false, systemDataSaver = true), portal)
    }
}
