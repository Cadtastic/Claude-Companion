package dev.companion.data.roomcheck

/** One SSDP search response or NOTIFY announcement (UPnP Device Architecture §1). */
public data class SsdpAnnouncement(
    /** `ST` of a response or `NT` of a NOTIFY, for example `urn:schemas-upnp-org:device:MediaRenderer:1`. */
    val type: String?,
    val server: String?,
    /** The device part of `USN`, for example `uuid:…`. */
    val usn: String?,
)

/**
 * Builds the SSDP M-SEARCH request and reads responses and NOTIFY
 * announcements. Only headers are read: the `LOCATION` description URL is
 * never fetched, since that would mean connecting to the device (ADR-0024).
 */
public object SsdpCodec {
    public const val GROUP: String = "239.255.255.250"
    public const val PORT: Int = 1900
    private const val MAX_FIELD_CHARS = 160
    private const val MAX_HEADERS = 40

    /** Asks every UPnP device to answer within [maxWaitSeconds]. */
    public fun search(maxWaitSeconds: Int): ByteArray = (
        "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: $GROUP:$PORT\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: $maxWaitSeconds\r\n" +
            "ST: ssdp:all\r\n" +
            "\r\n"
        ).toByteArray(Charsets.US_ASCII)

    /** `null` for searches from other devices, byebye notices and anything that is not SSDP. */
    public fun parse(packet: ByteArray, length: Int = packet.size): SsdpAnnouncement? {
        val lines = String(packet, 0, minOf(length, packet.size), Charsets.UTF_8).split("\r\n", "\n")
        val start = lines.firstOrNull()?.trim()?.uppercase() ?: return null
        val isResponse = start.startsWith("HTTP/1.1 200")
        val isNotify = start.startsWith("NOTIFY ")
        if (!isResponse && !isNotify) return null
        val headers =
            lines
                .drop(1)
                .take(MAX_HEADERS)
                .filter { ':' in it }
                .associate { it.substringBefore(':').trim().uppercase() to it.substringAfter(':').trim() }
        if (isNotify && headers["NTS"]?.lowercase() == "ssdp:byebye") return null
        return SsdpAnnouncement(
            type = (if (isResponse) headers["ST"] else headers["NT"])?.clean(),
            server = headers["SERVER"]?.clean(),
            usn = headers["USN"]?.substringBefore("::")?.clean(),
        )
    }

    private fun String.clean(): String? = filter { !it.isISOControl() }.trim().take(MAX_FIELD_CHARS).ifEmpty { null }
}
