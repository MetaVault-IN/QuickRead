package org.quickread

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * QuickRead's own small pop-up message ("Copied", "Saved"...), drawn inside the app
 * in the glass style, instead of the plain Android toast with the Android robot.
 */
object Notice {
    var text by mutableStateOf<String?>(null)
    var tick by mutableIntStateOf(0)

    fun show(message: String) {
        text = message
        tick++
    }
}

@Composable
fun NoticeHost(modifier: Modifier = Modifier) {
    val g = G
    val t = Notice.text
    val tick = Notice.tick
    var last by remember { mutableStateOf("") }
    if (t != null) last = t
    LaunchedEffect(tick) {
        if (tick > 0) {
            delay(1800)
            Notice.text = null
        }
    }
    AnimatedVisibility(
        visible = t != null,
        enter = fadeIn(tween(140)) + scaleIn(spring(dampingRatio = 0.6f, stiffness = 500f), initialScale = 0.8f) +
            slideInVertically(spring(dampingRatio = 0.7f, stiffness = 420f)) { it },
        exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 },
        modifier = modifier.navigationBarsPadding().padding(bottom = 104.dp)
    ) {
        Row(
            Modifier
                .shadow(16.dp, CircleShape, ambientColor = Color(0x33000000), spotColor = Color(0x55000000))
                .clip(CircleShape)
                .background(g.paper.copy(alpha = 0.72f))
                .glass(CircleShape)
                .padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(26.dp).clip(CircleShape).background(Color(0xFF30D158)),
                contentAlignment = Alignment.Center
            ) {
                Text("✓", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
            }
            Spacer(Modifier.width(10.dp))
            Text(last, color = g.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
