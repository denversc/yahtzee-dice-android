package com.yahtzeedice.app.ui.dice

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Test

class RollAnimationStateTest {
  private val noneHeld = listOf(false, false, false, false, false)
  private val allHeld = listOf(true, true, true, true, true)

  @Test
  fun roll1PreparesSynchronousT0PosesAndIsCompositionSafeBeforeApply() {
    val state = RollAnimationState(initialSeq = 0, initialDice = listOf(1, 1, 1, 1, 1))
    val rolledDice = listOf(3, 5, 2, 6, 4)

    // Planning twice without applying simulates an aborted/re-executed composition.
    val abortedPlan =
      state.planTransition(
        rollSequence = 1,
        rollCount = 1,
        dice = rolledDice,
        held = noneHeld,
        rollAnimationEnabled = true,
      )
    val committedPlan =
      state.planTransition(
        rollSequence = 1,
        rollCount = 1,
        dice = rolledDice,
        held = noneHeld,
        rollAnimationEnabled = true,
      )

    abortedPlan.shouldAnimate.shouldBeTrue()
    committedPlan.shouldAnimate.shouldBeTrue()
    committedPlan.initialPoses shouldBe abortedPlan.initialPoses
    // State must remain untouched until applyPlan commits.
    state.isAnimating.shouldBeFalse()
    for (i in 0 until 5) {
      state.poseAt(i) shouldBe flatPose(1)
    }

    // Committing synchronously puts t=0f poses in place before any frame steps (zero-flash).
    state.applyPlan(committedPlan).shouldBeTrue()
    state.isAnimating.shouldBeTrue()
    for (i in 0 until 5) {
      val traj = committedPlan.trajectories[i].shouldNotBeNull()
      state.poseAt(i) shouldBe traj.evaluate(0f)
    }

    // Re-applying the same plan instance (mid-roll recomposition) is a no-op.
    state.applyPlan(committedPlan).shouldBeFalse()
  }

  @Test
  fun rolls1Through3AnimateUnheldDiceKeepHeldFlatAndSettleCleanly() {
    val state = RollAnimationState(initialSeq = 0, initialDice = listOf(1, 1, 1, 1, 1))

    // Roll 1: all 5 dice animate and settle.
    val roll1Dice = listOf(2, 6, 4, 6, 1)
    val plan1 =
      state.planTransition(
        rollSequence = 1,
        rollCount = 1,
        dice = roll1Dice,
        held = noneHeld,
        rollAnimationEnabled = true,
      )
    plan1.shouldAnimate.shouldBeTrue()
    state.applyPlan(plan1).shouldBeTrue()
    state.stepFrame(elapsedSec = 0.15f, dice = roll1Dice, held = noneHeld).shouldBeTrue()
    state.isAnimating.shouldBeTrue()
    state.stepFrame(elapsedSec = 2.0f, dice = roll1Dice, held = noneHeld).shouldBeFalse()
    state.isAnimating.shouldBeFalse()
    for (i in 0 until 5) {
      state.poseAt(i) shouldBe flatPose(roll1Dice[i])
    }

    // Roll 2: indices 1 and 3 held -> stay flat while 0, 2, 4 tumble.
    val roll2Held = listOf(false, true, false, true, false)
    val roll2Dice = listOf(5, 6, 3, 6, 6)
    val plan2 =
      state.planTransition(
        rollSequence = 2,
        rollCount = 2,
        dice = roll2Dice,
        held = roll2Held,
        rollAnimationEnabled = true,
      )
    plan2.shouldAnimate.shouldBeTrue()
    plan2.trajectories[1].shouldBeNull()
    plan2.trajectories[3].shouldBeNull()
    plan2.trajectories[0].shouldNotBeNull()
    plan2.trajectories[2].shouldNotBeNull()
    plan2.trajectories[4].shouldNotBeNull()
    state.applyPlan(plan2).shouldBeTrue()
    state.poseAt(1) shouldBe flatPose(6)
    state.poseAt(3) shouldBe flatPose(6)

    state.stepFrame(elapsedSec = 0.15f, dice = roll2Dice, held = roll2Held).shouldBeTrue()
    state.poseAt(1) shouldBe flatPose(6)
    state.poseAt(3) shouldBe flatPose(6)
    state.stepFrame(elapsedSec = 2.0f, dice = roll2Dice, held = roll2Held).shouldBeFalse()
    for (i in 0 until 5) {
      state.poseAt(i) shouldBe flatPose(roll2Dice[i])
    }

    // Roll 3: only index 2 unheld -> animates index 2 and settles.
    val roll3Held = listOf(true, true, false, true, true)
    val roll3Dice = listOf(5, 6, 6, 6, 6)
    val plan3 =
      state.planTransition(
        rollSequence = 3,
        rollCount = 3,
        dice = roll3Dice,
        held = roll3Held,
        rollAnimationEnabled = true,
      )
    plan3.shouldAnimate.shouldBeTrue()
    plan3.trajectories[2].shouldNotBeNull()
    for (i in listOf(0, 1, 3, 4)) {
      plan3.trajectories[i].shouldBeNull()
    }
    state.applyPlan(plan3).shouldBeTrue()
    state.stepFrame(elapsedSec = 2.0f, dice = roll3Dice, held = roll3Held).shouldBeFalse()
    for (i in 0 until 5) {
      state.poseAt(i) shouldBe flatPose(roll3Dice[i])
    }
  }

  @Test
  fun undoWithUnchangedRollSequenceSuppressesReplayAndRestoresFlatPoses() {
    val state = RollAnimationState(initialSeq = 0, initialDice = listOf(1, 1, 1, 1, 1))
    val turnDice = listOf(5, 5, 5, 2, 3)

    // Roll 1 settles at sequence 1.
    val rollPlan =
      state.planTransition(
        rollSequence = 1,
        rollCount = 1,
        dice = turnDice,
        held = noneHeld,
        rollAnimationEnabled = true,
      )
    state.applyPlan(rollPlan)
    state.stepFrame(elapsedSec = 2.0f, dice = turnDice, held = noneHeld).shouldBeFalse()

    // Score resets rollCount to 0 while keeping rollSequence = 1.
    val scorePlan =
      state.planTransition(
        rollSequence = 1,
        rollCount = 0,
        dice = listOf(1, 1, 1, 1, 1),
        held = noneHeld,
        rollAnimationEnabled = true,
      )
    scorePlan.shouldAnimate.shouldBeFalse()
    state.applyPlan(scorePlan)

    // Undo restores rollCount = 1 and original dice with unchanged rollSequence = 1.
    val undoPlan =
      state.planTransition(
        rollSequence = 1,
        rollCount = 1,
        dice = turnDice,
        held = listOf(true, true, true, false, false),
        rollAnimationEnabled = true,
      )
    undoPlan.shouldAnimate.shouldBeFalse()
    undoPlan.rollSequence shouldBe 1
    state.applyPlan(undoPlan).shouldBeTrue()
    state.isAnimating.shouldBeFalse()
    for (i in 0 until 5) {
      state.poseAt(i) shouldBe flatPose(turnDice[i])
    }
  }

  @Test
  fun rapidRerollReplacesInFlightTrajectoriesImmediately() {
    val state = RollAnimationState(initialSeq = 0, initialDice = listOf(1, 1, 1, 1, 1))
    val roll1Dice = listOf(1, 2, 3, 4, 5)
    val roll2Dice = listOf(6, 2, 6, 4, 6)
    val roll2Held = listOf(false, true, false, true, false)

    val plan1 =
      state.planTransition(
        rollSequence = 1,
        rollCount = 1,
        dice = roll1Dice,
        held = noneHeld,
        rollAnimationEnabled = true,
      )
    state.applyPlan(plan1)
    state.stepFrame(elapsedSec = 0.12f, dice = roll1Dice, held = noneHeld).shouldBeTrue()

    // Rapid Roll 2 arrives while Roll 1 is still mid-flight.
    val plan2 =
      state.planTransition(
        rollSequence = 2,
        rollCount = 2,
        dice = roll2Dice,
        held = roll2Held,
        rollAnimationEnabled = true,
      )
    plan2.shouldAnimate.shouldBeTrue()
    plan2.rollSequence shouldBe 2
    state.applyPlan(plan2).shouldBeTrue()
    state.poseAt(1) shouldBe flatPose(2)
    state.poseAt(3) shouldBe flatPose(4)
    state.poseAt(0) shouldBe plan2.trajectories[0].shouldNotBeNull().evaluate(0f)

    state.stepFrame(elapsedSec = 2.0f, dice = roll2Dice, held = roll2Held).shouldBeFalse()
    for (i in 0 until 5) {
      state.poseAt(i) shouldBe flatPose(roll2Dice[i])
    }
  }

  @Test
  fun midRollHoldSnapsDieFlatAndUnholdingMidRollDoesNotTeleportBackIntoAir() {
    val state = RollAnimationState(initialSeq = 0, initialDice = listOf(1, 1, 1, 1, 1))
    val dice = listOf(4, 2, 6, 1, 5)

    val plan =
      state.planTransition(
        rollSequence = 1,
        rollCount = 1,
        dice = dice,
        held = noneHeld,
        rollAnimationEnabled = true,
      )
    state.applyPlan(plan)
    state.stepFrame(elapsedSec = 0.12f, dice = dice, held = noneHeld).shouldBeTrue()
    state.poseAt(2) shouldNotBe flatPose(6)

    // Hold die 2 mid-roll -> immediately snaps flat and reports a snap occurred.
    val heldDie2 = listOf(false, false, true, false, false)
    state.snapHeldFlat(dice, heldDie2).shouldBeTrue()
    state.poseAt(2) shouldBe flatPose(6)
    // Repeating snapHeldFlat for an already-snapped die reports false (no extra tick needed).
    state.snapHeldFlat(dice, heldDie2).shouldBeFalse()

    // Unhold die 2 while other dice are still in flight -> die 2 stays flat.
    state.stepFrame(elapsedSec = 0.20f, dice = dice, held = noneHeld).shouldBeTrue()
    state.poseAt(2) shouldBe flatPose(6)

    // Holding all remaining dice mid-roll causes stepFrame to finish cleanly on the next frame.
    state.snapHeldFlat(dice, allHeld).shouldBeTrue()
    state.stepFrame(elapsedSec = 0.22f, dice = dice, held = allHeld).shouldBeFalse()
    state.isAnimating.shouldBeFalse()
    for (i in 0 until 5) {
      state.poseAt(i) shouldBe flatPose(dice[i])
    }
  }

  @Test
  fun allFiveHeldSkipsAnimationAndPreservesSequenceForSettle() {
    val state = RollAnimationState(initialSeq = 1, initialDice = listOf(6, 6, 6, 6, 6))
    val dice = listOf(6, 6, 6, 6, 6)

    val plan =
      state.planTransition(
        rollSequence = 2,
        rollCount = 2,
        dice = dice,
        held = allHeld,
        rollAnimationEnabled = true,
      )
    plan.shouldAnimate.shouldBeFalse()
    plan.rollSequence shouldBe 2
    state.applyPlan(plan).shouldBeTrue()
    state.isAnimating.shouldBeFalse()
    for (i in 0 until 5) {
      state.poseAt(i) shouldBe flatPose(6)
    }
  }

  @Test
  fun animationDisabledSnapsImmediatelyAndCancelsInFlightRoll() {
    val state = RollAnimationState(initialSeq = 0, initialDice = listOf(1, 1, 1, 1, 1))
    val dice = listOf(3, 3, 4, 5, 6)

    // Start Roll 1 with animation enabled.
    val animatedPlan =
      state.planTransition(
        rollSequence = 1,
        rollCount = 1,
        dice = dice,
        held = noneHeld,
        rollAnimationEnabled = true,
      )
    state.applyPlan(animatedPlan)
    state.stepFrame(elapsedSec = 0.12f, dice = dice, held = noneHeld).shouldBeTrue()
    state.isAnimating.shouldBeTrue()

    // Disabling animation mid-roll snaps flat immediately.
    val disabledPlan =
      state.planTransition(
        rollSequence = 1,
        rollCount = 1,
        dice = dice,
        held = noneHeld,
        rollAnimationEnabled = false,
      )
    disabledPlan.shouldAnimate.shouldBeFalse()
    disabledPlan.rollSequence shouldBe 1
    state.applyPlan(disabledPlan).shouldBeTrue()
    state.isAnimating.shouldBeFalse()
    for (i in 0 until 5) {
      state.poseAt(i) shouldBe flatPose(dice[i])
    }

    // Re-enabling animation on the same rollSequence does not replay the settled roll.
    val reEnabledPlan =
      state.planTransition(
        rollSequence = 1,
        rollCount = 1,
        dice = dice,
        held = noneHeld,
        rollAnimationEnabled = true,
      )
    reEnabledPlan.shouldAnimate.shouldBeFalse()
  }

  @Test
  fun remountMidTurnDoesNotReplayAndPreservesRollSequenceForBotSettle() {
    val dice = listOf(2, 4, 4, 6, 1)
    val state = RollAnimationState(initialSeq = 7, initialDice = dice)

    val remountPlan =
      state.planTransition(
        rollSequence = 7,
        rollCount = 2,
        dice = dice,
        held = listOf(false, true, true, false, false),
        rollAnimationEnabled = true,
      )
    remountPlan.shouldAnimate.shouldBeFalse()
    remountPlan.rollSequence shouldBe 7
    state.applyPlan(remountPlan).shouldBeTrue()
    state.isAnimating.shouldBeFalse()
    for (i in 0 until 5) {
      state.poseAt(i) shouldBe flatPose(dice[i])
    }
  }
}
