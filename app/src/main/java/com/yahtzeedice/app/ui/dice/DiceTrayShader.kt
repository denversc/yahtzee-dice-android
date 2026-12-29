package com.yahtzeedice.app.ui.dice

import android.graphics.RuntimeShader
import com.yahtzeedice.app.ui.theme.DieFinish

/**
 * Single tray-wide AGSL ray-marched rounded 3D dice shader.
 *
 * Uses a `PerDie` centered perspective camera directly above each die's slot so every settled die
 * shows a pure, distraction-free top face (identical to the center die) while keeping full 3D
 * perspective depth during every tumble and hop.
 *
 * Coordinate convention (in die-half units, where a resting cube spans [-1, 1]^3):
 * - +X right, +Y up (screen Y flipped), +Z toward the viewer
 * - Felt plane sits at z = 0; resting die top face sits at z = 2.0
 * - Opposite faces sum to 7: +Z=1, -Z=6, +Y=2, -Y=5, +X=3, -X=4
 */
internal const val AGSL_DICE_SHADER_SRC =
  """
uniform float uDieHalfPx;
uniform float uCamZ;
uniform float uFinish; // 0.0 = Glossy, 1.0 = Matte
uniform float uDarkMode; // 0.0 = Light, 1.0 = Dark
uniform float3 uShadowColor; // theme-tinted cast shadow color (0..1)

// Per-die uniforms (0..4) kept explicit to avoid dynamic array indexing quirks across GPUs.
uniform float uVisible0;
uniform float2 uSlot0;
uniform float3 uPos0; // offsetX, offsetY, heightZ (in die-half units)
uniform float uScale0;
uniform float3 uR0a;
uniform float3 uR0b;
uniform float3 uR0c;

uniform float uVisible1;
uniform float2 uSlot1;
uniform float3 uPos1;
uniform float uScale1;
uniform float3 uR1a;
uniform float3 uR1b;
uniform float3 uR1c;

uniform float uVisible2;
uniform float2 uSlot2;
uniform float3 uPos2;
uniform float uScale2;
uniform float3 uR2a;
uniform float3 uR2b;
uniform float3 uR2c;

uniform float uVisible3;
uniform float2 uSlot3;
uniform float3 uPos3;
uniform float uScale3;
uniform float3 uR3a;
uniform float3 uR3b;
uniform float3 uR3c;

uniform float uVisible4;
uniform float2 uSlot4;
uniform float3 uPos4;
uniform float uScale4;
uniform float3 uR4a;
uniform float3 uR4b;
uniform float3 uR4c;

const float3 LIGHT_DIR = float3(-0.20, 0.24, 0.95); // steeper overhead for tight soft shadows
const float CORNER_R = 0.175;
const float PIP_OFFSET = 0.435;
const float PIP_OFFSET_6Y = 0.535;
const float PIP_DEPTH_RATIO = 0.62;

float3 toLocal(float3 v, float3 ra, float3 rb, float3 rc) {
  return float3(dot(ra, v), dot(rb, v), dot(rc, v));
}

float3 toWorld(float3 v, float3 ra, float3 rb, float3 rc) {
  // Inverse of orthonormal matrix is its transpose.
  return ra * v.x + rb * v.y + rc * v.z;
}

float sdRoundBox(float3 p) {
  float3 b = float3(1.0 - CORNER_R);
  float3 q = abs(p) - b;
  return length(max(q, 0.0)) + min(max(q.x, max(q.y, q.z)), 0.0) - CORNER_R;
}

// Minimum distance to the carved dimple sphere centers on the dominant face (1..6).
// Returns (dimpleSdf, pipRadius).
float2 pipField(float3 p) {
  float3 ap = abs(p);
  float minD = 10.0;
  float pr = 0.22;
  float2 uv = float2(0.0);
  float face = 0.0;
  float signAxis = 1.0;

  if (ap.z >= ap.x && ap.z >= ap.y) {
    if (p.z >= 0.0) {
      face = 1.0; uv = p.xy; signAxis = ap.z;
    } else {
      face = 6.0; uv = float2(-p.x, p.y); signAxis = ap.z;
    }
  } else if (ap.y >= ap.x) {
    if (p.y >= 0.0) {
      face = 2.0; uv = float2(p.x, -p.z); signAxis = ap.y;
    } else {
      face = 5.0; uv = float2(p.x, p.z); signAxis = ap.y;
    }
  } else {
    if (p.x >= 0.0) {
      face = 3.0; uv = float2(-p.z, p.y); signAxis = ap.x;
    } else {
      face = 4.0; uv = float2(p.z, p.y); signAxis = ap.x;
    }
  }

  float dz = signAxis - (1.0 + pr * PIP_DEPTH_RATIO);
  if (face == 1.0) {
    pr = 0.255;
    float dz1 = signAxis - (1.0 + pr * PIP_DEPTH_RATIO);
    minD = length(float3(uv, dz1)) - pr;
  } else if (face == 2.0) {
    float d0 = length(float3(uv - float2(-PIP_OFFSET, PIP_OFFSET), dz)) - pr;
    float d1 = length(float3(uv - float2(PIP_OFFSET, -PIP_OFFSET), dz)) - pr;
    minD = min(d0, d1);
  } else if (face == 3.0) {
    float d0 = length(float3(uv - float2(-PIP_OFFSET, PIP_OFFSET), dz)) - pr;
    float d1 = length(float3(uv, dz)) - pr;
    float d2 = length(float3(uv - float2(PIP_OFFSET, -PIP_OFFSET), dz)) - pr;
    minD = min(d0, min(d1, d2));
  } else if (face == 4.0) {
    float2 q = abs(uv) - float2(PIP_OFFSET, PIP_OFFSET);
    minD = length(float3(q, dz)) - pr;
  } else if (face == 5.0) {
    float2 q = abs(uv) - float2(PIP_OFFSET, PIP_OFFSET);
    float dCorners = length(float3(q, dz)) - pr;
    float dMid = length(float3(uv, dz)) - pr;
    minD = min(dCorners, dMid);
  } else {
    // Face 6: 2 columns x 3 rows using symmetry; slightly tighter Y radius for crisp row gaps.
    float pr6 = 0.205;
    float dz6 = signAxis - (1.0 + pr6 * PIP_DEPTH_RATIO);
    float ax = abs(uv.x) - PIP_OFFSET;
    float ay = abs(uv.y) - PIP_OFFSET_6Y;
    float dOuter = length(float3(ax, ay, dz6)) - pr6;
    float dMid = length(float3(ax, uv.y, dz6)) - pr6;
    minD = min(dOuter, dMid);
    pr = pr6;
  }

  return float2(minD, pr);
}

// Tight smooth maximum for crisp carved dimple lips without fuzzy outer halos.
float smax(float a, float b, float k) {
  float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
  return mix(a, b, h) + k * h * (1.0 - h);
}

float sdDie(float3 p) {
  float box = sdRoundBox(p);
  if (box > 0.20) return box;
  float2 pf = pipField(p);
  return smax(box, -pf.x, 0.008);
}

float3 calcNormal(float3 p) {
  const float e = 0.0028;
  return normalize(
    float3(e, -e, -e) * sdDie(p + float3(e, -e, -e)) +
    float3(-e, -e, e) * sdDie(p + float3(-e, -e, e)) +
    float3(-e, e, -e) * sdDie(p + float3(-e, e, -e)) +
    float3(e, e, e) * sdDie(p + float3(e, e, e))
  );
}

float hash21(float2 p) {
  p = fract(p * float2(123.34, 456.21));
  p += dot(p, p + 45.32);
  return fract(p.x * p.y);
}

// Evaluates tight, soft shadow darkness on the felt/tray plane z = 0 for a single die.
float evalShadow(
  float2 fragCoord,
  float2 slot,
  float3 pos,
  float dieScale,
  float3 ra,
  float3 rb,
  float3 rc
) {
  float2 pNorm = float2(fragCoord.x - slot.x, -(fragCoord.y - slot.y)) / uDieHalfPx;
  float3 center = float3(pos.x, pos.y, pos.z + dieScale);
  // Cast point slightly offset along inverse light direction onto z=0 plane.
  float3 shadowTarget = center - LIGHT_DIR * (center.z / LIGHT_DIR.z);
  float dxy = length(pNorm - shadowTarget.xy);
  if (dxy > dieScale * 1.95 + pos.z * 0.45) return 0.0;

  // Short soft-shadow ray from tray surface point toward overhead light source.
  float3 ro = float3(pNorm.x, pNorm.y, 0.01);
  float3 rd = LIGHT_DIR;
  float t = 0.0;
  float minSoft = 1.0;
  float k = mix(4.0, 2.0, clamp(pos.z * 0.65, 0.0, 1.0));
  for (int i = 0; i < 10; i++) {
    float3 wp = ro + rd * t;
    float3 lp = toLocal(wp - center, ra, rb, rc) / dieScale;
    float d = sdRoundBox(lp) * dieScale;
    if (d < 0.002) {
      minSoft = 0.0;
      break;
    }
    minSoft = min(minSoft, k * d / max(t, 0.16));
    t += clamp(d, 0.08, 0.45);
    if (t > 2.4) break;
  }
  float occ = 1.0 - clamp(minSoft, 0.0, 1.0);
  float radialFade = 1.0 - smoothstep(dieScale * 1.15, dieScale * 1.85 + pos.z * 0.4, dxy);
  float heightFade = 1.0 / (1.0 + pos.z * 0.55);
  return occ * radialFade * heightFade * 0.30;
}

// Ray-marches a single die with its own PerDie centered perspective camera.
// Returns (hitRgb, alpha) and writes hit distance `outT` so overlapping dice depth-sort cleanly.
float4 evalDie(
  float2 fragCoord,
  float2 slot,
  float3 pos,
  float dieScale,
  float3 ra,
  float3 rb,
  float3 rc,
  out float outT
) {
  outT = 1e5;
  float2 pNorm = float2(fragCoord.x - slot.x, -(fragCoord.y - slot.y)) / uDieHalfPx;
  float3 ro = float3(0.0, 0.0, uCamZ);
  // Projection plane sits at z = 2.0 (resting die top face) for exact 1:1 pixel slot sizing.
  float3 rd = normalize(float3(pNorm.x, pNorm.y, 2.0 - uCamZ));
  float3 center = float3(pos.x, pos.y, pos.z + dieScale);

  // Fast bounding-sphere early exit so empty felt pixels skip ray-marching completely.
  float3 oc = ro - center;
  float b = dot(oc, rd);
  float rBound = 1.80 * dieScale;
  float c = dot(oc, oc) - rBound * rBound;
  float disc = b * b - c;
  if (disc < 0.0) return float4(0.0);

  float sqrtDisc = sqrt(disc);
  float tMin = max(0.0, -b - sqrtDisc);
  float tMax = -b + sqrtDisc;
  if (tMax < 0.0) return float4(0.0);

  float t = tMin;
  float closestD = 1e5;
  float closestT = tMin;
  bool hit = false;

  for (int i = 0; i < 34; i++) {
    float3 wp = ro + rd * t;
    float3 lp = toLocal(wp - center, ra, rb, rc) / dieScale;
    float d = sdDie(lp) * dieScale;
    if (d < closestD) {
      closestD = d;
      closestT = t;
    }
    if (d < 0.0025) {
      hit = true;
      break;
    }
    t += d;
    if (t > tMax) break;
  }

  float pixelWorld = max(0.008, (closestT / uCamZ) * (1.8 / uDieHalfPx));
  float coverage = hit ? 1.0 : (1.0 - smoothstep(0.0, pixelWorld * 1.4, closestD));
  if (coverage < 0.01) return float4(0.0);

  float shadeT = hit ? t : closestT;
  float3 hitW = ro + rd * shadeT;
  float3 hitL = toLocal(hitW - center, ra, rb, rc) / dieScale;
  float3 nL = calcNormal(hitL);
  float3 nW = normalize(toWorld(nL, ra, rb, rc));
  float3 viewDir = -rd;

  float2 pf = pipField(hitL);
  // Razor-crisp ~1 px screen-space anti-aliased ink edge strictly inside the carved dimple.
  float pipEdge = max(0.008, 1.35 / uDieHalfPx);
  float pipMask = 1.0 - smoothstep(-pipEdge * 0.45, pipEdge * 0.55, pf.x);
  // Confine ambient occlusion strictly inside the dimple so zero grey halo bleeds onto ivory.
  float dimpleAo = mix(0.86, 1.0, smoothstep(-0.04, 0.0, pf.x));

  // Subtle bone micro-grain for Matte mode.
  float grain = (hash21(floor(hitL.xy * 42.0 + hitL.z * 19.0)) - 0.5) * 0.028;

  // Calmer, warmer ivory in Dark mode so dice don't glare pure white against dark slate trays.
  float3 lightGlossy = float3(0.985, 0.962, 0.916);
  float3 darkGlossy = float3(0.84, 0.808, 0.748);
  float3 lightMatte = float3(0.945, 0.912, 0.852) + float3(grain);
  float3 darkMatte = float3(0.79, 0.758, 0.698) + float3(grain);
  float3 ivoryBase =
    mix(mix(lightGlossy, darkGlossy, uDarkMode), mix(lightMatte, darkMatte, uDarkMode), uFinish);

  // True deep near-black charcoal ink inside pips (stays genuinely dark after display encoding).
  float3 pipColor = mix(float3(0.008, 0.008, 0.012), float3(0.014, 0.014, 0.020), uFinish);

  // Directional lighting with neutral ambient fill.
  float ndotl = max(dot(nW, LIGHT_DIR), 0.0);
  float3 halfVec = normalize(LIGHT_DIR + viewDir);
  float ndoth = max(dot(nW, halfVec), 0.0);
  float ndotv = max(dot(nW, viewDir), 0.0);

  // Soft wrap diffuse keeps ivory bevels creamy instead of harsh black.
  float wrapDiff = clamp((dot(nW, LIGHT_DIR) + 0.28) / 1.28, 0.0, 1.0);
  float ambient = mix(0.36, 0.30, uDarkMode) + 0.08 * max(nW.z, 0.0);

  // Glossy vs Matte specular response (fully suppressed inside pip ink so dots never wash out).
  float specTightPow = mix(64.0, 14.0, uFinish);
  float specTightAmp = mix(0.50, 0.10, uFinish) * mix(1.0, 0.78, uDarkMode);
  float specBroad = pow(ndoth, 12.0) * mix(0.12, 0.04, uFinish) * mix(1.0, 0.78, uDarkMode);
  float spec = (pow(ndoth, specTightPow) * specTightAmp + specBroad) * (1.0 - pipMask);

  // Subtle rim Fresnel sheen along rounded corners (suppressed inside pips).
  float fresnel =
    pow(1.0 - ndotv, 3.6) * mix(0.15, 0.05, uFinish) * mix(1.0, 0.72, uDarkMode) * (1.0 - pipMask);

  float3 ivoryLit =
    ivoryBase * ((ambient + 0.62 * wrapDiff) * dimpleAo) +
    float3(1.0, 0.99, 0.97) * (spec + fresnel);

  // Keep the pip center deepest/darkest near-black instead of lighting the floor into a pale grey
  // "donut"; subtle concave rim shading stays dark while still reading slightly sculpted.
  float depthShade = mix(0.95, 0.42, clamp(ndotl, 0.0, 1.0));
  float3 pipLit = pipColor * depthShade;
  float3 color = mix(ivoryLit, pipLit, pipMask);

  // CrispRim: warm taupe-stone contour darkening along outer bevel for clean separation on light
  // and dark DynamicSurface trays.
  float rimFactor = smoothstep(0.0, 0.30, ndotv);
  float3 rimTint = float3(0.62, 0.58, 0.52);
  color = mix(color * rimTint, color, mix(0.28, 1.0, rimFactor));

  // Gentle highlight knee roll-off so specular highlights stay creamy instead of flat-clipping.
  float3 knee = float3(0.82);
  float3 over = max(color - knee, float3(0.0));
  color = min(color, knee) + over / (float3(1.0) + over * 2.6);

  outT = shadeT;
  return float4(clamp(color, 0.0, 1.0), coverage);
}

half4 main(float2 fragCoord) {
  float shadow = 0.0;
  if (uVisible0 > 0.5) shadow = max(shadow, evalShadow(fragCoord, uSlot0, uPos0, uScale0, uR0a, uR0b, uR0c));
  if (uVisible1 > 0.5) shadow = max(shadow, evalShadow(fragCoord, uSlot1, uPos1, uScale1, uR1a, uR1b, uR1c));
  if (uVisible2 > 0.5) shadow = max(shadow, evalShadow(fragCoord, uSlot2, uPos2, uScale2, uR2a, uR2b, uR2c));
  if (uVisible3 > 0.5) shadow = max(shadow, evalShadow(fragCoord, uSlot3, uPos3, uScale3, uR3a, uR3b, uR3c));
  if (uVisible4 > 0.5) shadow = max(shadow, evalShadow(fragCoord, uSlot4, uPos4, uScale4, uR4a, uR4b, uR4c));

  float bestT = 1e5;
  float3 bestRgb = float3(0.0);
  float bestA = 0.0;
  float t;
  float4 dieSample;

  if (uVisible0 > 0.5) {
    dieSample = evalDie(fragCoord, uSlot0, uPos0, uScale0, uR0a, uR0b, uR0c, t);
    if (dieSample.a > 0.01 && t < bestT) { bestT = t; bestRgb = dieSample.rgb; bestA = dieSample.a; }
  }
  if (uVisible1 > 0.5) {
    dieSample = evalDie(fragCoord, uSlot1, uPos1, uScale1, uR1a, uR1b, uR1c, t);
    if (dieSample.a > 0.01 && t < bestT) { bestT = t; bestRgb = dieSample.rgb; bestA = dieSample.a; }
  }
  if (uVisible2 > 0.5) {
    dieSample = evalDie(fragCoord, uSlot2, uPos2, uScale2, uR2a, uR2b, uR2c, t);
    if (dieSample.a > 0.01 && t < bestT) { bestT = t; bestRgb = dieSample.rgb; bestA = dieSample.a; }
  }
  if (uVisible3 > 0.5) {
    dieSample = evalDie(fragCoord, uSlot3, uPos3, uScale3, uR3a, uR3b, uR3c, t);
    if (dieSample.a > 0.01 && t < bestT) { bestT = t; bestRgb = dieSample.rgb; bestA = dieSample.a; }
  }
  if (uVisible4 > 0.5) {
    dieSample = evalDie(fragCoord, uSlot4, uPos4, uScale4, uR4a, uR4b, uR4c, t);
    if (dieSample.a > 0.01 && t < bestT) { bestT = t; bestRgb = dieSample.rgb; bestA = dieSample.a; }
  }

  // Composite die over soft theme-tinted shadow (premultiplied alpha output).
  float outA = bestA + shadow * (1.0 - bestA);
  float3 premulRgb = bestRgb * bestA + uShadowColor * shadow * (1.0 - bestA);
  return half4(premulRgb, outA);
}
"""

internal class DiceTrayShaderController {
  val shader: RuntimeShader = RuntimeShader(AGSL_DICE_SHADER_SRC)
  private val rotRows = FloatArray(9)

  init {
    shader.setFloatUniform("uCamZ", 9.0f)
    shader.setFloatUniform("uDieHalfPx", 60f)
    shader.setFloatUniform("uFinish", 0f)
    shader.setFloatUniform("uDarkMode", 0f)
    shader.setFloatUniform("uShadowColor", 0.08f, 0.10f, 0.14f)
    for (i in 0..4) {
      setDieHidden(i)
    }
  }

  fun setDieHalfPx(dieHalfPx: Float) {
    shader.setFloatUniform("uDieHalfPx", dieHalfPx.coerceAtLeast(1f))
  }

  fun setCameraZ(camZ: Float) {
    shader.setFloatUniform("uCamZ", camZ.coerceAtLeast(4f))
  }

  fun setFinish(finish: DieFinish) {
    shader.setFloatUniform("uFinish", if (finish == DieFinish.MATTE) 1f else 0f)
  }

  fun setDarkMode(isDark: Boolean) {
    shader.setFloatUniform("uDarkMode", if (isDark) 1f else 0f)
  }

  fun setShadowColor(r: Float, g: Float, b: Float) {
    shader.setFloatUniform(
      "uShadowColor",
      r.coerceIn(0f, 1f),
      g.coerceIn(0f, 1f),
      b.coerceIn(0f, 1f),
    )
  }

  fun setDieHidden(index: Int) {
    when (index) {
      0 -> shader.setFloatUniform("uVisible0", 0f)
      1 -> shader.setFloatUniform("uVisible1", 0f)
      2 -> shader.setFloatUniform("uVisible2", 0f)
      3 -> shader.setFloatUniform("uVisible3", 0f)
      4 -> shader.setFloatUniform("uVisible4", 0f)
    }
  }

  fun updateDie(
    index: Int,
    slotX: Float,
    slotY: Float,
    pose: DiePose,
    scale: Float,
  ) {
    pose.rotation.writeInverseRowsInto(rotRows, 0)
    when (index) {
      0 -> {
        shader.setFloatUniform("uVisible0", 1f)
        shader.setFloatUniform("uSlot0", slotX, slotY)
        shader.setFloatUniform("uPos0", pose.offsetXNorm, pose.offsetYNorm, pose.heightNorm)
        shader.setFloatUniform("uScale0", scale)
        shader.setFloatUniform("uR0a", rotRows[0], rotRows[1], rotRows[2])
        shader.setFloatUniform("uR0b", rotRows[3], rotRows[4], rotRows[5])
        shader.setFloatUniform("uR0c", rotRows[6], rotRows[7], rotRows[8])
      }
      1 -> {
        shader.setFloatUniform("uVisible1", 1f)
        shader.setFloatUniform("uSlot1", slotX, slotY)
        shader.setFloatUniform("uPos1", pose.offsetXNorm, pose.offsetYNorm, pose.heightNorm)
        shader.setFloatUniform("uScale1", scale)
        shader.setFloatUniform("uR1a", rotRows[0], rotRows[1], rotRows[2])
        shader.setFloatUniform("uR1b", rotRows[3], rotRows[4], rotRows[5])
        shader.setFloatUniform("uR1c", rotRows[6], rotRows[7], rotRows[8])
      }
      2 -> {
        shader.setFloatUniform("uVisible2", 1f)
        shader.setFloatUniform("uSlot2", slotX, slotY)
        shader.setFloatUniform("uPos2", pose.offsetXNorm, pose.offsetYNorm, pose.heightNorm)
        shader.setFloatUniform("uScale2", scale)
        shader.setFloatUniform("uR2a", rotRows[0], rotRows[1], rotRows[2])
        shader.setFloatUniform("uR2b", rotRows[3], rotRows[4], rotRows[5])
        shader.setFloatUniform("uR2c", rotRows[6], rotRows[7], rotRows[8])
      }
      3 -> {
        shader.setFloatUniform("uVisible3", 1f)
        shader.setFloatUniform("uSlot3", slotX, slotY)
        shader.setFloatUniform("uPos3", pose.offsetXNorm, pose.offsetYNorm, pose.heightNorm)
        shader.setFloatUniform("uScale3", scale)
        shader.setFloatUniform("uR3a", rotRows[0], rotRows[1], rotRows[2])
        shader.setFloatUniform("uR3b", rotRows[3], rotRows[4], rotRows[5])
        shader.setFloatUniform("uR3c", rotRows[6], rotRows[7], rotRows[8])
      }
      4 -> {
        shader.setFloatUniform("uVisible4", 1f)
        shader.setFloatUniform("uSlot4", slotX, slotY)
        shader.setFloatUniform("uPos4", pose.offsetXNorm, pose.offsetYNorm, pose.heightNorm)
        shader.setFloatUniform("uScale4", scale)
        shader.setFloatUniform("uR4a", rotRows[0], rotRows[1], rotRows[2])
        shader.setFloatUniform("uR4b", rotRows[3], rotRows[4], rotRows[5])
        shader.setFloatUniform("uR4c", rotRows[6], rotRows[7], rotRows[8])
      }
    }
  }
}
