package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/**
 * Casual, pattern-chasing beginner bot strategy ("Beginner").
 *
 * Behavior:
 * - **Early stopping (`ImpatientStops`)**: Always stops early on Rolls 1–2 when holding an open
 *   Yahtzee, Large Straight, Small Straight (even with Large Straight open), Full House, or a
 *   five-of-a-kind with a rewarding open box (`upper`, `4oK`, `3oK`, or `Chance`). Keeps dramatic
 *   1-die jackpot chases (`4-of-a-kind` for `Yahtzee`, `4-in-a-row` for `Large Straight`) rolling,
 *   never stops early on zero-only rolls, and probabilistically stops early on Roll 1 when a "good
 *   enough" hand lands (`4oK` with `Yahtzee` closed, `3oK`, `2+` matching dice for an open upper
 *   box, or `Chance >= 18`) and more often on Roll 2 whenever a positive open box is available.
 * - **Die holding (`SimplerPatterns`, `Sticky`)**: Recognizes obvious multiples (single pairs,
 *   triples, 4-of-a-kind) and made `4-in-a-row` straights when `Large Straight` is open (and `Small
 *   Straight` is closed), treating Two Pair as a single pair (preferring an already-held pair for
 *   Sticky, then open upper / higher face, or random tie). Falls back to the highest matching open
 *   upper face, `5`s/`6`s for `Chance`, or rerolling all 5 dice.
 * - **Scoring (`PlausibleTop`, `NaiveScratches`)**: Always takes obvious made jackpots (`Yahtzee`,
 *   `Large Straight`, `Small Straight`, `Full House`, highest-scoring first). On other positive
 *   rolls, picks uniformly among open categories scoring at least `ceil(maxScore * 0.60)`; on zero
 *   rolls, scratches a random open category.
 * - **Pacing & Intent (`PostHoc`)**: Routes every hold mask and score category through
 *   [BotDecisionAnnotator] so dramatic suspense pacing and typed [BotIntent] telegraphing stay
 *   consistent across intentional strategies.
 */
object BeginnerBotStrategy : BotStrategy {
  private val FOUR_STRAIGHT_RUNS: List<IntRange> = listOf(3..6, 2..5, 1..4)

  override fun decide(
    state: YahtzeeGameState,
    random: Random,
  ): BotDecision {
    val context = validateTurnContext(state)

    if (context.rollCount >= YahtzeeRules.MAX_ROLLS_PER_TURN) {
      return annotateScore(
        context,
        BeginnerScoringPolicy.chooseCategory(context.eligibleScores, random),
      )
    }

    BeginnerScoringPolicy.earlyStopCategory(context, random)?.let { category ->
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
    // 0. Five of a kind when Yahtzee and every rewarding box are closed -> fallback cleanly.
    if (context.faceCounts.size == 1) {
      return chooseFallbackHoldMask(context)
    }

    // 1. 4-of-a-kind.
    chooseFourOfAKindHold(context)?.let {
      return it
    }

    // 2. 4-in-a-row straight (Small Straight already closed; Large Straight open).
    chooseFourStraightHold(context)?.let {
      return it
    }

    // 3. 3-of-a-kind.
    chooseThreeOfAKindHold(context)?.let {
      return it
    }

    // 4. Single pair (including Two Pair treated simply as picking one pair).
    val pairFaces = context.faceCounts.entries.filter { it.value == 2 }.map { it.key }
    selectBestPairFace(context, pairFaces, random)?.let { face ->
      return context.dice.map { it == face }
    }

    // 5. Fallback: highest matching open upper face, 5s/6s for Chance, or reroll all 5.
    return chooseFallbackHoldMask(context)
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
    val present = context.dice.toSet()
    val run =
      FOUR_STRAIGHT_RUNS.firstOrNull { candidate -> candidate.all { it in present } } ?: return null
    return BotHoldMasks.stickyHoldFaces(context.dice, context.held, run)
  }

  private fun chooseThreeOfAKindHold(context: BotTurnContext): List<Boolean>? {
    val face = context.faceCounts.entries.firstOrNull { it.value == 3 }?.key ?: return null
    if (!hasAnyMultipleCategory(face, context.openCategories)) return null
    return context.dice.map { it == face }
  }

  private fun selectBestPairFace(
    context: BotTurnContext,
    pairFaces: List<Int>,
    random: Random,
  ): Int? {
    val open = context.openCategories
    val eligible = pairFaces.filter { hasAnyMultipleCategory(it, open) }
    if (eligible.size <= 1) return eligible.firstOrNull()

    // Sticky: prefer whichever eligible pair already has more held dice.
    val heldCounts = eligible.associateWith { face ->
      context.dice.indices.count { context.dice[it] == face && context.held[it] }
    }
    val maxHeld = heldCounts.values.max()
    val stickyCandidates = eligible.filter { heldCounts.getValue(it) == maxHeld }
    if (stickyCandidates.size == 1) return stickyCandidates.single()

    val faceValueMatters =
      YahtzeeCategory.THREE_OF_A_KIND in open || YahtzeeCategory.FOUR_OF_A_KIND in open
    val anyOpenUpper = stickyCandidates.any { YahtzeeCategory.forFace(it) in open }
    if (anyOpenUpper || faceValueMatters) {
      return stickyCandidates
        .sortedWith(
          compareByDescending<Int> { YahtzeeCategory.forFace(it) in open }.thenByDescending { it },
        )
        .first()
    }

    return stickyCandidates[random.nextInt(stickyCandidates.size)]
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
}
