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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.engine.YahtzeeCategory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val IconSize = 21.dp

/** Renders the locked compact 1st-column icon/label for any [YahtzeeCategory]. */
@Composable
fun ScorecardCategoryIcon(
  category: YahtzeeCategory,
  modifier: Modifier = Modifier,
) {
  val strokeColor = MaterialTheme.colorScheme.onSurfaceVariant
  val inkColor = MaterialTheme.colorScheme.onSurface

  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier.semantics { contentDescription = category.displayName },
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
        )
      YahtzeeCategory.THREE_OF_A_KIND ->
        FramedTextIcon(text = "3×", frameColor = strokeColor, textColor = inkColor)
      YahtzeeCategory.FOUR_OF_A_KIND ->
        FramedTextIcon(text = "4×", frameColor = strokeColor, textColor = inkColor)
      YahtzeeCategory.FULL_HOUSE -> FullHouseIcon(color = inkColor)
      YahtzeeCategory.SMALL_STRAIGHT -> StraightArrowLabel(digit = "4", color = inkColor)
      YahtzeeCategory.LARGE_STRAIGHT -> StraightArrowLabel(digit = "5", color = inkColor)
      YahtzeeCategory.YAHTZEE -> YahtzeeStarIcon(color = inkColor)
      YahtzeeCategory.CHANCE ->
        FramedTextIcon(
          text = "?",
          frameColor = strokeColor,
          textColor = inkColor,
          fontSizeSp = 12f,
        )
    }
  }
}

/** Plain bold `+35` label for the Upper Bonus row. */
@Composable
fun ScorecardBonusLabel(modifier: Modifier = Modifier) {
  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier.semantics { contentDescription = "Bonus (+35)" },
  ) {
    Text(
      text = "+35",
      fontSize = 10.5.sp,
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
    )
  }
}

/** Plain bold `TOT` label for the Grand Total row. */
@Composable
fun ScorecardTotalLabel(modifier: Modifier = Modifier) {
  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier.semantics { contentDescription = "Grand Total" },
  ) {
    Text(
      text = "TOT",
      fontSize = 10.5.sp,
      fontWeight = FontWeight.Bold,
      letterSpacing = (-0.2).sp,
      color = MaterialTheme.colorScheme.onSurface,
    )
  }
}

@Composable
private fun OutlinedDieIcon(
  face: Int,
  frameColor: Color,
  pipColor: Color,
) {
  Canvas(modifier = Modifier.size(IconSize)) {
    val strokePx = 1.4.dp.toPx()
    val inset = strokePx / 2f + 1.dp.toPx()
    val rectSize = Size(size.width - inset * 2f, size.height - inset * 2f)
    val corner = CornerRadius(size.minDimension * 0.18f)
    drawRoundRect(
      color = frameColor,
      topLeft = Offset(inset, inset),
      size = rectSize,
      cornerRadius = corner,
      style = Stroke(width = strokePx),
    )

    val lo = inset + rectSize.width * 0.27f
    val mid = inset + rectSize.width * 0.50f
    val hi = inset + rectSize.width * 0.73f
    val top6 = inset + rectSize.height * 0.23f
    val bot6 = inset + rectSize.height * 0.77f
    val pipR = rectSize.minDimension * (if (face == 6) 0.095f else 0.105f)

    val pts =
      when (face) {
        1 -> listOf(Offset(mid, mid))
        2 -> listOf(Offset(lo, lo), Offset(hi, hi))
        3 -> listOf(Offset(lo, lo), Offset(mid, mid), Offset(hi, hi))
        4 -> listOf(Offset(lo, lo), Offset(hi, lo), Offset(lo, hi), Offset(hi, hi))
        5 ->
          listOf(Offset(lo, lo), Offset(hi, lo), Offset(mid, mid), Offset(lo, hi), Offset(hi, hi))
        6 ->
          listOf(
            Offset(lo, top6),
            Offset(hi, top6),
            Offset(lo, mid),
            Offset(hi, mid),
            Offset(lo, bot6),
            Offset(hi, bot6),
          )
        else -> emptyList()
      }
    pts.forEach { pt -> drawCircle(color = pipColor, radius = pipR, center = pt) }
  }
}

@Composable
private fun FramedTextIcon(
  text: String,
  frameColor: Color,
  textColor: Color,
  fontSizeSp: Float = 9f,
) {
  Box(contentAlignment = Alignment.Center, modifier = Modifier.size(IconSize)) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      val strokePx = 1.4.dp.toPx()
      val inset = strokePx / 2f + 1.dp.toPx()
      val rectSize = Size(size.width - inset * 2f, size.height - inset * 2f)
      drawRoundRect(
        color = frameColor,
        topLeft = Offset(inset, inset),
        size = rectSize,
        cornerRadius = CornerRadius(size.minDimension * 0.18f),
        style = Stroke(width = strokePx),
      )
    }
    Text(
      text = text,
      fontSize = fontSizeSp.sp,
      lineHeight = fontSizeSp.sp,
      fontWeight = FontWeight.Bold,
      color = textColor,
    )
  }
}

@Composable
private fun FullHouseIcon(color: Color) {
  Canvas(modifier = Modifier.size(IconSize)) {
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
    drawPath(
      path = housePath,
      color = color,
      style = Stroke(width = 1.5.dp.toPx(), join = StrokeJoin.Round),
    )
    drawRect(
      color = color,
      topLeft = Offset(w * 0.40f, h * 0.56f),
      size = Size(w * 0.20f, h * 0.28f),
      style = Fill,
    )
  }
}

@Composable
private fun StraightArrowLabel(
  digit: String,
  color: Color,
) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(
      text = digit,
      fontSize = 11.sp,
      lineHeight = 12.sp,
      fontWeight = FontWeight.Bold,
      color = color,
    )
    Spacer(modifier = Modifier.width(1.5.dp))
    Canvas(modifier = Modifier.size(width = 9.dp, height = 10.dp)) {
      val cy = size.height * 0.5f
      val strokePx = 1.4.dp.toPx()
      drawLine(
        color = color,
        start = Offset(0f, cy),
        end = Offset(size.width - 1.dp.toPx(), cy),
        strokeWidth = strokePx,
        cap = StrokeCap.Round,
      )
      val headPath =
        Path().apply {
          moveTo(size.width - 3.6.dp.toPx(), cy - 2.6.dp.toPx())
          lineTo(size.width - 0.8.dp.toPx(), cy)
          lineTo(size.width - 3.6.dp.toPx(), cy + 2.6.dp.toPx())
        }
      drawPath(
        path = headPath,
        color = color,
        style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
      )
    }
  }
}

@Composable
private fun YahtzeeStarIcon(color: Color) {
  Canvas(modifier = Modifier.size(IconSize)) {
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val outerR = size.minDimension * 0.42f
    val innerR = outerR * 0.46f
    val path = Path()
    for (i in 0 until 10) {
      val r = if (i % 2 == 0) outerR else innerR
      val angle = -PI / 2.0 + i * (PI / 5.0)
      val x = cx + (r * cos(angle)).toFloat()
      val y = cy + (r * sin(angle)).toFloat()
      if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path = path, color = color.copy(alpha = 0.16f), style = Fill)
    drawPath(
      path = path,
      color = color,
      style = Stroke(width = 1.45.dp.toPx(), join = StrokeJoin.Round),
    )
  }
}
