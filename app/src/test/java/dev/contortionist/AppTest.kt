package dev.contortionist

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.contortionist.net.Device
import dev.contortionist.nfc.Step
import dev.contortionist.nfc.Sticker
import dev.contortionist.nfc.TagContent
import dev.contortionist.nfc.TagIo
import dev.contortionist.pc.Pairing
import dev.contortionist.pc.PcState
import dev.contortionist.pc.TextEdit
import dev.contortionist.ui.Backdrop
import dev.contortionist.ui.Look
import dev.contortionist.ui.PcActions
import dev.contortionist.ui.PcScreen
import dev.contortionist.ui.ScanScreen
import dev.contortionist.ui.ScanState
import dev.contortionist.ui.TagActions
import dev.contortionist.ui.TagScreen
import dev.contortionist.ui.TagState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
class AppTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<App>()
    private var main: MainActivity? = null
    private val calls = mutableListOf<String>()

    private val pcActions = object : PcActions {
        override fun pair(pairing: Pairing) { calls += "pair $pairing" }
        override fun forget() { calls += "forget" }
        override fun move(dx: Int, dy: Int) { calls += "move" }
        override fun button(name: String, action: String) { calls += "$name $action" }
        override fun scroll(steps: Int) { calls += "scroll" }
        override fun key(name: String, vararg mods: String) { calls += "key $name" }
        override fun edit(edit: TextEdit) { calls += "edit ${edit.typed}" }
        override fun pickFile() {}
        override fun lock() { calls += "lock" }
        override fun shutdown() { calls += "shutdown" }
    }
    private val tagActions = object : TagActions {
        override fun save(sticker: Sticker) { calls += "save ${sticker.name} ${sticker.steps}" }
        override fun delete(sticker: Sticker) {}
        override fun write(sticker: Sticker) {}
        override fun test(sticker: Sticker) {}
        override fun copyLastRead() {}
        override fun setOverwrite(on: Boolean) {}
        override fun cancelWrite() {}
        override fun openNfcSettings() {}
    }

    /** Saves a picture of the screen when a developer asks for one. */
    private fun shot(name: String, activity: android.app.Activity = compose.activity) {
        val folder = System.getProperty("shots.dir").orEmpty().ifEmpty { return }
        compose.waitForIdle()
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tap(id: String?) {
        val intent = Intent("android.nfc.action.NDEF_DISCOVERED", Uri.parse("contortionist://s/$id"))
        Robolectric.buildActivity(StickerActivity::class.java, intent).create()
    }

    @Test fun `a known sticker runs and an unknown one does nothing`() {
        val sticker = Sticker(Sticker.newId(), "Desk", listOf(Step.OpenUrl("https://example.com")))
        app.stickers.save(sticker)
        tap(Sticker.newId())
        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals("This sticker is not set up on this phone", ShadowToast.getTextOfLatestToast())
        tap(sticker.id)
        assertEquals("https://example.com", shadowOf(app).nextStartedActivity.dataString)
    }

    @Test fun `stickers survive saving, with every kind of step`() {
        val steps = listOf(Step.OpenApp("a.b", "AB"), Step.OpenUrl("https://x.y"), Step.WebRequest("http://1.2.3.4/x", true, "{}"),
            Step.LockPc, Step.Torch, Step.PlayMusic)
        val sticker = Sticker(Sticker.newId(), "All", steps)
        app.stickers.save(sticker)
        assertEquals(sticker, app.stickers.find(sticker.id))
        app.stickers.delete(sticker.id)
        assertNull(app.stickers.find(sticker.id))
    }

    @Test fun `a sticker fits on the smallest common tag and holds only its id`() {
        val sticker = Sticker(Sticker.newId(), "Secret name", listOf(Step.LockPc))
        val message = TagIo.messageFor(sticker, "dev.contortionist")
        assertTrue(message.byteArrayLength <= 137) // NTAG213
        assertEquals(sticker.id, Sticker.idFrom(message.records[0].toUri().toString()))
        assertNull(Sticker.idFrom("contortionist://s/../x"))
    }

    @Test fun `only web addresses are accepted`() {
        assertEquals("https://example.com", Step.webAddress("example.com"))
        listOf("", "javascript://x", "file:///etc", "a b").forEach { assertNull(it, Step.webAddress(it)) }
    }

    @Test fun `the app opens`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.onNodeWithText("Who’s on my Wi-Fi?").assertExists()
            scenario.onActivity { main = it }
            shot("app-scan", main!!)
            compose.onNodeWithText("Stickers").performClick()
            compose.onNodeWithText("Stickers that do things").assertExists()
            compose.onNodeWithText("Who’s on my Wi-Fi?").assertDoesNotExist()
            compose.onNodeWithText("PC").performClick()
            compose.onNodeWithText("Control my PC").assertExists()
            shot("app-pc", main!!)
        }
    }

    @Test fun `a running scan can be stopped`() {
        val devices = listOf(Device("192.168.1.1", "home-router", isRouter = true), Device("192.168.1.20", "GAMING-PC", isWindows = true))
        compose.setContent { Look { Backdrop { ScanScreen(ScanState(true, "192.168.1.0/24", 158, 254, devices), {}, { calls += "stop" }, {}) } } }
        shot("scanning")
        compose.onNodeWithText("158 of 254 checked").assertExists()
        compose.onNodeWithText("Stop").performClick()
        assertEquals(listOf("stop"), calls)
    }

    @Test fun `scan screen`() {
        val devices = listOf(
            Device("192.168.1.1", "home-router", "TP-Link", "Archer C6", listOf(23, 53, 80), isRouter = true),
            Device("192.168.1.12", isThisPhone = true),
            Device("192.168.1.20", "GAMING-PC", ports = listOf(135, 445, 47810), isWindows = true),
            Device("192.168.1.33", "Lounge TV", "Samsung", "UE55", listOf(8008)),
            Device("192.168.1.48", ports = listOf(62078)),
        )
        compose.setContent { Look { Backdrop { ScanScreen(ScanState(false, "192.168.1.0/24", 254, 254, devices), {}, {}, { calls += "use $it" }) } } }
        shot("scan")
        compose.onAllNodesWithText("GAMING-PC").onLast().performScrollTo().performClick()
        compose.onNodeWithText("Control this PC").performScrollTo().performClick()
        assertEquals(listOf("use 192.168.1.20"), calls)
    }

    @Test fun `making a sticker`() {
        val read = TagContent("04:A2:19:B2", listOf("NfcA", "Ndef"), NdefMessage(NdefRecord.createUri("https://example.com")), 137, true)
        val door = Sticker(Sticker.newId(), "Front door", listOf(Step.WebRequest("http://192.168.1.50/api/webhook/lights", true, ""), Step.PlayMusic))
        compose.setContent { Look { Backdrop { TagScreen(TagState(stickers = listOf(door), lastRead = read), tagActions) } } }
        shot("stickers")
        compose.onNodeWithText("New sticker").performScrollTo().performClick()
        compose.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("Bed")
        compose.onNodeWithText("Lock my PC").performScrollTo().performClick()
        shot("editor")
        compose.onNodeWithText("Save").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf("save Bed [LockPc]"), calls)
    }

    @Test fun `pairing needs a full code`() {
        compose.setContent { Look { Backdrop { PcScreen(PcState.Off, null, "192.168.1.20", null, pcActions) } } }
        compose.onNodeWithText("Connect").assertIsNotEnabled()
        compose.onNodeWithText("Pairing code").performTextInput("abcd-efgh-jkmn-pqrs")
        shot("pair")
        compose.onNodeWithText("Connect").assertIsEnabled().performClick()
        assertEquals(listOf("pair ${Pairing("192.168.1.20", 47810, "ABCDEFGHJKMNPQRS")}"), calls)
    }

    @Test fun `remote control`() {
        compose.setContent { Look { Backdrop { PcScreen(PcState.On("GAMING-PC"), null, null, null, pcActions) } } }
        shot("remote")
        compose.onNodeWithText("Connected").assertExists()
        val pad = compose.onNodeWithText("Tap to click. Two fingers to scroll.", useUnmergedTree = true)
        pad.performTouchInput { down(center); advanceEventTime(40); up() }
        compose.waitForIdle()
        assertEquals(listOf("left click"), calls)
        calls.clear()
        compose.mainClock.advanceTimeBy(1000)
        pad.performTouchInput { advanceEventTime(1000); down(center); repeat(5) { moveBy(Offset(30f, 0f)) }; up() }
        assertTrue(calls.isNotEmpty() && calls.all { it == "move" })
        calls.clear()
        pad.performTouchInput { advanceEventTime(1000); down(0, center); down(1, center + Offset(40f, 0f)); advanceEventTime(40); up(0); up(1) }
        assertEquals(listOf("right click"), calls)
        calls.clear()
        compose.onNodeWithText("Type on the PC").performScrollTo().performTextInput("hi")
        assertEquals(listOf("edit hi"), calls)
        calls.clear()
        compose.onNodeWithText("Shut down").performScrollTo().performClick()
        assertTrue(calls.isEmpty()) // it asks first
        compose.onNodeWithText("Unsaved work on the PC may be lost.").assertExists()
    }
}
