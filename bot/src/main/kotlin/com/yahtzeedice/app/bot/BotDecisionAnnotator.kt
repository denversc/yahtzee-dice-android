package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules

/**
 * Pure post-hoc classifier deriving dramatic [BotDecisionPacing] and semantic [BotIntent] metadata
 * for intentional `:bot` strategies.
 *
 * Separating annotation from strategy search lets any intentional strategy return pure score
 * categories or hold masks while sharing consistent UI telegraphing and suspense pacing.
 */
internal object BotDecisionAnnotator {
  /** Annotates a committed [category] scoring [points] with jackpot / zero-scratch metadata. */
  fun annotateScore(
    category: YahtzeeCategory,
    points: Int,
  ): BotDecision.Score {
    val (pacing, intent) =
      when {
        points == 0 -> {
          val zeroPacing =
            if (category == YahtzeeCategory.YAHTZEE || category == YahtzeeCategory.LARGE_STRAIGHT) {
              BotDecisionPacing.HIGH
            } else {
              BotDecisionPacing.MODERATE
            }
          zeroPacing to BotIntent.ScratchZero(category)
        }
        category == YahtzeeCategory.YAHTZEE -> BotDecisionPacing.PEAK to BotIntent.ScoreYahtzee
        category == YahtzeeCategory.LARGE_STRAIGHT ->
          BotDecisionPacing.HIGH to BotIntent.ScoreLargeStraight
        category == YahtzeeCategory.FULL_HOUSE ->
          BotDecisionPacing.MODERATE to BotIntent.ScoreFullHouse
        else -> BotDecisionPacing.ROUTINE to null
      }
    return BotDecision.Score(category = category, pacing = pacing, intent = intent)
  }

  /**
   * Classifies a [targetHeld] mask against the current [context] to emit dramatic pacing and
   * semantic [BotIntent].
   */
  fun annotateHold(
    context: BotTurnContext,
    targetHeld: List<Boolean>,
  ): BotDecision.HoldAndRoll {
    require(targetHeld.size == YahtzeeRules.DICE_COUNT) {
      "Expected ${YahtzeeRules.DICE_COUNT} hold flags, got ${targetHeld.size}"
    }
    require(targetHeld.any { !it }) { "At least one die must be unheld when rolling again" }

    val heldDice = context.dice.filterIndexed { index, _ -> targetHeld[index] }
    if (heldDice.isEmpty()) {
      return BotDecision.HoldAndRoll(
        targetHeld = targetHeld,
        pacing = BotDecisionPacing.ROUTINE,
        intent = BotIntent.RerollAll,
      )
    }

    val open = context.openCategories
    val isFinalRollChase = context.rollCount == YahtzeeRules.MAX_ROLLS_PER_TURN - 1
    val heldCounts = heldDice.groupingBy { it }.eachCount()

    val (pacing, intent) =
      when {
        heldCounts.size == 1 -> {
          val face = heldCounts.keys.single()
          classifySingleFaceHold(
            face = face,
            heldCount = heldDice.size,
            totalOfFaceInDice = context.faceCounts.getValue(face),
            open = open,
            isFinalRollChase = isFinalRollChase,
          )
        }

        // Two Pair (2 + 2) with Full House open -> 1 die away from Full House.
        heldDice.size == 4 &&
          heldCounts.size == 2 &&
          heldCounts.values.all { it == 2 } &&
          YahtzeeCategory.FULL_HOUSE in open -> {
          val chasePacing =
            if (isFinalRollChase) BotDecisionPacing.HIGH else BotDecisionPacing.MODERATE
          chasePacing to BotIntent.ChaseFullHouse
        }

        // Four distinct faces within a 5-face straight window (consecutive or 1-gap draw).
        heldDice.size == 4 &&
          heldCounts.size == 4 &&
          isStraightWindow(heldCounts.keys, maxSpan = 4) &&
          (YahtzeeCategory.LARGE_STRAIGHT in open || YahtzeeCategory.SMALL_STRAIGHT in open) -> {
          if (YahtzeeCategory.LARGE_STRAIGHT in open) {
            val chasePacing =
              if (isFinalRollChase) BotDecisionPacing.PEAK else BotDecisionPacing.HIGH
            chasePacing to BotIntent.ChaseLargeStraight
          } else {
            BotDecisionPacing.ROUTINE to BotIntent.ChaseStraight
          }
        }

        // Three of a kind + 1 kicker (3 + 1): Full House draw or kicker boost.
        heldDice.size == 4 && heldCounts.size == 2 && heldCounts.values.any { it == 3 } ->
          when {
            YahtzeeCategory.FULL_HOUSE in open -> {
              val chasePacing =
                if (isFinalRollChase) BotDecisionPacing.HIGH else BotDecisionPacing.MODERATE
              chasePacing to BotIntent.ChaseFullHouse
            }
            YahtzeeCategory.THREE_OF_A_KIND in open ->
              BotDecisionPacing.ROUTINE to BotIntent.BoostKickers
            else -> BotDecisionPacing.ROUTINE to highDiceIntent(open)
          }

        // Three distinct faces forming a 3-die straight draw when a straight category is open.
        heldDice.size == 3 &&
          heldCounts.size == 3 &&
          isStraightWindow(heldCounts.keys, maxSpan = 3) &&
          (YahtzeeCategory.SMALL_STRAIGHT in open || YahtzeeCategory.LARGE_STRAIGHT in open) ->
          BotDecisionPacing.ROUTINE to BotIntent.ChaseStraight

        // Two distinct faces in a tight straight window when only straight scoring applies (e.g.
        // holding [5, 6] as a straight seed with Chance, 5s/6s, and 3oK/4oK closed).
        heldDice.size == 2 &&
          heldCounts.size == 2 &&
          isStraightWindow(heldCounts.keys, maxSpan = 2) &&
          (YahtzeeCategory.SMALL_STRAIGHT in open || YahtzeeCategory.LARGE_STRAIGHT in open) &&
          YahtzeeCategory.CHANCE !in open &&
          YahtzeeCategory.THREE_OF_A_KIND !in open &&
          YahtzeeCategory.FOUR_OF_A_KIND !in open &&
          heldCounts.keys.none { YahtzeeCategory.forFace(it) in open } ->
          BotDecisionPacing.ROUTINE to BotIntent.ChaseStraight

        // Unmatched high dice (5s & 6s): Chance chase if Chance is open, else generic high dice.
        heldDice.all { it >= 5 } -> BotDecisionPacing.ROUTINE to highDiceIntent(open)

        // Two distinct faces in a tight straight window when a straight category is open.
        heldDice.size == 2 &&
          heldCounts.size == 2 &&
          isStraightWindow(heldCounts.keys, maxSpan = 2) &&
          (YahtzeeCategory.SMALL_STRAIGHT in open || YahtzeeCategory.LARGE_STRAIGHT in open) ->
          BotDecisionPacing.ROUTINE to BotIntent.ChaseStraight

        // Fallback for any other multi-face hold.
        else -> BotDecisionPacing.ROUTINE to highDiceIntent(open)
      }

    return BotDecision.HoldAndRoll(targetHeld = targetHeld, pacing = pacing, intent = intent)
  }

  private fun classifySingleFaceHold(
    face: Int,
    heldCount: Int,
    totalOfFaceInDice: Int,
    open: Set<YahtzeeCategory>,
    isFinalRollChase: Boolean,
  ): Pair<BotDecisionPacing, BotIntent> {
    val droppedMatching = totalOfFaceInDice > heldCount
    if (droppedMatching) {
      return when {
        heldCount == 3 && YahtzeeCategory.FULL_HOUSE in open ->
          BotDecisionPacing.ROUTINE to BotIntent.ChaseFullHouse
        YahtzeeCategory.FOUR_OF_A_KIND in open || YahtzeeCategory.THREE_OF_A_KIND in open ->
          BotDecisionPacing.ROUTINE to BotIntent.BoostKickers
        else -> BotDecisionPacing.ROUTINE to BotIntent.KeepFace(face)
      }
    }

    return when {
      heldCount == 4 && YahtzeeCategory.YAHTZEE in open -> {
        val chasePacing = if (isFinalRollChase) BotDecisionPacing.PEAK else BotDecisionPacing.HIGH
        chasePacing to BotIntent.ChaseYahtzee
      }
      hasUpperKindOrYahtzee(face, open) -> BotDecisionPacing.ROUTINE to BotIntent.KeepFace(face)
      YahtzeeCategory.FULL_HOUSE in open && heldCount in 2..3 ->
        BotDecisionPacing.ROUTINE to BotIntent.ChaseFullHouse
      face >= 5 -> BotDecisionPacing.ROUTINE to highDiceIntent(open)
      else -> BotDecisionPacing.ROUTINE to BotIntent.KeepFace(face)
    }
  }

  private fun highDiceIntent(open: Set<YahtzeeCategory>): BotIntent =
    if (YahtzeeCategory.CHANCE in open) BotIntent.ChaseChance else BotIntent.KeepHighDice

  private fun isStraightWindow(
    faces: Set<Int>,
    maxSpan: Int,
  ): Boolean = faces.max() - faces.min() <= maxSpan
}
