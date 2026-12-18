package dev.companion.data.roomcheck

import dev.companion.domain.model.LanDevice
import dev.companion.domain.model.LanScan
import dev.companion.domain.model.LanScanStatus
import dev.companion.domain.port.LanDiscovery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger

/** Platform access the multicast listener needs; Android supplies it from `:hardware`. */
public interface MulticastAccess {
    /** The Wi-Fi interface, or `null` when the device is not on Wi-Fi. */
    public fun wifiInterface(): NetworkInterface?

    /** Routes [socket] over Wi-Fi even when mobile data is the default network. */
    public fun bindToWifi(socket: DatagramSocket)

    /** Android drops multicast packets unless a multicast lock is held; close the result to release it. */
    public fun acquireMulticastLock(): AutoCloseable
}

/**
 * [LanDiscovery] over plain UDP multicast (F18, ADR-0024).
 *
 * - Listens on the mDNS (224.0.0.251:5353) and SSDP (239.255.255.250:1900)
 *   groups for announcements devices make on their own.
 * - With `sendQueries`, also sends one mDNS one-shot query (RFC 6762 §5.1)
 *   and one SSDP M-SEARCH from an ephemeral port; replies come back to that
 *   port. These are the same queries any phone sends to find a printer or TV.
 * - Never opens a connection to a device and never fetches SSDP `LOCATION`.
 *
 * A group that cannot be joined (another app holds the port without
 * address reuse) is skipped; the scan fails only when nothing can be opened.
 */
public class MulticastLanDiscovery(
    private val access: MulticastAccess,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : LanDiscovery {
    override suspend fun discover(listenMs: Long, sendQueries: Boolean, serviceTypes: Set<String>): LanScan =
        withContext(io) {
            val wifi = access.wifiInterface() ?: return@withContext LanScan(LanScanStatus.NOT_ON_WIFI)
            val sockets = mutableListOf<Pair<DatagramSocket, Protocol>>()
            try {
                access.acquireMulticastLock().use {
                    listener(wifi, MdnsCodec.GROUP, MdnsCodec.PORT)?.let { sockets += it to Protocol.MDNS }
                    listener(wifi, SsdpCodec.GROUP, SsdpCodec.PORT)?.let { sockets += it to Protocol.SSDP }
                    if (sendQueries) {
                        sender(wifi)?.let { socket ->
                            sockets += socket to Protocol.MDNS
                            val types = listOf(MdnsCodec.SERVICE_ENUMERATION) + serviceTypes.take(MAX_QUERY_TYPES)
                            socket.sendTo(MdnsCodec.query(types), MdnsCodec.GROUP, MdnsCodec.PORT)
                        }
                        sender(wifi)?.let { socket ->
                            sockets += socket to Protocol.SSDP
                            val waitSeconds = (listenMs / 2_000).toInt().coerceIn(1, MAX_SSDP_WAIT_SECONDS)
                            socket.sendTo(SsdpCodec.search(waitSeconds), SsdpCodec.GROUP, SsdpCodec.PORT)
                        }
                    }
                    if (sockets.isEmpty()) return@withContext LanScan(LanScanStatus.FAILED)
                    LanScan(LanScanStatus.DONE, receive(sockets, listenMs))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A ROM, a full descriptor table or a bad query type must not crash the launcher.
                LanScan(LanScanStatus.FAILED)
            } finally {
                sockets.forEach { (socket, _) -> socket.close() }
            }
        }

    /** One reader per socket, so a busy socket is drained while the others wait for their timeout. */
    private suspend fun receive(sockets: List<Pair<DatagramSocket, Protocol>>, listenMs: Long): List<LanDevice> {
        val collector = LanDeviceCollector()
        val deadline = System.nanoTime() + listenMs * NANOS_PER_MS
        val packets = AtomicInteger()
        coroutineScope {
            sockets.forEach { (socket, protocol) ->
                launch(io) {
                    val buffer = ByteArray(MAX_PACKET_BYTES)
                    socket.soTimeout = POLL_MS
                    while (isActive && System.nanoTime() < deadline && packets.get() < MAX_PACKETS) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        try {
                            socket.receive(packet)
                        } catch (_: SocketTimeoutException) {
                            continue
                        } catch (_: IOException) {
                            break
                        }
                        packets.incrementAndGet()
                        val from = packet.address?.hostAddress ?: continue
                        when (protocol) {
                            Protocol.MDNS -> MdnsCodec.parse(packet.data, packet.length)?.let {
                                collector.add(from, it)
                            }
                            Protocol.SSDP -> SsdpCodec.parse(packet.data, packet.length)?.let {
                                collector.add(from, it)
                            }
                        }
                    }
                }
            }
        }
        return collector.devices()
    }

    private fun listener(wifi: NetworkInterface, group: String, port: Int): DatagramSocket? =
        opened({ MulticastSocket(null) }) {
            reuseAddress = true
            bind(InetSocketAddress(port))
            access.bindToWifi(this)
            joinGroup(InetSocketAddress(InetAddress.getByName(group), port), wifi)
        }

    private fun sender(wifi: NetworkInterface): DatagramSocket? = opened({ MulticastSocket(0) }) {
        networkInterface = wifi
        timeToLive = 1
        access.bindToWifi(this)
    }

    /** Creates a socket and runs [setUp]; closes it and returns `null` if any step fails. */
    private fun opened(create: () -> MulticastSocket, setUp: MulticastSocket.() -> Unit): DatagramSocket? {
        val socket =
            try {
                create()
            } catch (_: IOException) {
                return null
            }
        return try {
            socket.apply(setUp)
        } catch (_: IOException) {
            socket.close()
            null
        } catch (_: SecurityException) {
            socket.close()
            null
        }
    }

    private fun DatagramSocket.sendTo(bytes: ByteArray, group: String, port: Int) {
        try {
            send(DatagramPacket(bytes, bytes.size, InetAddress.getByName(group), port))
        } catch (_: IOException) {
            // Listening still works; a refused send only loses the replies.
        }
    }

    private enum class Protocol { MDNS, SSDP }

    private companion object {
        const val POLL_MS = 100
        const val MAX_PACKET_BYTES = 9_000
        const val MAX_PACKETS = 2_000
        const val MAX_SSDP_WAIT_SECONDS = 5
        const val MAX_QUERY_TYPES = 16
        const val NANOS_PER_MS = 1_000_000L
    }
}
