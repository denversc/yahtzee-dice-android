package com.yahtzeedice.app.ui.bot

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.yahtzeedice.app.engine.YahtzeeGameState
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * Perceptually spaced OKLCH hue offsets for up to 6 bots:
 * - 2 bots: `0°, 120°`
 * - 3 bots: `0°, 120°, 240°` (exact triadic symmetry)
 * - 6 bots: uniform `60°` wheel coverage with `120°–180°` jumps between consecutive bots `1→5`.
 */
private val BOT_ACCENT_HUE_OFFSETS_DEG = floatArrayOf(0f, 120f, 240f, 60f, 180f, 300f)

private const val MONOCHROME_CHROMA_THRESHOLD = 0.055f
private const val ACHROMATIC_HUE_THRESHOLD = 0.01f
private const val FALLBACK_BASE_HUE_DEG = 255f
private const val MIN_WCAG_CONTRAST_RATIO = 4.5f
private const val TARGET_ADJUSTED_CONTRAST_RATIO = 4.52f

internal data class OklchColor(
  val l: Float,
  val c: Float,
  val hDeg: Float,
)

/** Harmonized Material 3 token quartet for all bot-tinted chrome surfaces on a bot's turn. */
@Immutable
internal data class BotAccentPalette(
  val accent: Color,
  val onAccent: Color,
  val container: Color,
  val onContainer: Color,
)

private data class LinearRgb(
  val r: Double,
  val g: Double,
  val b: Double,
) {
  fun isInGamut(): Boolean = r in -1e-6..1.000001 && g in -1e-6..1.000001 && b in -1e-6..1.000001
}

/**
 * Returns the 0-based ordinal of the current bot among all bots in [game] (ignoring human seats),
 * so the first bot in any roster always maps to ordinal `0`.
 */
internal fun activeBotOrdinal(game: YahtzeeGameState): Int {
  val idx = game.currentPlayerIndex
  if (idx !in game.players.indices) return 0
  var ordinal = 0
  for (i in 0 until idx) {
    if (game.players[i].isBot) {
      ordinal++
    }
  }
  return ordinal
}

/**
 * Derives a Material You-harmonized accent color for the bot at [botOrdinal] (`0..5`).
 *
 * - Bot `0` always uses [primary] unchanged so single-bot games match the base theme exactly.
 * - Bots `1..5` rotate [primary]'s perceptual OKLCH hue while preserving its perceptual lightness
 *   and saturation (clamping chroma smoothly to the sRGB gamut without shifting lightness or hue).
 * - If [primary] comes from a monochrome/near-grey wallpaper, bots `1..5` receive a gentle chroma
 *   floor tuned for [isDark] so consecutive bots remain visually distinct.
 */
internal fun harmonizedBotAccentColor(
  primary: Color,
  botOrdinal: Int,
  isDark: Boolean,
): Color {
  val slot = Math.floorMod(botOrdinal, BOT_ACCENT_HUE_OFFSETS_DEG.size)
  if (slot == 0) return primary

  val oklch = srgbToOklch(primary)
  val targetHue = targetHueForPrimary(oklch, BOT_ACCENT_HUE_OFFSETS_DEG[slot])

  val targetL: Float
  val targetC: Float
  if (oklch.c < MONOCHROME_CHROMA_THRESHOLD) {
    targetL = if (isDark) oklch.l.coerceIn(0.76f, 0.86f) else oklch.l.coerceIn(0.46f, 0.62f)
    targetC = if (isDark) 0.10f else 0.12f
  } else {
    targetL = oklch.l
    targetC = oklch.c
  }

  return oklchToSrgbInGamut(
    l = targetL,
    c = targetC,
    hDeg = targetHue,
    alpha = primary.alpha,
  )
}

/**
 * Derives a contrast-safe Material 3 token quartet for the bot at [botOrdinal] (`0..5`).
 *
 * - Bot `0` returns [primary], [onPrimary], [primaryContainer], and [onPrimaryContainer] unchanged
 *   so single-bot games match Material 3 tokens 100%.
 * - Bots `1..5` harmonize all four tokens by the same perceptual OKLCH hue offset, handle
 *   monochrome/near-grey schemes gracefully, and adjust foreground lightness only when needed so
 *   WCAG relative-luminance contrast is at least `4.5:1` for `onAccent` on `accent` and
 *   `onContainer` on `container`.
 */
internal fun harmonizedBotAccentPalette(
  primary: Color,
  onPrimary: Color,
  primaryContainer: Color,
  onPrimaryContainer: Color,
  botOrdinal: Int,
  isDark: Boolean,
): BotAccentPalette {
  val slot = Math.floorMod(botOrdinal, BOT_ACCENT_HUE_OFFSETS_DEG.size)
  if (slot == 0) {
    return BotAccentPalette(
      accent = primary,
      onAccent = onPrimary,
      container = primaryContainer,
      onContainer = onPrimaryContainer,
    )
  }

  val hueOffsetDeg = BOT_ACCENT_HUE_OFFSETS_DEG[slot]
  val primaryOklch = srgbToOklch(primary)
  val isPrimaryMonochrome = primaryOklch.c < MONOCHROME_CHROMA_THRESHOLD
  val targetHue = targetHueForPrimary(primaryOklch, hueOffsetDeg)

  val accent = harmonizedBotAccentColor(primary, botOrdinal = slot, isDark = isDark)
  val onAccent =
    harmonizedForegroundColor(
      foreground = onPrimary,
      hueOffsetDeg = hueOffsetDeg,
      fallbackTargetHueDeg = targetHue,
      background = accent,
    )
  val container =
    harmonizedContainerColor(
      primaryContainer = primaryContainer,
      hueOffsetDeg = hueOffsetDeg,
      fallbackTargetHueDeg = targetHue,
      isPrimaryMonochrome = isPrimaryMonochrome,
    )
  val onContainer =
    harmonizedForegroundColor(
      foreground = onPrimaryContainer,
      hueOffsetDeg = hueOffsetDeg,
      fallbackTargetHueDeg = targetHue,
      background = container,
    )

  return BotAccentPalette(
    accent = accent,
    onAccent = onAccent,
    container = container,
    onContainer = onContainer,
  )
}

/** Computes the WCAG 2.1 relative-luminance contrast ratio (`1f..21f`) between [a] and [b]. */
internal fun wcagContrastRatio(a: Color, b: Color): Float {
  val lumA = relativeLuminance(a)
  val lumB = relativeLuminance(b)
  val lighter = maxOf(lumA, lumB)
  val darker = minOf(lumA, lumB)
  return ((lighter + 0.05) / (darker + 0.05)).toFloat()
}

internal fun srgbToOklch(color: Color): OklchColor {
  val r = srgbChannelToLinear(color.red.toDouble())
  val g = srgbChannelToLinear(color.green.toDouble())
  val b = srgbChannelToLinear(color.blue.toDouble())

  val l = 0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b
  val m = 0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b
  val s = 0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b

  val lPrime = cbrt(l)
  val mPrime = cbrt(m)
  val sPrime = cbrt(s)

  val labL = 0.2104542553 * lPrime + 0.7936177850 * mPrime - 0.0040720468 * sPrime
  val labA = 1.9779984951 * lPrime - 2.4285922050 * mPrime + 0.4505937099 * sPrime
  val labB = 0.0259040371 * lPrime + 0.7827717662 * mPrime - 0.8086757660 * sPrime

  val chroma = hypot(labA, labB)
  val hueDeg = ((atan2(labB, labA) * 180.0 / PI) % 360.0 + 360.0) % 360.0
  return OklchColor(l = labL.toFloat(), c = chroma.toFloat(), hDeg = hueDeg.toFloat())
}

/**
 * Converts `(l, c, hDeg)` in OKLCH to an in-gamut sRGB [Color], binary-searching chroma downward
 * when needed so perceptual lightness [l] and hue [hDeg] remain exact.
 */
internal fun oklchToSrgbInGamut(
  l: Float,
  c: Float,
  hDeg: Float,
  alpha: Float = 1f,
): Color {
  val clampedL = l.toDouble().coerceIn(0.0, 1.0)
  val targetC = c.toDouble().coerceAtLeast(0.0)
  val hRad = hDeg.toDouble() * PI / 180.0
  val cosH = cos(hRad)
  val sinH = sin(hRad)

  var linear = oklchToLinearSrgb(clampedL, targetC, cosH, sinH)
  if (!linear.isInGamut()) {
    var lo = 0.0
    var hi = targetC
    repeat(14) {
      val mid = 0.5 * (lo + hi)
      if (oklchToLinearSrgb(clampedL, mid, cosH, sinH).isInGamut()) {
        lo = mid
      } else {
        hi = mid
      }
    }
    linear = oklchToLinearSrgb(clampedL, lo, cosH, sinH)
  }

  return Color(
    red = linearToSrgbChannel(linear.r).toFloat().coerceIn(0f, 1f),
    green = linearToSrgbChannel(linear.g).toFloat().coerceIn(0f, 1f),
    blue = linearToSrgbChannel(linear.b).toFloat().coerceIn(0f, 1f),
    alpha = alpha.coerceIn(0f, 1f),
  )
}

private fun targetHueForPrimary(primaryOklch: OklchColor, hueOffsetDeg: Float): Float {
  val baseHue =
    if (primaryOklch.c < ACHROMATIC_HUE_THRESHOLD) FALLBACK_BASE_HUE_DEG else primaryOklch.hDeg
  return normalizeHueDeg(baseHue + hueOffsetDeg)
}

private fun normalizeHueDeg(hueDeg: Float): Float = ((hueDeg % 360f) + 360f) % 360f

private fun harmonizedContainerColor(
  primaryContainer: Color,
  hueOffsetDeg: Float,
  fallbackTargetHueDeg: Float,
  isPrimaryMonochrome: Boolean,
): Color {
  val oklch = srgbToOklch(primaryContainer)
  val targetHue =
    if (oklch.c < ACHROMATIC_HUE_THRESHOLD) {
      fallbackTargetHueDeg
    } else {
      normalizeHueDeg(oklch.hDeg + hueOffsetDeg)
    }

  val targetL: Float
  val targetC: Float
  if (isPrimaryMonochrome && oklch.c < MONOCHROME_CHROMA_THRESHOLD) {
    targetL = oklch.l.coerceIn(0.28f, 0.93f)
    targetC = if (targetL >= 0.65f) 0.045f else 0.09f
  } else {
    targetL = oklch.l
    targetC = oklch.c
  }

  return oklchToSrgbInGamut(
    l = targetL,
    c = targetC,
    hDeg = targetHue,
    alpha = primaryContainer.alpha,
  )
}

private fun harmonizedForegroundColor(
  foreground: Color,
  hueOffsetDeg: Float,
  fallbackTargetHueDeg: Float,
  background: Color,
): Color {
  val oklch = srgbToOklch(foreground)
  val targetHue =
    if (oklch.c < ACHROMATIC_HUE_THRESHOLD) {
      fallbackTargetHueDeg
    } else {
      normalizeHueDeg(oklch.hDeg + hueOffsetDeg)
    }
  val harmonized =
    if (oklch.c < ACHROMATIC_HUE_THRESHOLD) {
      foreground
    } else {
      oklchToSrgbInGamut(
        l = oklch.l,
        c = oklch.c,
        hDeg = targetHue,
        alpha = foreground.alpha,
      )
    }
  return ensureReadableForeground(
    foreground = harmonized,
    foregroundOklch = oklch,
    foregroundHueDeg = targetHue,
    background = background,
  )
}

/**
 * Verifies [foreground] meets WCAG AA (`>= 4.5:1`) contrast against [background], adjusting only
 * OKLCH lightness when needed. Prefers the original light/dark polarity and switches polarity only
 * when pure white/black in the original polarity cannot satisfy `4.5:1`.
 */
private fun ensureReadableForeground(
  foreground: Color,
  foregroundOklch: OklchColor,
  foregroundHueDeg: Float,
  background: Color,
): Color {
  if (wcagContrastRatio(foreground, background) >= MIN_WCAG_CONTRAST_RATIO) {
    return foreground
  }

  val bgLum = relativeLuminance(background)
  val fgLum = relativeLuminance(foreground)
  val whiteCandidate = Color(1f, 1f, 1f, foreground.alpha)
  val blackCandidate = Color(0f, 0f, 0f, foreground.alpha)

  val preferLighter =
    if (fgLum >= bgLum) {
      wcagContrastRatio(whiteCandidate, background) >= TARGET_ADJUSTED_CONTRAST_RATIO
    } else {
      wcagContrastRatio(blackCandidate, background) < TARGET_ADJUSTED_CONTRAST_RATIO
    }

  val bgL = srgbToOklch(background).l.coerceIn(0f, 1f)
  val fgL = foregroundOklch.l.coerceIn(0f, 1f)

  return if (preferLighter) {
    var lo = if (fgLum >= bgLum) fgL else bgL
    var hi = 1f
    var best = whiteCandidate
    repeat(16) {
      val mid = 0.5f * (lo + hi)
      val candidate = oklchToSrgbInGamut(mid, foregroundOklch.c, foregroundHueDeg, foreground.alpha)
      if (wcagContrastRatio(candidate, background) >= TARGET_ADJUSTED_CONTRAST_RATIO) {
        best = candidate
        hi = mid
      } else {
        lo = mid
      }
    }
    best
  } else {
    var lo = 0f
    var hi = if (fgLum < bgLum) fgL else bgL
    var best = blackCandidate
    repeat(16) {
      val mid = 0.5f * (lo + hi)
      val candidate = oklchToSrgbInGamut(mid, foregroundOklch.c, foregroundHueDeg, foreground.alpha)
      if (wcagContrastRatio(candidate, background) >= TARGET_ADJUSTED_CONTRAST_RATIO) {
        best = candidate
        lo = mid
      } else {
        hi = mid
      }
    }
    best
  }
}

private fun relativeLuminance(color: Color): Double {
  val r = srgbChannelToLinear(color.red.toDouble())
  val g = srgbChannelToLinear(color.green.toDouble())
  val b = srgbChannelToLinear(color.blue.toDouble())
  return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

private fun oklchToLinearSrgb(
  l: Double,
  c: Double,
  cosH: Double,
  sinH: Double,
): LinearRgb {
  val labA = c * cosH
  val labB = c * sinH
  val lPrime = l + 0.3963377774 * labA + 0.2158037573 * labB
  val mPrime = l - 0.1055613458 * labA - 0.0638541728 * labB
  val sPrime = l - 0.0894841775 * labA - 1.2914855480 * labB

  val lLin = lPrime * lPrime * lPrime
  val mLin = mPrime * mPrime * mPrime
  val sLin = sPrime * sPrime * sPrime

  return LinearRgb(
    r = +4.0767416621 * lLin - 3.3077115913 * mLin + 0.2309699292 * sLin,
    g = -1.2684380046 * lLin + 2.6097574011 * mLin - 0.3413193965 * sLin,
    b = -0.0041960863 * lLin - 0.7034186147 * mLin + 1.7076147010 * sLin,
  )
}

private fun srgbChannelToLinear(c: Double): Double =
  if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

private fun linearToSrgbChannel(c: Double): Double =
  if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1.0 / 2.4) - 0.055
