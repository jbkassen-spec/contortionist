package dev.contortionist

import dev.contortionist.net.Device
import dev.contortionist.net.Names
import dev.contortionist.net.Subnet
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetTest {
    @Test fun `scans every usable address of a home network`() {
        val subnet = Subnet("192.168.1.37", 24)
        assertEquals("192.168.1.0/24", subnet.label)
        assertEquals(254, subnet.hosts.size)
        assertEquals("192.168.1.1", subnet.hosts.first())
        assertEquals("192.168.1.254", subnet.hosts.last())
    }

    @Test fun `cuts a huge network to the part around the phone`() {
        val subnet = Subnet("10.20.30.40", 8)
        assertEquals("10.20.28.0/22", subnet.label)
        assertEquals(1022, subnet.hosts.size)
    }

    @Test fun `only private networks count`() {
        listOf("10.0.0.1", "172.16.0.1", "172.31.9.9", "192.168.0.1").forEach { assertTrue(it, Subnet.isPrivate(it)) }
        listOf("8.8.8.8", "172.32.0.1", "192.169.0.1", "100.64.0.1").forEach { assertFalse(it, Subnet.isPrivate(it)) }
    }

    private fun mdnsReply(vararg answer: Int) = ByteArrayOutputStream().apply {
        write(byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 1, 0, 1, 0, 0, 0, 0))
        write(Names.mdnsQuery("192.168.1.5").drop(12).toByteArray())
        write(byteArrayOf(0xC0.toByte(), 12, 0, 12, 0, 1, 0, 0, 0, 10, 0, answer.size.toByte()))
        answer.forEach(::write)
    }.toByteArray()

    @Test fun `reads an mDNS name`() {
        val name = "\u0007Joes-Pi\u0005local\u0000".map { it.code }.toIntArray()
        assertEquals("Joes-Pi", Names.mdnsName(mdnsReply(*name)))
    }

    @Test fun `survives broken mDNS replies`() {
        assertNull(Names.mdnsName(ByteArray(5)))
        val full = mdnsReply(3, 'a'.code, 'b'.code, 'c'.code, 0)
        for (length in 0 until full.size - 1) assertNull(Names.mdnsName(full, length))
        val at = full.size - 5
        assertNull(Names.mdnsName(mdnsReply(0xC0, at, 0, 0, 0))) // a name that points at itself
    }

    @Test fun `reads a NetBIOS name and skips groups`() {
        fun entry(name: String, suffix: Int, flags: Int) =
            name.padEnd(15).toByteArray() + byteArrayOf(suffix.toByte(), flags.toByte(), 0)
        val reply = ByteArray(56) + byteArrayOf(2) + entry("WORKGROUP", 0, 0x84) + entry("GAMING-PC", 0, 4)
        assertEquals("GAMING-PC", Names.netbiosName(reply))
        assertNull(Names.netbiosName(reply, 80))
        assertNull(Names.netbiosName(ByteArray(3)))
    }

    @Test fun `reads UPnP values`() {
        val xml = "<device><friendlyName>Mom &amp; Dad TV</friendlyName><modelName></modelName></device>"
        assertEquals("Mom & Dad TV", Names.tag(xml, "friendlyName"))
        assertNull(Names.tag(xml, "modelName"))
    }

    @Test fun `guesses what a device is`() {
        assertEquals("Router", Device("192.168.1.1", ports = listOf(80), isRouter = true).kind)
        assertEquals("iPhone or iPad", Device("192.168.1.2", ports = listOf(62078)).kind)
        assertEquals("Printer", Device("192.168.1.3", name = "HP LaserJet").kind)
        assertEquals("Unknown device", Device("192.168.1.4").kind)
    }
}
