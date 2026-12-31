package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/**
 * High-skill, scoreboard-aware advanced bot strategy ("Advanced", `UpgradedHeuristics`, calibrated
 * to `~229–235` solo avg).
 *
 * Behavior:
 * - **`SqueezeEveryRoll` & `CalculatedBreak`**: Never settles on Roll 2 "good enough" stops;
 *   intentionally breaks made high Full Houses (`5`s/`6`s on Roll 1, `6`s on Roll 2 when justified)
 *   and any comeback Full House when banking `25` leaves the bot short of its target and a
 *   higher-upside box is live, emitting [BotIntent.BreakFullHouse] with [BotDecisionPacing.HIGH].
 * - **`ReclaimSharpHolds` & `RerollAllWeakPairs`**: Reclaims sharp Roll 1–2 holds
 *   (`GappedStraights`, `PreferHighSingles`, `UpperOverTwoPair`, low-quad Full House splits, `Three
 *   of a Kind` kicker holds, `2-die` straight seeds) and tosses dead low Roll 1 pairs when `Full
 *   House` is closed and high-value boxes remain open.
 * - **`ClinicalRoll3AndBonus`**: Uses full opportunity-cost reservation costs, strong `PaceAware`
 *   Upper Bonus accounting, tight `Chance` `SafetyNet` protection through Round 10, and ruthless
 *   `SmartDumps` to protect high upper boxes and `Chance`.
 * - **Multiplayer Scoreboard (`LateGame`, `BothWays`, `Realistic`, `ReuseTemperaments`)**: Shares
 *   [BotScoreboardAnalyzer] and all 4 [BotTemperament] postures with Intermediate.
 * - **Telegraph & Suspense (`HandPriority`, `EnrichedSuspense`)**: Emits [BotIntent.BreakFullHouse]
 *   at [BotDecisionPacing.HIGH] and preserves jackpot/high-drama cues on top of mode cues.
 */
class AdvancedBotStrategy(
  val temperament: BotTemperament = BotTemperament.BALANCED,
) : BotStrategy {
  private val profile: AdvancedTemperamentProfile =
    AdvancedTemperamentProfile.forAdvanced(temperament)
  private val scoringPolicy: AdvancedScoringPolicy = AdvancedScoringPolicy(profile)
  private val holdPolicy: AdvancedHoldPolicy = AdvancedHoldPolicy(profile)

  override fun decide(
    state: YahtzeeGameState,
    random: Random,
  ): BotDecision {
    val context = validateTurnContext(state)
    val pace = UpperBonusPace.analyze(context.player)
    val scoreboard = BotScoreboardAnalyzer.analyze(state, profile)

    if (context.rollCount >= YahtzeeRules.MAX_ROLLS_PER_TURN) {
      val choice = scoringPolicy.chooseCategory(context, pace, scoreboard, random)
      return annotateScore(context, pace, choice)
    }

    val allOpponentsComplete =
      state.players.size > 1 &&
        state.players.indices.all { idx ->
          idx == state.currentPlayerIndex || state.players[idx].isComplete
        }
    scoringPolicy.earlyStop(context, pace, scoreboard, allOpponentsComplete, random)?.let { choice
      ->
      return annotateScore(context, pace, choice)
    }

    val holdChoice = holdPolicy.chooseHold(context, pace, scoreboard, random)
    return if (holdChoice != null) {
      annotateHold(context, scoreboard, holdChoice)
    } else {
      val fallbackChoice = scoringPolicy.chooseCategory(context, pace, scoreboard, random)
      annotateScore(context, pace, fallbackChoice)
    }
  }

  private fun annotateScore(
    context: BotTurnContext,
    pace: UpperBonusPace,
    choice: AdvancedScoreChoice,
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
    if (choice.reason == AdvancedScoreReason.SMART_DUMP) {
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
    if (choice.reason == AdvancedScoreReason.PROTECT_LEAD && points > 0) {
      return BotDecision.Score(
        category = category,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ProtectLead,
      )
    }

    // 7. Standard fallback (forced ScratchZero or routine positive score).
    return BotDecisionAnnotator.annotateScore(category, points)
  }

  private fun annotateHold(
    context: BotTurnContext,
    scoreboard: ScoreboardAssessment,
    choice: AdvancedHoldChoice,
  ): BotDecision.HoldAndRoll {
    if (choice.reason == AdvancedHoldReason.BREAK_FULL_HOUSE) {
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
      AdvancedHoldReason.COMEBACK_SWING -> {
        val comebackPacing =
          if (isFinalRollChase) BotDecisionPacing.HIGH else BotDecisionPacing.MODERATE
        base.copy(
          pacing = maxOf(base.pacing, comebackPacing),
          intent = BotIntent.ComebackSwing,
        )
      }
      AdvancedHoldReason.CHASE_UPPER_BONUS -> {
        val face = choice.upperBonusFace
        if (face != null) {
          base.copy(intent = BotIntent.ChaseUpperBonus(face))
        } else {
          base
        }
      }
      AdvancedHoldReason.PROTECT_LEAD -> {
        if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD && choice.targetHeld.any { it }) {
          base.copy(intent = BotIntent.ProtectLead)
        } else {
          base
        }
      }
      AdvancedHoldReason.STANDARD -> base
      AdvancedHoldReason.BREAK_FULL_HOUSE -> error("Handled above")
    }
  }

  companion object {
    /** Default [BotTemperament.BALANCED] strategy instance. */
    val DEFAULT: AdvancedBotStrategy = AdvancedBotStrategy(BotTemperament.BALANCED)
  }
}
