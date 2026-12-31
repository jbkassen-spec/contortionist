package dev.contortionist.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DeviceUnknown
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.contortionist.net.Device
import dev.contortionist.net.PORT_NAMES
import dev.contortionist.net.RISKY_PORTS
import dev.contortionist.net.Subnet
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class ScanState(
    val running: Boolean = false,
    val network: String? = null,
    val checked: Int = 0,
    val total: Int = 0,
    val devices: List<Device> = emptyList(),
    val problem: String? = null,
)

private val Device.risky get() = ports.filter { it in RISKY_PORTS }

private val Device.icon: ImageVector
    get() = when (kind) {
        "Router" -> Icons.Rounded.Router
        "This phone", "iPhone", "iPad", "iPhone or iPad" -> Icons.Rounded.Smartphone
        "Printer" -> Icons.Rounded.Print
        "TV", "Cast device" -> Icons.Rounded.Tv
        "Speaker", "Google speaker or cast device" -> Icons.Rounded.Speaker
        "Game console" -> Icons.Rounded.SportsEsports
        "Mac", "Windows PC", "Computer or file server", "Linux or network device" -> Icons.Rounded.Computer
        "Camera, maybe" -> Icons.Rounded.Videocam
        "Smart device" -> Icons.Rounded.Lightbulb
        else -> Icons.Rounded.DeviceUnknown
    }

@Composable
fun ScanScreen(state: ScanState, onScan: () -> Unit, onStop: () -> Unit, onUsePc: (String) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Heading("Who’s on my Wi-Fi?", if (state.network == null) "Scan networks you own or have permission to scan." else state.network)
            Orbit(state)
            Pill(
                if (state.running) "Stop" else if (state.network == null) "Scan" else "Scan again",
                Modifier.fillMaxWidth().padding(top = 20.dp), onClick = if (state.running) onStop else onScan,
            )
            if (state.problem != null) Text(state.problem, Modifier.padding(top = 12.dp), color = Coral)
        }
        if (state.devices.isNotEmpty()) item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Fact("Open ports", state.devices.sumOf { it.ports.size }, Snow, Modifier.weight(1f))
                val risky = state.devices.count { it.risky.isNotEmpty() }
                Fact("Worth checking", risky, if (risky > 0) Coral else Mint, Modifier.weight(1f))
            }
        }
        items(state.devices, key = { it.address }) { DeviceRow(it, onUsePc, Modifier.animateItem()) }
    }
}

@Composable
private fun Fact(label: String, value: Int, color: Color, modifier: Modifier) = Panel(modifier) {
    val shown by animateIntAsState(value, spring(1f, Spring.StiffnessLow), label = label)
    Text(label, style = MaterialTheme.typography.bodyMedium, color = Mist)
    Text("$shown", style = MaterialTheme.typography.headlineLarge, color = color)
}

@Composable
private fun DeviceRow(device: Device, onUsePc: (String) -> Unit, modifier: Modifier) {
    var open by rememberSaveable(device.address) { mutableStateOf(false) }
    val context = LocalContext.current
    Panel(modifier.animateContentSize(spring(0.8f, Spring.StiffnessMediumLow)), onClick = { open = !open }) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Badge(device.icon, device.risky.isNotEmpty())
            Column(Modifier.weight(1f)) {
                Text(device.name ?: device.kind, style = MaterialTheme.typography.titleMedium)
                val about = listOfNotNull(device.kind.takeIf { device.name != null }, device.maker, device.model).distinct()
                if (about.isNotEmpty()) Text(about.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = Mist)
            }
            Text(device.address, style = MaterialTheme.typography.bodySmall, color = Mist)
        }
        if (device.risky.isNotEmpty()) Text(
            "Worth checking: ${device.risky.joinToString { PORT_NAMES.getValue(it) }} is open",
            style = MaterialTheme.typography.bodyMedium, color = Coral,
        )
        if (open) {
            if (device.ports.isEmpty()) Text("No common ports are open.", style = MaterialTheme.typography.bodyMedium)
            device.ports.forEach { port ->
                Row {
                    Text("$port", Modifier.weight(0.25f), color = Sky, style = MaterialTheme.typography.bodyMedium)
                    Text(PORT_NAMES[port].orEmpty(), Modifier.weight(0.75f), style = MaterialTheme.typography.bodyMedium)
                }
            }
            val page = listOf(80 to "http", 443 to "https", 8080 to "http", 8123 to "http").firstOrNull { it.first in device.ports }
            Row {
                if (page != null) TextButton({
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("${page.second}://${device.address}:${page.first}")))
                    }
                }) { Text("Open web page") }
                if (47810 in device.ports) TextButton({ onUsePc(device.address) }) { Text("Control this PC") }
            }
        }
    }
}

@Composable
private fun Badge(icon: ImageVector, alert: Boolean) = Box(
    Modifier.size(38.dp).clip(CircleShape).background(Color(0xCC1A2838))
        .border(1.dp, if (alert) Coral else Sky.copy(alpha = 0.6f), CircleShape),
    Alignment.Center,
) { Icon(icon, null, Modifier.size(20.dp), tint = if (alert) Coral else Snow) }

private const val ON_ORBIT = 5

/** A half dial: progress in the middle, and the most interesting devices on the ring around it. */
@Composable
private fun Orbit(state: ScanState) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val radius = minOf(maxWidth / 2, 210.dp)
    val height = radius + 14.dp
    val middle = maxWidth / 2
    val progress = animateFloatAsState(
        if (state.total == 0) 0f else state.checked.toFloat() / state.total, spring(1f, Spring.StiffnessLow), label = "progress",
    )
    val count by animateIntAsState(state.devices.size, spring(1f, Spring.StiffnessLow), label = "count")
    val sweep = if (state.running) rememberInfiniteTransition(label = "sweep")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "angle") else null

    Canvas(Modifier.fillMaxWidth().height(height)) {
        val center = Offset(size.width / 2, radius.toPx())
        val full = radius.toPx()
        ticks(center, full * 0.93f, full * 0.99f, 150, Color(0x4DFFFFFF))
        halfRing(center, full * 0.74f, Color(0x59FFFFFF), 1.dp.toPx())
        if (sweep != null) for (step in 0..24) {
            // A fading comet runs along the ring while the scan works.
            val angle = PI * (1 + (sweep.value * 1.2f - step * 0.012f))
            if (angle in PI..2 * PI) drawCircle(
                Sky.copy(alpha = (1 - step / 25f) * 0.9f), (3.2f - step * 0.1f).dp.toPx(),
                center + Offset((cos(angle) * full * 0.74f).toFloat(), (sin(angle) * full * 0.74f).toFloat()),
            )
        }
        val dome = full * 0.48f
        drawArc(
            Brush.verticalGradient(listOf(Color(0x59B9C6D6), Color(0x0DFFFFFF)), center.y - dome, center.y),
            180f, 180f, true, center - Offset(dome, dome), Size(dome * 2, dome * 2),
        )
        ticks(center, dome * 0.8f, dome * 0.86f, 60, Color(0x66FFFFFF))
        val arc = dome * 0.95f
        val box = Size(arc * 2, arc * 2)
        if (progress.value > 0.002f) {
            listOf(18 to 0.10f, 11 to 0.20f).forEach { (width, alpha) -> // glow
                drawArc(Azure.copy(alpha = alpha), 180f, 180f * progress.value, false, center - Offset(arc, arc), box,
                    style = Stroke(width.dp.toPx()))
            }
            drawArc(Brush.horizontalGradient(listOf(Azure, Sky), center.x - arc, center.x + arc), 180f, 180f * progress.value, false,
                center - Offset(arc, arc), box, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(top = radius * 0.57f), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("$count", style = MaterialTheme.typography.displayLarge.copy(fontSize = MaterialTheme.typography.displayLarge.fontSize * 0.7f, lineHeight = MaterialTheme.typography.displayLarge.lineHeight * 0.7f))
        Text(
            if (state.running) "${state.checked} of ${state.total} checked" else if (count == 1) "device" else "devices",
            style = MaterialTheme.typography.bodySmall, color = Mist,
        )
    }

    val shown = state.devices.filter { !it.isThisPhone }
        .sortedWith(compareByDescending<Device> { it.risky.isNotEmpty() }.thenByDescending { it.isRouter }.thenByDescending { it.name != null })
        .take(ON_ORBIT).sortedBy { Subnet.toNumber(it.address) }
    shown.forEachIndexed { index, device ->
        key(device.address) {
            val place = if (shown.size == 1) 0.5f else 0.09f + 0.82f * index / (shown.size - 1)
            val at by animateFloatAsState(place, spring(0.8f, Spring.StiffnessLow), label = "place")
            val angle = PI * (1 + at)
            val ring = radius * 0.74f
            AnimatedVisibility(
                remember { MutableTransitionState(false).apply { targetState = true } },
                Modifier.offset(middle + ring * cos(angle).toFloat() - 38.dp, radius + ring * sin(angle).toFloat() - 19.dp).width(76.dp),
                enter = fadeIn() + scaleIn(spring(0.55f, Spring.StiffnessMediumLow)),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Badge(device.icon, device.risky.isNotEmpty())
                    Text(
                        device.name ?: device.kind, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun DrawScope.halfRing(center: Offset, radius: Float, color: Color, width: Float) =
    drawArc(color, 180f, 180f, false, center - Offset(radius, radius), Size(radius * 2, radius * 2), style = Stroke(width))

private fun DrawScope.ticks(center: Offset, from: Float, to: Float, count: Int, color: Color) {
    for (tick in 0..count) {
        val angle = PI * (1 + tick.toDouble() / count)
        val way = Offset(cos(angle).toFloat(), sin(angle).toFloat())
        // Ticks fade towards the ends, like light falling on a dial.
        drawLine(color.copy(alpha = color.alpha * (0.25f + 0.75f * -way.y)), center + way * from, center + way * to, 1.dp.toPx())
    }
}
