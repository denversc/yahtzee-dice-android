package com.yahtzeedice.app.ui.bot

import androidx.compose.ui.graphics.Color
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.YahtzeeGameState
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import org.junit.Test

class BotAccentColorsTest {
  @Test
  fun activeBotOrdinalCountsOnlyBotsBeforeCurrentPlayer() {
    val mixed =
      YahtzeeGameState(
        players =
          listOf(
            PlayerScorecard("Alice", type = PlayerType.Human),
            PlayerScorecard("Bot 1", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
            PlayerScorecard("Bob", type = PlayerType.Human),
            PlayerScorecard("Bot 2", type = PlayerType.Bot(BotIntelligence.MONKEY)),
            PlayerScorecard("Bot 3", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
          ),
      )

    activeBotOrdinal(mixed.copy(currentPlayerIndex = 1)) shouldBe 0
    activeBotOrdinal(mixed.copy(currentPlayerIndex = 3)) shouldBe 1
    activeBotOrdinal(mixed.copy(currentPlayerIndex = 4)) shouldBe 2
  }

  @Test
  fun oklchRoundTripPreservesSrgbColorsAccurately() {
    val samples =
      listOf(
        Color(0xFF2B5EA7), // Material You light primary blue
        Color(0xFFA8C7FA), // Material You dark primary blue
        Color(0xFF3E6A00), // Green
        Color(0xFFB5261E), // Red
        Color(0xFFD97706), // Amber
        Color(0xFF6B7280), // Neutral grey
      )

    for (sample in samples) {
      val oklch = srgbToOklch(sample)
      val roundTripped = oklchToSrgbInGamut(oklch.l, oklch.c, oklch.hDeg, sample.alpha)
      (abs(roundTripped.red - sample.red) < 0.002f).shouldBeTrue()
      (abs(roundTripped.green - sample.green) < 0.002f).shouldBeTrue()
      (abs(roundTripped.blue - sample.blue) < 0.002f).shouldBeTrue()
    }
  }

  @Test
  fun harmonizedColorsPreservePrimaryOnBot0AndSeparateAll6Bots() {
    val lightPrimary = Color(0xFF2B5EA7)
    val darkPrimary = Color(0xFFA8C7FA)

    for ((primary, isDark) in listOf(lightPrimary to false, darkPrimary to true)) {
      harmonizedBotAccentColor(primary, botOrdinal = 0, isDark = isDark) shouldBe primary
      // Wraps cleanly at palette size.
      harmonizedBotAccentColor(primary, botOrdinal = 6, isDark = isDark) shouldBe primary

      val baseOklch = srgbToOklch(primary)
      val colors = (0 until 6).map { harmonizedBotAccentColor(primary, it, isDark) }
      val oklchColors = colors.map(::srgbToOklch)

      // Every bot keeps the same perceptual lightness as primary (within tight tolerance).
      for (oklch in oklchColors) {
        (abs(oklch.l - baseOklch.l) < 0.01f).shouldBeTrue()
        (oklch.c > 0.04f).shouldBeTrue()
      }

      // Every pair of the 6 bots is separated by at least 55 degrees in OKLCH hue.
      for (i in 0 until 6) {
        for (j in i + 1 until 6) {
          val delta = circularHueDistanceDeg(oklchColors[i].hDeg, oklchColors[j].hDeg)
          (delta >= 55f).shouldBeTrue()
        }
      }
    }
  }

  @Test
  fun monochromePrimaryStillProducesColorfulDistinctBotsAfterBot0() {
    val lightGrey = Color(0xFF5C5F62)
    val darkGrey = Color(0xFFC4C7C5)

    for ((primary, isDark) in listOf(lightGrey to false, darkGrey to true)) {
      harmonizedBotAccentColor(primary, botOrdinal = 0, isDark = isDark) shouldBe primary
      val bots1To5 = (1 until 6).map { srgbToOklch(harmonizedBotAccentColor(primary, it, isDark)) }
      for (oklch in bots1To5) {
        (oklch.c >= 0.06f).shouldBeTrue()
      }
      for (i in bots1To5.indices) {
        for (j in i + 1 until bots1To5.size) {
          val delta = circularHueDistanceDeg(bots1To5[i].hDeg, bots1To5[j].hDeg)
          (delta >= 55f).shouldBeTrue()
        }
      }
    }
  }

  private fun circularHueDistanceDeg(a: Float, b: Float): Float {
    val diff = abs(a - b) % 360f
    return minOf(diff, 360f - diff)
  }
}
