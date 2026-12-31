package dev.contortionist.pc

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

data class Pairing(val host: String, val port: Int, val code: String)

sealed interface PcState {
    data object Off : PcState
    data object Connecting : PcState
    data class On(val name: String) : PcState
    data class Failed(val reason: String) : PcState
}

data class Transfer(val name: String, val fraction: Float)

/** Keeps the one connection to the paired PC, shared by all screens and stickers. */
class PcLink(private val context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("pc", Context.MODE_PRIVATE)
    private val connectLock = Mutex()
    private val fileLock = Mutex()
    private var client: PcClient? = null
    private var session: Job? = null
    private var outbox = Channel<JSONObject>(Channel.UNLIMITED)
    @Volatile private var fileReply: CompletableDeferred<JSONObject>? = null

    val state = MutableStateFlow<PcState>(PcState.Off)
    val transfer = MutableStateFlow<Transfer?>(null)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    var pairing: Pairing?
        get() = prefs.getString("host", null)?.let {
            Pairing(it, prefs.getInt("port", DEFAULT_PORT), prefs.getString("code", "")!!)
        }
        set(value) = prefs.edit().apply {
            if (value == null) clear()
            else putString("host", value.host).putInt("port", value.port).putString("code", value.code)
        }.apply()

    fun connect() = scope.launch { ensureConnected() }

    /** True once connected. On failure, [state] says why. */
    suspend fun ensureConnected(): Boolean = connectLock.withLock {
        if (state.value is PcState.On) return true
        val target = pairing ?: return false
        state.value = PcState.Connecting
        try {
            val (fresh, name) = withContext(Dispatchers.IO) {
                PcClient.connect(target.host, target.port, target.code, Build.MODEL ?: "Phone")
            }
            client = fresh
            outbox = Channel(Channel.UNLIMITED)
            state.value = PcState.On(name)
            session = scope.launch { runSession(fresh, outbox) }
            true
        } catch (e: CancellationException) {
            state.value = PcState.Off
            throw e
        } catch (e: Exception) { // besides network errors: an invalid port, or a reply that fails its check
            state.value = PcState.Failed(
                if (e is WrongCodeException) "Wrong pairing code. Check the code in the helper window."
                else "No answer from ${target.host}. Is the helper running, and are both on the same Wi-Fi?",
            )
            false
        }
    }

    private suspend fun runSession(client: PcClient, queue: Channel<JSONObject>) {
        try {
            coroutineScope {
                launch(Dispatchers.IO) { while (true) onMessage(client.receive()) }
                launch(Dispatchers.IO) {
                    try {
                        while (true) sendMerged(client, queue)
                    } catch (e: IOException) {
                        client.close() // also wakes the reader, which cannot be cancelled while it waits
                        throw e
                    }
                }
                launch { while (true) { delay(20_000); queue.trySend(JSONObject().put("t", "ping")) } }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (this.client === client) state.value = PcState.Failed("The connection to the PC dropped.")
        } finally {
            client.close()
            fileReply?.cancel()
        }
    }

    /** Joins waiting mouse moves into one, so a slow network never builds up lag. */
    private suspend fun sendMerged(client: PcClient, queue: Channel<JSONObject>) {
        var next: JSONObject? = queue.receive()
        while (next != null) {
            var after: JSONObject? = queue.tryReceive().getOrNull()
            while (next!!.getString("t") == "move" && after?.getString("t") == "move") {
                next.put("dx", next.getInt("dx") + after.getInt("dx")).put("dy", next.getInt("dy") + after.getInt("dy"))
                after = queue.tryReceive().getOrNull()
            }
            client.send(next)
            next = after
        }
    }

    private fun onMessage(message: JSONObject) {
        when (message.optString("t")) {
            "file_ok", "file_error" -> fileReply?.complete(message)
            "done" -> messages.tryEmit(message.optString("m"))
            "error" -> messages.tryEmit("PC: ${message.optString("m")}")
        }
    }

    fun disconnect() {
        session?.cancel()
        client?.close()
        client = null
        state.value = PcState.Off
    }

    private fun post(type: String, fill: JSONObject.() -> Unit = {}) {
        if (state.value is PcState.On) outbox.trySend(JSONObject().put("t", type).apply(fill))
    }

    fun move(dx: Int, dy: Int) = post("move") { put("dx", dx).put("dy", dy) }
    fun button(name: String, action: String = "click") = post("button") { put("b", name).put("a", action) }
    fun scroll(steps: Int) = post("scroll") { put("dy", steps) }
    fun lock() = post("lock")
    fun shutdown() = post("shutdown")
    fun key(name: String, vararg mods: String) =
        post("key") { put("k", name).put("mods", org.json.JSONArray(mods.toList())) }

    fun edit(edit: TextEdit) {
        repeat(edit.backspaces) { key("backspace") }
        edit.typed.chunked(1000).forEach { piece -> post("text") { put("s", piece) } }
    }

    fun sendFile(uri: Uri) = scope.launch {
        fileLock.withLock {
            val result = try {
                if (!ensureConnected()) "Not sent. ${(state.value as? PcState.Failed)?.reason ?: "Pair your PC first."}"
                else copyToPc(uri)
            } catch (e: CancellationException) {
                if (fileReply?.isCancelled != true) throw e
                "Not sent: the connection dropped."
            } catch (e: Exception) { // a provider may throw almost anything when a file is gone
                "Not sent: ${e.message ?: "the file could not be read"}"
            } finally {
                transfer.value = null
                fileReply = null
            }
            messages.tryEmit(result)
        }
    }

    private suspend fun copyToPc(uri: Uri): String = withContext(Dispatchers.IO) {
        val pc = client ?: throw IOException("the PC is not connected")
        val resolver = context.contentResolver
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        var size = -1L
        resolver.query(uri, null, null, null, null)?.use { row ->
            if (row.moveToFirst()) {
                row.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }
                    ?.let { column -> row.getString(column)?.let { name = it } }
                row.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !row.isNull(it) }
                    ?.let { size = row.getLong(it) }
            }
        }
        var temporary: File? = null
        try {
            val stream = resolver.openInputStream(uri) ?: throw IOException("the file could not be opened")
            val source = if (size > 0) stream else {
                // Some apps do not say how big a file is, so measure a copy.
                val copy = File.createTempFile("share", null, context.cacheDir).also { temporary = it }
                stream.use { from -> copy.outputStream().use { from.copyTo(it) } }
                size = copy.length()
                copy.inputStream()
            }
            val reply = CompletableDeferred<JSONObject>().also { fileReply = it }
            source.use { from ->
                transfer.value = Transfer(name, 0f)
                pc.send(JSONObject().put("t", "file").put("name", name).put("size", size))
                val piece = ByteArray(FILE_PIECE)
                var done = 0L
                while (!reply.isCompleted) {
                    val count = from.read(piece)
                    if (count < 0) break
                    pc.sendPiece(piece, count)
                    done += count
                    transfer.value = Transfer(name, if (size > 0) done.toFloat() / size else 1f)
                }
            }
            pc.send(JSONObject().put("t", "file_end"))
            val answer = withTimeoutOrNull(30_000) { reply.await() } ?: throw IOException("the PC did not confirm")
            if (answer.getString("t") == "file_ok") "Sent ${answer.getString("name")}"
            else throw IOException(answer.optString("m"))
        } finally {
            temporary?.delete()
        }
    }
}
