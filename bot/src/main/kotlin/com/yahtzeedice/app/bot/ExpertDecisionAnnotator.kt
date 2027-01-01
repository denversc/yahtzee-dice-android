package com.yahtzeedice.app.bot

import com.yahtzeedice.app.bot.expert.ExpertTurnEvaluator
import com.yahtzeedice.app.bot.expert.ExpertTurnScratch
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules

/**
 * Pure post-hoc commentary and suspense annotator for [ExpertBotStrategy].
 *
 * Strictly preserves the raw `category` or `targetHeld` chosen by [ExpertTurnEvaluator] without
 * ever altering gameplay or consuming randomness. Counterfactual neural-value tables (`V_solo` for
 * late-game multiplayer divergence and `V_solo(openMask, 63)` for Upper Bonus hold pivots) are
 * requested lazily only after higher-priority cues and fast checks fail to resolve the intent.
 */
internal object ExpertDecisionAnnotator {
  /** Minimum solo-EV sacrifice (in points) for hold-vs-hold or category-switch divergence. */
  internal const val SOLO_DIVERGENCE_MIN_PTS: Float = 1.0f

  /** Minimum solo-EV gap (in points) for clear early-stop vs roll-on divergence. */
  internal const val SOLO_STOP_DIVERGENCE_MIN_PTS: Float = 0.25f

  /**
   * Minimum counterfactual EV gain (in points) under clinched bonus to flag an upper-bonus pivot.
   */
  internal const val BONUS_PIVOT_MIN_PTS: Float = 0.5f

  private val DEFAULT_SCOREBOARD_CONFIG: BotScoreboardConfig =
    BotTemperamentProfile.forIntermediate(BotTemperament.BALANCED)

  fun annotate(
    state: YahtzeeGameState,
    context: BotTurnContext,
    rawDecision: BotDecision,
    openMask: Int,
    cappedUpper: Int,
    primaryOutcomeValues: FloatArray,
    counterfactualScratch: () -> ExpertTurnScratch,
    soloOutcomeValues: () -> FloatArray,
    clinchedSoloOutcomeValues: () -> FloatArray,
  ): BotDecision =
    when (rawDecision) {
      is BotDecision.Score ->
        annotateScore(
          state = state,
          context = context,
          decision = rawDecision,
          openMask = openMask,
          primaryOutcomeValues = primaryOutcomeValues,
          counterfactualScratch = counterfactualScratch,
          soloOutcomeValues = soloOutcomeValues,
        )
      is BotDecision.HoldAndRoll ->
        annotateHold(
          state = state,
          context = context,
          decision = rawDecision,
          openMask = openMask,
          cappedUpper = cappedUpper,
          counterfactualScratch = counterfactualScratch,
          soloOutcomeValues = soloOutcomeValues,
          clinchedSoloOutcomeValues = clinchedSoloOutcomeValues,
        )
    }

  internal fun annotateScore(
    state: YahtzeeGameState,
    context: BotTurnContext,
    decision: BotDecision.Score,
    openMask: Int,
    primaryOutcomeValues: FloatArray,
    counterfactualScratch: () -> ExpertTurnScratch,
    soloOutcomeValues: () -> FloatArray,
  ): BotDecision.Score {
    val category = decision.category
    val points = context.eligibleScores.getValue(category)

    // 1. JackpotFirst: Yahtzee (50).
    if (category == YahtzeeCategory.YAHTZEE && points > 0) {
      return BotDecision.Score(
        category = category,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ScoreYahtzee,
      )
    }

    // 2. JackpotFirst: Large Straight (40).
    if (category == YahtzeeCategory.LARGE_STRAIGHT && points > 0) {
      return BotDecision.Score(
        category = category,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScoreLargeStraight,
      )
    }

    val pace = UpperBonusPace.analyze(context.player)
    val isMultiplayer = state.players.size >= 2
    val openCount = YahtzeeDiceMath.openCountTable[openMask]
    val isTerminalMultiplayer = isMultiplayer && openCount == 1 && allOpponentsComplete(state)

    // 3. SealWin: Round 13 final score locking outright 1st place over all finished opponents.
    if (isTerminalMultiplayer) {
      val bonusDelta =
        if (pace.wouldClinch(category, points)) YahtzeeRules.UPPER_BONUS_POINTS else 0
      val myFinalTotal = context.player.grandTotal + points + bonusDelta
      if (myFinalTotal > maxOpponentGrandTotal(state)) {
        return BotDecision.Score(
          category = category,
          pacing = BotDecisionPacing.PEAK,
          intent = BotIntent.SealWin,
        )
      }
    }

    // 4. ClinchUpperBonus (63+ -> +35).
    if (pace.wouldClinch(category, points)) {
      return BotDecision.Score(
        category = category,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ClinchUpperBonus,
      )
    }

    // 5. Full House (25).
    if (category == YahtzeeCategory.FULL_HOUSE && points > 0) {
      return BotDecision.Score(
        category = category,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )
    }

    // 6. QuietFinish: terminal Round 13 turn whose final rank is already fixed across all slots.
    if (
      isTerminalMultiplayer && hasUniformTerminalOutcome(category.ordinal, primaryOutcomeValues)
    ) {
      return BotDecision.Score(
        category = category,
        pacing = BotDecisionPacing.ROUTINE,
        intent = null,
      )
    }

    // 7. SmartDump: strategic 0 scratch or cheap low-upper dump passing up higher raw points.
    val maxRawPoints = context.eligibleScores.values.max()
    val isSmartDump =
      (points == 0 && maxRawPoints > 0) ||
        (points < maxRawPoints &&
          when (category) {
            YahtzeeCategory.ONES -> points in 1..2
            YahtzeeCategory.TWOS -> points in 1..4
            YahtzeeCategory.THREES -> points == 3
            else -> false
          })
    if (isSmartDump) {
      val dumpPacing =
        if (category == YahtzeeCategory.YAHTZEE || category == YahtzeeCategory.LARGE_STRAIGHT) {
          BotDecisionPacing.HIGH
        } else {
          BotDecisionPacing.MODERATE
        }
      return BotDecision.Score(
        category = category,
        pacing = dumpPacing,
        intent = BotIntent.SmartDump(category),
      )
    }

    // 8. ModelPlusBoard ProtectLead: late-game defensive divergence from solo EV.
    if (
      isMultiplayer && points > 0 && openCount <= DEFAULT_SCOREBOARD_CONFIG.lateGameActivationTurns
    ) {
      val scoreboard = BotScoreboardAnalyzer.analyze(state, DEFAULT_SCOREBOARD_CONFIG)
      if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
        val diceIndex = YahtzeeDiceMath.diceToIndex(context.dice)
        val cf =
          ExpertTurnEvaluator.evaluateScoreCounterfactual(
            diceIndex = diceIndex,
            rollCount = context.rollCount,
            openMask = openMask,
            chosenCategoryOrdinal = category.ordinal,
            outcomeValues = soloOutcomeValues(),
            scratch = counterfactualScratch(),
          )
        val earlyStopDiverged =
          context.rollCount < YahtzeeRules.MAX_ROLLS_PER_TURN &&
            cf.bestHoldEv > cf.stopVal + SOLO_STOP_DIVERGENCE_MIN_PTS
        val categorySwitchDiverged =
          cf.bestCatOrdinal != category.ordinal &&
            cf.bestCatEv > cf.chosenCatEv + SOLO_DIVERGENCE_MIN_PTS &&
            points > YahtzeeDiceMath.score(diceIndex, cf.bestCatOrdinal)
        val diverged = earlyStopDiverged || categorySwitchDiverged
        if (diverged) {
          return BotDecision.Score(
            category = category,
            pacing = BotDecisionPacing.MODERATE,
            intent = BotIntent.ProtectLead,
          )
        }
      }
    }

    // 9. Standard fallback (forced ScratchZero or routine positive score).
    return BotDecisionAnnotator.annotateScore(category, points)
  }

  internal fun annotateHold(
    state: YahtzeeGameState,
    context: BotTurnContext,
    decision: BotDecision.HoldAndRoll,
    openMask: Int,
    cappedUpper: Int,
    counterfactualScratch: () -> ExpertTurnScratch,
    soloOutcomeValues: () -> FloatArray,
    clinchedSoloOutcomeValues: () -> FloatArray,
  ): BotDecision.HoldAndRoll {
    val targetHeld = decision.targetHeld
    val heldDice = context.dice.filterIndexed { index, _ -> targetHeld[index] }
    val heldCounts = heldDice.groupingBy { it }.eachCount()

    // 1. BreakFullHouse: passing up an open made Full House (25) to keep a single face.
    if ((context.eligibleScores[YahtzeeCategory.FULL_HOUSE] ?: 0) > 0 && heldCounts.size == 1) {
      return BotDecision.HoldAndRoll(
        targetHeld = targetHeld,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(heldCounts.keys.single()),
      )
    }

    // 2. HandPriority: unmistakable high-drama hand chases stay on top of strategic cues.
    val base = BotDecisionAnnotator.annotateHold(context, targetHeld)
    if (
      base.intent == BotIntent.ChaseYahtzee ||
        base.intent == BotIntent.ChaseLargeStraight ||
        (base.intent == BotIntent.ChaseFullHouse && base.pacing >= BotDecisionPacing.MODERATE)
    ) {
      return base
    }

    // 3. BreakSmallStraight (NonStraightOnly): breaking an open made Small Straight (30) for a
    //    non-straight line (chasing Large Straight already returned in Step 2).
    if (
      (context.eligibleScores[YahtzeeCategory.SMALL_STRAIGHT] ?: 0) > 0 &&
        base.intent != BotIntent.ChaseStraight
    ) {
      return BotDecision.HoldAndRoll(
        targetHeld = targetHeld,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakSmallStraight,
      )
    }

    // 4. ModelPlusBoard (ComebackSwing / ProtectLead): late-game multiplayer divergence from solo.
    val isMultiplayer = state.players.size >= 2
    val openCount = YahtzeeDiceMath.openCountTable[openMask]
    if (isMultiplayer && openCount <= DEFAULT_SCOREBOARD_CONFIG.lateGameActivationTurns) {
      val scoreboard = BotScoreboardAnalyzer.analyze(state, DEFAULT_SCOREBOARD_CONFIG)
      val shouldEvaluateSolo =
        scoreboard.mode == ScoreboardMode.COMEBACK_SWING ||
          (scoreboard.mode == ScoreboardMode.PROTECT_LEAD && targetHeld.any { it })
      if (shouldEvaluateSolo) {
        val diceIndex = YahtzeeDiceMath.diceToIndex(context.dice)
        val chosenHoldIdx = YahtzeeDiceMath.holdToIndex(context.dice, targetHeld)
        val cf =
          ExpertTurnEvaluator.evaluateHoldCounterfactual(
            diceIndex = diceIndex,
            rollCount = context.rollCount,
            openMask = openMask,
            chosenHoldIndex = chosenHoldIdx,
            outcomeValues = soloOutcomeValues(),
            scratch = counterfactualScratch(),
          )
        val soloWantedEarlyStop =
          cf.stopVal >= cf.bestHoldEv - ExpertTurnEvaluator.tieTolerance(cf.bestHoldEv) &&
            cf.stopVal > cf.chosenHoldEv + SOLO_STOP_DIVERGENCE_MIN_PTS
        val soloPreferredOtherHold = cf.bestHoldEv > cf.chosenHoldEv + SOLO_DIVERGENCE_MIN_PTS
        if (soloWantedEarlyStop || soloPreferredOtherHold) {
          return when (scoreboard.mode) {
            ScoreboardMode.COMEBACK_SWING -> {
              val isFinalRollChase = context.rollCount == YahtzeeRules.MAX_ROLLS_PER_TURN - 1
              val comebackPacing =
                if (isFinalRollChase) BotDecisionPacing.HIGH else BotDecisionPacing.MODERATE
              base.copy(
                pacing = maxOf(base.pacing, comebackPacing),
                intent = BotIntent.ComebackSwing,
              )
            }
            ScoreboardMode.PROTECT_LEAD -> base.copy(intent = BotIntent.ProtectLead)
            ScoreboardMode.NEUTRAL -> base
          }
        }
      }
    }

    // 5. HybridBonus (ChaseUpperBonus): fast high-salience checks plus lazy V_solo(openMask, 63)
    //    pivot confirmation.
    if (heldCounts.size == 1) {
      val face = heldCounts.keys.single()
      val upperCat = YahtzeeCategory.forFace(face)
      if (
        context.faceCounts.getValue(face) == heldDice.size && upperCat in context.openCategories
      ) {
        val pace = UpperBonusPace.analyze(context.player)
        if (pace.isRealisticallyReachable) {
          if (
            pace.wouldClinch(upperCat, heldDice.size * face) ||
              heldDice.size >= 3 ||
              (face >= 4 && pace.parDelta < 0)
          ) {
            return base.copy(intent = BotIntent.ChaseUpperBonus(face))
          }
          if (cappedUpper < YahtzeeDiceMath.UPPER_BONUS_CAP) {
            val diceIndex = YahtzeeDiceMath.diceToIndex(context.dice)
            val chosenHoldIdx = YahtzeeDiceMath.holdToIndex(context.dice, targetHeld)
            val cf =
              ExpertTurnEvaluator.evaluateHoldCounterfactual(
                diceIndex = diceIndex,
                rollCount = context.rollCount,
                openMask = openMask,
                chosenHoldIndex = chosenHoldIdx,
                outcomeValues = clinchedSoloOutcomeValues(),
                scratch = counterfactualScratch(),
              )
            val clinchedBestEv = maxOf(cf.stopVal, cf.bestHoldEv)
            if (clinchedBestEv > cf.chosenHoldEv + BONUS_PIVOT_MIN_PTS) {
              return base.copy(intent = BotIntent.ChaseUpperBonus(face))
            }
          }
        }
      }
    }

    // 6. Standard fallback.
    return base
  }

  private fun allOpponentsComplete(state: YahtzeeGameState): Boolean {
    for (p in state.players.indices) {
      if (p == state.currentPlayerIndex) continue
      if (!state.players[p].isComplete) return false
    }
    return true
  }

  private fun maxOpponentGrandTotal(state: YahtzeeGameState): Int {
    var maxTotal = Int.MIN_VALUE
    for (p in state.players.indices) {
      if (p == state.currentPlayerIndex) continue
      val total = state.players[p].grandTotal
      if (total > maxTotal) maxTotal = total
    }
    return maxTotal
  }

  private fun hasUniformTerminalOutcome(
    categoryOrdinal: Int,
    primaryOutcomeValues: FloatArray,
  ): Boolean {
    val scores = YahtzeeDiceMath.categoryAchievableScores(categoryOrdinal)
    val base = categoryOrdinal * YahtzeeDiceMath.MAX_SCORE_SLOTS
    var minOutcome = Float.POSITIVE_INFINITY
    var maxOutcome = Float.NEGATIVE_INFINITY
    for (slot in scores.indices) {
      val v = primaryOutcomeValues[base + slot]
      if (v < minOutcome) minOutcome = v
      if (v > maxOutcome) maxOutcome = v
    }
    return maxOutcome - minOutcome <= ExpertTurnEvaluator.TIE_EPSILON
  }
}
