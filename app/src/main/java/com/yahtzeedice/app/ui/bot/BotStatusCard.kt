package com.yahtzeedice.app.ui.bot

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.StartOffsetType
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.ui.BotStatusLabel
import com.yahtzeedice.app.ui.GameLayoutDefaults
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val BORDER_TRACE_ORBIT_DURATION_MS = 5_000
internal const val TURN_SHEEN_SWEEP_DURATION_MS = 1_000
private const val BOT_COLOR_TRANSITION_DURATION_MS = 450
private const val BOT_SHEEN_PEAK_ALPHA_DARK = 0.28f
private const val BOT_SHEEN_PEAK_ALPHA_LIGHT = 0.24f
private const val SURFACE_SWEEP_SLANT_RAD = 20.0 * PI / 180.0
private val SURFACE_SWEEP_COS = cos(SURFACE_SWEEP_SLANT_RAD).toFloat()
private val SURFACE_SWEEP_SIN = sin(SURFACE_SWEEP_SLANT_RAD).toFloat()
private val SURFACE_SWEEP_TAN = SURFACE_SWEEP_SIN / SURFACE_SWEEP_COS
internal val TurnSheenEasing = EaseOutCubic

/** Computes the fast-forward start offset in ms to resume the border trace at [initialProgress]. */
internal fun borderTraceStartOffsetMs(
  initialProgress: Float,
  durationMs: Int = BORDER_TRACE_ORBIT_DURATION_MS,
): Int {
  if (durationMs <= 0) return 0
  val normalized = ((initialProgress % 1f) + 1f) % 1f
  return (normalized * durationMs).toInt().coerceIn(0, durationMs - 1)
}

/**
 * Computes the angled linear-gradient endpoints for a one-time left-to-right surface sheen across a
 * `[width] x [height]` card so the entire band starts completely off the left edge at `progress =
 * 0f` and exits completely past the right edge at `progress = 1f`.
 */
internal fun surfaceSweepGradientEndpoints(
  width: Float,
  height: Float,
  progress: Float,
): Pair<Offset, Offset> {
  val halfWidth = maxOf(width * 0.26f, height * 1.35f)
  val margin = (halfWidth / SURFACE_SWEEP_COS) + (height * 0.5f) * SURFACE_SWEEP_TAN
  val centerX = -margin + (width + 2f * margin) * progress
  val centerY = height * 0.5f
  val dx = halfWidth * SURFACE_SWEEP_COS
  val dy = halfWidth * SURFACE_SWEEP_SIN
  return Offset(centerX - dx, centerY - dy) to Offset(centerX + dx, centerY + dy)
}

/** Raised-cosine (`sin²`) color stops for a smooth, edge-free [BotStatusCard] handoff sheen. */
internal fun surfaceSweepColorStops(
  color: Color,
  peakAlpha: Float,
): Array<Pair<Float, Color>> =
  Array(9) { index ->
    val t = index / 8f
    val weight =
      if (index == 0 || index == 8) {
        0f
      } else {
        val sinVal = sin(PI * t)
        (sinVal * sinVal).toFloat()
      }
    t to color.copy(alpha = (peakAlpha * weight).coerceIn(0f, 1f))
  }

@Composable
internal fun BotStatusCard(
  label: BotStatusLabel,
  turnAnimationEnabled: Boolean,
  modifier: Modifier = Modifier,
  turnTransitionAnimationEnabled: Boolean = true,
  accentColor: Color = MaterialTheme.colorScheme.primary,
  turnStartSequence: Int = 0,
  onConsumeTurnSheen: (Int) -> Boolean = { false },
  initialBorderTraceProgress: Float = 0f,
  onSaveBorderTraceProgress: (Float) -> Unit = {},
) {
  val shape = RoundedCornerShape(GameLayoutDefaults.RollButtonCornerRadius)
  val isDark = LocalIsDarkTheme.current
  val statusText = resolveBotStatusText(label)
  val latestOnSaveProgress by rememberUpdatedState(onSaveBorderTraceProgress)
  val latestSweepEnabled by rememberUpdatedState(turnTransitionAnimationEnabled)
  val latestConsumeTurnSheen by rememberUpdatedState(onConsumeTurnSheen)

  // Smoothly crossfade BorderTrace and the SmartToy icon across consecutive bot handoffs while
  // SurfaceSweep washes across immediately in the incoming bot's target color.
  val animatedAccentColorState =
    if (turnAnimationEnabled) {
      animateColorAsState(
        targetValue = accentColor,
        animationSpec =
          tween(durationMillis = BOT_COLOR_TRANSITION_DURATION_MS, easing = FastOutSlowInEasing),
        label = "bot_accent_color",
      )
    } else {
      null
    }

  // One-bounce interior sheen at the start of every bot turn (Human -> Bot, Bot -> Bot, or Turn 1
  // of a new game / Play Again), never replaying on rotation, overlay returns, or cold app resume,
  // and continuing cleanly after the bot begins rolling.
  val sweepProgress = remember { Animatable(0f) }
  LaunchedEffect(turnStartSequence) {
    if (turnStartSequence <= 0 || !latestConsumeTurnSheen(turnStartSequence)) {
      return@LaunchedEffect
    }
    if (!latestSweepEnabled) {
      sweepProgress.snapTo(0f)
      return@LaunchedEffect
    }
    sweepProgress.snapTo(0f)
    sweepProgress.animateTo(
      targetValue = 1f,
      animationSpec =
        tween(durationMillis = TURN_SHEEN_SWEEP_DURATION_MS, easing = TurnSheenEasing),
    )
    sweepProgress.animateTo(
      targetValue = 0f,
      animationSpec =
        tween(durationMillis = TURN_SHEEN_SWEEP_DURATION_MS, easing = TurnSheenEasing),
    )
  }
  val sweepStops =
    remember(accentColor, isDark) {
      surfaceSweepColorStops(
        color = accentColor,
        peakAlpha = if (isDark) BOT_SHEEN_PEAK_ALPHA_DARK else BOT_SHEEN_PEAK_ALPHA_LIGHT,
      )
    }

  val traceProgressState =
    if (turnAnimationEnabled) {
      val startOffsetMs = remember { borderTraceStartOffsetMs(initialBorderTraceProgress) }
      val infiniteTransition = rememberInfiniteTransition(label = "bot_border_trace")
      infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec =
          infiniteRepeatable(
            animation =
              tween(durationMillis = BORDER_TRACE_ORBIT_DURATION_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
            initialStartOffset = StartOffset(startOffsetMs, StartOffsetType.FastForward),
          ),
        label = "bot_border_trace_progress",
      )
    } else {
      null
    }

  if (traceProgressState != null) {
    DisposableEffect(traceProgressState) {
      onDispose { latestOnSaveProgress(traceProgressState.value) }
    }
  }

  val borderTraceModifier =
    if (traceProgressState != null) {
      val shaderHandle = rememberBotBorderTraceShader()
      Modifier.botBorderTrace(
        shaderHandle = shaderHandle,
        traceProgressState = traceProgressState,
        accentColorProvider = { animatedAccentColorState?.value ?: accentColor },
        isDark = isDark,
      )
    } else {
      Modifier
    }

  // Matches RollButton's exact box height so dice tray and scorecard rows never shift on bot turns.
  Surface(
    shape = shape,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor = MaterialTheme.colorScheme.onSurface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier =
      modifier.heightIn(min = GameLayoutDefaults.RollButtonMinHeight).then(borderTraceModifier),
  ) {
    Row(
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        Modifier.fillMaxWidth()
          .botHandoffSweep(
            enabledProvider = { latestSweepEnabled },
            sweepProgress = sweepProgress,
            sweepStops = sweepStops,
          )
          .padding(
            horizontal = 16.dp,
            vertical = GameLayoutDefaults.RollButtonVerticalPadding,
          ),
    ) {
      Icon(
        imageVector = Icons.Rounded.SmartToy,
        contentDescription = null,
        tint = animatedAccentColorState?.value ?: accentColor,
        modifier = Modifier.size(20.dp),
      )
      Spacer(modifier = Modifier.width(8.dp))
      AnimatedContent(
        targetState = statusText,
        transitionSpec = {
          fadeIn(animationSpec = tween(durationMillis = 160)) togetherWith
            fadeOut(animationSpec = tween(durationMillis = 100))
        },
        contentAlignment = Alignment.Center,
        label = "bot_status_text",
      ) { resolvedStatusText ->
        Text(
          text = resolvedStatusText,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

private fun Modifier.botBorderTrace(
  shaderHandle: BotBorderTraceShaderHandle,
  traceProgressState: State<Float>,
  accentColorProvider: () -> Color,
  isDark: Boolean,
): Modifier = drawWithContent {
  drawContent()
  if (size.width > 0f && size.height > 0f) {
    val bleedPx = BORDER_TRACE_BLEED_DP.toPx()
    shaderHandle.controller.update(
      widthPx = size.width,
      heightPx = size.height,
      cornerRadiusPx = GameLayoutDefaults.RollButtonCornerRadius.toPx(),
      insetPx = 0.5.dp.toPx(),
      density = density,
      progress = traceProgressState.value,
      isDark = isDark,
      color = accentColorProvider(),
    )
    drawRect(
      brush = shaderHandle.brush,
      topLeft = Offset(-bleedPx, -bleedPx),
      size = Size(size.width + bleedPx * 2f, size.height + bleedPx * 2f),
    )
  }
}

private fun Modifier.botHandoffSweep(
  enabledProvider: () -> Boolean,
  sweepProgress: Animatable<Float, AnimationVector1D>,
  sweepStops: Array<Pair<Float, Color>>,
): Modifier = drawBehind {
  val progress = sweepProgress.value
  if (enabledProvider() && progress > 0f && progress < 1f && size.width > 0f && size.height > 0f) {
    val (start, end) =
      surfaceSweepGradientEndpoints(
        width = size.width,
        height = size.height,
        progress = progress,
      )
    drawRect(
      brush = Brush.linearGradient(*sweepStops, start = start, end = end),
    )
  }
}

@Composable
private fun resolveBotStatusText(label: BotStatusLabel): String =
  when (label) {
    is BotStatusLabel.Playing ->
      if (label.playerName.isBlank()) {
        stringResource(R.string.bot_status_playing_default)
      } else {
        stringResource(R.string.bot_status_playing, label.playerName)
      }
    is BotStatusLabel.Custom -> label.text
  }
