package dev.contortionist.net

import java.io.ByteArrayOutputStream

/** Builds and reads the small network messages devices use to say their names. */
object Names {
    /** Asks a Windows PC or file server for its NetBIOS name table. */
    val netbiosQuery: ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0x43, 0x54, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 32))
        write("CK".toByteArray())
        write(ByteArray(30) { 'A'.code.toByte() })
        write(byteArrayOf(0, 0, 0x21, 0, 1))
    }.toByteArray()

    fun netbiosName(reply: ByteArray, length: Int = reply.size): String? {
        // Header 12, name 34, type and class 4, lifetime 4, data length 2, then the number of names.
        if (length < 57) return null
        val count = reply[56].toInt() and 255
        for (index in 0 until count) {
            val at = 57 + index * 18
            if (at + 18 > length) return null
            val isGroup = reply[at + 16].toInt() and 0x80 != 0
            if (!isGroup && reply[at + 15].toInt() == 0) {
                return clean(String(reply, at, 15, Charsets.ISO_8859_1))
            }
        }
        return null
    }

    /** Asks a device directly, over mDNS, for the name that belongs to its address. */
    fun mdnsQuery(address: String): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0x43, 0x54, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        (address.split(".").reversed() + listOf("in-addr", "arpa")).forEach {
            write(it.length)
            write(it.toByteArray())
        }
        write(byteArrayOf(0, 0, 12, 0, 1))
    }.toByteArray()

    fun mdnsName(reply: ByteArray, length: Int = reply.size): String? = try {
        fun byte(at: Int) = if (at < length) reply[at].toInt() and 255 else throw IndexOutOfBoundsException()
        fun short(at: Int) = byte(at) * 256 + byte(at + 1)
        fun skipName(start: Int): Int {
            var at = start
            while (true) {
                val size = byte(at)
                if (size == 0) return at + 1
                if (size >= 192) return at + 2
                at += size + 1
            }
        }
        fun readName(start: Int): String {
            val parts = mutableListOf<String>()
            var at = start
            repeat(64) { // a limit, because a broken reply can point at itself
                val size = byte(at)
                when {
                    size == 0 -> return parts.joinToString(".")
                    size >= 192 -> at = (size and 63) * 256 + byte(at + 1)
                    else -> {
                        byte(at + size)
                        parts += String(reply, at + 1, size)
                        at += size + 1
                    }
                }
            }
            throw IndexOutOfBoundsException()
        }

        var at = 12
        repeat(short(4)) { at = skipName(at) + 4 }
        var found: String? = null
        repeat(short(6)) {
            at = skipName(at)
            if (short(at) == 12 && found == null) found = readName(at + 10)
            at += 10 + short(at + 8)
        }
        found?.let { clean(it.removeSuffix(".local")) }
    } catch (e: IndexOutOfBoundsException) {
        null
    }

    /** One value from a UPnP device description. */
    fun tag(xml: String, name: String): String? =
        Regex("<$name>([^<]{1,200})</$name>").find(xml)?.groupValues?.get(1)
            ?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&quot;", "\"")?.replace("&apos;", "'")
            ?.replace("&amp;", "&")?.let(::clean)

    /** Names come from other devices, so drop control characters and overlong text. */
    fun clean(text: String): String? = text.filterNot { it.isISOControl() }.trim().take(80).ifEmpty { null }
}
