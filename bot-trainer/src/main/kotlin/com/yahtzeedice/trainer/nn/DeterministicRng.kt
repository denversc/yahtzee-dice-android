package com.yahtzeedice.trainer.nn

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Self-contained deterministic PRNG implementing Xoshiro256** seeded via SplitMix64.
 *
 * Isolates offline training randomness from JVM/Kotlin stdlib RNG implementation changes across
 * versions.
 */
class DeterministicRng(seed: Long) {
  private var s0: Long
  private var s1: Long
  private var s2: Long
  private var s3: Long

  private var hasSpareGaussian: Boolean = false
  private var spareGaussian: Double = 0.0

  init {
    var z = seed
    z += SPLITMIX_INCREMENT
    s0 = mix64(z)
    z += SPLITMIX_INCREMENT
    s1 = mix64(z)
    z += SPLITMIX_INCREMENT
    s2 = mix64(z)
    z += SPLITMIX_INCREMENT
    s3 = mix64(z)
  }

  /** Returns the next 64-bit pseudo-random [Long] from Xoshiro256**. */
  fun nextLong(): Long {
    val result = (s1 * 5L).rotateLeft(7) * 9L
    val t = s1 shl 17
    s2 = s2 xor s0
    s3 = s3 xor s1
    s1 = s1 xor s2
    s0 = s0 xor s3
    s2 = s2 xor t
    s3 = s3.rotateLeft(45)
    return result
  }

  /** Returns a uniformly distributed [Int] in `0 until bound` using unbiased rejection sampling. */
  fun nextInt(bound: Int): Int {
    require(bound > 0) { "bound must be positive, got $bound" }
    if (bound == 1) return 0
    val b = bound.toLong()
    if ((b and (b - 1L)) == 0L) {
      val shift = 64 - bound.countTrailingZeroBits()
      return (nextLong() ushr shift).toInt()
    }
    val limit = UNSIGNED_INT_RANGE - (UNSIGNED_INT_RANGE % b)
    while (true) {
      val u = nextLong() ushr 32
      if (u < limit) {
        return (u % b).toInt()
      }
    }
  }

  /** Returns a uniformly distributed [Double] in `[0.0, 1.0)` with 53 bits of precision. */
  fun nextDouble(): Double = (nextLong() ushr 11) * DOUBLE_UNIT

  /** Returns a uniformly distributed [Float] in `[0.0f, 1.0f)` with 24 bits of precision. */
  fun nextFloat(): Float = (nextLong() ushr 40) * FLOAT_UNIT

  /**
   * Returns a standard normal `N(0, 1)` sample via the Box-Muller transform, caching the paired
   * spare variate for the subsequent call.
   */
  fun nextGaussian(): Double {
    if (hasSpareGaussian) {
      hasSpareGaussian = false
      return spareGaussian
    }
    var u1 = nextDouble()
    while (u1 <= 0.0) {
      u1 = nextDouble()
    }
    val u2 = nextDouble()
    val mag = sqrt(-2.0 * ln(u1))
    val angle = TWO_PI * u2
    spareGaussian = mag * sin(angle)
    hasSpareGaussian = true
    return mag * cos(angle)
  }

  /** Performs an in-place Fisher-Yates shuffle on [indices]. */
  fun shuffle(indices: IntArray) {
    for (i in indices.size - 1 downTo 1) {
      val j = nextInt(i + 1)
      val tmp = indices[i]
      indices[i] = indices[j]
      indices[j] = tmp
    }
  }

  /**
   * Deterministically derives an independent child stream from the current RNG state and [salt]
   * without mutating this instance.
   */
  fun derive(salt: Long): DeterministicRng {
    var h = mix64(salt + SPLITMIX_INCREMENT)
    h = mix64(h xor s0)
    h = mix64(h xor s1)
    h = mix64(h xor s2)
    h = mix64(h xor s3)
    return DeterministicRng(h)
  }

  private companion object {
    // 0x9E3779B97F4A7C15
    private const val SPLITMIX_INCREMENT: Long = -0x61c8864680b583ebL
    // 0xBF58476D1CE4E5B9
    private const val SPLITMIX_MUL1: Long = -0x40a7b892e31b1a47L
    // 0x94D049BB133111EB
    private const val SPLITMIX_MUL2: Long = -0x6b2fb644ecceee15L

    private const val UNSIGNED_INT_RANGE: Long = 1L shl 32
    private const val DOUBLE_UNIT: Double = 1.0 / (1L shl 53)
    private const val FLOAT_UNIT: Float = 1.0f / (1 shl 24)
    private const val TWO_PI: Double = 2.0 * PI

    private fun mix64(z: Long): Long {
      var x = z
      x = (x xor (x ushr 30)) * SPLITMIX_MUL1
      x = (x xor (x ushr 27)) * SPLITMIX_MUL2
      return x xor (x ushr 31)
    }
  }
}

typealias Xoshiro256StarStar = DeterministicRng
