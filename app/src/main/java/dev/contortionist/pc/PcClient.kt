package dev.contortionist.pc

import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

const val DEFAULT_PORT = 47810
const val FILE_PIECE = 256 * 1024
private const val MAX_FRAME = 1024 * 1024 + 64

class WrongCodeException : IOException("The PC refused the pairing code")

/** One encrypted connection to the PC helper. The protocol is described in pc/contortionist_pc.py. */
class PcClient private constructor(private val socket: Socket, code: String) : Closeable {
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val output = socket.getOutputStream()
    private val sealKey: SecretKeySpec
    private val openKey: SecretKeySpec
    private var sent = 0L
    private var received = 0L

    init {
        val greeting = ByteArray(36).also(input::readFully)
        if (String(greeting, 0, 4, Charsets.US_ASCII) != "CTP1") throw IOException("That is not the Contortionist helper")
        val theirs = greeting.copyOfRange(4, 36)
        val mine = ByteArray(32).also(SecureRandom()::nextBytes)
        output.write(mine)
        output.flush()
        sealKey = deriveKey(code, "c2s", theirs, mine)
        openKey = deriveKey(code, "s2c", theirs, mine)
    }

    fun send(message: JSONObject) = sendFrame('J', message.toString().toByteArray())

    fun sendPiece(data: ByteArray, count: Int) = sendFrame('B', data, count)

    @Synchronized
    private fun sendFrame(kind: Char, body: ByteArray, count: Int = body.size) {
        val cipher = cipher(Cipher.ENCRYPT_MODE, sealKey, sent++)
        cipher.update(byteArrayOf(kind.code.toByte()))?.let { head ->
            // Some providers release output early; keep whatever they give.
            writeFrame(head + cipher.doFinal(body, 0, count))
        } ?: writeFrame(cipher.doFinal(body, 0, count))
    }

    private fun writeFrame(sealed: ByteArray) {
        output.write(ByteBuffer.allocate(4 + sealed.size).putInt(sealed.size).put(sealed).array())
        output.flush()
    }

    /** Waits for the next message from the PC. Call from one thread only. */
    fun receive(): JSONObject {
        val length = input.readInt()
        if (length !in 17..MAX_FRAME) throw IOException("Bad reply from the PC")
        val sealed = ByteArray(length).also(input::readFully)
        val plain = cipher(Cipher.DECRYPT_MODE, openKey, received++).doFinal(sealed)
        return JSONObject(String(plain, 1, plain.size - 1))
    }

    override fun close() = socket.close()

    companion object {
        /** Connects and pairs. Returns the connection and the PC's name. */
        fun connect(host: String, port: Int, code: String, phoneName: String): Pair<PcClient, String> {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(host, port), 4000)
                socket.tcpNoDelay = true
                socket.soTimeout = 6000
                val client = PcClient(socket, code)
                client.send(JSONObject().put("t", "hello").put("name", phoneName))
                val hello = try {
                    client.receive()
                } catch (e: java.net.SocketTimeoutException) {
                    throw e
                } catch (e: IOException) {
                    throw WrongCodeException() // the helper hangs up when it cannot read our first message
                }
                socket.soTimeout = 0
                return client to hello.optString("name", host)
            } catch (e: Throwable) {
                socket.close()
                throw e
            }
        }

        fun normaliseCode(code: String) = code.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }

        internal fun deriveKey(code: String, label: String, server: ByteArray, client: ByteArray): SecretKeySpec {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(normaliseCode(code).toByteArray(), "HmacSHA256"))
            return SecretKeySpec(mac.doFinal(label.toByteArray() + server + client), "AES")
        }

        private fun cipher(mode: Int, key: SecretKeySpec, counter: Long): Cipher {
            val nonce = ByteBuffer.allocate(12).putInt(0).putLong(counter).array()
            return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(128, nonce)) }
        }
    }
}
