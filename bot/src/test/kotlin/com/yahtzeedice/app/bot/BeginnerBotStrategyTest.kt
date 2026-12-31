package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Test

class BeginnerBotStrategyTest {

  @Test
  fun decideValidatesGamePhaseRollCountPlayerAndOpenCategories() {
    val base = playingState(dice = listOf(1, 2, 3, 4, 5), rollCount = 1)

    shouldThrow<IllegalArgumentException> {
      BeginnerBotStrategy.DEFAULT.decide(base.copy(phase = GamePhase.SETUP), Random(1))
    }
    shouldThrow<IllegalArgumentException> {
      BeginnerBotStrategy.DEFAULT.decide(base.copy(phase = GamePhase.GAME_OVER), Random(1))
    }
    shouldThrow<IllegalArgumentException> {
      BeginnerBotStrategy.DEFAULT.decide(base.copy(rollCount = 0), Random(1))
    }
    shouldThrow<IllegalArgumentException> {
      BeginnerBotStrategy.DEFAULT.decide(
        base.copy(rollCount = YahtzeeRules.MAX_ROLLS_PER_TURN + 1),
        Random(1),
      )
    }
    shouldThrow<IllegalArgumentException> {
      BeginnerBotStrategy.DEFAULT.decide(base.copy(currentPlayerIndex = 1), Random(1))
    }

    val completedState =
      playingState(dice = listOf(1, 2, 3, 4, 5), rollCount = 1, open = emptySet())
    shouldThrow<IllegalArgumentException> {
      BeginnerBotStrategy.DEFAULT.decide(completedState, Random(1))
    }
  }

  @Test
  fun tieBreakAndZeroSacrificeOrdersCoverAllCategoriesExactlyOnce() {
    BeginnerPersonalityProfile.SPECIFICITY_TIE_BREAK_ORDER.size shouldBe
      YahtzeeCategory.entries.size
    BeginnerPersonalityProfile.SPECIFICITY_TIE_BREAK_ORDER.toSet() shouldBe
      YahtzeeCategory.entries.toSet()

    BeginnerPersonalityProfile.UPPER_HUNTER_TIE_BREAK_ORDER.size shouldBe
      YahtzeeCategory.entries.size
    BeginnerPersonalityProfile.UPPER_HUNTER_TIE_BREAK_ORDER.toSet() shouldBe
      YahtzeeCategory.entries.toSet()

    for (personality in BeginnerPersonality.entries) {
      val flattened =
        BeginnerPersonalityProfile.forPersonality(personality).zeroSacrificeBands.flatten()
      flattened.size shouldBe YahtzeeCategory.entries.size
      flattened.toSet() shouldBe YahtzeeCategory.entries.toSet()
    }
  }

  @Test
  fun earlyStopsOnMadeHandsAndRollsFifthDieOnSmallStraightWhenLargeStraightOpen() {
    // Open Yahtzee stops immediately on Roll 1 with PEAK pacing.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(4, 4, 4, 4, 4), rollCount = 1),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ScoreYahtzee,
      )

    // Open Large Straight stops immediately on Roll 1 with HIGH pacing.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(2, 3, 4, 5, 6), rollCount = 1),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScoreLargeStraight,
      )

    // Open Full House stops immediately (even when 6+6+6+5+5 = 28 in Three of a Kind) with MODERATE
    // pacing.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(6, 6, 6, 5, 5), rollCount = 1),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )

    // Open Small Straight with Large Straight CLOSED stops immediately on Roll 1 (ROUTINE, null
    // intent).
    val largeClosed = YahtzeeCategory.entries.toSet() - YahtzeeCategory.LARGE_STRAIGHT
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(2, 3, 4, 5, 5), rollCount = 1, open = largeClosed),
    ) shouldBe BotDecision.Score(YahtzeeCategory.SMALL_STRAIGHT)

    // Open Small Straight with Large Straight OPEN holds 4 straight dice and rolls the 5th die
    // (HIGH on Roll 1 -> Roll 2).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(2, 3, 4, 5, 5), rollCount = 1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseLargeStraight,
      )
  }

  @Test
  fun handlesFiveOfAKindWhenYahtzeeIsAlreadyFilled() {
    val noYahtzee = YahtzeeCategory.entries.toSet() - YahtzeeCategory.YAHTZEE

    // Five 4s with FOURS open -> stops early and scores FOUR_OF_A_KIND (20, Specificity tie-break).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(4, 4, 4, 4, 4), rollCount = 1, open = noYahtzee),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOUR_OF_A_KIND)

    // Five 4s with only FOURS open -> stops early and scores FOURS (20).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(4, 4, 4, 4, 4),
        rollCount = 1,
        open = setOf(YahtzeeCategory.FOURS),
      ),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOURS)

    // Five 6s with YAHTZEE & SIXES closed, FOUR_OF_A_KIND open -> maximized at 30, stops early.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(6, 6, 6, 6, 6),
        rollCount = 1,
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND, YahtzeeCategory.CHANCE),
      ),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOUR_OF_A_KIND)

    // Five 1s with YAHTZEE & ONES closed:
    // - FULL_HOUSE open -> hold 3 dice to roll a pair for 25.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(1, 1, 1, 1, 1),
        rollCount = 1,
        open = setOf(YahtzeeCategory.FULL_HOUSE, YahtzeeCategory.FOUR_OF_A_KIND),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        intent = BotIntent.ChaseFullHouse,
      )

    // - Only FOUR_OF_A_KIND open -> hold 4 dice, reroll 1 for higher kicker.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(1, 1, 1, 1, 1),
        rollCount = 1,
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        intent = BotIntent.BoostKickers,
      )

    // - Only THREE_OF_A_KIND open -> hold 3 dice, reroll 2 for higher kickers.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(1, 1, 1, 1, 1),
        rollCount = 1,
        open = setOf(YahtzeeCategory.THREE_OF_A_KIND),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        intent = BotIntent.BoostKickers,
      )

    // - Only SIXES open -> reroll all 5 dice.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(1, 1, 1, 1, 1),
        rollCount = 1,
        open = setOf(YahtzeeCategory.SIXES),
      ),
    ) shouldBe BotDecision.HoldAndRoll(YahtzeeRules.INITIAL_HELD, intent = BotIntent.RerollAll)
  }

  @Test
  fun holdPriorityFollowsPairsFirstStandardPatternsAndScorecardAwareness() {
    // 1. 4-of-a-kind holds all 4 matching dice when upper/kind/Yahtzee open (HIGH chasing Yahtzee).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(3, 6, 3, 3, 3), rollCount = 1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, false, true, true, true),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseYahtzee,
      )

    // 1b. 4-of-a-kind when ONLY FULL_HOUSE is open holds 3 of the 4 so 2 dice can roll a pair.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(3, 6, 3, 3, 3),
        rollCount = 1,
        open = setOf(YahtzeeCategory.FULL_HOUSE),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, false, true, true, false),
        intent = BotIntent.ChaseFullHouse,
      )

    // 2. 4-in-a-row beats pair when Large Straight open; falls back to pair when straights closed.
    val noStraights =
      YahtzeeCategory.entries.toSet() -
        YahtzeeCategory.SMALL_STRAIGHT -
        YahtzeeCategory.LARGE_STRAIGHT
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(2, 3, 4, 5, 5), rollCount = 1, open = noStraights),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        intent = BotIntent.KeepFace(5),
      )

    // 3. 3-of-a-kind beats 3-in-a-row straight.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(3, 3, 3, 4, 5), rollCount = 1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        intent = BotIntent.KeepFace(3),
      )

    // 4. Two Pair holds both pairs when FULL_HOUSE is open (MODERATE chasing Full House on Roll 1;
    //    use 2s & 4s so the Roll 1 5s/6s near-tie wobble does not apply).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(2, 4, 2, 1, 4), rollCount = 1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, true),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ChaseFullHouse,
      )

    // 4b. Two Pair when FULL_HOUSE is closed holds single best pair (open upper first, then
    // higher).
    val noFullHouse = YahtzeeCategory.entries.toSet() - YahtzeeCategory.FULL_HOUSE
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(2, 5, 2, 1, 5), rollCount = 1, open = noFullHouse),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, true, false, false, true),
        intent = BotIntent.KeepFace(5),
      )

    val noFullHouseOrFives = noFullHouse - YahtzeeCategory.FIVES
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(2, 5, 2, 1, 5), rollCount = 1, open = noFullHouseOrFives),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, false, true, false, false),
        intent = BotIntent.KeepFace(2),
      )

    // 5. Single Pair beats 3-in-a-row (PairsFirst).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(1, 2, 2, 3, 6), rollCount = 1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, true, true, false, false),
        intent = BotIntent.KeepFace(2),
      )

    // 6. When no multiple box rewards the pair, skips pair and holds 3-in-a-row (one die per face).
    val onlyStraights = setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.LARGE_STRAIGHT)
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(2, 2, 3, 4, 6), rollCount = 1, open = onlyStraights),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, false, true, true, false),
        intent = BotIntent.ChaseStraight,
      )

    // 6b. No pair: holds 3-in-a-row (4-5-6) instead of gapped 4-straight (1-2-4-5).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(1, 2, 4, 5, 6), rollCount = 1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, true, true, true),
        intent = BotIntent.ChaseStraight,
      )

    // 6c. Prefers open-ended middle 3-run (2-3-4) over edge run when multiple runs exist.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(1, 2, 3, 5, 6), rollCount = 1, open = onlyStraights),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        intent = BotIntent.ChaseStraight,
      )
  }

  @Test
  fun fallbackHoldFollowsHighestOpenUpperThenChanceFiveSixGuardThenRerollAll() {
    // No pairs and straights closed -> holds highest open upper face present (FOURS over TWOS).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(1, 2, 4, 5, 6),
        rollCount = 1,
        open = setOf(YahtzeeCategory.TWOS, YahtzeeCategory.FOURS, YahtzeeCategory.CHANCE),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, true, false, false),
        intent = BotIntent.KeepFace(4),
      )

    // No open upper matches -> with CHANCE open, holds 5s and 6s.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(1, 2, 4, 5, 6),
        rollCount = 1,
        open = setOf(YahtzeeCategory.CHANCE),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, false, true, true),
        intent = BotIntent.ChaseChance,
      )

    // All 5 dice >= 5 with only CHANCE open -> stops early and scores CHANCE (never all-5-held).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(5, 5, 6, 6, 5),
        rollCount = 1,
        open = setOf(YahtzeeCategory.CHANCE),
      ),
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE)

    // Only CHANCE open with all dice <= 4 -> rerolls all 5 dice.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(1, 2, 3, 4, 2),
        rollCount = 1,
        open = setOf(YahtzeeCategory.CHANCE),
      ),
    ) shouldBe BotDecision.HoldAndRoll(YahtzeeRules.INITIAL_HELD, intent = BotIntent.RerollAll)

    // Only YAHTZEE open with 5 distinct dice -> rerolls all 5 dice.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(1, 2, 4, 5, 6),
        rollCount = 1,
        open = setOf(YahtzeeCategory.YAHTZEE),
      ),
    ) shouldBe BotDecision.HoldAndRoll(YahtzeeRules.INITIAL_HELD, intent = BotIntent.RerollAll)
  }

  @Test
  fun scoringPicksHighestImmediateScoreWithSpecificFirstTieBreaksAndAllowsChance() {
    // 4-of-a-kind tie (4x = 18, 3x = 18, Chance = 18) -> FOUR_OF_A_KIND.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(4, 4, 4, 4, 2), rollCount = 3),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOUR_OF_A_KIND)

    // 3-of-a-kind tie (3x = 27, Chance = 27) -> THREE_OF_A_KIND.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(6, 6, 6, 4, 5), rollCount = 3),
    ) shouldBe BotDecision.Score(YahtzeeCategory.THREE_OF_A_KIND)

    // Upper tie (Chance closed; Sixes = 6, Threes = 6) -> SIXES.
    val noChance = YahtzeeCategory.entries.toSet() - YahtzeeCategory.CHANCE
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(6, 3, 3, 2, 1), rollCount = 3, open = noChance),
    ) shouldBe BotDecision.Score(YahtzeeCategory.SIXES)

    // Allow Chance when it beats every other open box (1+2+4+5+6 = 18 > Sixes 6).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(1, 2, 4, 5, 6), rollCount = 3),
    ) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE)
  }

  @Test
  fun zeroScoreSacrificeFollowsLowValueBandPriority() {
    // Verify band priority: [YAHTZEE] -> [LARGE_STRAIGHT, FOUR_OF_A_KIND] -> [FOURS] ->
    // [SMALL_STRAIGHT, FULL_HOUSE] -> [THREE_OF_A_KIND] on dice [1, 2, 3, 5, 6].
    val expectedBands =
      listOf(
        setOf(YahtzeeCategory.YAHTZEE),
        setOf(YahtzeeCategory.LARGE_STRAIGHT, YahtzeeCategory.FOUR_OF_A_KIND),
        setOf(YahtzeeCategory.FOURS),
        setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.FULL_HOUSE),
        setOf(YahtzeeCategory.THREE_OF_A_KIND),
      )
    val remaining = expectedBands.flatten().toMutableSet()
    val rng = Random(42)
    for (band in expectedBands) {
      repeat(band.size) {
        val decision =
          BeginnerBotStrategy.DEFAULT.decide(
            playingState(dice = listOf(1, 2, 3, 5, 6), rollCount = 3, open = remaining),
            rng,
          ) as BotDecision.Score
        band shouldContain decision.category
        val expectedPacing =
          if (
            decision.category == YahtzeeCategory.YAHTZEE ||
              decision.category == YahtzeeCategory.LARGE_STRAIGHT
          ) {
            BotDecisionPacing.HIGH
          } else {
            BotDecisionPacing.MODERATE
          }
        decision shouldBe
          BotDecision.Score(
            decision.category,
            pacing = expectedPacing,
            intent = BotIntent.ScratchZero(decision.category),
          )
        remaining.remove(decision.category)
      }
    }

    // Verify [ONES, TWOS] -> [YAHTZEE] -> [THREES] band priority on dice [4, 4, 5, 6, 6].
    val topBands =
      listOf(
        setOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS),
        setOf(YahtzeeCategory.YAHTZEE),
        setOf(YahtzeeCategory.THREES),
      )
    val openTop = topBands.flatten().toMutableSet()
    for (band in topBands) {
      repeat(band.size) {
        val decision =
          BeginnerBotStrategy.DEFAULT.decide(
            playingState(dice = listOf(4, 4, 5, 6, 6), rollCount = 3, open = openTop),
            rng,
          ) as BotDecision.Score
        band shouldContain decision.category
        val expectedPacing =
          if (decision.category == YahtzeeCategory.YAHTZEE) {
            BotDecisionPacing.HIGH
          } else {
            BotDecisionPacing.MODERATE
          }
        decision shouldBe
          BotDecision.Score(
            decision.category,
            pacing = expectedPacing,
            intent = BotIntent.ScratchZero(decision.category),
          )
        openTop.remove(decision.category)
      }
    }
  }

  @Test
  fun stickyHoldsPreferAlreadyHeldDuplicatesAcrossRunsAndMultiples() {
    // 4-in-a-row straight: duplicate 3 landed to the left of already-held 3 -> keep existing holds.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(3, 5, 3, 4, 6),
        rollCount = 2,
        held = listOf(false, true, true, true, true),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, true, true, true, true),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseLargeStraight,
      )

    // 3-in-a-row straight: duplicates of 2 and 4 landed to the left -> keep already-held 2, 3, 4.
    val straightsOnly = setOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.LARGE_STRAIGHT)
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(4, 2, 4, 3, 2),
        rollCount = 2,
        open = straightsOnly,
        held = listOf(false, false, true, true, true),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, true, true, true),
        intent = BotIntent.ChaseStraight,
      )

    // Pivoting from held pair of 2s (indices 1, 4) to 2-3-4-5 keeps first held 2 (index 1).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(3, 2, 4, 5, 2),
        rollCount = 2,
        held = listOf(false, true, false, false, true),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, true, false),
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ChaseLargeStraight,
      )

    // 4-of-a-kind when only Full House is open:
    // - 3 already held -> keep exact 3 (0 toggles).
    val fullHouseOnly = setOf(YahtzeeCategory.FULL_HOUSE)
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(5, 2, 5, 5, 5),
        rollCount = 2,
        open = fullHouseOnly,
        held = listOf(false, false, true, true, true),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, true, true, true),
        intent = BotIntent.ChaseFullHouse,
      )

    // - 2 already held -> keep both and add leftmost unheld matching die.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(5, 5, 5, 5, 2),
        rollCount = 2,
        open = fullHouseOnly,
        held = listOf(false, true, false, true, false),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, true, false),
        intent = BotIntent.ChaseFullHouse,
      )

    // - 4 already held -> keep leftmost 3 held dice (drops only index 3).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(5, 5, 5, 5, 2),
        rollCount = 2,
        open = fullHouseOnly,
        held = listOf(true, true, true, true, false),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, false),
        intent = BotIntent.ChaseFullHouse,
      )

    // 5-of-a-kind when Yahtzee & matching upper are closed:
    // - Full House wants 3: keep 3 already-held dice without reshuffling.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(2, 2, 2, 2, 2),
        rollCount = 2,
        open = fullHouseOnly,
        held = listOf(false, true, true, true, false),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, true, true, true, false),
        intent = BotIntent.ChaseFullHouse,
      )

    // - Full House with 4 already held -> keep leftmost 3 held dice (drops only index 4).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(2, 2, 2, 2, 2),
        rollCount = 2,
        open = fullHouseOnly,
        held = listOf(false, true, true, true, true),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, true, true, true, false),
        intent = BotIntent.ChaseFullHouse,
      )

    // - Four of a Kind wants 4: keep 4 already-held dice without reshuffling.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(2, 2, 2, 2, 2),
        rollCount = 2,
        open = setOf(YahtzeeCategory.FOUR_OF_A_KIND),
        held = listOf(false, true, true, true, true),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, true, true, true, true),
        intent = BotIntent.BoostKickers,
      )

    // Unheld duplicates on Roll 1 still pick left-to-right deterministically.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(3, 4, 3, 5, 6), rollCount = 1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, true, true),
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ChaseLargeStraight,
      )
  }

  @Test
  fun suspensePacingClassifiesNearBigHandsJackpotsZeroScratchesAndRoutineMoves() {
    // Near-Yahtzee reroll: HIGH on Roll 1 -> 2, PEAK on Roll 2 -> 3, ROUTINE if Yahtzee is closed.
    BeginnerBotStrategy.DEFAULT.decide(playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 1))
      .pacing shouldBe BotDecisionPacing.HIGH
    BeginnerBotStrategy.DEFAULT.decide(playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 2))
      .pacing shouldBe BotDecisionPacing.PEAK
    val noYahtzee = YahtzeeCategory.entries.toSet() - YahtzeeCategory.YAHTZEE
    BeginnerBotStrategy.DEFAULT.decide(
        playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 2, open = noYahtzee),
      )
      .pacing shouldBe BotDecisionPacing.ROUTINE

    // Near-Large-Straight reroll: HIGH on Roll 1 -> 2, PEAK on Roll 2 -> 3.
    BeginnerBotStrategy.DEFAULT.decide(playingState(dice = listOf(1, 2, 3, 4, 4), rollCount = 1))
      .pacing shouldBe BotDecisionPacing.HIGH
    BeginnerBotStrategy.DEFAULT.decide(playingState(dice = listOf(1, 2, 3, 4, 4), rollCount = 2))
      .pacing shouldBe BotDecisionPacing.PEAK

    // Near-Full-House reroll (Two Pair): MODERATE on Roll 1 -> 2, HIGH on Roll 2 -> 3.
    BeginnerBotStrategy.DEFAULT.decide(playingState(dice = listOf(2, 2, 4, 4, 1), rollCount = 1))
      .pacing shouldBe BotDecisionPacing.MODERATE
    BeginnerBotStrategy.DEFAULT.decide(playingState(dice = listOf(2, 2, 5, 5, 1), rollCount = 2))
      .pacing shouldBe BotDecisionPacing.HIGH

    // Jackpot scores on Roll 3 (not only Roll 1/2 early stops).
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(5, 5, 5, 5, 5), rollCount = 3),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ScoreYahtzee,
      )
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(1, 2, 3, 4, 5), rollCount = 3),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScoreLargeStraight,
      )
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(3, 3, 3, 2, 2), rollCount = 3),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.FULL_HOUSE,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )

    // Forced zero scratches: HIGH for Yahtzee/Large Straight, MODERATE for ordinary categories.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 3,
        open = setOf(YahtzeeCategory.YAHTZEE),
      ),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.YAHTZEE,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScratchZero(YahtzeeCategory.YAHTZEE),
      )
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 3,
        open = setOf(YahtzeeCategory.LARGE_STRAIGHT),
      ),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.LARGE_STRAIGHT,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScratchZero(YahtzeeCategory.LARGE_STRAIGHT),
      )
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(2, 2, 3, 5, 6),
        rollCount = 3,
        open = setOf(YahtzeeCategory.ONES),
      ),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.ONES,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScratchZero(YahtzeeCategory.ONES),
      )

    // Routine non-jackpot positive score stays ROUTINE with null intent; routine pair keeps face.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(dice = listOf(1, 2, 3, 4, 6), rollCount = 3),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.SMALL_STRAIGHT,
        pacing = BotDecisionPacing.ROUTINE,
        intent = null,
      )
    val pairDecision =
      BeginnerBotStrategy.DEFAULT.decide(playingState(dice = listOf(4, 4, 1, 2, 6), rollCount = 2))
    pairDecision.pacing shouldBe BotDecisionPacing.ROUTINE
    pairDecision.intent shouldBe BotIntent.KeepFace(4)
  }

  @Test
  fun telegraphIntentsHandleFullHouseOnlyTriplesAndPairsAndClosedYahtzeeFourOfAKind() {
    val fullHouseOnly = setOf(YahtzeeCategory.FULL_HOUSE)
    BeginnerBotStrategy.DEFAULT.decide(
        playingState(dice = listOf(4, 4, 4, 1, 2), rollCount = 1, open = fullHouseOnly),
      )
      .intent shouldBe BotIntent.ChaseFullHouse
    BeginnerBotStrategy.DEFAULT.decide(
        playingState(dice = listOf(4, 4, 1, 2, 6), rollCount = 1, open = fullHouseOnly),
      )
      .intent shouldBe BotIntent.ChaseFullHouse

    // 4-of-a-kind with Yahtzee closed emits KeepFace (not ChaseYahtzee).
    val noYahtzee = YahtzeeCategory.entries.toSet() - YahtzeeCategory.YAHTZEE
    BeginnerBotStrategy.DEFAULT.decide(
        playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 1, open = noYahtzee),
      )
      .intent shouldBe BotIntent.KeepFace(6)

    // Monkey never emits Telegraph intents.
    MonkeyBotStrategy.decide(playingState(dice = listOf(6, 6, 6, 6, 2), rollCount = 1), Random(42))
      .intent shouldBe null
  }

  @Test
  fun stickySinglePairPrefersHeldPairOnlyWhenPairsAreYahtzeeEquivalent() {
    val yahtzeeOnly = setOf(YahtzeeCategory.YAHTZEE)

    // Only Yahtzee open: already-held pair of 3s stays held over newly rolled pair of 4s.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(3, 3, 4, 4, 1),
        rollCount = 2,
        open = yahtzeeOnly,
        held = listOf(true, true, false, false, false),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, false, false),
        intent = BotIntent.KeepFace(3),
      )

    // Only Yahtzee open on Roll 1 (neither pair held): breaks strict tie randomly across 3s & 4s.
    val yahtzeeTieState =
      playingState(
        dice = listOf(3, 3, 4, 4, 1),
        rollCount = 1,
        open = yahtzeeOnly,
      )
    val chosenFaces =
      (1..40)
        .map { seed ->
          (BeginnerBotStrategy.DEFAULT.decide(yahtzeeTieState, Random(seed)).intent
              as BotIntent.KeepFace)
            .face
        }
        .toSet()
    chosenFaces shouldBe setOf(3, 4)

    // When Three of a Kind is open, higher face genuinely scores more -> switch to 4s.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(3, 3, 4, 4, 1),
        rollCount = 2,
        open = setOf(YahtzeeCategory.YAHTZEE, YahtzeeCategory.THREE_OF_A_KIND),
        held = listOf(true, true, false, false, false),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, true, true, false),
        intent = BotIntent.KeepFace(4),
      )

    // When both upper boxes are open, higher face genuinely scores more -> switch to 4s.
    BeginnerBotStrategy.DEFAULT.decide(
      playingState(
        dice = listOf(3, 3, 4, 4, 1),
        rollCount = 2,
        open = setOf(YahtzeeCategory.THREES, YahtzeeCategory.FOURS),
        held = listOf(true, true, false, false, false),
      ),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, true, true, false),
        intent = BotIntent.KeepFace(4),
      )
  }

  @Test
  fun decideIsReproducibleForSameSeedAndSupportsOneArgOverload() {
    val state = playingState(dice = listOf(2, 4, 2, 1, 4), rollCount = 1)
    BeginnerBotStrategy.DEFAULT.decide(state) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, true, false, true),
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ChaseFullHouse,
      )

    val nearTieState = playingState(dice = listOf(2, 5, 2, 1, 5), rollCount = 1)
    for (seed in 1..25) {
      BeginnerBotStrategy.DEFAULT.decide(nearTieState, Random(seed)) shouldBe
        BeginnerBotStrategy.DEFAULT.decide(nearTieState, Random(seed))
    }
  }

  @Test
  fun nearTiesRandomizeScratchBandsAndRoll1CloseHoldForksWithoutWobblingOnRoll2() {
    // Equivalent zero-scratch band [ONES, TWOS] yields both choices across seeds.
    val scratchState =
      playingState(
        dice = listOf(4, 4, 5, 6, 6),
        rollCount = 3,
        open = setOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS, YahtzeeCategory.YAHTZEE),
      )
    val scratched =
      (1..40)
        .map { seed ->
          (BeginnerBotStrategy.DEFAULT.decide(scratchState, Random(seed)) as BotDecision.Score)
            .category
        }
        .toSet()
    scratched shouldBe setOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS)

    // Roll 1 Two Pair (5s + 2s) wobbles between ChaseFullHouse and KeepFace(5); Roll 2 stays fixed.
    val twoPairRoll1 = playingState(dice = listOf(2, 5, 2, 1, 5), rollCount = 1)
    val twoPairIntents =
      (1..60)
        .map { seed -> BeginnerBotStrategy.DEFAULT.decide(twoPairRoll1, Random(seed)).intent }
        .toSet()
    twoPairIntents shouldBe setOf(BotIntent.ChaseFullHouse, BotIntent.KeepFace(5))

    val twoPairRoll2 = playingState(dice = listOf(2, 5, 2, 1, 5), rollCount = 2)
    for (seed in 1..30) {
      BeginnerBotStrategy.DEFAULT.decide(twoPairRoll2, Random(seed)).intent shouldBe
        BotIntent.ChaseFullHouse
    }

    // Roll 1 low pair + open-ended 2-3-4 wobbles between KeepFace(2) and ChaseStraight; Roll 2
    // stays fixed on KeepFace(2).
    val straightForkRoll1 = playingState(dice = listOf(2, 2, 3, 4, 6), rollCount = 1)
    val straightForkIntents =
      (1..60)
        .map { seed -> BeginnerBotStrategy.DEFAULT.decide(straightForkRoll1, Random(seed)).intent }
        .toSet()
    straightForkIntents shouldBe setOf(BotIntent.KeepFace(2), BotIntent.ChaseStraight)

    val straightForkRoll2 = playingState(dice = listOf(2, 2, 3, 4, 6), rollCount = 2)
    for (seed in 1..30) {
      BeginnerBotStrategy.DEFAULT.decide(straightForkRoll2, Random(seed)).intent shouldBe
        BotIntent.KeepFace(2)
    }
  }

  @Test
  fun eachBeginnerPersonalityExhibitsItsSignatureQuirk() {
    // StraightFan prefers 3-in-a-row over low pairs (1s-3s), keeps high pairs (4s-6s), and respects
    // already-held low pairs on Roll 2.
    val straightFan = BeginnerBotStrategy(BeginnerPersonality.STRAIGHT_FAN)
    straightFan.decide(
      playingState(dice = listOf(1, 2, 2, 3, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, true, false),
        intent = BotIntent.ChaseStraight,
      )
    straightFan
      .decide(playingState(dice = listOf(2, 3, 4, 5, 5), rollCount = 1), Random(1))
      .intent shouldBe BotIntent.ChaseLargeStraight
    straightFan
      .decide(playingState(dice = listOf(1, 2, 3, 5, 5), rollCount = 1), Random(1))
      .intent shouldBe BotIntent.KeepFace(5)
    straightFan
      .decide(
        playingState(
          dice = listOf(1, 2, 2, 3, 6),
          rollCount = 2,
          held = listOf(false, true, true, false, false),
        ),
        Random(1),
      )
      .intent shouldBe BotIntent.KeepFace(2)

    // SafeScorer early-stops on Small Straight even with Large Straight open and scratches
    // Yahtzee/Large Straight before Ones/Twos.
    val safeScorer = BeginnerBotStrategy(BeginnerPersonality.SAFE_SCORER)
    safeScorer.decide(playingState(dice = listOf(2, 3, 4, 5, 5), rollCount = 1), Random(1)) shouldBe
      BotDecision.Score(YahtzeeCategory.SMALL_STRAIGHT)
    val safeScratch =
      safeScorer.decide(
        playingState(
          dice = listOf(4, 4, 5, 6, 6),
          rollCount = 3,
          open =
            setOf(
              YahtzeeCategory.ONES,
              YahtzeeCategory.TWOS,
              YahtzeeCategory.YAHTZEE,
              YahtzeeCategory.LARGE_STRAIGHT,
            ),
        ),
        Random(1),
      ) as BotDecision.Score
    setOf(YahtzeeCategory.YAHTZEE, YahtzeeCategory.LARGE_STRAIGHT) shouldContain
      safeScratch.category

    // YahtzeeDreamer protects Yahtzee past Three of a Kind during zero scratches and swings with a
    // 5s/6s pair on Roll 1 Two Pair when Yahtzee is open.
    val dreamer = BeginnerBotStrategy(BeginnerPersonality.YAHTZEE_DREAMER)
    dreamer.decide(
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 3,
        open = setOf(YahtzeeCategory.YAHTZEE, YahtzeeCategory.THREE_OF_A_KIND),
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.THREE_OF_A_KIND,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScratchZero(YahtzeeCategory.THREE_OF_A_KIND),
      )
    dreamer.decide(playingState(dice = listOf(2, 6, 2, 1, 6), rollCount = 1), Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, true, false, false, true),
        intent = BotIntent.KeepFace(6),
      )
    dreamer
      .decide(playingState(dice = listOf(2, 6, 2, 1, 6), rollCount = 2), Random(1))
      .intent shouldBe BotIntent.ChaseFullHouse

    // UpperHunter prefers an open high upper pair (4s-6s) over Two Pair Full House, favors upper
    // boxes on equal-score ties, and scratches lower longshots before Fours.
    val upperHunter = BeginnerBotStrategy(BeginnerPersonality.UPPER_HUNTER)
    upperHunter.decide(
      playingState(dice = listOf(2, 4, 2, 1, 4), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, true, false, false, true),
        intent = BotIntent.KeepFace(4),
      )
    val noYahtzee = YahtzeeCategory.entries.toSet() - YahtzeeCategory.YAHTZEE
    upperHunter.decide(
      playingState(dice = listOf(4, 4, 4, 4, 4), rollCount = 1, open = noYahtzee),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOURS)
    upperHunter.decide(
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 3,
        open = setOf(YahtzeeCategory.FOURS, YahtzeeCategory.THREE_OF_A_KIND),
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.THREE_OF_A_KIND,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScratchZero(YahtzeeCategory.THREE_OF_A_KIND),
      )

    // HighRoller snubs low pairs (1s-2s) to keep a 6 when Sixes/3oK/4oK is open, unless the low
    // pair is already held on Roll 2.
    val highRoller = BeginnerBotStrategy(BeginnerPersonality.HIGH_ROLLER)
    highRoller.decide(playingState(dice = listOf(1, 2, 6, 4, 2), rollCount = 1), Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, true, false, false),
        intent = BotIntent.KeepFace(6),
      )
    highRoller
      .decide(
        playingState(
          dice = listOf(1, 2, 6, 4, 2),
          rollCount = 2,
          held = listOf(false, true, false, false, true),
        ),
        Random(1),
      )
      .intent shouldBe BotIntent.KeepFace(2)
    highRoller
      .decide(playingState(dice = listOf(1, 3, 6, 4, 3), rollCount = 1), Random(1))
      .intent shouldBe BotIntent.KeepFace(3)
  }

  @Test
  fun assignForPlayersDealsUniquePersonalitiesAndPreservesValidExistingEntries() {
    val sixBots =
      List(YahtzeeRules.MAX_PLAYERS) { idx ->
        PlayerScorecard("Bot ${idx + 1}", type = PlayerType.Bot(BotIntelligence.BEGINNER))
      }
    val dealt = BeginnerPersonality.assignForPlayers(sixBots, random = Random(99))
    dealt.keys shouldBe (0 until 6).toSet()
    dealt.values.toSet() shouldBe BeginnerPersonality.entries.toSet()

    val mixed =
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Bot 2", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Bot 3", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
      )
    val preserved =
      BeginnerPersonality.assignForPlayers(
        players = mixed,
        existing =
          mapOf(
            0 to BeginnerPersonality.BALANCED, // Human -> ignored
            1 to BeginnerPersonality.SAFE_SCORER, // Monkey -> ignored
            2 to BeginnerPersonality.YAHTZEE_DREAMER, // Kept
          ),
        random = Random(7),
      )
    preserved.keys shouldBe setOf(2, 3)
    preserved[2] shouldBe BeginnerPersonality.YAHTZEE_DREAMER
    (preserved[3] != BeginnerPersonality.YAHTZEE_DREAMER).shouldBeTrue()
  }

  @Test
  fun full13RoundGamesCompleteCleanlyAndAllBeginnerPersonalitiesStayInBeginnerBand() {
    val gameCount = 1_500
    val monkeyAvg = simulateAverageGrandTotal(MonkeyBotStrategy, gameCount, Random(2026))
    val balancedAvg =
      simulateAverageGrandTotal(
        BeginnerBotStrategy(BeginnerPersonality.BALANCED),
        gameCount,
        Random(2026),
      )

    // Balanced Beginner should decisively outperform Monkey (~155-185 avg vs ~75-100 avg).
    balancedAvg shouldBeGreaterThan (monkeyAvg + 50.0)
    balancedAvg shouldBeGreaterThan 140.0

    // Every personality must remain genuinely skill-neutral within the Beginner band.
    for (personality in BeginnerPersonality.entries) {
      val avg = simulateAverageGrandTotal(BeginnerBotStrategy(personality), gameCount, Random(2026))
      avg shouldBeGreaterThan (monkeyAvg + 45.0)
      avg shouldBeGreaterThan 140.0
      (abs(avg - balancedAvg) < 15.0).shouldBeTrue()
    }
  }

  private fun playingState(
    dice: List<Int>,
    rollCount: Int,
    open: Set<YahtzeeCategory> = YahtzeeCategory.entries.toSet(),
    held: List<Boolean> = YahtzeeRules.INITIAL_HELD,
  ): YahtzeeGameState {
    val closedScores = (YahtzeeCategory.entries.toSet() - open).associateWith { 5 }
    val player =
      PlayerScorecard(
        name = "Bot 1",
        scores = closedScores,
        type = PlayerType.Bot(BotIntelligence.BEGINNER),
      )
    return YahtzeeGameState(
      phase = GamePhase.PLAYING,
      players = listOf(player),
      currentPlayerIndex = 0,
      dice = dice,
      held = held,
      rollCount = rollCount,
    )
  }

  private fun simulateAverageGrandTotal(
    strategy: BotStrategy,
    gameCount: Int,
    random: Random,
  ): Double {
    var totalScore = 0L
    val players = listOf(SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)))
    repeat(gameCount) {
      var state = YahtzeeRules.startNewGame(players)
      while (state.phase == GamePhase.PLAYING) {
        state = YahtzeeRules.roll(state) { random.nextInt(1, 7) }
        var turnDone = false
        while (!turnDone) {
          when (val decision = strategy.decide(state, random)) {
            is BotDecision.HoldAndRoll -> {
              for (i in 0 until YahtzeeRules.DICE_COUNT) {
                if (state.held[i] != decision.targetHeld[i]) {
                  state = YahtzeeRules.toggleHold(state, i)
                }
              }
              state = YahtzeeRules.roll(state) { random.nextInt(1, 7) }
            }
            is BotDecision.Score -> {
              state.eligibleScores.keys shouldContain decision.category
              state = YahtzeeRules.scoreCategory(state, decision.category)
              turnDone = true
            }
          }
        }
      }
      val card = state.players.single()
      card.isComplete shouldBe true
      totalScore += card.grandTotal
    }
    return totalScore.toDouble() / gameCount
  }
}
