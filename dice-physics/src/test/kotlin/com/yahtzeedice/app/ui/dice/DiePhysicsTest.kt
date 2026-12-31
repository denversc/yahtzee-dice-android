package com.yahtzeedice.app.ui.dice

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.floats.shouldBeWithinPercentageOf
import io.kotest.matchers.shouldBe
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Test

class DiePhysicsTest {

  @Test
  fun targetForFacePlacesFullRightHandedBasisFacingViewerForZeroAndNonZeroYaw() {
    val yawAngles = listOf(0f, 0.35f, -1.1f, PI.toFloat() * 0.5f, PI.toFloat())
    for (face in 1..6) {
      val (u, v, n) = shaderFaceBasis(face)
      // Verify the shader's local face frame itself is right-handed (u x v == n).
      val localCross = cross(u, v)
      assertVecNear(localCross, n, 1e-5f, "local u x v == n for face $face")

      for (yaw in yawAngles) {
        val q = Quat.targetForFace(face, yawRad = yaw)
        val rotU = q.rotateVec(u[0], u[1], u[2])
        val rotV = q.rotateVec(v[0], v[1], v[2])
        val rotN = q.rotateVec(n[0], n[1], n[2])

        val c = cos(yaw)
        val s = sin(yaw)
        assertVecNear(rotU, floatArrayOf(c, s, 0f), 1e-4f, "face $face yaw $yaw u")
        assertVecNear(rotV, floatArrayOf(-s, c, 0f), 1e-4f, "face $face yaw $yaw v")
        assertVecNear(rotN, floatArrayOf(0f, 0f, 1f), 1e-4f, "face $face yaw $yaw n")
        assertVecNear(cross(rotU, rotV), rotN, 1e-4f, "face $face yaw $yaw right-handedness")
      }
    }
  }

  @Test
  fun inverseMatrixTransformsViewerVectorBackToFaceNormal() {
    val rows = FloatArray(9)
    for (face in 1..6) {
      val q = Quat.targetForFace(face)
      q.writeInverseRowsInto(rows, 0)
      // Multiply rows * (0, 0, 1) -> picks column 2 of the inverse matrix.
      val lx = rows[2]
      val ly = rows[5]
      val lz = rows[8]
      val expected = faceNormal(face)
      assertNear(lx, expected[0], 1e-4f, "inv face $face x")
      assertNear(ly, expected[1], 1e-4f, "inv face $face y")
      assertNear(lz, expected[2], 1e-4f, "inv face $face z")
    }
  }

  @Test
  fun writeInverseRowsIntoRoundTripsRotateVecForArbitraryUnitQuaternions() {
    val quats =
      listOf(
        Quat.IDENTITY,
        Quat.fromAxisAngle(1f, 2f, -3f, 1.25f),
        Quat.fromAxisAngle(-0.4f, 0.9f, 0.2f, -2.1f),
        (Quat.fromAxisAngle(1f, 0f, 0f, 0.7f) * Quat.fromAxisAngle(0f, 1f, 1f, 1.9f)).normalized(),
      )
    val vectors =
      listOf(
        floatArrayOf(1f, 0f, 0f),
        floatArrayOf(0f, 1f, 0f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(0.75f, -1.4f, 2.25f),
        floatArrayOf(-3.1f, 0.4f, -0.85f),
      )
    val buffer = FloatArray(12)
    val offset = 3

    for ((qi, q) in quats.withIndex()) {
      q.writeInverseRowsInto(buffer, offset)
      for ((vi, v) in vectors.withIndex()) {
        val rotated = q.rotateVec(v[0], v[1], v[2])
        val roundTripped = mulMat3(buffer, offset, rotated)
        assertVecNear(roundTripped, v, 1e-4f, "R^-1 * R(v) q#$qi v#$vi")

        val invFirst = mulMat3(buffer, offset, v)
        val backToWorld = q.rotateVec(invFirst[0], invFirst[1], invFirst[2])
        assertVecNear(backToWorld, v, 1e-4f, "R(R^-1 * v) q#$qi v#$vi")
      }
    }
  }

  @Test
  fun trajectorySettlesExactlyAtTargetFaceWithZeroHeight() {
    val rng = Random(1234)
    for (face in 1..6) {
      val traj =
        DieRollTrajectory.create(face, delaySec = 0.02f, totalDurationSec = 0.9f, rng = rng)
      val end = traj.evaluate(traj.finishTimeSec + 0.1f)
      assertNear(end.heightNorm, 0f, 1e-5f, "height")
      assertNear(end.offsetXNorm, 0f, 1e-5f, "offsetX")
      assertNear(end.offsetYNorm, 0f, 1e-5f, "offsetY")
      val n = faceNormal(face)
      val worldN = end.rotation.rotateVec(n[0], n[1], n[2])
      assertNear(worldN[2], 1f, 1e-4f, "final normal z for face $face")
    }
  }

  @Test
  fun trajectoryHeightStaysNonNegativeAndUnitQuaternion() {
    val traj = DieRollTrajectory.create(5, delaySec = 0f, totalDurationSec = 0.85f, rng = Random(7))
    var t = 0f
    while (t <= traj.finishTimeSec) {
      val pose = traj.evaluate(t)
      pose.heightNorm shouldBeGreaterThanOrEqual 0f
      val q = pose.rotation
      val mag = hypot(hypot(q.x, q.y), hypot(q.z, q.w))
      mag.shouldBeWithinPercentageOf(1f, 0.1)
      t += 0.01f
    }
  }

  @Test
  fun trayPlanStaggersUnheldDiceAcrossRoughlyHalfSecondAndSkipsHeld() {
    val plan =
      DieRollTrajectory.createTrayPlan(
        diceValues = listOf(1, 2, 3, 4, 5),
        held = listOf(false, true, false, false, false),
        rollSequence = 9,
      )
    plan[1] shouldBe null
    val finishes = plan.filterNotNull().map { it.finishTimeSec }
    finishes.size shouldBe 4
    val minFinish = finishes.min()
    val maxFinish = finishes.max()
    minFinish shouldBeGreaterThanOrEqual 0.39f
    maxFinish shouldBeLessThanOrEqual 0.80f
    (maxFinish - minFinish) shouldBeLessThanOrEqual 0.40f
  }

  @Test
  fun createTrayPlanIsDeterministicForSameSeed() {
    val dice = listOf(6, 2, 5, 1, 4)
    val held = listOf(false, true, false, false, true)
    val planA = DieRollTrajectory.createTrayPlan(dice, held, rollSequence = 42)
    val planB = DieRollTrajectory.createTrayPlan(dice, held, rollSequence = 42)

    planA.size shouldBe planB.size
    for (i in planA.indices) {
      val a = planA[i]
      val b = planB[i]
      if (a == null || b == null) {
        a shouldBe b
      } else {
        a.finishTimeSec shouldBe b.finishTimeSec
        for (sample in listOf(0f, 0.05f, 0.18f, 0.35f, a.finishTimeSec, a.finishTimeSec + 0.1f)) {
          a.evaluate(sample) shouldBe b.evaluate(sample)
        }
      }
    }
  }

  @Test
  fun createTrayPlanAllHeldReturnsAllNullTrajectories() {
    val plan =
      DieRollTrajectory.createTrayPlan(
        diceValues = listOf(3, 3, 3, 3, 3),
        held = listOf(true, true, true, true, true),
        rollSequence = 7,
      )
    plan shouldBe listOf(null, null, null, null, null)
  }

  @Test
  fun fromAxisAngleReturnsIdentityForDegenerateZeroAxis() {
    Quat.fromAxisAngle(0f, 0f, 0f, 1.25f) shouldBe Quat.IDENTITY
  }

  @Test
  fun zeroDurationTrajectoryReturnsFiniteRestingPoseWithoutNaNs() {
    for (face in 1..6) {
      val traj =
        DieRollTrajectory.create(
          targetFace = face,
          delaySec = 0.05f,
          totalDurationSec = 0f,
          rng = Random(face),
        )
      val expected = DiePose(rotation = Quat.targetForFace(face))
      for (t in listOf(-0.1f, 0f, 0.02f, 0.05f, 0.5f)) {
        val pose = traj.evaluate(t)
        pose shouldBe expected
        pose.offsetXNorm.isFinite().shouldBeTrue()
        pose.offsetYNorm.isFinite().shouldBeTrue()
        pose.heightNorm.isFinite().shouldBeTrue()
        pose.rotation.x.isFinite().shouldBeTrue()
        pose.rotation.y.isFinite().shouldBeTrue()
        pose.rotation.z.isFinite().shouldBeTrue()
        pose.rotation.w.isFinite().shouldBeTrue()
      }
    }
  }

  @Test
  fun createRejectsNegativeOrNonFiniteDuration() {
    shouldThrow<IllegalArgumentException> {
      DieRollTrajectory.create(
        targetFace = 1,
        delaySec = 0f,
        totalDurationSec = -0.01f,
        rng = Random(1),
      )
    }
    shouldThrow<IllegalArgumentException> {
      DieRollTrajectory.create(
        targetFace = 1,
        delaySec = 0f,
        totalDurationSec = Float.NaN,
        rng = Random(1),
      )
    }
  }

  @Test
  fun targetForFaceRejectsInvalidFaces() {
    for (invalidFace in listOf(-1, 0, 7, 42)) {
      shouldThrow<IllegalArgumentException> { Quat.targetForFace(invalidFace) }
    }
  }

  private fun faceNormal(face: Int): FloatArray =
    when (face) {
      1 -> floatArrayOf(0f, 0f, 1f)
      6 -> floatArrayOf(0f, 0f, -1f)
      2 -> floatArrayOf(0f, 1f, 0f)
      5 -> floatArrayOf(0f, -1f, 0f)
      3 -> floatArrayOf(1f, 0f, 0f)
      4 -> floatArrayOf(-1f, 0f, 0f)
      else -> throw IllegalArgumentException("Unexpected face $face")
    }

  /**
   * Local right-handed `(u, v, n)` basis for each die face matching `pipField()` in the AGSL
   * shader.
   */
  private fun shaderFaceBasis(face: Int): Triple<FloatArray, FloatArray, FloatArray> =
    when (face) {
      1 -> Triple(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f), faceNormal(1))
      6 -> Triple(floatArrayOf(-1f, 0f, 0f), floatArrayOf(0f, 1f, 0f), faceNormal(6))
      2 -> Triple(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 0f, -1f), faceNormal(2))
      5 -> Triple(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 0f, 1f), faceNormal(5))
      3 -> Triple(floatArrayOf(0f, 0f, -1f), floatArrayOf(0f, 1f, 0f), faceNormal(3))
      4 -> Triple(floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 1f, 0f), faceNormal(4))
      else -> throw IllegalArgumentException("Unexpected face $face")
    }

  private fun cross(a: FloatArray, b: FloatArray): FloatArray =
    floatArrayOf(
      a[1] * b[2] - a[2] * b[1],
      a[2] * b[0] - a[0] * b[2],
      a[0] * b[1] - a[1] * b[0],
    )

  private fun mulMat3(rows: FloatArray, offset: Int, v: FloatArray): FloatArray =
    floatArrayOf(
      rows[offset + 0] * v[0] + rows[offset + 1] * v[1] + rows[offset + 2] * v[2],
      rows[offset + 3] * v[0] + rows[offset + 4] * v[1] + rows[offset + 5] * v[2],
      rows[offset + 6] * v[0] + rows[offset + 7] * v[1] + rows[offset + 8] * v[2],
    )

  private fun assertVecNear(actual: FloatArray, expected: FloatArray, tol: Float, label: String) {
    assertNear(actual[0], expected[0], tol, "$label.x")
    assertNear(actual[1], expected[1], tol, "$label.y")
    assertNear(actual[2], expected[2], tol, "$label.z")
  }

  private fun assertNear(actual: Float, expected: Float, tol: Float, label: String) {
    if (abs(actual - expected) > tol) {
      throw AssertionError("$label: expected $expected ± $tol, got $actual")
    }
  }
}
