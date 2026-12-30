package com.yahtzeedice.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val ConfettiGold = Color(0xFFEFC152)
private const val CONFETTI_COUNT = 36
private const val CONFETTI_DURATION_MS = 1200

private data class ConfettiParticle(
  val angleRad: Float,
  val speedPx: Float,
  val widthDp: Float,
  val heightDp: Float,
  val isCircle: Boolean,
  val rotationSpeedDeg: Float,
  val initialRotationDeg: Float,
  val colorIndex: Int,
)

private val BonusConfettiParticles: List<ConfettiParticle> =
  List(CONFETTI_COUNT) { idx ->
    // Deterministic fan upward/outward from the Bonus (+35) cell.
    val frac = idx.toFloat() / (CONFETTI_COUNT - 1).coerceAtLeast(1)
    val hash = ((idx * 1103515245 + 12345) ushr 16) and 0x7FFF
    val hash2 = ((idx * 214013 + 2531011) ushr 16) and 0x7FFF
    val jitter = (hash / 32767f) - 0.5f
    val speedFrac = hash2 / 32767f
    val spreadDeg = -165f + frac * 150f + jitter * 14f
    ConfettiParticle(
      angleRad = (spreadDeg * PI / 180.0).toFloat(),
      speedPx = 220f + speedFrac * 260f,
      widthDp = 4.5f + (idx % 3) * 1.5f,
      heightDp = 7.5f + ((idx + 1) % 3) * 2f,
      isCircle = idx % 4 == 0,
      rotationSpeedDeg = (if (idx % 2 == 0) 1f else -1f) * (240f + speedFrac * 360f),
      initialRotationDeg = (hash % 360).toFloat(),
      colorIndex = idx % 4,
    )
  }

/**
 * Non-blocking confetti burst originating from the celebrating Bonus (+35) cell.
 *
 * Reads `confettiProgress.value` strictly inside the [Canvas] draw scope so parent screens never
 * recompose during the celebration animation, and cancels immediately when [isCelebrating] becomes
 * `false` (e.g. on Play Again or Undo).
 */
@Composable
internal fun BonusConfettiOverlay(
  isCelebrating: Boolean,
  celebrationSeq: Int,
  originProvider: () -> Offset?,
  onCelebrationFinished: () -> Unit,
  modifier: Modifier = Modifier,
) {
  if (!isCelebrating) return

  val confettiProgress = remember { Animatable(0f) }
  val latestOnFinished by rememberUpdatedState(onCelebrationFinished)

  LaunchedEffect(celebrationSeq) {
    confettiProgress.snapTo(0f)
    confettiProgress.animateTo(
      targetValue = 1f,
      animationSpec = tween(durationMillis = CONFETTI_DURATION_MS, easing = LinearEasing),
    )
    latestOnFinished()
  }

  val confettiColors =
    listOf(
      MaterialTheme.colorScheme.primary,
      MaterialTheme.colorScheme.secondary,
      MaterialTheme.colorScheme.tertiary,
      ConfettiGold,
    )

  Canvas(modifier = modifier.fillMaxSize()) {
    val progress = confettiProgress.value
    if (progress <= 0.001f || progress >= 0.999f) return@Canvas

    val origin = originProvider() ?: Offset(size.width * 0.5f, size.height * 0.42f)
    val tSec = progress * (CONFETTI_DURATION_MS / 1000f)
    val scaleSpeed = density / 2.5f
    val gravityPx = 560f * scaleSpeed
    val fade = ((1f - progress) / 0.30f).coerceIn(0f, 1f)
    val drag = 1f - 0.32f * progress

    BonusConfettiParticles.forEach { p ->
      val vx = cos(p.angleRad) * p.speedPx * scaleSpeed
      val vy = sin(p.angleRad) * p.speedPx * scaleSpeed
      val px = origin.x + vx * tSec * drag
      val py = origin.y + vy * tSec + 0.5f * gravityPx * tSec * tSec
      val color = confettiColors[p.colorIndex].copy(alpha = fade)
      val w = p.widthDp.dp.toPx()
      val h = p.heightDp.dp.toPx()
      if (p.isCircle) {
        drawCircle(color = color, radius = w * 0.5f, center = Offset(px, py))
      } else {
        rotate(
          degrees = p.initialRotationDeg + p.rotationSpeedDeg * tSec,
          pivot = Offset(px, py),
        ) {
          drawRoundRect(
            color = color,
            topLeft = Offset(px - w * 0.5f, py - h * 0.5f),
            size = Size(w, h),
            cornerRadius = CornerRadius(1.5.dp.toPx()),
          )
        }
      }
    }
  }
}
