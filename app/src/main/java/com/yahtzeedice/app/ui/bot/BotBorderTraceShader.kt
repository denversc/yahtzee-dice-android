package com.yahtzeedice.app.ui.bot

import android.graphics.RuntimeShader
import androidx.compose.ui.graphics.Color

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
const float HEAD_SPAN = 0.14;
const float TAIL_SPAN = 0.28;

half4 main(float2 fragCoord) {
  float2 halfExtents = max(0.5 * uSize - float2(uInset), float2(1.0));
  float r = clamp(uCornerRadius - uInset, 0.0, min(halfExtents.x, halfExtents.y));
  float bx = max(halfExtents.x - r, 0.0);
  float by = max(halfExtents.y - r, 0.0);

  float2 p = fragCoord - 0.5 * uSize;
  float2 q = abs(p) - float2(bx, by);
  float sd = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
  float d = abs(sd);

  // Fast reject pixels beyond the outer/inner bloom radius.
  float maxBloomPx = 4.5 * uDensity;
  if (d > maxBloomPx) {
    return half4(0.0);
  }

  float qArc = 0.5 * PI * r;
  float topEnd = 2.0 * bx;
  float trEnd = topEnd + qArc;
  float rightEnd = trEnd + 2.0 * by;
  float brEnd = rightEnd + qArc;
  float bottomEnd = brEnd + 2.0 * bx;
  float blEnd = bottomEnd + qArc;
  float leftEnd = blEnd + 2.0 * by;
  float perimeter = leftEnd + qArc;
  if (perimeter <= 0.0) {
    return half4(0.0);
  }

  float s = 0.0;
  if (p.x > bx && p.y < -by) {
    s = topEnd + r * atan(p.x - bx, -(p.y + by));
  } else if (p.x > bx && p.y > by) {
    s = rightEnd + r * atan(p.y - by, p.x - bx);
  } else if (p.x < -bx && p.y > by) {
    s = bottomEnd + r * atan(-(p.x + bx), p.y - by);
  } else if (p.x < -bx && p.y < -by) {
    s = leftEnd + r * atan(-(p.y + by), -(p.x + bx));
  } else if ((halfExtents.y - abs(p.y)) <= (halfExtents.x - abs(p.x))) {
    if (p.y <= 0.0) {
      s = clamp(p.x, -bx, bx) + bx;
    } else {
      s = brEnd + (bx - clamp(p.x, -bx, bx));
    }
  } else {
    if (p.x >= 0.0) {
      s = trEnd + (clamp(p.y, -by, by) + by);
    } else {
      s = blEnd + (by - clamp(p.y, -by, by));
    }
  }

  float u = s / perimeter;
  // Signed wrapped distance in [-0.5, 0.5): positive ahead of peak, negative trailing behind.
  float delta = fract(u - uProgress + 0.5) - 0.5;
  float t = (delta >= 0.0) ? (delta / HEAD_SPAN) : (-delta / TAIL_SPAN);
  float rc = (t < 1.0) ? max(0.5 * (1.0 + cos(PI * t)), 0.0) : 0.0;
  float ribbon = (rc > 0.0001) ? pow(rc, 1.35) : 0.0;
  if (ribbon <= 0.001) {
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

internal const val BORDER_TRACE_HEAD_SPAN = 0.14f
internal const val BORDER_TRACE_TAIL_SPAN = 0.28f

/**
 * Pure Kotlin mirror of the AGSL ribbon longitudinal envelope for JVM unit testing.
 *
 * [delta] is the wrapped signed distance from the ribbon peak in `[-0.5, 0.5)` (positive ahead of
 * the peak, negative trailing behind).
 */
internal fun borderTraceRibbonEnvelope(delta: Float): Float {
  val t =
    if (delta >= 0f) {
      delta / BORDER_TRACE_HEAD_SPAN
    } else {
      -delta / BORDER_TRACE_TAIL_SPAN
    }
  if (t >= 1f) return 0f
  val raisedCos = (0.5 * (1.0 + kotlin.math.cos(Math.PI * t))).coerceAtLeast(0.0)
  return Math.pow(raisedCos, 1.35).toFloat()
}

/** Stateful wrapper around [RuntimeShader] for `BotStatusCard`'s perimeter ribbon trace. */
internal class BotBorderTraceShaderController {
  val shader: RuntimeShader = RuntimeShader(AGSL_BOT_BORDER_TRACE_SHADER_SRC)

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
    shader.setFloatUniform("uSize", widthPx, heightPx)
    shader.setFloatUniform("uCornerRadius", cornerRadiusPx)
    shader.setFloatUniform("uInset", insetPx)
    shader.setFloatUniform("uDensity", density.coerceAtLeast(0.5f))
    shader.setFloatUniform("uProgress", progress)
    shader.setFloatUniform("uDarkMode", if (isDark) 1f else 0f)
    shader.setFloatUniform("uColor", color.red, color.green, color.blue)
  }
}
