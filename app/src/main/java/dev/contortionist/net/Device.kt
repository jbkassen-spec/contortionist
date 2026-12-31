package dev.contortionist.net

data class Device(
    val address: String,
    val name: String? = null,
    val maker: String? = null,
    val model: String? = null,
    val ports: List<Int> = emptyList(),
    val isRouter: Boolean = false,
    val isThisPhone: Boolean = false,
    val isWindows: Boolean = false,
) {
    /** A best guess: Android hides hardware addresses, so this uses names and open ports. */
    val kind: String
        get() {
            val words = listOfNotNull(name, maker, model).joinToString(" ").lowercase()
            fun says(vararg any: String) = any.any { it in words }
            return when {
                isThisPhone -> "This phone"
                isRouter -> "Router"
                says("iphone") -> "iPhone"
                says("ipad") -> "iPad"
                says("printer", "laserjet", "deskjet", "officejet", "epson") || 9100 in ports -> "Printer"
                says("chromecast", "google home", "nest") -> "Google speaker or cast device"
                says("roku", "bravia", "webos", "tizen", " tv", "television") -> "TV"
                says("sonos") -> "Speaker"
                says("playstation", "xbox", "nintendo") -> "Game console"
                says("macbook", "imac") -> "Mac"
                isWindows || 3389 in ports || 135 in ports -> "Windows PC"
                62078 in ports -> "iPhone or iPad"
                554 in ports -> "Camera, maybe"
                8009 in ports -> "Cast device"
                445 in ports || 548 in ports -> "Computer or file server"
                22 in ports -> "Linux or network device"
                80 in ports || 443 in ports -> "Smart device"
                else -> "Unknown device"
            }
        }
}

val PORT_NAMES = sortedMapOf(
    21 to "FTP files", 22 to "SSH remote shell", 23 to "Telnet, unencrypted", 53 to "DNS", 80 to "Web page",
    135 to "Windows RPC", 139 to "Windows sharing", 443 to "Secure web page", 445 to "File sharing",
    548 to "Apple file sharing", 554 to "Video stream", 631 to "Printing", 1883 to "MQTT smart home",
    3389 to "Windows remote desktop", 5000 to "Web or AirPlay", 5555 to "Android debugging", 5900 to "Screen sharing",
    7000 to "AirPlay", 8008 to "Cast", 8009 to "Cast", 8080 to "Web page", 8123 to "Home Assistant",
    8443 to "Secure web page", 9100 to "Printing", 32400 to "Plex", 47810 to "Contortionist helper",
    62078 to "iPhone sync",
)

/** Ports that are worth closing if you did not open them yourself. */
val RISKY_PORTS = setOf(21, 23, 5555)
