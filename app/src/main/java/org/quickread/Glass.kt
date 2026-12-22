package org.quickread

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class GlassColors(
    val dark: Boolean,
    val bgTop: Color,
    val bgBottom: Color,
    val text: Color,
    val sub: Color,
    val fill: List<Color>,
    val stroke: List<Color>,
    val highlight: Color,
    val accent: Color,
    val accent2: Color,
    val orbs: List<Color>,
    val paper: Color,
    val paperText: Color,
    val paperHeader: Color,
    val paperLine: Color
)

private fun glassColors(dark: Boolean): GlassColors =
    if (dark) GlassColors(
        dark = true,
        bgTop = Color(0xFF0B0B14), bgBottom = Color(0xFF000000),
        text = Color.White, sub = Color(0xFF9B9BA3),
        fill = listOf(Color.White.copy(alpha = 0.15f), Color.White.copy(alpha = 0.05f)),
        stroke = listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.20f)),
        highlight = Color.White.copy(alpha = 0.10f),
        accent = Color(0xFF0A84FF), accent2 = Color(0xFFBF5AF2),
        orbs = listOf(Color(0x660A84FF), Color(0x55FF2D6F), Color(0x4430D158), Color(0x55A855F7), Color(0x55FFB800)),
        paper = Color(0xFF1C1C1E), paperText = Color(0xFFE5E5EA),
        paperHeader = Color(0xFF2C2C2E), paperLine = Color(0xFF3A3A3C)
    ) else GlassColors(
        dark = false,
        bgTop = Color(0xFFF6F6FB), bgBottom = Color(0xFFE4E7F3),
        text = Color(0xFF1C1C1E), sub = Color(0xFF6B6B72),
        fill = listOf(Color.White.copy(alpha = 0.70f), Color.White.copy(alpha = 0.38f)),
        stroke = listOf(Color.White.copy(alpha = 0.95f), Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.65f)),
        highlight = Color.White.copy(alpha = 0.45f),
        accent = Color(0xFF007AFF), accent2 = Color(0xFF5E5CE6),
        orbs = listOf(Color(0x802E9BFF), Color(0x70FF3B7A), Color(0x6634D17A), Color(0x70A855F7), Color(0x88FFC02E)),
        paper = Color.White, paperText = Color(0xFF1C1C1E),
        paperHeader = Color(0xFFF2F2F7), paperLine = Color(0xFFE0E0E6)
    )

val LocalGlass = staticCompositionLocalOf<GlassColors> { error("GlassTheme missing") }

val G: GlassColors
    @Composable get() = LocalGlass.current

/** mode: 0 = system, 1 = light, 2 = dark */
@Composable
fun GlassTheme(mode: Int, content: @Composable () -> Unit) {
    val dark = when (mode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    val c = remember(dark) { glassColors(dark) }
    CompositionLocalProvider(LocalGlass provides c) {
        MaterialTheme(
            colorScheme = if (dark) darkColorScheme(primary = c.accent) else lightColorScheme(primary = c.accent),
            content = content
        )
    }
}

@Composable
fun navBottom(): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

@Composable
fun AmbientBackground(modifier: Modifier = Modifier) {
    val g = G
    // Drawn once and never animated: no endless GPU work, so it saves battery.
    Canvas(
        modifier
            .fillMaxSize()
            // kept as one ready picture on the GPU, so scrolling never repaints the glow
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .background(Brush.verticalGradient(listOf(g.bgTop, g.bgBottom)))
    ) {
        val w = size.width
        val h = size.height
        fun orb(c: Color, cx: Float, cy: Float, r: Float) {
            drawCircle(
                brush = Brush.radialGradient(listOf(c, Color.Transparent), center = Offset(cx, cy), radius = r),
                radius = r,
                center = Offset(cx, cy)
            )
        }
        val base = minOf(w, h * 0.8f)
        orb(g.orbs[0], w * 0.15f, h * 0.10f, base * 0.95f)   // blue
        orb(g.orbs[1], w * 0.95f, h * 0.20f, base * 0.80f)   // red / pink
        orb(g.orbs[2], w * 0.05f, h * 0.55f, base * 0.80f)   // green
        orb(g.orbs[3], w * 0.95f, h * 0.65f, base * 0.85f)   // purple
        orb(g.orbs[4], w * 0.35f, h * 0.95f, base * 0.90f)   // yellow / gold
    }
}

/** Translucent frosted surface: tinted fill, soft highlight and a light-catching rim. */
fun Modifier.glass(shape: Shape = RoundedCornerShape(24.dp)): Modifier = composed {
    val g = G
    this
        .clip(shape)
        .background(Brush.verticalGradient(g.fill))
        .drawBehind {
            drawRect(
                Brush.verticalGradient(
                    listOf(g.highlight, Color.Transparent),
                    startY = 0f,
                    endY = size.height * 0.55f
                )
            )
        }
        .border(1.dp, Brush.linearGradient(g.stroke), shape)
}

/** Same squish, plus a long press (used to start selecting documents). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.bounceClick(onClick: () -> Unit, onLongClick: () -> Unit): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val s by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
        label = "press"
    )
    this
        .graphicsLayer {
            scaleX = s
            scaleY = s
        }
        .combinedClickable(interactionSource = src, indication = null, onClick = onClick, onLongClick = onLongClick)
}

/** Spring "squish" on press, like iOS controls. */
fun Modifier.bounceClick(onClick: () -> Unit): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val s by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
        label = "press"
    )
    this
        .graphicsLayer {
            scaleX = s
            scaleY = s
        }
        .clickable(interactionSource = src, indication = null, onClick = onClick)
}

@Composable
fun GlassIconButton(icon: ImageVector, desc: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .bounceClick(onClick)
            .size(44.dp)
            .glass(CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, desc, tint = G.text, modifier = Modifier.size(22.dp))
    }
}

@Composable
fun GlassTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .bounceClick(onClick)
            .glass(CircleShape)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = G.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun PillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, filled: Boolean = true) {
    val g = G
    Box(
        modifier
            .bounceClick(onClick)
            .clip(CircleShape)
            .then(
                if (filled) Modifier.background(Brush.horizontalGradient(listOf(g.accent, g.accent2)))
                else Modifier.glass(CircleShape)
            )
            .padding(horizontal = 26.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = if (filled) Color.White else g.text,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp
        )
    }
}

@Composable
fun FileBadge(type: DocType, size: Dp) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .background(
                Brush.verticalGradient(
                    listOf(type.color.copy(alpha = 0.98f), type.color.copy(alpha = 0.70f))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            type.label,
            color = Color.White,
            fontSize = (size.value * 0.26f).sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val g = G
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(16.dp))
            .padding(3.dp)
    ) {
        val w = maxWidth / options.size
        // the blue pill glides to the chosen option with a small spring, like the bottom tabs
        val x by androidx.compose.animation.core.animateDpAsState(
            targetValue = w * selected,
            animationSpec = spring(dampingRatio = 0.72f, stiffness = 380f),
            label = "segX"
        )
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier
                    .androidx_offset(x)
                    .width(w)
                    .androidx_fillH()
                    .clip(RoundedCornerShape(13.dp))
                    .background(g.accent)
            )
        }
        Row(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, label ->
                val tc by animateColorAsState(
                    targetValue = if (i == selected) Color.White else g.text,
                    animationSpec = tween(200),
                    label = "segText"
                )
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(13.dp))
                        .clickable { onSelect(i) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, color = tc, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

private fun Modifier.androidx_offset(x: Dp): Modifier = this.offset(x = x)
private fun Modifier.androidx_fillH(): Modifier = this.fillMaxHeight()

/** Stylish fonts that are already built into Android, so they add zero storage. */
object Fonts {
    /** Handwriting / script look for the brand name. */
    val Script: FontFamily = FontFamily.Cursive

    /** Bold condensed headings. */
    val Display: FontFamily = FontFamily(
        androidx.compose.ui.text.font.Font(R.font.bricolage_bold, FontWeight.Bold)
    )

    /** Bold, wide logo letters for the app name. */
    val Brand: FontFamily = FontFamily(
        androidx.compose.ui.text.font.Font(R.font.archivo_black, FontWeight.Normal)
    )

    /** Elegant serif for reading documents. */
    val Reading: FontFamily = FontFamily.Serif
}
