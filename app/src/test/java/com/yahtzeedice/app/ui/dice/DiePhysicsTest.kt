package com.yahtzeedice.app.ui.dice

import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.floats.shouldBeWithinPercentageOf
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Test

class DiePhysicsTest {

  @Test
  fun targetForFacePlacesCorrectNormalFacingViewer() {
    for (face in 1..6) {
      val q = Quat.targetForFace(face)
      val n = Quat.faceNormal(face)
      val rotated = q.rotateVec(n[0], n[1], n[2])
      assertNear(rotated[0], 0f, 1e-4f, "face $face x")
      assertNear(rotated[1], 0f, 1e-4f, "face $face y")
      assertNear(rotated[2], 1f, 1e-4f, "face $face z")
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
      val expected = Quat.faceNormal(face)
      assertNear(lx, expected[0], 1e-4f, "inv face $face x")
      assertNear(ly, expected[1], 1e-4f, "inv face $face y")
      assertNear(lz, expected[2], 1e-4f, "inv face $face z")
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
      val n = Quat.faceNormal(face)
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

  private fun assertNear(actual: Float, expected: Float, tol: Float, label: String) {
    if (abs(actual - expected) > tol) {
      throw AssertionError("$label: expected $expected ± $tol, got $actual")
    }
  }
}
