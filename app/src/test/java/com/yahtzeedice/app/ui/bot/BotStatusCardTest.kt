package com.yahtzeedice.app.ui.bot

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import org.junit.Test

class BotStatusCardTest {

  @Test
  fun borderTraceStartOffsetMsResumesAndWrapsCleanly() {
    borderTraceStartOffsetMs(0f, durationMs = 5_000) shouldBe 0
    borderTraceStartOffsetMs(0.5f, durationMs = 5_000) shouldBe 2_500
    borderTraceStartOffsetMs(1f, durationMs = 5_000) shouldBe 0
    borderTraceStartOffsetMs(1.25f, durationMs = 5_000) shouldBe 1_250
    borderTraceStartOffsetMs(-0.25f, durationMs = 5_000) shouldBe 3_750
    borderTraceStartOffsetMs(0.9999f, durationMs = 5_000) shouldBe 4_999
    borderTraceStartOffsetMs(0.5f, durationMs = 0) shouldBe 0
  }

  @Test
  fun surfaceSweepGradientStartsAndEndsCompletelyOffCard() {
    val width = 380f
    val height = 56f
    val corners = listOf(0f to 0f, width to 0f, 0f to height, width to height)

    val (start0, end0) = surfaceSweepGradientEndpoints(width, height, progress = 0f)
    for ((x, y) in corners) {
      (gradientProjection(start0, end0, x, y) >= 0.9999f).shouldBeTrue()
    }

    val (startMid, endMid) = surfaceSweepGradientEndpoints(width, height, progress = 0.5f)
    val midProj = gradientProjection(startMid, endMid, width * 0.5f, height * 0.5f)
    (abs(midProj - 0.5f) < 0.0001f).shouldBeTrue()

    val (start1, end1) = surfaceSweepGradientEndpoints(width, height, progress = 1f)
    for ((x, y) in corners) {
      (gradientProjection(start1, end1, x, y) <= 0.0001f).shouldBeTrue()
    }
  }

  @Test
  fun surfaceSweepColorStopsFormSymmetricEdgeFreeBellCurve() {
    val stops = surfaceSweepColorStops(Color.White, peakAlpha = 0.2f)

    stops.first().first shouldBe 0f
    stops.first().second.alpha shouldBe 0f
    stops.last().first shouldBe 1f
    stops.last().second.alpha shouldBe 0f
    stops[4].first shouldBe 0.5f
    (abs(stops[4].second.alpha - 0.2f) < 0.0001f).shouldBeTrue()
    (abs(stops[2].second.alpha - stops[6].second.alpha) < 0.0001f).shouldBeTrue()
    (stops[4].second.alpha > stops[3].second.alpha).shouldBeTrue()
    (stops[3].second.alpha > stops[2].second.alpha).shouldBeTrue()
    (stops[2].second.alpha > stops[1].second.alpha).shouldBeTrue()
  }

  private fun gradientProjection(
    start: Offset,
    end: Offset,
    x: Float,
    y: Float,
  ): Float {
    val vx = end.x - start.x
    val vy = end.y - start.y
    return ((x - start.x) * vx + (y - start.y) * vy) / (vx * vx + vy * vy)
  }
}
