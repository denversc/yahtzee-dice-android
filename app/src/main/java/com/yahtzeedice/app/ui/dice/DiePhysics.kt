package com.yahtzeedice.app.ui.dice

import kotlin.math.PI
import kotlin.math.acos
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

  fun conjugate(): Quat = Quat(-x, -y, -z, w)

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
      val half = angleRad * 0.5f
      val s = sin(half) / len
      return Quat(ax * s, ay * s, az * s, cos(half)).normalized()
    }

    fun slerp(a: Quat, b: Quat, rawT: Float): Quat {
      val t = rawT.coerceIn(0f, 1f)
      var bx = b.x
      var by = b.y
      var bz = b.z
      var bw = b.w
      var dot = a.x * bx + a.y * by + a.z * bz + a.w * bw
      if (dot < 0f) {
        dot = -dot
        bx = -bx
        by = -by
        bz = -bz
        bw = -bw
      }
      if (dot > 0.9995f) {
        return Quat(
            a.x + (bx - a.x) * t,
            a.y + (by - a.y) * t,
            a.z + (bz - a.z) * t,
            a.w + (bw - a.w) * t,
          )
          .normalized()
      }
      val theta0 = acos(dot.coerceIn(-1f, 1f))
      val sin0 = sin(theta0)
      val s0 = sin((1f - t) * theta0) / sin0
      val s1 = sin(t * theta0) / sin0
      return Quat(
        a.x * s0 + bx * s1,
        a.y * s0 + by * s1,
        a.z * s0 + bz * s1,
        a.w * s0 + bw * s1,
      )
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
          else -> IDENTITY
        }
      if (yawRad == 0f) return base
      return (fromAxisAngle(0f, 0f, 1f, yawRad) * base).normalized()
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
        else -> floatArrayOf(0f, 0f, 1f)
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
class DieRollTrajectory(
  val targetFace: Int,
  val targetRotation: Quat,
  val delaySec: Float,
  val totalDurationSec: Float,
  val airDurationSec: Float,
  val rockDurationSec: Float,
  private val arcStarts: FloatArray,
  private val arcDurations: FloatArray,
  private val arcPeaks: FloatArray,
  private val angularTable: FloatArray,
  private val axis1: FloatArray,
  private val axis2: FloatArray,
  private val totalAngle1: Float,
  private val totalAngle2: Float,
  private val rockAmplitudeRad: Float,
  private val driftAmpX: Float,
  private val driftAmpY: Float,
) {
  val finishTimeSec: Float
    get() = delaySec + totalDurationSec

  fun evaluate(elapsedSec: Float): DiePose {
    val t = elapsedSec - delaySec
    if (t <= 0f) {
      return evaluateAtLocalTime(0f)
    }
    if (t >= totalDurationSec) {
      return DiePose(rotation = targetRotation)
    }
    return evaluateAtLocalTime(t)
  }

  private fun evaluateAtLocalTime(t: Float): DiePose {
    // 1. Parabolic bounce arcs above felt plane.
    var z = 0f
    if (t < airDurationSec) {
      for (i in arcStarts.indices) {
        val start = arcStarts[i]
        val dur = arcDurations[i]
        if (t <= start + dur) {
          val u = ((t - start) / dur).coerceIn(0f, 1f)
          z = 4f * u * (1f - u) * arcPeaks[i]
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
    val q1 = Quat.fromAxisAngle(axis1[0], axis1[1], axis1[2], -rem * totalAngle1)
    val q2 =
      Quat.fromAxisAngle(
        axis2[0],
        axis2[1],
        axis2[2],
        -rem.toDouble().pow(1.75).toFloat() * totalAngle2,
      )
    var q = (q2 * (q1 * targetRotation)).normalized()

    // 4. Short damped final rock on felt after last touchdown.
    if (t >= airDurationSec && rockDurationSec > 0.001f) {
      val rt = ((t - airDurationSec) / rockDurationSec).coerceIn(0f, 1f)
      val rockAngle = rockAmplitudeRad * exp(-rt * 4.2f) * sin(rt * PI.toFloat() * 2.1f)
      q = (Quat.fromAxisAngle(axis1[0], axis1[1], axis1[2], rockAngle) * q).normalized()
    }

    return DiePose(offsetXNorm = dx, offsetYNorm = dy, heightNorm = z, rotation = q)
  }

  private fun sampleAngularProgress(t: Float): Float {
    if (t <= 0f) return 0f
    if (t >= airDurationSec) return 1f
    val f = (t / airDurationSec) * (angularTable.size - 1)
    val idx = f.toInt().coerceIn(0, angularTable.size - 1)
    val next = min(angularTable.size - 1, idx + 1)
    val frac = f - idx
    return angularTable[idx] + (angularTable[next] - angularTable[idx]) * frac
  }

  companion object {
    const val BASE_DURATION_SEC = 0.40f
    const val STAGGER_WINDOW_SEC = 0.35f
    private const val ROCK_FRACTION = 0.14f
    private const val ANGULAR_SAMPLES = 80

    fun create(
      targetFace: Int,
      delaySec: Float,
      totalDurationSec: Float,
      rng: Random,
    ): DieRollTrajectory {
      val airTotal = totalDurationSec * (1f - ROCK_FRACTION)
      val rockDur = totalDurationSec - airTotal
      val weights = floatArrayOf(1.0f, 0.46f, 0.22f)
      val wSum = weights[0] + weights[1] + weights[2]
      val t0 = airTotal * (weights[0] / wSum)
      val t1 = airTotal * (weights[1] / wSum)
      val t2 = airTotal * (weights[2] / wSum)

      val arcStarts = floatArrayOf(0f, t0, t0 + t1)
      val arcDurations = floatArrayOf(t0, t1, t2)
      val arcPeaks = floatArrayOf(1.12f, 0.34f, 0.095f)

      val table = FloatArray(ANGULAR_SAMPLES + 1)
      val dt = airTotal / ANGULAR_SAMPLES
      val speeds = floatArrayOf(1.0f, 0.50f, 0.24f)
      val imp0 = t0
      val imp1 = t0 + t1
      var acc = 0f
      for (i in 1..ANGULAR_SAMPLES) {
        val sampleT = (i - 0.5f) * dt
        val speed =
          when {
            sampleT < imp0 -> speeds[0] * (1f - 0.14f * (sampleT / max(0.001f, imp0)))
            sampleT < imp1 ->
              speeds[1] * (1f - 0.22f * ((sampleT - imp0) / max(0.001f, imp1 - imp0)))
            else -> {
              val frac = ((sampleT - imp1) / max(0.001f, airTotal - imp1)).coerceIn(0f, 1f)
              speeds[2] * (1f - frac).toDouble().pow(1.35).toFloat()
            }
          }
        acc += speed * dt
        table[i] = acc
      }
      val invAcc = if (acc > 1e-6f) 1f / acc else 1f
      for (i in 1..ANGULAR_SAMPLES) {
        table[i] = table[i] * invAcc
      }

      val ax1X = rng.nextFloat() * 1.4f - 0.7f
      val ax1Y = rng.nextFloat() * 1.4f - 0.7f
      val ax1Z = (rng.nextFloat() - 0.5f) * 0.4f
      val axis1 =
        if (hypot(ax1X, ax1Y) < 0.35f) floatArrayOf(0.85f, ax1Y, ax1Z)
        else floatArrayOf(ax1X, ax1Y, ax1Z)
      val axis2 = floatArrayOf(-axis1[1], axis1[0], 0.3f)

      val fullTurns = 2 + rng.nextInt(2) // 2 or 3 full revolutions
      val dir = if (rng.nextBoolean()) 1f else -1f
      val totalAngle1 = fullTurns * (PI.toFloat() * 2f) * dir
      val totalAngle2 =
        (0.45f + rng.nextFloat() * 0.65f) * PI.toFloat() * (if (rng.nextBoolean()) 1f else -1f)
      val rockAmp = (0.08f + rng.nextFloat() * 0.055f) * dir

      return DieRollTrajectory(
        targetFace = targetFace,
        targetRotation = Quat.targetForFace(targetFace),
        delaySec = delaySec,
        totalDurationSec = totalDurationSec,
        airDurationSec = airTotal,
        rockDurationSec = rockDur,
        arcStarts = arcStarts,
        arcDurations = arcDurations,
        arcPeaks = arcPeaks,
        angularTable = table,
        axis1 = axis1,
        axis2 = axis2,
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
