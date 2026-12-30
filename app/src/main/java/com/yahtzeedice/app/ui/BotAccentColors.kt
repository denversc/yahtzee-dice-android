package com.yahtzeedice.app.ui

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
internal val BOT_ACCENT_HUE_OFFSETS_DEG = floatArrayOf(0f, 120f, 240f, 60f, 180f, 300f)

private const val MONOCHROME_CHROMA_THRESHOLD = 0.055f
private const val ACHROMATIC_HUE_THRESHOLD = 0.01f
private const val FALLBACK_BASE_HUE_DEG = 255f

internal data class OklchColor(
  val l: Float,
  val c: Float,
  val hDeg: Float,
)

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
  val baseHue = if (oklch.c < ACHROMATIC_HUE_THRESHOLD) FALLBACK_BASE_HUE_DEG else oklch.hDeg
  val targetHue = ((baseHue + BOT_ACCENT_HUE_OFFSETS_DEG[slot]) % 360f + 360f) % 360f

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

  var chosenC = targetC
  if (!isLinearSrgbInGamut(clampedL, chosenC, cosH, sinH)) {
    var lo = 0.0
    var hi = targetC
    repeat(14) {
      val mid = 0.5 * (lo + hi)
      if (isLinearSrgbInGamut(clampedL, mid, cosH, sinH)) {
        lo = mid
      } else {
        hi = mid
      }
    }
    chosenC = lo
  }

  val labA = chosenC * cosH
  val labB = chosenC * sinH
  val lPrime = clampedL + 0.3963377774 * labA + 0.2158037573 * labB
  val mPrime = clampedL - 0.1055613458 * labA - 0.0638541728 * labB
  val sPrime = clampedL - 0.0894841775 * labA - 1.2914855480 * labB

  val lLin = lPrime * lPrime * lPrime
  val mLin = mPrime * mPrime * mPrime
  val sLin = sPrime * sPrime * sPrime

  val rLin = +4.0767416621 * lLin - 3.3077115913 * mLin + 0.2309699292 * sLin
  val gLin = -1.2684380046 * lLin + 2.6097574011 * mLin - 0.3413193965 * sLin
  val bLin = -0.0041960863 * lLin - 0.7034186147 * mLin + 1.7076147010 * sLin

  return Color(
    red = linearToSrgbChannel(rLin).toFloat().coerceIn(0f, 1f),
    green = linearToSrgbChannel(gLin).toFloat().coerceIn(0f, 1f),
    blue = linearToSrgbChannel(bLin).toFloat().coerceIn(0f, 1f),
    alpha = alpha.coerceIn(0f, 1f),
  )
}

private fun isLinearSrgbInGamut(
  l: Double,
  c: Double,
  cosH: Double,
  sinH: Double,
): Boolean {
  val labA = c * cosH
  val labB = c * sinH
  val lPrime = l + 0.3963377774 * labA + 0.2158037573 * labB
  val mPrime = l - 0.1055613458 * labA - 0.0638541728 * labB
  val sPrime = l - 0.0894841775 * labA - 1.2914855480 * labB

  val lLin = lPrime * lPrime * lPrime
  val mLin = mPrime * mPrime * mPrime
  val sLin = sPrime * sPrime * sPrime

  val rLin = +4.0767416621 * lLin - 3.3077115913 * mLin + 0.2309699292 * sLin
  val gLin = -1.2684380046 * lLin + 2.6097574011 * mLin - 0.3413193965 * sLin
  val bLin = -0.0041960863 * lLin - 0.7034186147 * mLin + 1.7076147010 * sLin

  return rLin in -1e-6..1.000001 && gLin in -1e-6..1.000001 && bLin in -1e-6..1.000001
}

private fun srgbChannelToLinear(c: Double): Double =
  if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

private fun linearToSrgbChannel(c: Double): Double =
  if (c <= 0.0031308) 12.92 * c else 1.055 * c.coerceAtLeast(0.0).pow(1.0 / 2.4) - 0.055
