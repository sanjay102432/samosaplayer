package com.samosa.player.util

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import javax.xml.parsers.DocumentBuilderFactory

data class DlnaDevice(
    val name: String,
    val location: String,
    val controlUrl: String,
    val serviceType: String
)

/**
 * Minimal DLNA / UPnP AVTransport controller. Discovers MediaRenderer devices with SSDP
 * and asks the selected renderer to play a URL (network stream or a locally served file).
 */
object DlnaCaster {

    private const val SSDP_ADDRESS = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val MEDIA_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"

    suspend fun discover(context: Context, timeoutMs: Long = 4000L): List<DlnaDevice> =
        withContext(Dispatchers.IO) {
            val lock = acquireMulticastLock(context)
            try {
                discoverBlocking(timeoutMs)
            } finally {
                runCatching { lock?.release() }
            }
        }

    fun cast(
        context: Context,
        device: DlnaDevice,
        uri: String,
        title: String?,
        mime: String?
    ): Result<Unit> = runCatching {
        val parsed = Uri.parse(uri)
        val isRemote = parsed.scheme == "http" || parsed.scheme == "https"
        val mediaUrl: String
        val mediaMime: String
        if (isRemote) {
            CastHttpServer.stop()
            mediaUrl = uri
            mediaMime = mime?.takeIf { it.isNotBlank() } ?: guessMime(uri)
        } else {
            mediaUrl = CastHttpServer.start(context, parsed, mime)
                ?: error("Could not start the local cast server")
            mediaMime = mime?.takeIf { it.isNotBlank() } ?: "video/mp4"
        }
        val safeTitle = title?.takeIf { it.isNotBlank() } ?: "Samosa Player"
        setTransportUri(device, mediaUrl, safeTitle, mediaMime)
        play(device)
    }

    private fun discoverBlocking(timeoutMs: Long): List<DlnaDevice> {
        val locations = LinkedHashMap<String, String>()
        runCatching {
            DatagramSocket().use { socket ->
                socket.soTimeout = 1200
                val request = buildString {
                    append("M-SEARCH * HTTP/1.1\r\n")
                    append("HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n")
                    append("MAN: \"ssdp:discover\"\r\n")
                    append("MX: 2\r\n")
                    append("ST: $MEDIA_RENDERER\r\n")
                    append("\r\n")
                }.toByteArray(Charsets.ISO_8859_1)
                val group = InetAddress.getByName(SSDP_ADDRESS)
                repeat(3) {
                    socket.send(DatagramPacket(request, request.size, group, SSDP_PORT))
                }

                val deadline = System.currentTimeMillis() + timeoutMs
                val buffer = ByteArray(8192)
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    val response = String(packet.data, 0, packet.length, Charsets.ISO_8859_1)
                    val location = response.lineSequence()
                        .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                        ?.substringAfter(':')
                        ?.trim()
                    if (!location.isNullOrEmpty()) locations[location] = location
                }
            }
        }
        return locations.keys.mapNotNull { describe(it) }.distinctBy { it.controlUrl }
    }

    private fun describe(location: String): DlnaDevice? = runCatching {
        val connection = URL(location).openConnection() as HttpURLConnection
        connection.connectTimeout = 3000
        connection.readTimeout = 4000
        connection.requestMethod = "GET"
        val document = connection.inputStream.use { input ->
            DocumentBuilderFactory.newInstance()
                .apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .parse(input)
        }
        connection.disconnect()

        val name = document.getElementsByTagNameNS("*", "friendlyName")
            .item(0)?.textContent?.trim().orEmpty()

        val services = document.getElementsByTagNameNS("*", "service")
        var controlUrl: String? = null
        var serviceType: String? = null
        for (index in 0 until services.length) {
            val service = services.item(index) as? Element ?: continue
            val type = service.getElementsByTagNameNS("*", "serviceType")
                .item(0)?.textContent?.trim().orEmpty()
            if (!type.contains("AVTransport")) continue
            val control = service.getElementsByTagNameNS("*", "controlURL")
                .item(0)?.textContent?.trim().orEmpty()
            if (control.isEmpty()) continue
            controlUrl = URL(URL(location), control).toString()
            serviceType = type
            break
        }

        val resolvedControl = controlUrl ?: return@runCatching null
        val resolvedType = serviceType ?: return@runCatching null
        DlnaDevice(
            name = name.ifBlank { URL(location).host },
            location = location,
            controlUrl = resolvedControl,
            serviceType = resolvedType
        )
    }.getOrNull()

    private fun setTransportUri(device: DlnaDevice, mediaUrl: String, title: String, mime: String) {
        val metadata = didl(title, mediaUrl, mime)
        soap(
            device,
            "SetAVTransportURI",
            "<InstanceID>0</InstanceID>" +
                "<CurrentURI>${escapeXml(mediaUrl)}</CurrentURI>" +
                "<CurrentURIMetaData>${escapeXml(metadata)}</CurrentURIMetaData>"
        )
    }

    private fun play(device: DlnaDevice) {
        soap(
            device,
            "Play",
            "<InstanceID>0</InstanceID><Speed>1</Speed>"
        )
    }

    private fun didl(title: String, mediaUrl: String, mime: String): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        append("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" ")
        append("xmlns:dc=\"http://purl.org/dc/elements/1.1/\" ")
        append("xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">")
        append("<item id=\"0\" parentID=\"-1\" restricted=\"1\">")
        append("<dc:title>${escapeXml(title)}</dc:title>")
        append("<upnp:class>object.item.videoItem</upnp:class>")
        append("<res protocolInfo=\"http-get:*:$mime:*\">${escapeXml(mediaUrl)}</res>")
        append("</item></DIDL-Lite>")
    }

    private fun soap(device: DlnaDevice, action: String, innerXml: String) {
        val envelope = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
            append("<s:Envelope s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\" ")
            append("xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\">")
            append("<s:Body>")
            append("<u:$action xmlns:u=\"${device.serviceType}\">")
            append(innerXml)
            append("</u:$action>")
            append("</s:Body></s:Envelope>")
        }

        val connection = URL(device.controlUrl).openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 5000
        connection.readTimeout = 8000
        connection.setRequestProperty("Content-Type", "text/xml; charset=utf-8")
        connection.setRequestProperty("SOAPACTION", "\"${device.serviceType}#$action\"")
        connection.outputStream.use { it.write(envelope.toByteArray(Charsets.UTF_8)) }

        val code = connection.responseCode
        if (code !in 200..299) {
            val error = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            connection.disconnect()
            error("Renderer returned HTTP $code. $error")
        }
        runCatching { connection.inputStream?.use { it.readBytes() } }
        connection.disconnect()
    }

    private fun acquireMulticastLock(context: Context): WifiManager.MulticastLock? = runCatching {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wifi.createMulticastLock("samosa-dlna").apply {
            setReferenceCounted(false)
            acquire()
        }
    }.getOrNull()

    private fun guessMime(url: String): String {
        val clean = url.substringBefore('?').lowercase()
        return when {
            clean.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
            clean.endsWith(".mpd") -> "application/dash+xml"
            clean.endsWith(".mkv") -> "video/x-matroska"
            clean.endsWith(".webm") -> "video/webm"
            clean.endsWith(".mp3") -> "audio/mpeg"
            clean.endsWith(".m4a") || clean.endsWith(".aac") -> "audio/mp4"
            else -> "video/mp4"
        }
    }

    private fun escapeXml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
