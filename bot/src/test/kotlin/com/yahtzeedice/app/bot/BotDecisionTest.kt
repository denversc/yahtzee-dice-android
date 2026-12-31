package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.Test

class BotDecisionTest {

  @Test
  fun holdAndRollRejectsInvalidSizesAndAllFiveHeld() {
    shouldThrow<IllegalArgumentException> { BotDecision.HoldAndRoll(emptyList()) }
    shouldThrow<IllegalArgumentException> {
      BotDecision.HoldAndRoll(listOf(false, false, false, false))
    }
    shouldThrow<IllegalArgumentException> {
      BotDecision.HoldAndRoll(listOf(false, false, false, false, false, false))
    }
    shouldThrow<IllegalArgumentException> {
      BotDecision.HoldAndRoll(listOf(true, true, true, true, true))
    }

    val noneHeld = BotDecision.HoldAndRoll(YahtzeeRules.INITIAL_HELD)
    noneHeld.targetHeld shouldBe listOf(false, false, false, false, false)
    noneHeld.pacing shouldBe BotDecisionPacing.ROUTINE
    noneHeld.intent shouldBe null

    val fourHeld = BotDecision.HoldAndRoll(listOf(true, true, true, true, false))
    fourHeld.targetHeld shouldBe listOf(true, true, true, true, false)
  }

  @Test
  fun keepFaceValidatesDieFaceBounds() {
    for (face in 1..6) {
      BotIntent.KeepFace(face).face shouldBe face
    }

    shouldThrow<IllegalArgumentException> { BotIntent.KeepFace(0) }
    shouldThrow<IllegalArgumentException> { BotIntent.KeepFace(-1) }
    shouldThrow<IllegalArgumentException> { BotIntent.KeepFace(7) }
  }

  @Test
  fun chaseUpperBonusValidatesDieFaceBounds() {
    for (face in 1..6) {
      BotIntent.ChaseUpperBonus(face).face shouldBe face
    }

    shouldThrow<IllegalArgumentException> { BotIntent.ChaseUpperBonus(0) }
    shouldThrow<IllegalArgumentException> { BotIntent.ChaseUpperBonus(-1) }
    shouldThrow<IllegalArgumentException> { BotIntent.ChaseUpperBonus(7) }
  }

  @Test
  fun breakFullHouseValidatesDieFaceBounds() {
    for (face in 1..6) {
      BotIntent.BreakFullHouse(face).face shouldBe face
    }

    shouldThrow<IllegalArgumentException> { BotIntent.BreakFullHouse(0) }
    shouldThrow<IllegalArgumentException> { BotIntent.BreakFullHouse(-1) }
    shouldThrow<IllegalArgumentException> { BotIntent.BreakFullHouse(7) }
  }

  @Test
  fun stickyHoldMaskPrefersAlreadyHeldLeftToRightThenUnheldLeftToRight() {
    // Desired 2 threes: index 3 is held -> keep index 3 and pick leftmost unheld 3 (index 0).
    BotHoldMasks.stickyHoldMask(
      dice = listOf(3, 5, 3, 3, 6),
      held = listOf(false, false, false, true, false),
      desiredFaceCounts = mapOf(3 to 2),
    ) shouldBe listOf(true, false, false, true, false)

    // Desired one each of 2..5: keeps already-held 2 at index 4 instead of unheld 2 at index 0.
    BotHoldMasks.stickyHoldFaces(
      dice = listOf(2, 3, 4, 5, 2),
      held = listOf(false, false, false, false, true),
      faces = 2..5,
    ) shouldBe listOf(false, true, true, true, true)

    // Desired 3 of face 5 when 4 are already held: keeps leftmost 3 held dice.
    BotHoldMasks.stickyHoldFace(
      dice = listOf(5, 5, 5, 5, 2),
      held = listOf(true, true, true, true, false),
      face = 5,
      count = 3,
    ) shouldBe listOf(true, true, true, false, false)

    // Empty desired map releases all dice.
    BotHoldMasks.stickyHoldMask(
      dice = listOf(1, 2, 3, 4, 5),
      held = listOf(true, true, false, false, false),
      desiredFaceCounts = emptyMap(),
    ) shouldBe YahtzeeRules.INITIAL_HELD
  }

  @Test
  fun stickyHoldMaskValidatesInputDimensionsAndFaceCounts() {
    shouldThrow<IllegalArgumentException> {
      BotHoldMasks.stickyHoldMask(
        dice = listOf(1, 2, 3, 4, 5),
        held = listOf(false, false),
        desiredFaceCounts = mapOf(1 to 1),
      )
    }
    shouldThrow<IllegalArgumentException> {
      BotHoldMasks.stickyHoldMask(
        dice = listOf(1, 2, 3, 4, 5),
        held = YahtzeeRules.INITIAL_HELD,
        desiredFaceCounts = mapOf(7 to 1),
      )
    }
    shouldThrow<IllegalArgumentException> {
      BotHoldMasks.stickyHoldMask(
        dice = listOf(1, 2, 3, 4, 5),
        held = YahtzeeRules.INITIAL_HELD,
        desiredFaceCounts = mapOf(3 to -1),
      )
    }
  }
}
