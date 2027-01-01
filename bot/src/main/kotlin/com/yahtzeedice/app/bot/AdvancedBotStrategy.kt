package com.yahtzeedice.app.bot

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
 *   and any comeback Full House when banking `25` leaves the bot's projected finish short of its
 *   target and a non-mandatory higher-upside box is live, emitting [BotIntent.BreakFullHouse] with
 *   [BotDecisionPacing.HIGH].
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
 *   at [BotDecisionPacing.HIGH] and preserves jackpot/high-drama cues on top of mode cues via
 *   [BotEnrichedAnnotator].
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
      return BotEnrichedAnnotator.annotateScore(context, pace, choice)
    }

    val allOpponentsComplete =
      state.players.size > 1 &&
        state.players.indices.all { idx ->
          idx == state.currentPlayerIndex || state.players[idx].isComplete
        }
    scoringPolicy.earlyStop(context, pace, scoreboard, allOpponentsComplete, random)?.let { choice
      ->
      return BotEnrichedAnnotator.annotateScore(context, pace, choice)
    }

    return when (val outcome = holdPolicy.chooseHold(context, pace, scoreboard, random)) {
      is AdvancedHoldOutcome.Hold ->
        BotEnrichedAnnotator.annotateHold(context, scoreboard, outcome.choice)
      is AdvancedHoldOutcome.ScoreImmediate ->
        BotEnrichedAnnotator.annotateScore(context, pace, outcome.choice)
    }
  }

  companion object {
    /** Default [BotTemperament.BALANCED] strategy instance. */
    val DEFAULT: AdvancedBotStrategy = AdvancedBotStrategy(BotTemperament.BALANCED)
  }
}
