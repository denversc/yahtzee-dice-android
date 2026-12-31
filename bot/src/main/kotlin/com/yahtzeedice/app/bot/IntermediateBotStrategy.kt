package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/**
 * Full-game, scoreboard-aware intermediate bot strategy ("Intermediate", calibrated to `~202–204`
 * avg).
 *
 * Behavior:
 * - **Upper Bonus (`PaceAware`, `ChaseLowerOverUpper`)**: Tracks progress toward `63+` (`+35`) via
 *   [UpperBonusPace], chasing high open upper dice on holds and clinching `63+` whenever
 *   immediately available while preferring higher raw lower scores on Roll 3.
 * - **`Chance` Discipline (`SafetyNet`, `RelaxChanceFloor`)**: Protects `Chance` through Round 7
 *   against weak sums (`< 18–20`), rescues decent junk rolls (`15+`) when every other open box
 *   scores `0`, and plays freely from Round 8 onward.
 * - **Standard Holds (`Sticky`)**: Plays multiples, `Two Pair` → `Full House`, and consecutive 3-
 *   and 4-straights (reserving gapped straights, `PreferHighSingles`, `UpperOverTwoPair`, kicker
 *   boosts, and `BreakFullHouse` for Advanced).
 * - **Roll 2 Good-Enough Stops (`Roll2GoodEnoughStops`)**: Settles on Roll 2 for solid `4oK >= 20`
 *   (with `Yahtzee` closed), `3oK >= 20` (with `Full House` closed), or `3×` of an open `4`s/`5`s/
 *   `6`s box—without ever sacrificing a live `Yahtzee` quad chase or `Large Straight` upgrade.
 * - **Roll 3 Damage Control (`GreedyRoll3`, `SimplerScratchOrder`)**: Favors immediate raw points
 *   (with a small close-call near-tie band), protects `Chance` via cheap `Ones`/`Twos` dumps or
 *   strategic longshot `0` scratches, and uses smart zero-scratch ordering on forced `0` rolls.
 * - **Multiplayer Scoreboard (`LateGame`, `BothWays`, `Realistic`, `TemperamentBased`)**: Adapts to
 *   projected standings in the final 4–5 rounds—swinging for realistic rank climbs, tightening to
 *   protect close leads, and applying hidden [IntermediateTemperament] final-turn tie attitudes.
 * - **Telegraph & Suspense (`Enriched`, `HandPriority`, `EnrichedSuspense`)**: Layers the 5
 *   Intermediate cues over [BotDecisionAnnotator] while keeping jackpot and high-drama hand cues on
 *   top whenever modes overlap.
 */
class IntermediateBotStrategy(
  val temperament: IntermediateTemperament = IntermediateTemperament.BALANCED,
) : BotStrategy {
  private val profile: IntermediateTemperamentProfile =
    IntermediateTemperamentProfile.forTemperament(temperament)
  private val scoringPolicy: IntermediateScoringPolicy = IntermediateScoringPolicy(profile)
  private val holdPolicy: IntermediateHoldPolicy = IntermediateHoldPolicy(profile)

  override fun decide(
    state: YahtzeeGameState,
    random: Random,
  ): BotDecision {
    val context = validateTurnContext(state)
    val pace = UpperBonusPace.analyze(context.player)
    val scoreboard = IntermediateScoreboardAnalyzer.analyze(state, profile)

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
    choice: IntermediateScoreChoice,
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
    if (choice.reason == IntermediateScoreReason.SMART_DUMP) {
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
    if (choice.reason == IntermediateScoreReason.PROTECT_LEAD && points > 0) {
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
    choice: IntermediateHoldChoice,
  ): BotDecision.HoldAndRoll {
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
      IntermediateHoldReason.COMEBACK_SWING -> {
        val comebackPacing =
          if (isFinalRollChase) BotDecisionPacing.HIGH else BotDecisionPacing.MODERATE
        base.copy(
          pacing = maxOf(base.pacing, comebackPacing),
          intent = BotIntent.ComebackSwing,
        )
      }
      IntermediateHoldReason.CHASE_UPPER_BONUS -> {
        val face = choice.upperBonusFace
        if (face != null) {
          base.copy(intent = BotIntent.ChaseUpperBonus(face))
        } else {
          base
        }
      }
      IntermediateHoldReason.PROTECT_LEAD -> {
        if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD && choice.targetHeld.any { it }) {
          base.copy(intent = BotIntent.ProtectLead)
        } else {
          base
        }
      }
      IntermediateHoldReason.STANDARD -> base
    }
  }

  companion object {
    /** Default [IntermediateTemperament.BALANCED] strategy instance. */
    val DEFAULT: IntermediateBotStrategy = IntermediateBotStrategy(IntermediateTemperament.BALANCED)
  }
}
