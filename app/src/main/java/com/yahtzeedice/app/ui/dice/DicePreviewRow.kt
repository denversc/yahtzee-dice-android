package com.yahtzeedice.app.ui.dice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme
import kotlin.math.PI

/**
 * Renders the 5 tilted preview dice on SetupScreen using a single shared AGSL ray-marched 3D
 * rounded cube shader (glossy finish, matching the active theme).
 */
@Composable
fun StaticDicePreviewRow(
  faces: List<Int>,
  tiltsDeg: List<Float>,
  modifier: Modifier = Modifier,
) {
  if (faces.isEmpty()) return

  val isDark = LocalIsDarkTheme.current
  val onSurface = MaterialTheme.colorScheme.onSurface
  val shaderHandle = rememberDiceTrayShader()
  val poses =
    remember(faces, tiltsDeg) {
      val count = faces.size.coerceAtMost(DiceTrayShaderController.MAX_DICE)
      List(count) { i ->
        val yawRad = tiltsDeg.getOrElse(i) { 0f } * (PI.toFloat() / 180f)
        DiePose(rotation = Quat.targetForFace(faces[i], yawRad))
      }
    }

  // Extra vertical headroom so tilted corners and cast shadows never clip.
  val verticalPad = 14.dp
  val horizontalPad = 6.dp
  val spacing = 12.dp

  Box(modifier = modifier.fillMaxWidth()) {
    // Invisible layout skeleton defining exact row height.
    Row(
      horizontalArrangement = Arrangement.spacedBy(spacing),
      modifier =
        Modifier.fillMaxWidth().padding(horizontal = horizontalPad, vertical = verticalPad),
    ) {
      repeat(poses.size) {
        Box(modifier = Modifier.weight(1f).aspectRatio(1f))
      }
    }

    Spacer(
      modifier =
        Modifier.matchParentSize().drawWithCache {
          val w = size.width
          val h = size.height
          val count = poses.size
          val canDraw = w > 0f && h > 0f && count > 0
          if (canDraw) {
            val hPadPx = horizontalPad.toPx()
            val spacingPx = spacing.toPx()
            val dieSizePx = ((w - hPadPx * 2f - spacingPx * (count - 1)) / count).coerceAtLeast(1f)
            val dieHalfPx = dieSizePx * 0.485f
            val centerY = h * 0.5f

            val controller = shaderHandle.controller
            controller.setDieHalfPx(dieHalfPx)
            controller.setCameraZ(9.2f)
            controller.applyTheme(isDark = isDark, onSurface = onSurface)

            for (i in 0 until DiceTrayShaderController.MAX_DICE) {
              if (i < count) {
                val slotX = hPadPx + i * (dieSizePx + spacingPx) + dieSizePx * 0.5f
                controller.updateDie(
                  index = i,
                  slotX = slotX,
                  slotY = centerY,
                  pose = poses[i],
                )
              } else {
                controller.setDieHidden(i)
              }
            }
          }

          onDrawBehind {
            if (canDraw) {
              drawRect(brush = shaderHandle.brush)
            }
          }
        },
    )
  }
}
