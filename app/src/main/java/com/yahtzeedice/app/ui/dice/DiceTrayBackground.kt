package com.yahtzeedice.app.ui.dice

import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.engine.YahtzeeRules

private const val SLOT_CORNER_RATIO = 0.095f

/**
 * Tracks die-slot geometry in the tray's own local coordinate space via
 * [LayoutCoordinates.localPositionOf], avoiding root-coordinate churn during screen transitions.
 */
internal class DiceTraySlotGeometry {
  private var trayCoords: LayoutCoordinates? = null
  private val slotCoords: Array<LayoutCoordinates?> = arrayOfNulls(YahtzeeRules.DICE_COUNT)

  var slotSizePx: Float by mutableFloatStateOf(0f)
    private set

  private val localCenters =
    mutableStateListOf(Offset.Zero, Offset.Zero, Offset.Zero, Offset.Zero, Offset.Zero)

  val slotCenters: List<Offset>
    get() = localCenters

  fun onTrayPositioned(coords: LayoutCoordinates) {
    trayCoords = coords
    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      updateSlotCenter(i)
    }
  }

  fun onSlotPositioned(index: Int, coords: LayoutCoordinates) {
    if (index !in 0 until YahtzeeRules.DICE_COUNT) return
    slotCoords[index] = coords
    val widthPx = coords.size.width.toFloat()
    if (slotSizePx != widthPx) {
      slotSizePx = widthPx
    }
    updateSlotCenter(index)
  }

  private fun updateSlotCenter(index: Int) {
    val tray = trayCoords?.takeIf { it.isAttached } ?: return
    val slot = slotCoords[index]?.takeIf { it.isAttached } ?: return
    val topLeft = tray.localPositionOf(slot, Offset.Zero)
    val center =
      Offset(
        x = topLeft.x + slot.size.width * 0.5f,
        y = topLeft.y + slot.size.height * 0.5f,
      )
    if (localCenters[index] != center) {
      localCenters[index] = center
    }
  }
}

@Composable
internal fun DiceTrayBackgroundCanvas(
  isDark: Boolean,
  isRolled: Boolean,
  accentColor: Color,
  tintTrayWithAccent: Boolean = false,
  heldProgress: List<State<Float>>,
  slotGeometry: DiceTraySlotGeometry,
  modifier: Modifier = Modifier,
) {
  val baseTopColor = MaterialTheme.colorScheme.surfaceContainerHighest
  val baseBottomColor = MaterialTheme.colorScheme.surfaceContainerHigh
  val trayTopColor =
    if (tintTrayWithAccent) {
      lerp(baseTopColor, accentColor, if (isDark) 0.18f else 0.14f)
    } else {
      baseTopColor
    }
  val trayBottomColor =
    if (tintTrayWithAccent) {
      lerp(baseBottomColor, accentColor, if (isDark) 0.14f else 0.10f)
    } else {
      baseBottomColor
    }
  val trayBorderColor =
    if (tintTrayWithAccent) {
      accentColor.copy(alpha = 0.7f)
    } else {
      MaterialTheme.colorScheme.outlineVariant
    }
  val dashedOutlineColor =
    MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.62f else 0.55f)

  Spacer(
    modifier =
      modifier.drawWithCache {
        val cornerPx = DiceTrayLayoutDefaults.TrayCornerRadius.toPx()
        val corner = CornerRadius(cornerPx, cornerPx)
        val trayPath =
          Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, corner)) }
        val trayGradient =
          Brush.verticalGradient(
            colors = listOf(trayTopColor, trayBottomColor),
            startY = 0f,
            endY = size.height,
          )
        val shadowHeightPx = 10.dp.toPx()
        val topShadowBrush =
          Brush.verticalGradient(
            colors =
              listOf(
                Color.Black.copy(alpha = if (isDark) 0.12f else 0.03f),
                Color.Transparent,
              ),
            startY = 0f,
            endY = shadowHeightPx,
          )
        val catchlightColor = Color.White.copy(alpha = if (isDark) 0.06f else 0.45f)
        val catchlightY = size.height - 1.dp.toPx()
        val catchlightStrokePx = 1.dp.toPx()
        val dashInsetPx = 1.5.dp.toPx()
        val dashStroke =
          Stroke(
            width = 1.25.dp.toPx(),
            pathEffect =
              PathEffect.dashPathEffect(
                floatArrayOf(3.5.dp.toPx(), 2.75.dp.toPx()),
                0f,
              ),
          )
        val ringOutsetPx = 3.dp.toPx()
        val ringStroke = Stroke(width = 2.5.dp.toPx())
        val borderStroke = Stroke(width = if (tintTrayWithAccent) 1.5.dp.toPx() else 1.dp.toPx())

        onDrawBehind {
          val slotSize = slotGeometry.slotSizePx

          // DynamicSurface tonal gradient (recessed slightly toward top).
          drawRoundRect(
            brush = trayGradient,
            size = size,
            cornerRadius = corner,
          )

          clipPath(trayPath) {
            // Gentle top inner shadow (kept subtle so it doesn't muddy the Roll header).
            drawRect(
              brush = topShadowBrush,
              size = Size(size.width, shadowHeightPx),
            )

            // Subtle 1.dp bottom-edge catchlight matching the overhead light direction.
            drawLine(
              color = catchlightColor,
              start = Offset(cornerPx * 0.7f, catchlightY),
              end = Offset(size.width - cornerPx * 0.7f, catchlightY),
              strokeWidth = catchlightStrokePx,
            )

            // Single pass per slot: dashed inset slot outline (covered by settled dice) and
            // accent-colored outer hold ring (cleared immediately when unrolled).
            if (slotSize > 0f) {
              val dashSizePx = (slotSize - dashInsetPx * 2f).coerceAtLeast(1f)
              val slotCorner = CornerRadius(dashSizePx * SLOT_CORNER_RATIO)
              val outlineSize = Size(dashSizePx, dashSizePx)

              val ringSize = slotSize + ringOutsetPx * 2f
              val ringCorner = CornerRadius(slotSize * SLOT_CORNER_RATIO + ringOutsetPx)
              val ringSizeObj = Size(ringSize, ringSize)

              val centers = slotGeometry.slotCenters
              for (i in 0 until YahtzeeRules.DICE_COUNT) {
                val hp = heldProgress[i].value
                val center = centers[i]
                if (hp < 0.99f) {
                  drawRoundRect(
                    color = dashedOutlineColor.copy(alpha = dashedOutlineColor.alpha * (1f - hp)),
                    topLeft = Offset(center.x - dashSizePx * 0.5f, center.y - dashSizePx * 0.5f),
                    size = outlineSize,
                    cornerRadius = slotCorner,
                    style = dashStroke,
                  )
                }
                if (isRolled && hp > 0.01f) {
                  drawRoundRect(
                    color = accentColor.copy(alpha = hp),
                    topLeft = Offset(center.x - ringSize * 0.5f, center.y - ringSize * 0.5f),
                    size = ringSizeObj,
                    cornerRadius = ringCorner,
                    style = ringStroke,
                  )
                }
              }
            }
          }

          // Hairline outer tray border.
          drawRoundRect(
            color = trayBorderColor,
            size = size,
            cornerRadius = corner,
            style = borderStroke,
          )
        }
      },
  )
}
