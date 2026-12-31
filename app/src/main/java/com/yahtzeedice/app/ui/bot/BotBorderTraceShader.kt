package com.yahtzeedice.app.ui.bot

import android.graphics.RuntimeShader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.ui.RuntimeShaderUniformSink
import com.yahtzeedice.app.ui.UniformSink
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow

internal const val RIBBON_HEAD_SPAN = 0.14f
internal const val RIBBON_TAIL_SPAN = 0.28f
internal const val RIBBON_EXPONENT = 1.35f
internal const val MAX_BLOOM_DP = 4.5f
internal const val RIBBON_CUTOFF = 0.001f

/** Outer draw-rect bleed around `BotStatusCard` covering the shader's [MAX_BLOOM_DP] halo. */
internal val BORDER_TRACE_BLEED_DP = 5.dp

/**
 * Single-pass AGSL [RuntimeShader] rendering a fluid, continuous perimeter ribbon of light around
 * `BotStatusCard`'s rounded-rectangle border (`Shader + Ribbon`).
 *
 * Computes exact signed distance (`sd`) and exact clockwise arc-length position (`s`) along all
 * four straight edges and all four circular corner arcs per pixel, guaranteeing:
 * - Zero discrete slices or alpha-blended cap beads at any orbit speed.
 * - Constant linear velocity along both horizontal edges and curved ends.
 * - Smooth two-layer Gaussian core + bloom centered directly on the `1.dp` border line.
 */
internal const val AGSL_BOT_BORDER_TRACE_SHADER_SRC =
  """
uniform float2 uSize;
uniform float uCornerRadius;
uniform float uInset;
uniform float uDensity;
uniform float uProgress;
uniform float uDarkMode;
uniform float3 uColor;

const float PI = 3.14159265;
const float HEAD_SPAN = $RIBBON_HEAD_SPAN;
const float TAIL_SPAN = $RIBBON_TAIL_SPAN;
const float RIBBON_EXPONENT = $RIBBON_EXPONENT;
const float MAX_BLOOM_DP = $MAX_BLOOM_DP;
const float RIBBON_CUTOFF = $RIBBON_CUTOFF;

float sdRoundedRect(float2 p, float2 innerHalfExtents, float r) {
  float2 q = abs(p) - innerHalfExtents;
  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

float perimeterArcLength(
  float2 p,
  float2 halfExtents,
  float2 innerHalfExtents,
  float r
) {
  float bx = innerHalfExtents.x;
  float by = innerHalfExtents.y;
  float qArc = 0.5 * PI * r;
  float topEnd = 2.0 * bx;
  float trEnd = topEnd + qArc;
  float rightEnd = trEnd + 2.0 * by;
  float brEnd = rightEnd + qArc;
  float bottomEnd = brEnd + 2.0 * bx;
  float blEnd = bottomEnd + qArc;
  float leftEnd = blEnd + 2.0 * by;

  if (p.x > bx && p.y < -by) {
    return topEnd + r * atan(p.x - bx, -(p.y + by));
  } else if (p.x > bx && p.y > by) {
    return rightEnd + r * atan(p.y - by, p.x - bx);
  } else if (p.x < -bx && p.y > by) {
    return bottomEnd + r * atan(-(p.x + bx), p.y - by);
  } else if (p.x < -bx && p.y < -by) {
    return leftEnd + r * atan(-(p.y + by), -(p.x + bx));
  } else if ((halfExtents.y - abs(p.y)) <= (halfExtents.x - abs(p.x))) {
    if (p.y <= 0.0) {
      return clamp(p.x, -bx, bx) + bx;
    } else {
      return brEnd + (bx - clamp(p.x, -bx, bx));
    }
  } else {
    if (p.x >= 0.0) {
      return trEnd + (clamp(p.y, -by, by) + by);
    } else {
      return blEnd + (by - clamp(p.y, -by, by));
    }
  }
}

float ribbonEnvelope(float delta) {
  float t = (delta >= 0.0) ? (delta / HEAD_SPAN) : (-delta / TAIL_SPAN);
  if (t >= 1.0) {
    return 0.0;
  }
  float rc = max(0.5 * (1.0 + cos(PI * t)), 0.0);
  if (rc <= RIBBON_CUTOFF) {
    return 0.0;
  }
  float ribbon = pow(rc, RIBBON_EXPONENT);
  return (ribbon > RIBBON_CUTOFF) ? ribbon : 0.0;
}

half4 main(float2 fragCoord) {
  float2 halfExtents = max(0.5 * uSize - float2(uInset), float2(1.0));
  float r = clamp(uCornerRadius - uInset, 0.0, min(halfExtents.x, halfExtents.y));
  float2 innerHalfExtents = max(halfExtents - float2(r), float2(0.0));

  float2 p = fragCoord - 0.5 * uSize;
  float d = abs(sdRoundedRect(p, innerHalfExtents, r));

  // Fast reject pixels beyond the outer/inner bloom radius.
  if (d > MAX_BLOOM_DP * uDensity) {
    return half4(0.0);
  }

  float perimeter = 4.0 * (innerHalfExtents.x + innerHalfExtents.y) + 2.0 * PI * r;
  float u = perimeterArcLength(p, halfExtents, innerHalfExtents, r) / perimeter;

  // Signed wrapped distance in [-0.5, 0.5): positive ahead of peak, negative trailing behind.
  float delta = fract(u - uProgress + 0.5) - 0.5;
  float ribbon = ribbonEnvelope(delta);
  if (ribbon <= 0.0) {
    return half4(0.0);
  }

  float dc = d / (0.85 * uDensity);
  float dh = d / (2.4 * uDensity);
  float core = exp(-(dc * dc));
  float halo = exp(-(dh * dh));

  float coreAlpha = ribbon * core * 0.88;
  float haloStrength = (uDarkMode > 0.5) ? 0.30 : 0.20;
  float haloAlpha = ribbon * halo * haloStrength;
  float alpha = clamp(coreAlpha + haloAlpha * (1.0 - coreAlpha), 0.0, 1.0);

  // Subtle luminous lift along the ribbon's hot core without washing out theme hue.
  float lift = ribbon * core * ((uDarkMode > 0.5) ? 0.32 : 0.22);
  float3 rgb = mix(uColor, float3(1.0), lift);
  return half4(rgb * alpha, alpha);
}
"""

/**
 * Pure Kotlin mirror of the AGSL `ribbonEnvelope` function for JVM unit testing.
 *
 * [delta] is the wrapped signed distance from the ribbon peak in `[-0.5, 0.5)` (positive ahead of
 * the peak, negative trailing behind).
 */
internal fun borderTraceRibbonEnvelope(delta: Float): Float {
  val t =
    if (delta >= 0f) {
      delta / RIBBON_HEAD_SPAN
    } else {
      -delta / RIBBON_TAIL_SPAN
    }
  if (t >= 1f) return 0f
  val raisedCos = (0.5 * (1.0 + cos(PI * t))).coerceAtLeast(0.0)
  if (raisedCos <= RIBBON_CUTOFF) return 0f
  val ribbon = raisedCos.pow(RIBBON_EXPONENT.toDouble()).toFloat()
  return if (ribbon > RIBBON_CUTOFF) ribbon else 0f
}

internal class BotBorderTraceShaderHandle(
  val controller: BotBorderTraceShaderController,
  val brush: ShaderBrush,
)

@Composable
internal fun rememberBotBorderTraceShader(): BotBorderTraceShaderHandle = remember {
  val shader = RuntimeShader(AGSL_BOT_BORDER_TRACE_SHADER_SRC)
  BotBorderTraceShaderHandle(
    controller = BotBorderTraceShaderController(RuntimeShaderUniformSink(shader)),
    brush = ShaderBrush(shader),
  )
}

/** Stateful wrapper around [UniformSink] for `BotStatusCard`'s perimeter ribbon trace. */
internal class BotBorderTraceShaderController(private val sink: UniformSink) {
  fun update(
    widthPx: Float,
    heightPx: Float,
    cornerRadiusPx: Float,
    insetPx: Float,
    density: Float,
    progress: Float,
    isDark: Boolean,
    color: Color,
  ) {
    sink.setFloatUniform("uSize", widthPx.coerceAtLeast(1f), heightPx.coerceAtLeast(1f))
    sink.setFloatUniform("uCornerRadius", cornerRadiusPx.coerceAtLeast(0f))
    sink.setFloatUniform("uInset", insetPx.coerceAtLeast(0f))
    sink.setFloatUniform("uDensity", density.coerceAtLeast(0.5f))
    sink.setFloatUniform("uProgress", ((progress % 1f) + 1f) % 1f)
    sink.setFloatUniform("uDarkMode", if (isDark) 1f else 0f)
    sink.setFloatUniform(
      "uColor",
      color.red.coerceIn(0f, 1f),
      color.green.coerceIn(0f, 1f),
      color.blue.coerceIn(0f, 1f),
    )
  }
}
