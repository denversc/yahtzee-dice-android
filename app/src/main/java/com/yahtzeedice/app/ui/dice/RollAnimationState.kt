package com.yahtzeedice.app.ui.dice

import com.yahtzeedice.app.engine.YahtzeeRules

/** Resting flat pose showing [face] (`1..6`) straight toward the viewer. */
internal fun flatPose(face: Int): DiePose = DiePose(rotation = Quat.targetForFace(face))

/**
 * Immutable transition plan derived purely during composition before being committed via
 * [RollAnimationState.applyPlan]. Uses reference equality so each newly-remembered state transition
 * keys `LaunchedEffect` and prevents duplicate application during mid-roll recompositions.
 */
internal class RollTransitionPlan(
  val rollSequence: Int,
  val shouldAnimate: Boolean,
  val trajectories: List<DieRollTrajectory?>,
  val initialPoses: List<DiePose>,
)

internal class RollAnimationState(
  initialSeq: Int,
  initialDice: List<Int>,
) {
  private var lastAnimatedSeq: Int = initialSeq
  private var pendingRollSeq: Int = -1
  private var appliedPlan: RollTransitionPlan? = null
  private val trajectories: Array<DieRollTrajectory?> = arrayOfNulls(YahtzeeRules.DICE_COUNT)
  private val poses: Array<DiePose> =
    Array(YahtzeeRules.DICE_COUNT) { idx -> flatPose(initialDice.getOrElse(idx) { 1 }) }

  val isAnimating: Boolean
    get() = pendingRollSeq != -1

  fun poseAt(index: Int): DiePose = poses[index]

  /**
   * Pure, composition-safe transition planner. Never mutates [RollAnimationState], so aborted or
   * repeated compositions cannot corrupt sequence tracking or in-flight poses.
   */
  fun planTransition(
    rollSequence: Int,
    rollCount: Int,
    dice: List<Int>,
    held: List<Boolean>,
    rollAnimationEnabled: Boolean,
  ): RollTransitionPlan {
    if (rollCount <= 0 || !rollAnimationEnabled) {
      return flatPlan(rollSequence, dice)
    }

    if (rollSequence == lastAnimatedSeq) {
      return if (pendingRollSeq == rollSequence) {
        RollTransitionPlan(
          rollSequence = rollSequence,
          shouldAnimate = true,
          trajectories = trajectories.toList(),
          initialPoses = poses.toList(),
        )
      } else {
        flatPlan(rollSequence, dice)
      }
    }

    val plan =
      DieRollTrajectory.createTrayPlan(
        diceValues = dice,
        held = held,
        rollSequence = rollSequence,
      )
    var hasActiveTrajectory = false
    val nextTrajectories =
      List(YahtzeeRules.DICE_COUNT) { i ->
        plan.getOrNull(i).also { if (it != null) hasActiveTrajectory = true }
      }
    val initialPoses =
      List(YahtzeeRules.DICE_COUNT) { i ->
        nextTrajectories[i]?.evaluate(0f) ?: flatPose(dice.getOrElse(i) { 1 })
      }
    return RollTransitionPlan(
      rollSequence = rollSequence,
      shouldAnimate = hasActiveTrajectory,
      trajectories = nextTrajectories,
      initialPoses = initialPoses,
    )
  }

  /**
   * Commits [plan] synchronously (e.g., from `SideEffect` before first draw so Roll 1 renders `t =
   * 0f` poses with zero flash). Idempotent for the same [RollTransitionPlan] instance so mid-roll
   * recompositions never reset in-flight poses or held snaps.
   *
   * Returns `true` when [plan] was newly applied.
   */
  fun applyPlan(plan: RollTransitionPlan): Boolean {
    if (appliedPlan === plan) return false
    appliedPlan = plan
    lastAnimatedSeq = plan.rollSequence
    pendingRollSeq = if (plan.shouldAnimate) plan.rollSequence else -1
    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      trajectories[i] = plan.trajectories.getOrNull(i)
      poses[i] = plan.initialPoses.getOrElse(i) { flatPose(1) }
    }
    return true
  }

  /**
   * Advances all in-flight die trajectories to [elapsedSec], snapping any held or finished dice
   * flat. Returns `true` while at least one die is still animating.
   */
  fun stepFrame(
    elapsedSec: Float,
    dice: List<Int>,
    held: List<Boolean>,
  ): Boolean {
    var anyStillAnimating = false
    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      if (held.getOrElse(i) { false }) {
        trajectories[i] = null
      }
      val traj = trajectories[i]
      if (traj != null && elapsedSec < traj.finishTimeSec) {
        poses[i] = traj.evaluate(elapsedSec)
        anyStillAnimating = true
      } else {
        trajectories[i] = null
        poses[i] = flatPose(dice.getOrElse(i) { 1 })
      }
    }
    if (!anyStillAnimating) {
      pendingRollSeq = -1
    }
    return anyStillAnimating
  }

  /**
   * Immediately snaps any currently held die flat and clears its in-flight trajectory so unholding
   * it mid-roll keeps it flat instead of teleporting back into mid-air.
   */
  fun snapHeldFlat(dice: List<Int>, held: List<Boolean>): Boolean {
    var anySnapped = false
    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      if (held.getOrElse(i) { false }) {
        if (trajectories[i] != null) {
          trajectories[i] = null
          anySnapped = true
        }
        poses[i] = flatPose(dice.getOrElse(i) { 1 })
      }
    }
    return anySnapped
  }

  private fun flatPlan(rollSequence: Int, dice: List<Int>): RollTransitionPlan =
    RollTransitionPlan(
      rollSequence = rollSequence,
      shouldAnimate = false,
      trajectories = List(YahtzeeRules.DICE_COUNT) { null },
      initialPoses = List(YahtzeeRules.DICE_COUNT) { i -> flatPose(dice.getOrElse(i) { 1 }) },
    )
}
