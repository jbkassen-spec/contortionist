package dev.contortionist.nfc

import android.content.Context
import java.net.URI
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONObject

sealed interface Step {
    val label: String

    data class OpenApp(val packageName: String, val appName: String) : Step {
        override val label get() = "Open $appName"
    }
    data class OpenUrl(val url: String) : Step {
        override val label get() = "Open $url"
    }
    data class WebRequest(val url: String, val post: Boolean, val body: String) : Step {
        override val label get() = "${if (post) "POST" else "GET"} $url"
    }
    data object LockPc : Step { override val label = "Lock my PC" }
    data object Torch : Step { override val label = "Torch on or off" }
    data object PlayMusic : Step { override val label = "Resume music" }

    fun toJson(): JSONObject = when (this) {
        is OpenApp -> JSONObject().put("t", "app").put("package", packageName).put("name", appName)
        is OpenUrl -> JSONObject().put("t", "url").put("url", url)
        is WebRequest -> JSONObject().put("t", "web").put("url", url).put("post", post).put("body", body)
        LockPc -> JSONObject().put("t", "lock")
        Torch -> JSONObject().put("t", "torch")
        PlayMusic -> JSONObject().put("t", "music")
    }

    companion object {
        fun fromJson(json: JSONObject): Step? = when (json.optString("t")) {
            "app" -> OpenApp(json.getString("package"), json.getString("name"))
            "url" -> OpenUrl(json.getString("url"))
            "web" -> WebRequest(json.getString("url"), json.getBoolean("post"), json.getString("body"))
            "lock" -> LockPc
            "torch" -> Torch
            "music" -> PlayMusic
            else -> null
        }

        /** Adds https:// when it is missing. Returns null if this is not a web address. */
        fun webAddress(text: String): String? {
            val full = text.trim().let { if ("://" in it) it else "https://$it" }
            val uri = runCatching { URI(full) }.getOrNull() ?: return null
            return full.takeIf { uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrEmpty() }
        }
    }
}

/**
 * The tag itself only carries [id]. What it does stays on this phone, so nobody can make the phone do
 * something by leaving a prepared tag around.
 */
data class Sticker(val id: String, val name: String, val steps: List<Step>) {
    val uri get() = "$SCHEME://s/$id"

    companion object {
        const val SCHEME = "contortionist"

        fun newId(): String = ByteArray(8).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }

        fun idFrom(uri: String?): String? =
            uri?.let { Regex("$SCHEME://s/([0-9a-f]{16})").matchEntire(it)?.groupValues?.get(1) }
    }
}

class StickerStore(context: Context) {
    private val prefs = context.getSharedPreferences("stickers", Context.MODE_PRIVATE)

    fun all(): List<Sticker> {
        val list = JSONArray(prefs.getString("list", "[]"))
        return (0 until list.length()).map { index ->
            val item = list.getJSONObject(index)
            val steps = item.getJSONArray("steps")
            Sticker(
                item.getString("id"), item.getString("name"),
                (0 until steps.length()).mapNotNull { Step.fromJson(steps.getJSONObject(it)) },
            )
        }
    }

    fun find(id: String?) = all().firstOrNull { it.id == id }

    fun save(sticker: Sticker) {
        val others = all()
        write(if (others.any { it.id == sticker.id }) others.map { if (it.id == sticker.id) sticker else it } else others + sticker)
    }

    fun delete(id: String) = write(all().filter { it.id != id })

    private fun write(stickers: List<Sticker>) {
        val list = JSONArray()
        stickers.forEach { sticker ->
            val steps = JSONArray().also { array -> sticker.steps.forEach { array.put(it.toJson()) } }
            list.put(JSONObject().put("id", sticker.id).put("name", sticker.name).put("steps", steps))
        }
        prefs.edit().putString("list", list.toString()).apply()
    }
}
