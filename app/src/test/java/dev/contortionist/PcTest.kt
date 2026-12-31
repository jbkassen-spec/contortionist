package dev.contortionist

import dev.contortionist.pc.PcClient
import dev.contortionist.pc.TextEdit
import dev.contortionist.pc.WrongCodeException
import dev.contortionist.pc.textEdit
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PcTest {
    private var helper: Process? = null
    private val home = File.createTempFile("home", "").apply { delete(); mkdirs() }

    @After fun stop() {
        helper?.destroy()
        home.deleteRecursively()
    }

    @Test fun `typing only sends what changed`() {
        assertEquals(TextEdit(0, "o"), textEdit("hell", "hello"))
        assertEquals(TextEdit(2, "the"), textEdit("teh".take(1) + "eh", "tthe"))
        assertEquals(TextEdit(5, ""), textEdit("hello", ""))
        assertEquals(TextEdit(1, "😁"), textEdit("a😀", "a😁"))
    }

    /** Runs the real helper in dry-run mode, so the phone and PC sides are proven to understand each other. */
    private fun startHelper(code: String): Int {
        val python = System.getProperty("helper.python").orEmpty()
        assumeTrue("Set HELPER_PYTHON to run this", python.isNotEmpty())
        File(home, ".contortionist").mkdirs()
        File(home, ".contortionist/code").writeText(code)
        val port = ServerSocket(0).use { it.localPort }
        val script = File(System.getProperty("helper.dir"), "contortionist_pc.py").path
        helper = ProcessBuilder(python, script, "--dry-run", "--port", "$port", "--folder", "$home/files")
            .apply { environment()["HOME"] = home.path }
            .redirectErrorStream(true).redirectOutput(File(home, "log")).start()
        repeat(100) {
            if ("Press Ctrl+C" in File(home, "log").readText()) return port
            Thread.sleep(100)
        }
        error(File(home, "log").readText())
    }

    @Test fun `talks to the real helper and sends a file`() {
        val port = startHelper("ABCDEFGHJKMNPQRS")
        val data = Random(1).nextBytes(700_000)
        PcClient.connect("127.0.0.1", port, "abcd-efgh-jkmn-pqrs", "Test").first.use { pc ->
            pc.send(JSONObject().put("t", "move").put("dx", 3).put("dy", 4))
            pc.send(JSONObject().put("t", "lock"))
            assertEquals("PC locked", pc.receive().getString("m"))
            pc.send(JSONObject().put("t", "file").put("name", "photo.jpg").put("size", data.size))
            data.toList().chunked(256 * 1024).forEach { pc.sendPiece(it.toByteArray(), it.size) }
            pc.send(JSONObject().put("t", "file_end"))
            val reply = pc.receive()
            assertEquals("file_ok", reply.getString("t"))
            assertEquals("photo.jpg", reply.getString("name"))
            pc.send(JSONObject().put("t", "file").put("name", "foto é.jpg").put("size", 0))
            pc.send(JSONObject().put("t", "file_end"))
            assertEquals("foto é.jpg", pc.receive().getString("name"))
        }
        assertArrayEquals(data, File(home, "files/photo.jpg").readBytes())
        val log = File(home, "log").readText()
        assert("would do: move 3 4" in log && "would do: lock" in log) { log }
    }

    @Test fun `a wrong code is refused`() {
        val port = startHelper("ABCDEFGHJKMNPQRS")
        assertThrows(WrongCodeException::class.java) { PcClient.connect("127.0.0.1", port, "ZZZZZZZZZZZZZZZZ", "Test") }
        helper!!.destroy()
        helper!!.waitFor(5, TimeUnit.SECONDS)
        assert("would do" !in File(home, "log").readText())
    }
}
