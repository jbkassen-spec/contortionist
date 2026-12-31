package dev.contortionist.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.io.IOException
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

sealed interface ScanEvent {
    data class Started(val network: String, val total: Int) : ScanEvent
    data class Checked(val count: Int) : ScanEvent
    data class Found(val device: Device) : ScanEvent
}

class ScanException(message: String) : Exception(message)

/** Looks for devices on the Wi-Fi network this phone is on, and nowhere else. */
class Scanner(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    private class Wifi(val network: Network, val own: String, val prefix: Int, val router: String?)

    @Suppress("DEPRECATION") // allNetworks is the simple way to find Wi-Fi underneath a VPN
    private fun findWifi(): Wifi? = connectivity.allNetworks.firstNotNullOfOrNull { network ->
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return@firstNotNullOfOrNull null
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        ) return@firstNotNullOfOrNull null
        val link = connectivity.getLinkProperties(network) ?: return@firstNotNullOfOrNull null
        val own = link.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return@firstNotNullOfOrNull null
        val router = link.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway
        Wifi(network, own.address.hostAddress!!, own.prefixLength, router?.hostAddress)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun scan() = channelFlow {
        val wifi = findWifi() ?: throw ScanException("Connect to Wi-Fi first.")
        if (!Subnet.isPrivate(wifi.own)) throw ScanException("This is not a home or office network, so it was not scanned.")
        val subnet = Subnet(wifi.own, wifi.prefix)
        send(ScanEvent.Started(subnet.label, subnet.hosts.size))

        val described = async { findUpnp(wifi.network) }
        val queue = java.util.concurrent.ConcurrentLinkedQueue(subnet.hosts)
        val checked = java.util.concurrent.atomic.AtomicInteger()
        List(64) {
            launch {
                while (true) {
                    val address = queue.poll() ?: break
                    if (address == wifi.own || isAlive(wifi.network, address)) {
                        send(ScanEvent.Found(Device(address, isThisPhone = address == wifi.own, isRouter = address == wifi.router)))
                        if (address != wifi.own) {
                            val device = examine(this@channelFlow, wifi, address)
                            send(ScanEvent.Found(device.mergedWith(described.await()[address])))
                        }
                    }
                    send(ScanEvent.Checked(checked.incrementAndGet()))
                }
            }
        }
    }.flowOn(Dispatchers.IO.limitedParallelism(160))

    private fun Device.mergedWith(upnp: Device?) =
        if (upnp == null) this else copy(name = name ?: upnp.name, maker = upnp.maker, model = upnp.model)

    private suspend fun examine(scope: ProducerScope<ScanEvent>, wifi: Wifi, address: String): Device {
        val ports = PORT_NAMES.keys.map { port ->
            scope.async { port.takeIf { probe(wifi.network, address, port, 700) == Probe.OPEN } }
        }
        val netbios = scope.async { ask(wifi.network, address, 137, Names.netbiosQuery)?.let { Names.netbiosName(it) } }
        val mdns = scope.async { ask(wifi.network, address, 5353, Names.mdnsQuery(address))?.let { Names.mdnsName(it) } }
        val dns = scope.async { reverseDns(wifi.network, address) }
        val open = ports.awaitAll().filterNotNull()
        val windowsName = netbios.await()
        return Device(
            address = address,
            name = mdns.await() ?: windowsName ?: dns.await(),
            ports = open,
            isRouter = address == wifi.router,
            isWindows = windowsName != null && 135 in open,
        )
    }

    private enum class Probe { OPEN, REFUSED, SILENT }

    private fun probe(network: Network, address: String, port: Int, timeout: Int): Probe = try {
        Socket().use { socket ->
            network.bindSocket(socket)
            socket.connect(InetSocketAddress(address, port), timeout)
        }
        Probe.OPEN
    } catch (e: ConnectException) {
        val text = "${e.message} ${e.cause?.message}"
        if ("refused" in text || "ECONNREFUSED" in text) Probe.REFUSED else Probe.SILENT
    } catch (e: IOException) {
        Probe.SILENT
    }

    /** A device that refuses a connection has still answered, so it counts. */
    private fun isAlive(network: Network, address: String): Boolean {
        val pinged = try {
            network.getByName(address).isReachable(600)
        } catch (e: IOException) {
            false
        }
        return pinged || listOf(80, 445, 62078).any { probe(network, address, it, 400) != Probe.SILENT }
    }

    private fun reverseDns(network: Network, address: String): String? = try {
        network.getByName(address).canonicalHostName.takeIf { it != address }
            ?.let { Names.clean(it.substringBefore('.')) }
    } catch (e: IOException) {
        null
    }

    private fun ask(network: Network, address: String, port: Int, question: ByteArray): ByteArray? = try {
        DatagramSocket().use { socket ->
            network.bindSocket(socket)
            socket.soTimeout = 900
            socket.connect(InetSocketAddress(address, port)) // ignore replies from anyone else
            socket.send(DatagramPacket(question, question.size))
            val reply = DatagramPacket(ByteArray(2048), 2048)
            socket.receive(reply)
            reply.data.copyOf(reply.length)
        }
    } catch (e: IOException) {
        null
    }

    /** Asks TVs, speakers, routers and other UPnP devices to describe themselves. */
    private fun findUpnp(network: Network): Map<String, Device> {
        val places = mutableMapOf<String, String>()
        try {
            DatagramSocket().use { socket ->
                network.bindSocket(socket)
                val question = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n" +
                    "MX: 1\r\nST: upnp:rootdevice\r\n\r\n").toByteArray()
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) { socket.send(DatagramPacket(question, question.size, group, 1900)) }
                val end = System.nanoTime() + 2_500_000_000
                while (places.size < 100) {
                    val left = ((end - System.nanoTime()) / 1_000_000).toInt()
                    if (left <= 0) break
                    socket.soTimeout = left
                    val reply = DatagramPacket(ByteArray(2048), 2048)
                    socket.receive(reply)
                    val from = reply.address.hostAddress ?: continue
                    Regex("(?im)^location:\\s*(\\S+)").find(String(reply.data, 0, reply.length))
                        ?.let { places.putIfAbsent(from, it.groupValues[1]) }
                }
            }
        } catch (e: SocketTimeoutException) {
            // Everyone who wanted to answer has answered.
        } catch (e: IOException) {
            return emptyMap()
        }
        return places.mapNotNull { (address, place) -> describe(network, address, place)?.let { address to it } }.toMap()
    }

    private fun describe(network: Network, address: String, place: String): Device? = try {
        val url = URL(place)
        // Only read a description from the device that sent it, never from an address it points to.
        if (url.protocol != "http" || url.host != address) null
        else (network.openConnection(url) as HttpURLConnection).run {
            connectTimeout = 1000
            readTimeout = 1000
            instanceFollowRedirects = false
            try {
                val bytes = ByteArray(64 * 1024)
                var size = 0
                inputStream.use { while (size < bytes.size) { val n = it.read(bytes, size, bytes.size - size); if (n < 0) break; size += n } }
                val xml = String(bytes, 0, size)
                Device(address, Names.tag(xml, "friendlyName"), Names.tag(xml, "manufacturer"), Names.tag(xml, "modelName"))
            } finally {
                disconnect()
            }
        }
    } catch (e: IOException) {
        null
    }
}
