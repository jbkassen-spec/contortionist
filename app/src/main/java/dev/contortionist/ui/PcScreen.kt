package dev.contortionist.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.contortionist.pc.DEFAULT_PORT
import dev.contortionist.pc.Pairing
import dev.contortionist.pc.PcClient
import dev.contortionist.pc.PcState
import dev.contortionist.pc.TextEdit
import dev.contortionist.pc.Transfer
import dev.contortionist.pc.textEdit
import kotlin.math.hypot
import kotlin.math.truncate

interface PcActions {
    fun pair(pairing: Pairing)
    fun forget()
    fun move(dx: Int, dy: Int)
    fun button(name: String, action: String = "click")
    fun scroll(steps: Int)
    fun key(name: String, vararg mods: String)
    fun edit(edit: TextEdit)
    fun pickFile()
    fun lock()
    fun shutdown()
}

@Composable
fun PcScreen(state: PcState, pairing: Pairing?, suggestedHost: String?, transfer: Transfer?, actions: PcActions) {
    if (state is PcState.On) Remote(state.name, transfer, actions) else PairForm(state, pairing, suggestedHost, actions)
}

@Composable
private fun PairForm(state: PcState, pairing: Pairing?, suggestedHost: String?, actions: PcActions) {
    var host by rememberSaveable(suggestedHost) {
        mutableStateOf(suggestedHost ?: pairing?.let { if (it.port == DEFAULT_PORT) it.host else "${it.host}:${it.port}" }.orEmpty())
    }
    var code by rememberSaveable { mutableStateOf(pairing?.code.orEmpty()) }
    val busy = state == PcState.Connecting
    val cleanCode = PcClient.normaliseCode(code)
    val port = if (':' in host) host.substringAfter(':').trim().toIntOrNull() else DEFAULT_PORT
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
        Arrangement.spacedBy(12.dp)) {
        Heading("Control my PC", "Start the helper on your PC. Its window shows the address and code to enter here.")
        OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), label = { Text("Address") },
            placeholder = { Text("192.168.1.20") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("Pairing code") },
            placeholder = { Text("ABCD-EFGH-JKMN-PQRS") }, singleLine = true,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Password))
        if (state is PcState.Failed) Text(state.reason, color = Coral)
        Pill(if (busy) "Connecting" else "Connect", Modifier.fillMaxWidth(),
            enabled = !busy && host.isNotBlank() && port in 1..65535 && cleanCode.length == 16) {
            actions.pair(Pairing(host.substringBefore(':').trim(), port!!, cleanCode))
        }
        if (pairing != null && !busy) TextButton(actions::forget) { Text("Forget this PC") }
    }
}

@Composable
private fun Remote(name: String, transfer: Transfer?, actions: PcActions) {
    var confirmShutdown by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
        Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Heading(name, "Connected") }
            TextButton(actions::forget) { Text("Unpair") }
        }
        Touchpad(actions, Modifier.fillMaxWidth().height(280.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Key(Modifier.weight(1f), { actions.button("left") }) { Text("Left click") }
            Key(Modifier.weight(1f), { actions.button("right") }) { Text("Right click") }
        }
        TypeField(actions)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextKey("Esc") { actions.key("esc") }
            TextKey("Tab") { actions.key("tab") }
            TextKey("Win") { actions.key("win") }
            TextKey("Alt Tab") { actions.key("tab", "alt") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextKey("Copy") { actions.key("c", "ctrl") }
            TextKey("Paste") { actions.key("v", "ctrl") }
            TextKey("Undo") { actions.key("z", "ctrl") }
            TextKey("Close") { actions.key("f4", "alt") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconKey(Icons.AutoMirrored.Rounded.ArrowBack, "Left") { actions.key("left") }
            IconKey(Icons.Rounded.ArrowUpward, "Up") { actions.key("up") }
            IconKey(Icons.Rounded.ArrowDownward, "Down") { actions.key("down") }
            IconKey(Icons.AutoMirrored.Rounded.ArrowForward, "Right") { actions.key("right") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconKey(Icons.Rounded.SkipPrevious, "Previous track") { actions.key("previous") }
            IconKey(Icons.Rounded.PlayArrow, "Play or pause") { actions.key("play") }
            IconKey(Icons.Rounded.SkipNext, "Next track") { actions.key("next") }
            IconKey(Icons.AutoMirrored.Rounded.VolumeDown, "Volume down") { actions.key("voldown") }
            IconKey(Icons.AutoMirrored.Rounded.VolumeUp, "Volume up") { actions.key("volup") }
        }
        if (transfer != null) {
            Text("Sending ${transfer.name}", color = Mist)
            Level(transfer.fraction)
        } else {
            Key(Modifier.fillMaxWidth(), actions::pickFile) { Text("Send a file") }
        }
        Row(Modifier.padding(top = 6.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Lock PC", Modifier.weight(1f), onClick = actions::lock)
            Pill("Shut down", Modifier.weight(1f), color = Coral) { confirmShutdown = true }
        }
    }
    if (confirmShutdown) AlertDialog(
        onDismissRequest = { confirmShutdown = false },
        title = { Text("Shut down $name?") },
        text = { Text("Unsaved work on the PC may be lost.") },
        confirmButton = { TextButton({ confirmShutdown = false; actions.shutdown() }) { Text("Shut down", color = Coral) } },
        dismissButton = { TextButton({ confirmShutdown = false }) { Text("Cancel") } },
    )
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TextKey(text: String, onClick: () -> Unit) =
    Key(Modifier.weight(1f), onClick) { Text(text, style = MaterialTheme.typography.bodyMedium) }

@Composable
private fun androidx.compose.foundation.layout.RowScope.IconKey(icon: ImageVector, name: String, onClick: () -> Unit) =
    Key(Modifier.weight(1f), onClick) { Icon(icon, name) }

/** Sends each change as it is typed, including the corrections the phone's keyboard makes. */
@Composable
private fun TypeField(actions: PcActions) {
    var text by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        OutlinedTextField(
            text, { new -> actions.edit(textEdit(text, new)); text = new }, Modifier.weight(1f),
            label = { Text("Type on the PC") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { actions.key("enter"); text = "" }),
        )
        Key(Modifier.weight(0.22f), { if (text.isEmpty()) actions.key("backspace") else {
            val shorter = text.dropLast(if (text.length > 1 && text.last().isLowSurrogate()) 2 else 1)
            actions.edit(textEdit(text, shorter)); text = shorter
        } }) { Icon(Icons.AutoMirrored.Rounded.Backspace, "Backspace") }
    }
}

/** One finger moves, a tap clicks, two fingers scroll, a two-finger tap right-clicks, tap-and-drag drags. */
@Composable
private fun Touchpad(actions: PcActions, modifier: Modifier) {
    var finger by remember { mutableStateOf<Offset?>(null) }
    var last by remember { mutableStateOf(Offset.Zero) }
    // The light trails slightly behind the finger and fades when it lifts.
    val light = animateOffsetAsState(last, spring(0.75f, Spring.StiffnessMedium), label = "light")
    val strength = animateFloatAsState(if (finger != null) 1f else 0f, tween(if (finger != null) 120 else 500), label = "strength")
    Box(
    modifier.glass(RoundedCornerShape(26.dp)).drawBehind {
        val gap = 24.dp.toPx()
        val reach = 130.dp.toPx()
        if (strength.value > 0f) drawCircle(
            Brush.radialGradient(listOf(Azure.copy(alpha = 0.55f * strength.value), Color.Transparent), light.value, reach), reach, light.value,
        )
        var y = gap
        while (y < size.height) {
            var x = gap
            while (x < size.width) {
                val near = (1 - (Offset(x, y) - light.value).getDistance() / reach).coerceIn(0f, 1f) * strength.value
                drawCircle(Snow.copy(alpha = 0.14f + 0.7f * near), (1f + 1.4f * near).dp.toPx(), Offset(x, y))
                x += gap
            }
            y += gap
        }
    }.pointerInput(actions) {
        val slop = viewConfiguration.touchSlop
        val scrollStep = 28.dp.toPx()
        var lastTap: Long? = null
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            last = down.position
            finger = down.position
            val dragging = lastTap?.let { down.uptimeMillis - it < 250 } ?: false
            if (dragging) actions.button("left", "down")
            var fingers = 1
            var travelled = 0f
            var rest = Offset.Zero
            var scrolled = 0f
            var end = down.uptimeMillis
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val touching = event.changes.filter { it.pressed }
                    event.changes.forEach { end = maxOf(end, it.uptimeMillis) }
                    if (touching.isEmpty()) { event.changes.forEach { it.consume() }; break }
                    fingers = maxOf(fingers, touching.size)
                    last = touching.first().position
                    val change = touching.first().positionChange()
                    travelled += hypot(change.x, change.y)
                    if (fingers > 1) {
                        scrolled += change.y
                        val steps = truncate(scrolled / scrollStep).toInt()
                        if (steps != 0) { actions.scroll(steps); scrolled -= steps * scrollStep }
                    } else {
                        // Faster swipes travel further, so the whole screen is within reach.
                        val speed = 0.8f + (hypot(change.x, change.y) / 12.dp.toPx()).coerceAtMost(2.2f)
                        rest += change * speed
                        val whole = Offset(truncate(rest.x), truncate(rest.y))
                        if (whole != Offset.Zero) { actions.move(whole.x.toInt(), whole.y.toInt()); rest -= whole }
                    }
                    event.changes.forEach { it.consume() }
                }
            } finally {
                finger = null
                if (dragging) actions.button("left", "up")
            }
            val tapped = travelled < slop && end - down.uptimeMillis < 250
            if (tapped && !dragging) actions.button(if (fingers > 1) "right" else "left")
            lastTap = if (tapped && fingers == 1 && !dragging) end else null
        }
    },
        contentAlignment = Alignment.Center,
    ) { Text("Tap to click. Two fingers to scroll.", color = Mist, style = MaterialTheme.typography.bodyMedium) }
}
