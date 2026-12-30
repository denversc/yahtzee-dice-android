package com.yahtzeedice.app.ui.dice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** Unit quaternion representing a 3D orientation (x, y, z, w). */
data class Quat(
  val x: Float,
  val y: Float,
  val z: Float,
  val w: Float,
) {
  fun normalized(): Quat {
    val mag = hypot(hypot(x, y), hypot(z, w))
    if (mag < 1e-6f) return IDENTITY
    return Quat(x / mag, y / mag, z / mag, w / mag)
  }

  operator fun times(b: Quat): Quat =
    Quat(
      x = w * b.x + x * b.w + y * b.z - z * b.y,
      y = w * b.y - x * b.z + y * b.w + z * b.x,
      z = w * b.z + x * b.y - y * b.x + z * b.w,
      w = w * b.w - x * b.x - y * b.y - z * b.z,
    )

  fun rotateVec(vx: Float, vy: Float, vz: Float): FloatArray {
    val tx = 2f * (y * vz - z * vy)
    val ty = 2f * (z * vx - x * vz)
    val tz = 2f * (x * vy - y * vx)
    return floatArrayOf(
      vx + w * tx + (y * tz - z * ty),
      vy + w * ty + (z * tx - x * tz),
      vz + w * tz + (x * ty - y * tx),
    )
  }

  /**
   * Writes the 3x3 rotation matrix rows of the **conjugate** (inverse) rotation into [out] starting
   * at [offset] (9 floats: row0.xyz, row1.xyz, row2.xyz). Multiplying a world-space vector by these
   * rows transforms it straight into the die's local SDF coordinate frame.
   */
  fun writeInverseRowsInto(out: FloatArray, offset: Int) {
    val qx = -x
    val qy = -y
    val qz = -z
    val qw = w
    val xx = qx * qx
    val yy = qy * qy
    val zz = qz * qz
    val xy = qx * qy
    val xz = qx * qz
    val yz = qy * qz
    val wx = qw * qx
    val wy = qw * qy
    val wz = qw * qz

    // Row 0
    out[offset + 0] = 1f - 2f * (yy + zz)
    out[offset + 1] = 2f * (xy - wz)
    out[offset + 2] = 2f * (xz + wy)
    // Row 1
    out[offset + 3] = 2f * (xy + wz)
    out[offset + 4] = 1f - 2f * (xx + zz)
    out[offset + 5] = 2f * (yz - wx)
    // Row 2
    out[offset + 6] = 2f * (xz - wy)
    out[offset + 7] = 2f * (yz + wx)
    out[offset + 8] = 1f - 2f * (xx + yy)
  }

  companion object {
    val IDENTITY = Quat(0f, 0f, 0f, 1f)
    private const val SQRT1_2 = 0.70710677f

    fun fromAxisAngle(ax: Float, ay: Float, az: Float, angleRad: Float): Quat {
      val len = hypot(hypot(ax, ay), az)
      if (len < 1e-6f) return IDENTITY
      return fromUnitAxisAngle(ax / len, ay / len, az / len, angleRad)
    }

    /** Fast axis-angle quaternion for a pre-normalized unit axis `(ux, uy, uz)`. */
    internal fun fromUnitAxisAngle(ux: Float, uy: Float, uz: Float, angleRad: Float): Quat {
      val half = angleRad * 0.5f
      val s = sin(half)
      return Quat(ux * s, uy * s, uz * s, cos(half))
    }

    /**
     * Exact orientation placing [face] (1..6) facing +Z (straight toward the viewer). Matches the
     * standard western die layout inside the AGSL shader where opposite faces sum to 7: +Z=1, -Z=6,
     * +Y=2, -Y=5, +X=3, -X=4.
     */
    fun targetForFace(face: Int, yawRad: Float = 0f): Quat {
      val base =
        when (face) {
          1 -> IDENTITY
          6 -> Quat(0f, 1f, 0f, 0f)
          2 -> Quat(SQRT1_2, 0f, 0f, SQRT1_2)
          5 -> Quat(-SQRT1_2, 0f, 0f, SQRT1_2)
          3 -> Quat(0f, -SQRT1_2, 0f, SQRT1_2)
          4 -> Quat(0f, SQRT1_2, 0f, SQRT1_2)
          else -> throw IllegalArgumentException("Die face must be in 1..6, got $face")
        }
      if (yawRad == 0f) return base
      return (fromUnitAxisAngle(0f, 0f, 1f, yawRad) * base).normalized()
    }

    /** Local outward normal vector for [face] (1..6) matching [targetForFace]. */
    fun faceNormal(face: Int): FloatArray =
      when (face) {
        1 -> floatArrayOf(0f, 0f, 1f)
        6 -> floatArrayOf(0f, 0f, -1f)
        2 -> floatArrayOf(0f, 1f, 0f)
        5 -> floatArrayOf(0f, -1f, 0f)
        3 -> floatArrayOf(1f, 0f, 0f)
        4 -> floatArrayOf(-1f, 0f, 0f)
        else -> throw IllegalArgumentException("Die face must be in 1..6, got $face")
      }
  }
}

data class DiePose(
  val offsetXNorm: Float = 0f, // in dieHalf units relative to slot center
  val offsetYNorm: Float = 0f, // +Y is up in world space
  val heightNorm: Float = 0f, // height above felt plane in dieHalf units
  val rotation: Quat = Quat.IDENTITY,
)

/**
 * Pre-solved vertical bounce + decelerating quaternion tumble for a single `InPlace` die roll.
 * Because orientation is evaluated continuously backward from [targetRotation] with a strictly
 * non-decreasing angular progress curve, there is zero mid-air "magnet" twist or sudden braking.
 */
class DieRollTrajectory
private constructor(
  private val targetRotation: Quat,
  private val delaySec: Float,
  private val totalDurationSec: Float,
  private val airDurationSec: Float,
  private val rockDurationSec: Float,
  private val axis1X: Float,
  private val axis1Y: Float,
  private val axis1Z: Float,
  private val axis2X: Float,
  private val axis2Y: Float,
  private val axis2Z: Float,
  private val totalAngle1: Float,
  private val totalAngle2: Float,
  private val rockAmplitudeRad: Float,
  private val driftAmpX: Float,
  private val driftAmpY: Float,
) {
  val finishTimeSec: Float
    get() = delaySec + totalDurationSec

  fun evaluate(elapsedSec: Float): DiePose {
    if (totalDurationSec <= 0f) {
      return DiePose(rotation = targetRotation)
    }
    val t = elapsedSec - delaySec
    if (t >= totalDurationSec) {
      return DiePose(rotation = targetRotation)
    }
    if (t <= 0f) {
      return evaluateAtLocalTime(0f)
    }
    return evaluateAtLocalTime(t)
  }

  private fun evaluateAtLocalTime(t: Float): DiePose {
    // 1. Parabolic bounce arcs above felt plane.
    var z = 0f
    if (t < airDurationSec) {
      val airProgress = t / airDurationSec
      for (i in ARC_FRAC_STARTS.indices) {
        val start = ARC_FRAC_STARTS[i]
        val dur = ARC_FRAC_DURATIONS[i]
        if (airProgress <= start + dur) {
          val u = ((airProgress - start) / dur).coerceIn(0f, 1f)
          z = 4f * u * (1f - u) * ARC_PEAKS[i]
          break
        }
      }
    }

    // 2. Subtle horizontal micro-drift peaking mid-air and tapering cleanly to 0 at touchdown.
    val airFrac = (t / max(0.001f, airDurationSec)).coerceIn(0f, 1f)
    val driftEnv = sin(airFrac * PI.toFloat()) * (1f - t / totalDurationSec)
    val dx = driftAmpX * driftEnv
    val dy = driftAmpY * driftEnv

    // 3. Continuous decelerating quaternion tumble converging exactly to targetRotation.
    val u = sampleAngularProgress(t)
    val rem = 1f - u
    val q1 = Quat.fromUnitAxisAngle(axis1X, axis1Y, axis1Z, -rem * totalAngle1)
    val q2 =
      Quat.fromUnitAxisAngle(
        axis2X,
        axis2Y,
        axis2Z,
        -rem.toDouble().pow(1.75).toFloat() * totalAngle2,
      )
    var q = q2 * (q1 * targetRotation)

    // 4. Short damped final rock on felt after last touchdown.
    if (t >= airDurationSec && rockDurationSec > 0.001f) {
      val rt = ((t - airDurationSec) / rockDurationSec).coerceIn(0f, 1f)
      val rockAngle = rockAmplitudeRad * exp(-rt * 4.2f) * sin(rt * PI.toFloat() * 2.1f)
      q = Quat.fromUnitAxisAngle(axis1X, axis1Y, axis1Z, rockAngle) * q
    }

    return DiePose(offsetXNorm = dx, offsetYNorm = dy, heightNorm = z, rotation = q)
  }

  private fun sampleAngularProgress(t: Float): Float {
    if (t <= 0f) return 0f
    if (t >= airDurationSec) return 1f
    val f = (t / airDurationSec) * (ANGULAR_PROGRESS_LUT.size - 1)
    val idx = f.toInt().coerceIn(0, ANGULAR_PROGRESS_LUT.size - 1)
    val next = min(ANGULAR_PROGRESS_LUT.size - 1, idx + 1)
    val frac = f - idx
    return ANGULAR_PROGRESS_LUT[idx] +
      (ANGULAR_PROGRESS_LUT[next] - ANGULAR_PROGRESS_LUT[idx]) * frac
  }

  companion object {
    const val BASE_DURATION_SEC = 0.40f
    const val STAGGER_WINDOW_SEC = 0.35f
    private const val ROCK_FRACTION = 0.14f
    private const val ANGULAR_SAMPLES = 80

    private val ARC_FRAC_STARTS: FloatArray
    private val ARC_FRAC_DURATIONS: FloatArray
    private val ARC_PEAKS = floatArrayOf(1.12f, 0.34f, 0.095f)
    private val ANGULAR_PROGRESS_LUT: FloatArray

    init {
      val weights = floatArrayOf(1.0f, 0.46f, 0.22f)
      val wSum = weights[0] + weights[1] + weights[2]
      val f0 = weights[0] / wSum
      val f1 = weights[1] / wSum
      val f2 = weights[2] / wSum

      ARC_FRAC_STARTS = floatArrayOf(0f, f0, f0 + f1)
      ARC_FRAC_DURATIONS = floatArrayOf(f0, f1, f2)

      val lut = FloatArray(ANGULAR_SAMPLES + 1)
      val du = 1f / ANGULAR_SAMPLES
      val speeds = floatArrayOf(1.0f, 0.50f, 0.24f)
      val imp0 = f0
      val imp1 = f0 + f1
      var acc = 0f
      for (i in 1..ANGULAR_SAMPLES) {
        val sampleU = (i - 0.5f) * du
        val speed =
          when {
            sampleU < imp0 -> speeds[0] * (1f - 0.14f * (sampleU / f0))
            sampleU < imp1 -> speeds[1] * (1f - 0.22f * ((sampleU - imp0) / f1))
            else -> {
              val frac = ((sampleU - imp1) / f2).coerceIn(0f, 1f)
              speeds[2] * (1f - frac).toDouble().pow(1.35).toFloat()
            }
          }
        acc += speed * du
        lut[i] = acc
      }
      val invAcc = if (acc > 1e-6f) 1f / acc else 1f
      for (i in 1..ANGULAR_SAMPLES) {
        lut[i] = lut[i] * invAcc
      }
      ANGULAR_PROGRESS_LUT = lut
    }

    fun create(
      targetFace: Int,
      delaySec: Float,
      totalDurationSec: Float,
      rng: Random,
    ): DieRollTrajectory {
      require(totalDurationSec.isFinite() && totalDurationSec >= 0f) {
        "totalDurationSec must be finite and non-negative, got $totalDurationSec"
      }
      val targetRotation = Quat.targetForFace(targetFace)
      val airTotal = totalDurationSec * (1f - ROCK_FRACTION)
      val rockDur = totalDurationSec - airTotal

      val ax1X = rng.nextFloat() * 1.4f - 0.7f
      val ax1Y = rng.nextFloat() * 1.4f - 0.7f
      val ax1Z = (rng.nextFloat() - 0.5f) * 0.4f
      val rawAx1X = if (hypot(ax1X, ax1Y) < 0.35f) 0.85f else ax1X
      val rawAx1Y = ax1Y
      val rawAx1Z = ax1Z
      val len1 = hypot(hypot(rawAx1X, rawAx1Y), rawAx1Z)

      val rawAx2X = -rawAx1Y
      val rawAx2Y = rawAx1X
      val rawAx2Z = 0.3f
      val len2 = hypot(hypot(rawAx2X, rawAx2Y), rawAx2Z)

      val fullTurns = 2 + rng.nextInt(2) // 2 or 3 full revolutions
      val dir = if (rng.nextBoolean()) 1f else -1f
      val totalAngle1 = fullTurns * (PI.toFloat() * 2f) * dir
      val totalAngle2 =
        (0.45f + rng.nextFloat() * 0.65f) * PI.toFloat() * (if (rng.nextBoolean()) 1f else -1f)
      val rockAmp = (0.08f + rng.nextFloat() * 0.055f) * dir

      return DieRollTrajectory(
        targetRotation = targetRotation,
        delaySec = delaySec,
        totalDurationSec = totalDurationSec,
        airDurationSec = airTotal,
        rockDurationSec = rockDur,
        axis1X = rawAx1X / len1,
        axis1Y = rawAx1Y / len1,
        axis1Z = rawAx1Z / len1,
        axis2X = rawAx2X / len2,
        axis2Y = rawAx2Y / len2,
        axis2Z = rawAx2Z / len2,
        totalAngle1 = totalAngle1,
        totalAngle2 = totalAngle2,
        rockAmplitudeRad = rockAmp,
        driftAmpX = (rng.nextFloat() - 0.5f) * 0.24f,
        driftAmpY = (rng.nextFloat() - 0.5f) * 0.16f,
      )
    }

    /** Builds a synchronized Crisp roll plan (~0.40–0.78 s) staggered across a ~0.35 s window. */
    fun createTrayPlan(
      diceValues: List<Int>,
      held: List<Boolean>,
      rollSequence: Int,
    ): List<DieRollTrajectory?> {
      val rng = Random(rollSequence * 7919 + diceValues.hashCode() * 31)
      val baseOffsets = floatArrayOf(0.0f, 0.085f, 0.175f, 0.26f, 0.34f)
      // Fisher-Yates shuffle so dice do not settle strictly left-to-right.
      for (i in baseOffsets.lastIndex downTo 1) {
        val j = rng.nextInt(i + 1)
        val tmp = baseOffsets[i]
        baseOffsets[i] = baseOffsets[j]
        baseOffsets[j] = tmp
      }
      return List(diceValues.size) { index ->
        if (held.getOrElse(index) { false }) {
          null
        } else {
          val offset =
            (baseOffsets[index % baseOffsets.size] + (rng.nextFloat() - 0.5f) * 0.015f).coerceIn(
              0f,
              STAGGER_WINDOW_SEC,
            )
          val delay = index * 0.006f + rng.nextFloat() * 0.006f
          val duration = BASE_DURATION_SEC + offset
          create(
            targetFace = diceValues[index],
            delaySec = delay,
            totalDurationSec = duration,
            rng = rng,
          )
        }
      }
    }
  }
}
