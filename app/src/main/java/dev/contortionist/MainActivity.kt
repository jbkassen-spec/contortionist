package dev.contortionist

import android.content.Intent
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.contortionist.net.ScanEvent
import dev.contortionist.net.ScanException
import dev.contortionist.net.Scanner
import dev.contortionist.net.Subnet
import dev.contortionist.nfc.StepRunner
import dev.contortionist.nfc.Sticker
import dev.contortionist.nfc.TagIo
import dev.contortionist.pc.Pairing
import dev.contortionist.pc.PcState
import dev.contortionist.pc.TextEdit
import dev.contortionist.ui.Azure
import dev.contortionist.ui.Backdrop
import dev.contortionist.ui.Look
import dev.contortionist.ui.NfcPower
import dev.contortionist.ui.PcActions
import dev.contortionist.ui.PcScreen
import dev.contortionist.ui.PendingWrite
import dev.contortionist.ui.ScanScreen
import dev.contortionist.ui.ScanState
import dev.contortionist.ui.Snow
import dev.contortionist.ui.TagActions
import dev.contortionist.ui.TagScreen
import dev.contortionist.ui.TagState
import dev.contortionist.ui.glass
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private enum class Tab(val label: String, val icon: ImageVector) {
    SCAN("Scan", Icons.Rounded.Wifi), TAGS("Stickers", Icons.Rounded.Nfc), PC("PC", Icons.Rounded.Computer)
}

class MainActivity : ComponentActivity(), TagActions, PcActions {
    private val app get() = application as App
    private val nfc by lazy { NfcAdapter.getDefaultAdapter(this) }
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.pc.sendFile(uri)
    }

    private var tab by mutableStateOf(Tab.SCAN)
    private var scan by mutableStateOf(ScanState())
    private var scanJob: Job? = null
    private var tags by mutableStateOf(TagState())
    private var toWrite: NdefMessage? = null
    private var pairing by mutableStateOf<Pairing?>(null)
    private var suggestedHost by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        savedInstanceState?.getString("tab")?.let { tab = Tab.valueOf(it) }
        pairing = app.pc.pairing
        tags = tags.copy(stickers = app.stickers.all())
        if (savedInstanceState == null) receiveShare(intent)
        setContent { Look { Screen() } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("tab", tab.name)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveShare(intent)
    }

    override fun onResume() {
        super.onResume()
        tags = tags.copy(power = when { nfc == null -> NfcPower.MISSING; nfc!!.isEnabled -> NfcPower.ON; else -> NfcPower.OFF })
        openTab(tab)
    }

    override fun onPause() {
        super.onPause()
        nfc?.disableReaderMode(this)
    }

    @Composable
    private fun Screen() {
        val snackbar = remember { SnackbarHostState() }
        val pcState by app.pc.state.collectAsStateWithLifecycle()
        val transfer by app.pc.transfer.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { app.pc.messages.collect { snackbar.showSnackbar(it) } }
        Backdrop {
            Scaffold(
                containerColor = Color.Transparent,
                contentColor = Snow,
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = { TabBar() },
            ) { padding ->
                AnimatedContent(
                    tab, Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fadeAtBottom(),
                    transitionSpec = {
                        val way = if (targetState > initialState) 1 else -1
                        (fadeIn(tween(260, 60)) + slideInHorizontally(spring(0.9f, Spring.StiffnessMediumLow)) { it / 6 * way }) togetherWith
                            (fadeOut(tween(140)) + slideOutHorizontally(spring(0.9f, Spring.StiffnessMediumLow)) { -it / 6 * way })
                    },
                    label = "tab",
                ) { shown ->
                    when (shown) {
                        Tab.SCAN -> ScanScreen(scan, ::startScan, ::stopScan, onUsePc = { suggestedHost = it; openTab(Tab.PC) })
                        Tab.TAGS -> TagScreen(tags, this@MainActivity)
                        Tab.PC -> PcScreen(pcState, pairing, suggestedHost, transfer, this@MainActivity)
                    }
                }
            }
        }
    }

    /** A floating glass bar whose light slides to the chosen tab. */
    @Composable
    private fun TabBar() = BoxWithConstraints(
        Modifier.navigationBarsPadding().padding(horizontal = 18.dp, vertical = 10.dp).fillMaxWidth().height(64.dp).glass(CircleShape).padding(6.dp),
    ) {
        val width = maxWidth / Tab.entries.size
        val place by animateDpAsState(width * tab.ordinal, spring(0.75f, Spring.StiffnessMediumLow), label = "place")
        Box(
            Modifier.offset { IntOffset(place.roundToPx(), 0) }.width(width).fillMaxHeight().clip(CircleShape)
                .background(Brush.verticalGradient(listOf(Azure.copy(alpha = 0.75f), Azure.copy(alpha = 0.35f)))),
        )
        Row(Modifier.fillMaxSize().selectableGroup()) {
            Tab.entries.forEach { item ->
                Row(
                    Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                        .selectable(tab == item, role = Role.Tab, onClick = { openTab(item) }),
                    Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
                ) {
                    Icon(item.icon, null, Modifier.size(20.dp))
                    Text(item.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
    }

    /** Lets scrolling content melt away above the tab bar instead of being cut off. */
    private fun Modifier.fadeAtBottom() = drawWithContent {
        val fade = 24.dp.toPx()
        // The layer is larger than the fade, so the fade can never erase the sky behind it.
        drawContext.canvas.saveLayer(Rect(-1f, -1f, size.width + 1, size.height + 4), Paint())
        drawContent()
        drawRect(
            Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - fade, size.height),
            Offset(0f, size.height - fade), Size(size.width, fade + 2), blendMode = BlendMode.DstIn,
        )
        drawContext.canvas.restore()
    }

    private fun openTab(next: Tab) {
        tab = next
        // Only this tab reads tags itself. Elsewhere Android runs stickers as usual.
        if (next == Tab.TAGS) nfc?.enableReaderMode(
            this, ::onTag,
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V,
            null,
        ) else nfc?.disableReaderMode(this)
        if (next == Tab.PC && pairing != null && suggestedHost == null && app.pc.state.value !is PcState.On) app.pc.connect()
    }

    private fun receiveShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        @Suppress("DEPRECATION")
        val uri = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableExtra(Intent.EXTRA_STREAM)
        tab = Tab.PC
        // Only accept files other apps hand over. A file:// path could point at this app's own data.
        if (uri?.scheme == "content" && uri.authority?.startsWith(packageName) != true) app.pc.sendFile(uri)
        else toast("There is no file to send")
    }

    private fun startScan() {
        scan = ScanState(running = true)
        scanJob = lifecycleScope.launch {
            try {
                Scanner(this@MainActivity).scan().collect { event ->
                    scan = when (event) {
                        is ScanEvent.Started -> scan.copy(network = event.network, total = event.total)
                        is ScanEvent.Checked -> scan.copy(checked = maxOf(scan.checked, event.count))
                        is ScanEvent.Found -> scan.copy(
                            devices = (scan.devices.filter { it.address != event.device.address } + event.device)
                                .sortedBy { Subnet.toNumber(it.address) },
                        )
                    }
                }
            } catch (e: ScanException) {
                scan = scan.copy(problem = e.message)
            } catch (e: IOException) {
                scan = scan.copy(problem = "The scan stopped: ${e.message}")
            } finally {
                scan = scan.copy(running = false)
            }
        }
    }

    private fun stopScan() { scanJob?.cancel() }

    /** Called by Android on a background thread. */
    private fun onTag(tag: Tag) {
        val message = toWrite
        if (message != null) {
            val problem = TagIo.write(tag, message, tags.pending?.overwrite == true)
            runOnUiThread {
                if (problem == null) { cancelWrite(); toast("Tag written") }
                else tags = tags.copy(pending = tags.pending?.copy(problem = problem))
            }
            return
        }
        val content = try {
            TagIo.read(tag)
        } catch (e: Exception) { // moved away (IOException, SecurityException) or damaged (FormatException)
            return runOnUiThread { toast("Hold the tag still and try again") }
        }
        runOnUiThread { tags = tags.copy(lastRead = content) }
    }

    override fun save(sticker: Sticker) { app.stickers.save(sticker); tags = tags.copy(stickers = app.stickers.all()) }
    override fun delete(sticker: Sticker) { app.stickers.delete(sticker.id); tags = tags.copy(stickers = app.stickers.all()) }
    override fun test(sticker: Sticker) = StepRunner(this).run(sticker)
    override fun write(sticker: Sticker) {
        tags = tags.copy(pending = PendingWrite("Write ${sticker.name}"))
        toWrite = TagIo.messageFor(sticker, packageName)
    }
    override fun copyLastRead() {
        val message = tags.lastRead?.message ?: return
        tags = tags.copy(pending = PendingWrite("Copy to another tag"))
        toWrite = message
    }
    override fun setOverwrite(on: Boolean) { tags = tags.copy(pending = tags.pending?.copy(overwrite = on, problem = null)) }
    override fun cancelWrite() { toWrite = null; tags = tags.copy(pending = null) }
    override fun openNfcSettings() = startActivity(Intent(Settings.ACTION_NFC_SETTINGS))

    override fun pair(pairing: Pairing) {
        app.pc.pairing = pairing
        this.pairing = pairing
        suggestedHost = null
        app.pc.disconnect()
        app.pc.connect()
    }
    override fun forget() { app.pc.disconnect(); app.pc.pairing = null; pairing = null }
    override fun move(dx: Int, dy: Int) = app.pc.move(dx, dy)
    override fun button(name: String, action: String) = app.pc.button(name, action)
    override fun scroll(steps: Int) = app.pc.scroll(steps)
    override fun key(name: String, vararg mods: String) = app.pc.key(name, *mods)
    override fun edit(edit: TextEdit) = app.pc.edit(edit)
    override fun pickFile() = pickFile.launch(arrayOf("*/*"))
    override fun lock() = app.pc.lock()
    override fun shutdown() = app.pc.shutdown()

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
