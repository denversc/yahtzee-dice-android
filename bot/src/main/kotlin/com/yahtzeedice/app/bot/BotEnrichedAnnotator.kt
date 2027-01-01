package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules

/** Semantic reason attached to a score choice before `HandPriority` annotation. */
internal enum class BotScoreReason {
  STANDARD,
  SMART_DUMP,
  PROTECT_LEAD,
}

/** Category selection result produced by strategic scoring policies. */
internal data class BotScoreChoice(
  val category: YahtzeeCategory,
  val reason: BotScoreReason = BotScoreReason.STANDARD,
)

/** Semantic strategic reason driving a Roll 1–2 hold decision before `HandPriority` annotation. */
internal enum class BotHoldReason {
  STANDARD,
  CHASE_UPPER_BONUS,
  COMEBACK_SWING,
  PROTECT_LEAD,
  BREAK_FULL_HOUSE,
}

/** Hold mask and strategic reason produced by strategic hold policies. */
internal data class BotHoldChoice(
  val targetHeld: List<Boolean>,
  val reason: BotHoldReason = BotHoldReason.STANDARD,
  val upperBonusFace: Int? = null,
  val breakFullHouseFace: Int? = null,
)

/**
 * Shared `HandPriority` and `EnrichedSuspense` annotator for strategic `:bot` tiers
 * ([IntermediateBotStrategy] and [AdvancedBotStrategy]).
 *
 * Layers strategic cues ([BotIntent.BreakFullHouse], [BotIntent.ClinchUpperBonus],
 * [BotIntent.SmartDump], [BotIntent.ComebackSwing], [BotIntent.ChaseUpperBonus], and
 * [BotIntent.ProtectLead]) over [BotDecisionAnnotator] while keeping jackpot scores and high-drama
 * hand chases on top whenever modes overlap.
 */
internal object BotEnrichedAnnotator {
  fun annotateScore(
    context: BotTurnContext,
    pace: UpperBonusPace,
    choice: BotScoreChoice,
  ): BotDecision.Score {
    val category = choice.category
    val points = context.eligibleScores.getValue(category)

    // HandPriority 1: Yahtzee (50).
    if (category == YahtzeeCategory.YAHTZEE && points > 0) {
      return BotDecision.Score(
        category = category,
        pacing = BotDecisionPacing.PEAK,
        intent = BotIntent.ScoreYahtzee,
      )
    }

    // HandPriority 2: Large Straight (40).
    if (category == YahtzeeCategory.LARGE_STRAIGHT && points > 0) {
      return BotDecision.Score(
        category = category,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ScoreLargeStraight,
      )
    }

    // HandPriority 3: ClinchUpperBonus (63+ -> +35) outranks ProtectLead and SmartDump.
    if (pace.wouldClinch(category, points)) {
      return BotDecision.Score(
        category = category,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.ClinchUpperBonus,
      )
    }

    // HandPriority 4: Full House (25).
    if (category == YahtzeeCategory.FULL_HOUSE && points > 0) {
      return BotDecision.Score(
        category = category,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScoreFullHouse,
      )
    }

    // 5. SmartDump: deliberate cheap dump or strategic 0 scratch.
    if (choice.reason == BotScoreReason.SMART_DUMP) {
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

    // 6. ProtectLead: defensive late-game score.
    if (choice.reason == BotScoreReason.PROTECT_LEAD && points > 0) {
      return BotDecision.Score(
        category = category,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )
    }

    // 7. Standard fallback (forced ScratchZero or routine positive score).
    return BotDecisionAnnotator.annotateScore(category, points)
  }

  fun annotateHold(
    context: BotTurnContext,
    scoreboard: ScoreboardAssessment,
    choice: BotHoldChoice,
  ): BotDecision.HoldAndRoll {
    if (choice.reason == BotHoldReason.BREAK_FULL_HOUSE) {
      return BotDecision.HoldAndRoll(
        targetHeld = choice.targetHeld,
        pacing = BotDecisionPacing.HIGH,
        intent = BotIntent.BreakFullHouse(requireNotNull(choice.breakFullHouseFace)),
      )
    }

    val base = BotDecisionAnnotator.annotateHold(context, choice.targetHeld)
    val isFinalRollChase = context.rollCount == YahtzeeRules.MAX_ROLLS_PER_TURN - 1

    // HandPriority: unmistakable high-drama hand chases stay on top of scoreboard/bonus cues.
    if (
      base.intent == BotIntent.ChaseYahtzee ||
        base.intent == BotIntent.ChaseLargeStraight ||
        (base.intent == BotIntent.ChaseFullHouse && base.pacing >= BotDecisionPacing.MODERATE)
    ) {
      return base
    }

    return when (choice.reason) {
      BotHoldReason.COMEBACK_SWING -> {
        val comebackPacing =
          if (isFinalRollChase) BotDecisionPacing.HIGH else BotDecisionPacing.MODERATE
        base.copy(
          pacing = maxOf(base.pacing, comebackPacing),
          intent = BotIntent.ComebackSwing,
        )
      }
      BotHoldReason.CHASE_UPPER_BONUS -> {
        val face = choice.upperBonusFace
        if (face != null) {
          base.copy(intent = BotIntent.ChaseUpperBonus(face))
        } else {
          base
        }
      }
      BotHoldReason.PROTECT_LEAD -> {
        if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD && choice.targetHeld.any { it }) {
          base.copy(intent = BotIntent.ProtectLead)
        } else {
          base
        }
      }
      BotHoldReason.STANDARD -> base
      BotHoldReason.BREAK_FULL_HOUSE -> error("Handled above")
    }
  }
}
