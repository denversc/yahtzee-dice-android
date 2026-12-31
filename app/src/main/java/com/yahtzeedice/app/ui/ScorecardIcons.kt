package com.yahtzeedice.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.engine.YahtzeeCategory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val DefaultIconSize = 24.dp

object ScorecardIconGeometry {
  val StrokeWidth: Dp = 1.4.dp
  const val FrameInsetTotalDp: Float = 3.4f
  const val BaseIconSizeDp: Float = 21f
}

/** Renders the locked compact 1st-column icon/label for any [YahtzeeCategory]. */
@Composable
fun ScorecardCategoryIcon(
  category: YahtzeeCategory,
  modifier: Modifier = Modifier,
  iconSize: Dp = DefaultIconSize,
) {
  val strokeColor = MaterialTheme.colorScheme.onSurfaceVariant
  val inkColor = MaterialTheme.colorScheme.onSurface

  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier.clearAndSetSemantics { contentDescription = category.displayName },
  ) {
    when (category) {
      YahtzeeCategory.ONES,
      YahtzeeCategory.TWOS,
      YahtzeeCategory.THREES,
      YahtzeeCategory.FOURS,
      YahtzeeCategory.FIVES,
      YahtzeeCategory.SIXES ->
        OutlinedDieIcon(
          face = requireNotNull(category.faceValue),
          frameColor = strokeColor,
          pipColor = inkColor,
          iconSize = iconSize,
        )
      YahtzeeCategory.THREE_OF_A_KIND ->
        FramedTextIcon(
          text = "3×",
          frameColor = strokeColor,
          textColor = inkColor,
          iconSize = iconSize,
          fontSize = scaledIconSp(9f, iconSize),
        )
      YahtzeeCategory.FOUR_OF_A_KIND ->
        FramedTextIcon(
          text = "4×",
          frameColor = strokeColor,
          textColor = inkColor,
          iconSize = iconSize,
          fontSize = scaledIconSp(9f, iconSize),
        )
      YahtzeeCategory.FULL_HOUSE -> FullHouseIcon(color = inkColor, iconSize = iconSize)
      YahtzeeCategory.SMALL_STRAIGHT ->
        StraightArrowLabel(digit = "4", color = inkColor, iconSize = iconSize)
      YahtzeeCategory.LARGE_STRAIGHT ->
        StraightArrowLabel(digit = "5", color = inkColor, iconSize = iconSize)
      YahtzeeCategory.YAHTZEE -> YahtzeeStarIcon(color = inkColor, iconSize = iconSize)
      YahtzeeCategory.CHANCE ->
        FramedTextIcon(
          text = "?",
          frameColor = strokeColor,
          textColor = inkColor,
          iconSize = iconSize,
          fontSize = scaledIconSp(12f, iconSize),
        )
    }
  }
}

/** Plain bold `+35` label for the Upper Bonus row. */
@Composable
fun ScorecardBonusLabel(
  modifier: Modifier = Modifier,
  iconSize: Dp = DefaultIconSize,
) {
  val description = stringResource(R.string.cd_scorecard_bonus)
  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier.clearAndSetSemantics { contentDescription = description },
  ) {
    Text(
      text = "+35",
      fontSize = scaledIconSp(10.5f, iconSize),
      lineHeight = scaledIconSp(12f, iconSize),
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      softWrap = false,
      style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
    )
  }
}

/** Plain bold `TOT` label for the Grand Total row. */
@Composable
fun ScorecardTotalLabel(
  modifier: Modifier = Modifier,
  iconSize: Dp = DefaultIconSize,
) {
  val description = stringResource(R.string.cd_scorecard_total)
  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier.clearAndSetSemantics { contentDescription = description },
  ) {
    Text(
      text = "TOT",
      fontSize = scaledIconSp(10.5f, iconSize),
      lineHeight = scaledIconSp(12f, iconSize),
      fontWeight = FontWeight.Bold,
      letterSpacing = scaledIconSp(-0.2f, iconSize),
      maxLines = 1,
      softWrap = false,
      color = MaterialTheme.colorScheme.onSurface,
    )
  }
}

@Composable
private fun scaledIconSp(baseSp: Float, iconSize: Dp): TextUnit {
  val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
  return (baseSp * (iconSize.value / ScorecardIconGeometry.BaseIconSizeDp) / fontScale).sp
}

private fun DrawScope.drawIconFrame(frameColor: Color): Rect {
  val strokePx = ScorecardIconGeometry.StrokeWidth.toPx()
  val inset = (ScorecardIconGeometry.FrameInsetTotalDp / 2f).dp.toPx()
  val rectSize = Size(size.width - inset * 2f, size.height - inset * 2f)
  val topLeft = Offset(inset, inset)
  drawRoundRect(
    color = frameColor,
    topLeft = topLeft,
    size = rectSize,
    cornerRadius = CornerRadius(size.minDimension * 0.18f),
    style = Stroke(width = strokePx),
  )
  return Rect(offset = topLeft, size = rectSize)
}

internal fun DrawScope.drawDiePips(
  face: Int,
  lo: Float,
  mid: Float,
  hi: Float,
  top6: Float,
  bot6: Float,
  radius: Float,
  color: Color,
) {
  fun pip(x: Float, y: Float) {
    drawCircle(color = color, radius = radius, center = Offset(x, y))
  }
  when (face) {
    1 -> pip(mid, mid)
    2 -> {
      pip(lo, lo)
      pip(hi, hi)
    }
    3 -> {
      pip(lo, lo)
      pip(mid, mid)
      pip(hi, hi)
    }
    4 -> {
      pip(lo, lo)
      pip(hi, lo)
      pip(lo, hi)
      pip(hi, hi)
    }
    5 -> {
      pip(lo, lo)
      pip(hi, lo)
      pip(mid, mid)
      pip(lo, hi)
      pip(hi, hi)
    }
    6 -> {
      pip(lo, top6)
      pip(hi, top6)
      pip(lo, mid)
      pip(hi, mid)
      pip(lo, bot6)
      pip(hi, bot6)
    }
  }
}

@Composable
private fun OutlinedDieIcon(
  face: Int,
  frameColor: Color,
  pipColor: Color,
  iconSize: Dp,
) {
  Canvas(modifier = Modifier.size(iconSize)) {
    val frame = drawIconFrame(frameColor)
    val lo = frame.left + frame.width * 0.27f
    val mid = frame.left + frame.width * 0.50f
    val hi = frame.left + frame.width * 0.73f
    val top6 = frame.top + frame.height * 0.23f
    val bot6 = frame.top + frame.height * 0.77f
    val pipR = frame.minDimension * (if (face == 6) 0.095f else 0.105f)
    drawDiePips(
      face = face,
      lo = lo,
      mid = mid,
      hi = hi,
      top6 = top6,
      bot6 = bot6,
      radius = pipR,
      color = pipColor,
    )
  }
}

@Composable
private fun FramedTextIcon(
  text: String,
  frameColor: Color,
  textColor: Color,
  iconSize: Dp,
  fontSize: TextUnit,
) {
  Box(contentAlignment = Alignment.Center, modifier = Modifier.size(iconSize)) {
    Canvas(modifier = Modifier.fillMaxSize()) { drawIconFrame(frameColor) }
    Text(
      text = text,
      fontSize = fontSize,
      lineHeight = fontSize,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      softWrap = false,
      color = textColor,
    )
  }
}

@Composable
private fun FullHouseIcon(color: Color, iconSize: Dp) {
  Spacer(
    modifier =
      Modifier.size(iconSize).drawWithCache {
        val w = size.width
        val h = size.height
        val housePath =
          Path().apply {
            moveTo(w * 0.16f, h * 0.48f)
            lineTo(w * 0.50f, h * 0.18f)
            lineTo(w * 0.84f, h * 0.48f)
            lineTo(w * 0.84f, h * 0.84f)
            lineTo(w * 0.16f, h * 0.84f)
            close()
          }
        val stroke =
          Stroke(width = ScorecardIconGeometry.StrokeWidth.toPx(), join = StrokeJoin.Round)
        val doorTopLeft = Offset(w * 0.40f, h * 0.56f)
        val doorSize = Size(w * 0.20f, h * 0.28f)
        onDrawBehind {
          drawPath(path = housePath, color = color, style = stroke)
          drawRect(color = color, topLeft = doorTopLeft, size = doorSize, style = Fill)
        }
      },
  )
}

@Composable
private fun StraightArrowLabel(
  digit: String,
  color: Color,
  iconSize: Dp,
) {
  val scale = iconSize.value / ScorecardIconGeometry.BaseIconSizeDp
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(
      text = digit,
      fontSize = scaledIconSp(11f, iconSize),
      lineHeight = scaledIconSp(12f, iconSize),
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      softWrap = false,
      color = color,
    )
    Spacer(modifier = Modifier.width((1.5f * scale).dp))
    Spacer(
      modifier =
        Modifier.size(width = (9f * scale).dp, height = (10f * scale).dp).drawWithCache {
          val cy = size.height * 0.5f
          val strokePx = (ScorecardIconGeometry.StrokeWidth * scale).toPx()
          val lineStart = Offset(0f, cy)
          val lineEnd = Offset(size.width - (1.dp * scale).toPx(), cy)
          val headPath =
            Path().apply {
              moveTo(size.width - (3.6f * scale).dp.toPx(), cy - (2.6f * scale).dp.toPx())
              lineTo(size.width - (0.8.dp * scale).toPx(), cy)
              lineTo(size.width - (3.6f * scale).dp.toPx(), cy + (2.6f * scale).dp.toPx())
            }
          val headStroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
          onDrawBehind {
            drawLine(
              color = color,
              start = lineStart,
              end = lineEnd,
              strokeWidth = strokePx,
              cap = StrokeCap.Round,
            )
            drawPath(path = headPath, color = color, style = headStroke)
          }
        },
    )
  }
}

@Composable
private fun YahtzeeStarIcon(color: Color, iconSize: Dp) {
  Spacer(
    modifier =
      Modifier.size(iconSize).drawWithCache {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val outerR = size.minDimension * 0.42f
        val innerR = outerR * 0.46f
        val starPath = Path()
        for (i in 0 until 10) {
          val r = if (i % 2 == 0) outerR else innerR
          val angle = -PI / 2.0 + i * (PI / 5.0)
          val x = cx + (r * cos(angle)).toFloat()
          val y = cy + (r * sin(angle)).toFloat()
          if (i == 0) starPath.moveTo(x, y) else starPath.lineTo(x, y)
        }
        starPath.close()
        val stroke =
          Stroke(width = ScorecardIconGeometry.StrokeWidth.toPx(), join = StrokeJoin.Round)
        onDrawBehind {
          drawPath(path = starPath, color = color.copy(alpha = 0.16f), style = Fill)
          drawPath(path = starPath, color = color, style = stroke)
        }
      },
  )
}
