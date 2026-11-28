package dev.leynier.wearcode.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import dev.leynier.wearcode.R
import kotlin.math.PI
import kotlin.math.cos

/** A whole screen that is waiting: the mark, three breathing dots and what is loading, centred. */
@Composable
fun LoadingScreen(label: String) {
    ScreenScaffold {
        Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(painterResource(R.drawable.ic_wearcode_mono), contentDescription = null, tint = Muted, modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(10.dp))
                BreathingDots()
                Spacer(Modifier.height(10.dp))
                Text(label, color = Muted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, maxLines = 2)
            }
        }
    }
}

/**
 * Three dots that swell in turn. The phase is read in the draw layer, so the loop never
 * recomposes; it runs only while a loading screen is on screen, and the frame clock stops with
 * the activity.
 */
@Composable
fun BreathingDots(modifier: Modifier = Modifier) {
    val phase = rememberInfiniteTransition(label = "dots").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_200, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { index ->
            Box(
                Modifier
                    .size(8.dp)
                    .graphicsLayer {
                        val wave = (1 - cos(2 * PI * (phase.value - index / 6.0))).toFloat() / 2
                        alpha = 0.3f + 0.7f * wave
                        scaleX = 0.75f + 0.35f * wave
                        scaleY = scaleX
                    }
                    .background(Accent, CircleShape),
            )
        }
    }
}
