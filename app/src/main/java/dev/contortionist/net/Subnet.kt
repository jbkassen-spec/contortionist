package dev.contortionist.net

/** The addresses to scan around the phone's own address. */
class Subnet(own: String, prefix: Int) {
    private val ownNumber = toNumber(own)

    /** Large networks are cut to the 1022 addresses around the phone, so a scan always ends soon. */
    val prefix = prefix.coerceIn(22, 32)
    private val mask = if (this.prefix == 0) 0L else (0xFFFFFFFFL shl (32 - this.prefix)) and 0xFFFFFFFFL
    private val first = ownNumber and mask
    private val last = first or mask.inv().and(0xFFFFFFFFL)

    val label = "${toText(first)}/${this.prefix}"
    val hosts: List<String> = (if (this.prefix >= 31) first..last else first + 1..last - 1).map(::toText)

    companion object {
        fun toNumber(address: String): Long {
            val parts = address.split(".").map { it.toLong() }
            require(parts.size == 4 && parts.all { it in 0..255 }) { "not an IPv4 address" }
            return parts.fold(0L) { sum, part -> sum * 256 + part }
        }

        fun toText(number: Long) = listOf(24, 16, 8, 0).joinToString(".") { (number shr it and 255).toString() }

        /** Only home and office ranges are ever scanned. */
        fun isPrivate(address: String): Boolean {
            val (a, b) = address.split(".").map { it.toInt() }
            return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
        }
    }
}
