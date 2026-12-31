package com.yahtzeedice.app.ui.bot

import androidx.compose.ui.graphics.Color
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.YahtzeeGameState
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import org.junit.Test

class BotAccentColorsTest {
  private data class SchemeFixture(
    val name: String,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val isDark: Boolean,
  )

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

  @Test
  fun harmonizedPalettePreservesMaterial3TokensOnOrdinal0AndSeparatesHuesAcross6Bots() {
    val coloredSchemes =
      listOf(
        SchemeFixture(
          name = "Material 3 Light Blue",
          primary = Color(0xFF2B5EA7),
          onPrimary = Color(0xFFFFFFFF),
          primaryContainer = Color(0xFFD6E3FF),
          onPrimaryContainer = Color(0xFF001B3E),
          isDark = false,
        ),
        SchemeFixture(
          name = "Material 3 Dark Blue",
          primary = Color(0xFFA8C7FA),
          onPrimary = Color(0xFF062E6F),
          primaryContainer = Color(0xFF0842A0),
          onPrimaryContainer = Color(0xFFD3E3FD),
          isDark = true,
        ),
        SchemeFixture(
          name = "Material 3 Light Purple",
          primary = Color(0xFF6750A4),
          onPrimary = Color(0xFFFFFFFF),
          primaryContainer = Color(0xFFEADDFF),
          onPrimaryContainer = Color(0xFF21005D),
          isDark = false,
        ),
        SchemeFixture(
          name = "Material 3 Dark Green",
          primary = Color(0xFFA5D395),
          onPrimary = Color(0xFF11380B),
          primaryContainer = Color(0xFF285020),
          onPrimaryContainer = Color(0xFFC0EFB0),
          isDark = true,
        ),
      )

    for (scheme in coloredSchemes) {
      val ordinal0 =
        harmonizedBotAccentPalette(
          primary = scheme.primary,
          onPrimary = scheme.onPrimary,
          primaryContainer = scheme.primaryContainer,
          onPrimaryContainer = scheme.onPrimaryContainer,
          botOrdinal = 0,
          isDark = scheme.isDark,
        )
      ordinal0 shouldBe
        BotAccentPalette(
          accent = scheme.primary,
          onAccent = scheme.onPrimary,
          container = scheme.primaryContainer,
          onContainer = scheme.onPrimaryContainer,
        )

      // Wraps cleanly at 6.
      harmonizedBotAccentPalette(
        primary = scheme.primary,
        onPrimary = scheme.onPrimary,
        primaryContainer = scheme.primaryContainer,
        onPrimaryContainer = scheme.onPrimaryContainer,
        botOrdinal = 6,
        isDark = scheme.isDark,
      ) shouldBe ordinal0

      val palettes =
        (0 until 6).map { ordinal ->
          harmonizedBotAccentPalette(
            primary = scheme.primary,
            onPrimary = scheme.onPrimary,
            primaryContainer = scheme.primaryContainer,
            onPrimaryContainer = scheme.onPrimaryContainer,
            botOrdinal = ordinal,
            isDark = scheme.isDark,
          )
        }

      // Accent matches harmonizedBotAccentColor exactly across all ordinals.
      for (ordinal in 0 until 6) {
        palettes[ordinal].accent shouldBe
          harmonizedBotAccentColor(scheme.primary, ordinal, scheme.isDark)
      }

      // Distinct hues across all 6 ordinals for both accent and container.
      val accentOklch = palettes.map { srgbToOklch(it.accent) }
      val containerOklch = palettes.map { srgbToOklch(it.container) }
      for (i in 0 until 6) {
        for (j in i + 1 until 6) {
          (circularHueDistanceDeg(accentOklch[i].hDeg, accentOklch[j].hDeg) >= 55f).shouldBeTrue()
          (circularHueDistanceDeg(containerOklch[i].hDeg, containerOklch[j].hDeg) >= 55f)
            .shouldBeTrue()
        }
      }

      // Contrast >= 4.5:1 for onAccent/accent and onContainer/container on every bot.
      for ((ordinal, palette) in palettes.withIndex()) {
        withClue("${scheme.name} ordinal=$ordinal") {
          wcagContrastRatio(palette.onAccent, palette.accent) shouldBeGreaterThanOrEqual 4.5f
          wcagContrastRatio(palette.onContainer, palette.container) shouldBeGreaterThanOrEqual 4.5f
        }
      }
    }
  }

  @Test
  fun harmonizedPaletteGuaranteesContrastAcrossLightDarkMonochromeAndChallengingSchemes() {
    wcagContrastRatio(Color.White, Color.Black) shouldBe 21f
    wcagContrastRatio(Color(0xFF2B5EA7), Color(0xFF2B5EA7)) shouldBe 1f

    val schemes =
      listOf(
        SchemeFixture(
          name = "Neutral Grey Light",
          primary = Color(0xFF5C5F62),
          onPrimary = Color(0xFFFFFFFF),
          primaryContainer = Color(0xFFE2E2E5),
          onPrimaryContainer = Color(0xFF1A1C1E),
          isDark = false,
        ),
        SchemeFixture(
          name = "Neutral Grey Dark",
          primary = Color(0xFFC4C7C5),
          onPrimary = Color(0xFF2E3132),
          primaryContainer = Color(0xFF444749),
          onPrimaryContainer = Color(0xFFE2E2E5),
          isDark = true,
        ),
        SchemeFixture(
          name = "Material 3 Monochrome Light",
          primary = Color(0xFF000000),
          onPrimary = Color(0xFFFFFFFF),
          primaryContainer = Color(0xFF3B3B3B),
          onPrimaryContainer = Color(0xFFFFFFFF),
          isDark = false,
        ),
        SchemeFixture(
          name = "Material 3 Monochrome Dark",
          primary = Color(0xFFFFFFFF),
          onPrimary = Color(0xFF1B1B1B),
          primaryContainer = Color(0xFFD4D4D4),
          onPrimaryContainer = Color(0xFF000000),
          isDark = true,
        ),
        // Adversarial bright-yellow light scheme where white onAccent cannot reach 4.5:1 and
        // lightness/polarity correction must kick in for bots 1..5.
        SchemeFixture(
          name = "Bright Yellow Light",
          primary = Color(0xFFFACC15),
          onPrimary = Color(0xFFFFFFFF),
          primaryContainer = Color(0xFFFEF08A),
          onPrimaryContainer = Color(0xFFA16207),
          isDark = false,
        ),
        // Adversarial mid-luminance monochrome light primary (clamped to L=0.62 where white < 4.5).
        SchemeFixture(
          name = "Light Monochrome Grey",
          primary = Color(0xFF94989E),
          onPrimary = Color(0xFFFFFFFF),
          primaryContainer = Color(0xFFE5E7EB),
          onPrimaryContainer = Color(0xFF6B7280),
          isDark = false,
        ),
      )

    for (scheme in schemes) {
      val ordinal0 =
        harmonizedBotAccentPalette(
          primary = scheme.primary,
          onPrimary = scheme.onPrimary,
          primaryContainer = scheme.primaryContainer,
          onPrimaryContainer = scheme.onPrimaryContainer,
          botOrdinal = 0,
          isDark = scheme.isDark,
        )
      ordinal0 shouldBe
        BotAccentPalette(
          accent = scheme.primary,
          onAccent = scheme.onPrimary,
          container = scheme.primaryContainer,
          onContainer = scheme.onPrimaryContainer,
        )

      val bots1To5 =
        (1 until 6).map { ordinal ->
          harmonizedBotAccentPalette(
            primary = scheme.primary,
            onPrimary = scheme.onPrimary,
            primaryContainer = scheme.primaryContainer,
            onPrimaryContainer = scheme.onPrimaryContainer,
            botOrdinal = ordinal,
            isDark = scheme.isDark,
          )
        }

      for ((idx, palette) in bots1To5.withIndex()) {
        withClue("${scheme.name} ordinal=${idx + 1}") {
          wcagContrastRatio(palette.onAccent, palette.accent) shouldBeGreaterThanOrEqual 4.5f
          wcagContrastRatio(palette.onContainer, palette.container) shouldBeGreaterThanOrEqual 4.5f
        }
      }

      // Bots 1..5 remain distinct in hue for both accent and container even on monochrome schemes.
      val accentOklch = bots1To5.map { srgbToOklch(it.accent) }
      val containerOklch = bots1To5.map { srgbToOklch(it.container) }
      for (i in bots1To5.indices) {
        (accentOklch[i].c >= 0.06f).shouldBeTrue()
        (containerOklch[i].c >= 0.02f).shouldBeTrue()
        for (j in i + 1 until bots1To5.size) {
          (circularHueDistanceDeg(accentOklch[i].hDeg, accentOklch[j].hDeg) >= 55f).shouldBeTrue()
          (circularHueDistanceDeg(containerOklch[i].hDeg, containerOklch[j].hDeg) >= 55f)
            .shouldBeTrue()
        }
      }
    }
  }

  private fun circularHueDistanceDeg(a: Float, b: Float): Float {
    val diff = abs(a - b) % 360f
    return minOf(diff, 360f - diff)
  }
}
