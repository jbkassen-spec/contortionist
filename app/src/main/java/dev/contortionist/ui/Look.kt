package dev.contortionist.ui


import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.contortionist.R

// Dusk over the sea, seen through dark glass.
val Ink = Color(0xFF0A1219)
val Snow = Color(0xFFF7F9FC)
val Mist = Color(0xFFC9D0DA)
val Hairline = Color(0x40FFFFFF)
val Azure = Color(0xFF3E9BFF)
val Sky = Color(0xFF9CCBFF)
val Coral = Color(0xFFFF9C8F)
val Mint = Color(0xFF6FE3B4)
private val GlassTop = Color(0x8C141B26)
private val GlassBottom = Color(0x73101820)

@OptIn(ExperimentalTextApi::class)
private fun manrope(weight: Int) =
    Font(R.font.manrope, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

private val Manrope = FontFamily(manrope(300), manrope(400), manrope(500), manrope(600))

private fun type(size: Int, line: Int, weight: Int, spacing: Float = 0f) =
    TextStyle(fontFamily = Manrope, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.em)

@Composable
fun Look(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Sky, onPrimary = Ink, secondary = Sky, onSecondary = Ink, error = Coral, onError = Ink,
        background = Ink, onBackground = Snow, surface = Ink, onSurface = Snow, onSurfaceVariant = Mist,
        surfaceContainer = Color(0xFF17212D), surfaceContainerHigh = Color(0xFF1A2532), surfaceContainerHighest = Color(0xFF2A3747),
        secondaryContainer = Color(0xFF26415F), onSecondaryContainer = Snow, outline = Color(0xFF93A0AF), outlineVariant = Hairline,
        inverseSurface = Snow, inverseOnSurface = Ink, inversePrimary = Color(0xFF0B5CB8),
    ),
    shapes = Shapes(extraSmall = RoundedCornerShape(16.dp)),
    typography = Typography(
        displayLarge = type(64, 68, 300, -0.04f),
        headlineLarge = type(32, 38, 300, -0.02f),
        headlineSmall = type(22, 28, 400),
        titleMedium = type(16, 22, 500),
        bodyLarge = type(16, 24, 400),
        bodyMedium = type(14, 20, 400),
        bodySmall = type(12, 16, 400),
        labelLarge = type(14, 20, 600),
        labelMedium = type(12, 16, 500),
        labelSmall = type(11, 14, 500),
    ),
) {
    CompositionLocalProvider(LocalContentColor provides Snow, content = content)
}

/** The slow-moving sky behind everything. The lights move as layers, so nothing is redrawn while they drift. */
@Composable
fun Backdrop(content: @Composable BoxScope.() -> Unit) {
    val drift = rememberInfiniteTransition(label = "sky").animateFloat(
        0f, 1f, infiniteRepeatable(tween(16_000), RepeatMode.Reverse), label = "drift",
    )
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(
                0f to Color(0xFF2C1A2B), 0.22f to Color(0xFF50303F), 0.42f to Color(0xFF453E56),
                0.6f to Color(0xFF214257), 0.8f to Color(0xFF102A39), 1f to Color(0xFF07131B),
            ),
        ),
    ) {
        Light(Color(0xFFC46A72), 0.95f, 0.16f) { drift.value * 70f - 35f }
        Light(Color(0xFF2E8C9E), 0.05f, 0.62f) { 45f - drift.value * 90f }
        Light(Color(0xFF2F6FC4), 0.8f, 0.86f) { drift.value * 60f - 30f }
        content()
    }
}

@Composable
private fun Light(color: Color, x: Float, y: Float, shift: () -> Float) = Canvas(
    Modifier.fillMaxSize().graphicsLayer { translationX = shift().dp.toPx(); translationY = shift().dp.toPx() * 0.5f },
) {
    val at = Offset(size.width * x, size.height * y)
    val radius = size.width * 0.8f
    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.42f), color.copy(alpha = 0.14f), Color.Transparent), at, radius), radius, at)
}

/** Dark glass: see-through fill, a lit top edge and a soft shine from the corner. */
fun Modifier.glass(shape: Shape = RoundedCornerShape(22.dp)) = clip(shape)
    .background(Brush.verticalGradient(listOf(GlassTop, GlassBottom)))
    .drawWithCache {
        val shine = Brush.radialGradient(
            listOf(Color(0x24FFFFFF), Color.Transparent), Offset.Zero, (size.width * 0.8f).coerceAtLeast(1f),
        )
        onDrawBehind { drawRect(shine) }
    }
    .border(1.dp, Brush.verticalGradient(listOf(Color(0x59FFFFFF), Color(0x1AFFFFFF))), shape)

/** Shrinks slightly under the finger and springs back. */
@Composable
fun Modifier.press(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) 0.95f else 1f, spring(0.55f, Spring.StiffnessMediumLow), label = "press")
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

@Composable
fun Heading(title: String, note: String? = null) = Column(
    Modifier.padding(top = 20.dp, bottom = 12.dp), Arrangement.spacedBy(4.dp),
) {
    Text(title, style = MaterialTheme.typography.headlineLarge)
    if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = Mist)
}

@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    Column(
        (if (onClick != null) modifier.press(source) else modifier).fillMaxWidth().glass()
            .then(if (onClick != null) Modifier.clickable(source, null, onClick = onClick) else Modifier)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
    )
}

/** The one main action of a screen. */
@Composable
fun Pill(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Snow, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.press(source).heightIn(min = 52.dp).clip(CircleShape)
            .background(if (enabled) color else Color(0x33FFFFFF))
            .clickable(source, null, enabled, role = Role.Button, onClick = onClick).padding(horizontal = 26.dp, vertical = 14.dp),
        Alignment.Center,
    ) { Text(text, color = if (enabled) Ink else Mist, style = MaterialTheme.typography.labelLarge) }
}

/** A glass key with a light tick under the finger. */
@Composable
fun Key(modifier: Modifier = Modifier, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val touch = LocalHapticFeedback.current
    Box(
        modifier.press(source).heightIn(min = 54.dp).glass(RoundedCornerShape(16.dp))
            .clickable(source, null, role = Role.Button) {
                touch.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center, content = content,
    )
}

/** A glowing level with a marker, over a ruler of fine ticks. */
@Composable
fun Level(fraction: Float, modifier: Modifier = Modifier) {
    val level = animateFloatAsState(fraction.coerceIn(0f, 1f), spring(1f, Spring.StiffnessLow), label = "level")
    Canvas(modifier.fillMaxWidth().height(22.dp)) {
        val bar = 6.dp.toPx()
        val top = 4.dp.toPx()
        val round = CornerRadius(bar / 2)
        drawRoundRect(Color(0x33FFFFFF), Offset(0f, top), Size(size.width, bar), round)
        val end = size.width * level.value
        if (end > 0) drawRoundRect(
            Brush.horizontalGradient(listOf(Azure, Mint), 0f, size.width), Offset(0f, top), Size(end, bar), round,
        )
        drawCircle(Snow, 5.dp.toPx(), Offset(end.coerceIn(5.dp.toPx(), size.width - 5.dp.toPx()), top + bar / 2))
        for (tick in 0..40) {
            val x = size.width * tick / 40
            drawLine(Color(0x4DFFFFFF), Offset(x, 16.dp.toPx()), Offset(x, (if (tick % 10 == 0) 22 else 19).dp.toPx()), 1f)
        }
    }
}
