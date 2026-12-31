package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/**
 * Greedy, scorecard-aware beginner bot strategy ("Beginner").
 *
 * Behavior:
 * - **Early stopping (`MadeHands`)**: Stops early on Rolls 1 and 2 when holding an open Yahtzee,
 *   Large Straight, Full House, Small Straight (when Large Straight is already filled, or always
 *   for [BeginnerPersonality.SAFE_SCORER]), or a five-of-a-kind whose rewarding upper/high-face box
 *   cannot be improved.
 * - **Die holding (`Aware`, `Standard`, `PairsFirst`, `HighestOpen`, `Sticky`)**: Recognizes
 *   multiples, Two Pair toward Full House, and 3/4-die consecutive straights (only when a rewarding
 *   category is still open), falling back to holding the highest matching open upper face (or
 *   `5`s/`6`s for `Chance`), and preferring already-held dice when selecting among duplicate faces
 *   or equivalent Yahtzee-only pairs.
 * - **Personality (`TieBreaks` / `NearTies` + 6 hidden `Quirks`)**: Applies subtle, skill-neutral
 *   per-bot tendencies ([BeginnerPersonality]) and breaks strict ties, equivalent zero-scratch
 *   bands, and select Roll 1 near-equal hold forks using [random].
 * - **Scoring (`SpecificFirst`, `LowValue`, `Allow` Chance)**: Picks the highest immediate open
 *   score, breaking ties toward more specific categories (or open upper categories for
 *   [BeginnerPersonality.UPPER_HUNTER]), and scratches the lowest-value / hardest-to-hit open
 *   category tier first when all open categories score zero.
 * - **Pacing & Intent (`PostHoc`)**: Routes every hold mask and score category through
 *   [BotDecisionAnnotator] so dramatic suspense pacing and typed [BotIntent] telegraphing stay
 *   consistent across intentional strategies.
 */
class BeginnerBotStrategy(
  val personality: BeginnerPersonality = BeginnerPersonality.BALANCED,
) : BotStrategy {
  private val profile: BeginnerPersonalityProfile =
    BeginnerPersonalityProfile.forPersonality(personality)
  private val scoringPolicy: BeginnerScoringPolicy = BeginnerScoringPolicy(profile)

  override fun decide(
    state: YahtzeeGameState,
    random: Random,
  ): BotDecision {
    val context = validateTurnContext(state)

    if (context.rollCount >= YahtzeeRules.MAX_ROLLS_PER_TURN) {
      return annotateScore(context, scoringPolicy.chooseCategory(context.eligibleScores, random))
    }

    scoringPolicy.earlyStopCategory(context, random)?.let { category ->
      return annotateScore(context, category)
    }

    val targetHeld = chooseHoldMask(context, random)
    return if (targetHeld != null) {
      BotDecisionAnnotator.annotateHold(context, targetHeld)
    } else {
      annotateScore(context, YahtzeeCategory.CHANCE)
    }
  }

  private fun annotateScore(
    context: BotTurnContext,
    category: YahtzeeCategory,
  ): BotDecision.Score =
    BotDecisionAnnotator.annotateScore(category, context.eligibleScores.getValue(category))

  private fun chooseHoldMask(
    context: BotTurnContext,
    random: Random,
  ): List<Boolean>? {
    // 0. Five of a kind when Yahtzee & matching upper box are closed (and face < 6).
    if (context.faceCounts.size == 1) {
      return chooseFiveOfAKindHold(context)
    }

    // 1. 4-of-a-kind.
    chooseFourOfAKindHold(context)?.let {
      return it
    }

    // 2. 4-in-a-row straight (Small Straight made with Large Straight open).
    chooseFourStraightHold(context)?.let {
      return it
    }

    // 3. 3-of-a-kind.
    chooseThreeOfAKindHold(context)?.let {
      return it
    }

    // 4. Two Pair -> Full House (with personality and Roll 1 near-tie forks toward a high pair).
    val pairFaces = context.faceCounts.entries.filter { it.value == 2 }.map { it.key }
    chooseTwoPairHold(context, pairFaces, random)?.let {
      return it
    }

    // 5. Single Pair and 3-in-a-row Straight (evaluated together for quirks and Roll 1 near-ties).
    choosePairOrThreeStraightHold(context, pairFaces, random)?.let {
      return it
    }

    // 6. Fallback: HighestOpen upper face, or 5s/6s for Chance (null -> score Chance), or reroll.
    return chooseFallbackHoldMask(context)
  }

  private fun chooseFiveOfAKindHold(context: BotTurnContext): List<Boolean>? {
    val face = context.faceCounts.keys.single()
    val open = context.openCategories
    return when {
      YahtzeeCategory.FULL_HOUSE in open ->
        BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 3)
      YahtzeeCategory.FOUR_OF_A_KIND in open ->
        BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 4)
      YahtzeeCategory.THREE_OF_A_KIND in open ->
        BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 3)
      else -> chooseFallbackHoldMask(context)
    }
  }

  private fun chooseFourOfAKindHold(context: BotTurnContext): List<Boolean>? {
    val face = context.faceCounts.entries.firstOrNull { it.value == 4 }?.key ?: return null
    val open = context.openCategories
    return when {
      hasUpperKindOrYahtzee(face, open) -> context.dice.map { it == face }
      YahtzeeCategory.FULL_HOUSE in open ->
        BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 3)
      else -> null
    }
  }

  private fun chooseFourStraightHold(context: BotTurnContext): List<Boolean>? {
    if (YahtzeeCategory.LARGE_STRAIGHT !in context.openCategories) return null
    val run = findFirstRun(context.dice, FOUR_STRAIGHT_RUNS) ?: return null
    return BotHoldMasks.stickyHoldFaces(context.dice, context.held, run)
  }

  private fun chooseThreeOfAKindHold(context: BotTurnContext): List<Boolean>? {
    val face = context.faceCounts.entries.firstOrNull { it.value == 3 }?.key ?: return null
    if (!hasAnyMultipleCategory(face, context.openCategories)) return null
    return context.dice.map { it == face }
  }

  private fun chooseTwoPairHold(
    context: BotTurnContext,
    pairFaces: List<Int>,
    random: Random,
  ): List<Boolean>? {
    if (pairFaces.size != 2 || YahtzeeCategory.FULL_HOUSE !in context.openCategories) return null
    val open = context.openCategories
    val highPairFace = pairFaces.max()
    val highOpenUpperPair =
      pairFaces.filter { it >= 4 && YahtzeeCategory.forFace(it) in open }.maxOrNull()
    val preferSingleHighPair =
      when {
        profile.prefersHighPairOverTwoPairOnRoll1Yahtzee &&
          context.rollCount == 1 &&
          YahtzeeCategory.YAHTZEE in open &&
          highPairFace >= 5 -> highPairFace
        profile.prefersOpenHighUpperPairOverTwoPair &&
          highOpenUpperPair != null &&
          !isPairFullyHeld(context.dice, context.held, pairFaces.min()) -> highOpenUpperPair
        context.rollCount == 1 &&
          highPairFace >= 5 &&
          YahtzeeCategory.forFace(highPairFace) in open &&
          random.nextFloat() < NEAR_TIE_WOBBLE_PROBABILITY -> highPairFace
        else -> null
      }
    if (preferSingleHighPair != null) {
      return context.dice.map { it == preferSingleHighPair }
    }
    val pairSet = pairFaces.toSet()
    return context.dice.map { it in pairSet }
  }

  private fun choosePairOrThreeStraightHold(
    context: BotTurnContext,
    pairFaces: List<Int>,
    random: Random,
  ): List<Boolean>? {
    val open = context.openCategories
    val bestPairFace = selectBestPairFace(context, pairFaces, random)
    val threeStraightRun =
      if (YahtzeeCategory.SMALL_STRAIGHT in open || YahtzeeCategory.LARGE_STRAIGHT in open) {
        findFirstRun(context.dice, THREE_STRAIGHT_RUNS)
      } else {
        null
      }

    if (bestPairFace != null) {
      val pairHeld = isPairFullyHeld(context.dice, context.held, bestPairFace)
      val yieldToStraightByQuirk =
        threeStraightRun != null &&
          bestPairFace <= profile.maxPairFaceYieldedToThreeStraight &&
          !pairHeld
      if (!yieldToStraightByQuirk) {
        if (
          bestPairFace <= profile.maxPairFaceYieldedToSix &&
            !pairHeld &&
            6 in context.dice &&
            hasSixReward(open)
        ) {
          return context.dice.map { it == 6 }
        }
        val yieldToStraightByWobble =
          context.rollCount == 1 &&
            bestPairFace <= 3 &&
            threeStraightRun in OPEN_ENDED_THREE_STRAIGHT_RUNS &&
            random.nextFloat() < NEAR_TIE_WOBBLE_PROBABILITY
        if (!yieldToStraightByWobble) {
          return context.dice.map { it == bestPairFace }
        }
      }
    }

    return threeStraightRun?.let { BotHoldMasks.stickyHoldFaces(context.dice, context.held, it) }
  }

  private fun chooseFallbackHoldMask(context: BotTurnContext): List<Boolean>? {
    val open = context.openCategories
    val highestOpenUpperFace =
      (6 downTo 1).firstOrNull { face ->
        face in context.dice && YahtzeeCategory.forFace(face) in open
      }
    if (highestOpenUpperFace != null) {
      return context.dice.map { it == highestOpenUpperFace }
    }

    if (YahtzeeCategory.CHANCE in open) {
      val highMask = context.dice.map { it >= 5 }
      return if (highMask.all { it }) null else highMask
    }

    return YahtzeeRules.INITIAL_HELD
  }

  private fun selectBestPairFace(
    context: BotTurnContext,
    pairFaces: List<Int>,
    random: Random,
  ): Int? {
    val open = context.openCategories
    val eligible = pairFaces.filter { hasAnyMultipleCategory(it, open) }
    if (eligible.size <= 1) return eligible.firstOrNull()

    val faceValueMatters =
      YahtzeeCategory.THREE_OF_A_KIND in open || YahtzeeCategory.FOUR_OF_A_KIND in open
    val anyOpenUpper = eligible.any { YahtzeeCategory.forFace(it) in open }
    if (anyOpenUpper || faceValueMatters) {
      return eligible
        .sortedWith(
          compareByDescending<Int> { YahtzeeCategory.forFace(it) in open }.thenByDescending { it },
        )
        .first()
    }

    // Neither pair has an open upper box and neither 3oK nor 4oK is open (only Yahtzee/Full House
    // applies): prefer whichever pair already has more held dice (Sticky), and break exact ties
    // randomly via `random`.
    val heldCounts = eligible.associateWith { face ->
      context.dice.indices.count { context.dice[it] == face && context.held[it] }
    }
    val maxHeld = heldCounts.values.max()
    val tied = eligible.filter { heldCounts.getValue(it) == maxHeld }
    return if (tied.size == 1) tied.single() else tied[random.nextInt(tied.size)]
  }

  private fun isPairFullyHeld(
    dice: List<Int>,
    held: List<Boolean>,
    face: Int,
  ): Boolean = dice.indices.count { dice[it] == face && held[it] } >= 2

  private fun hasSixReward(open: Set<YahtzeeCategory>): Boolean =
    YahtzeeCategory.SIXES in open ||
      YahtzeeCategory.THREE_OF_A_KIND in open ||
      YahtzeeCategory.FOUR_OF_A_KIND in open

  private fun findFirstRun(
    dice: List<Int>,
    candidateRuns: List<IntRange>,
  ): IntRange? {
    val present = dice.toSet()
    return candidateRuns.firstOrNull { run -> run.all { it in present } }
  }

  companion object {
    /** Default [BeginnerPersonality.BALANCED] strategy instance. */
    val DEFAULT: BeginnerBotStrategy = BeginnerBotStrategy(BeginnerPersonality.BALANCED)

    internal const val NEAR_TIE_WOBBLE_PROBABILITY = 0.25f

    private val FOUR_STRAIGHT_RUNS: List<IntRange> = listOf(3..6, 2..5, 1..4)
    private val THREE_STRAIGHT_RUNS: List<IntRange> = listOf(3..5, 2..4, 4..6, 1..3)
    private val OPEN_ENDED_THREE_STRAIGHT_RUNS: Set<IntRange> = setOf(3..5, 2..4)
  }
}
