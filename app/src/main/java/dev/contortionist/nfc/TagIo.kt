package dev.contortionist.nfc

import android.nfc.FormatException
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import java.io.IOException

data class TagContent(
    val serial: String,
    val technologies: List<String>,
    val message: NdefMessage?,
    val capacity: Int?,
    val writable: Boolean?,
) {
    val records: List<String> get() = message?.records.orEmpty().mapNotNull(::describe)

    private fun describe(record: NdefRecord): String? {
        record.toUri()?.let { return "Link: $it" }
        if (record.tnf == NdefRecord.TNF_EMPTY) return null
        if (record.tnf == NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_TEXT)) {
            return readText(record.payload)?.let { "Text: $it" } ?: "Text that could not be read"
        }
        val type = String(record.type)
        if (type == "android.com:pkg") return "Opens app: ${String(record.payload)}"
        return "${type.ifEmpty { "Data" }}, ${record.payload.size} bytes"
    }

    companion object {
        fun readText(payload: ByteArray): String? {
            if (payload.isEmpty()) return null
            val status = payload[0].toInt()
            val start = 1 + (status and 63)
            if (start > payload.size) return null
            return String(payload, start, payload.size - start, if (status and 128 == 0) Charsets.UTF_8 else Charsets.UTF_16)
        }
    }
}

object TagIo {
    fun read(tag: Tag): TagContent {
        val ndef = Ndef.get(tag)
        val message = ndef?.let { it.connect(); try { it.ndefMessage } finally { it.close() } }
        return TagContent(
            serial = tag.id.joinToString(":") { "%02X".format(it) },
            technologies = tag.techList.map { it.substringAfterLast('.') },
            message = message,
            capacity = ndef?.maxSize,
            writable = ndef?.isWritable,
        )
    }

    /** Returns null when it worked, or what went wrong. */
    fun write(tag: Tag, message: NdefMessage, overwrite: Boolean): String? = try {
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            ndef.connect()
            ndef.use {
                val current = it.ndefMessage
                val hasData = current != null && current.records.any { record -> record.tnf != NdefRecord.TNF_EMPTY }
                when {
                    !it.isWritable -> "This tag is locked, so it cannot be changed."
                    it.maxSize < message.byteArrayLength ->
                        "This tag is too small: it holds ${it.maxSize} bytes and this needs ${message.byteArrayLength}."
                    hasData && current != message && !overwrite ->
                        "This tag already has data. Turn on Replace existing data to write over it."
                    else -> { it.writeNdefMessage(message); null }
                }
            }
        } else {
            val blank = NdefFormatable.get(tag)
            if (blank == null) "This kind of tag cannot store data for phones. Use an NTAG213 or NTAG215 sticker."
            else { blank.connect(); blank.use { it.format(message) }; null }
        }
    } catch (e: IOException) {
        "The tag moved away too soon. Hold it still and try again."
    } catch (e: FormatException) {
        "This tag could not be written."
    } catch (e: SecurityException) {
        "The tag moved away too soon. Hold it still and try again."
    }

    /** The extra app record makes Android open Contortionist rather than ask which app to use. */
    fun messageFor(sticker: Sticker, packageName: String) =
        NdefMessage(NdefRecord.createUri(sticker.uri), NdefRecord.createApplicationRecord(packageName))
}
