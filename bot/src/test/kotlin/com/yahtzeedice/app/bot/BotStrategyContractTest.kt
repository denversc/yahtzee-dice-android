package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.random.Random
import org.junit.Test

/** Shared contract suite run across every concrete [BotStrategy] implementation. */
class BotStrategyContractTest {

  private val allStrategies: List<BotStrategy> =
    listOf(
      MonkeyBotStrategy,
      BeginnerBotStrategy,
      IntermediateBotStrategy.DEFAULT,
      AdvancedBotStrategy.DEFAULT,
      ExpertBotStrategy.DEFAULT,
    ) +
      BotTemperament.entries.map(::IntermediateBotStrategy) +
      BotTemperament.entries.map(::AdvancedBotStrategy)

  @Test
  fun decideValidatesGamePhaseRollCountPlayerAndOpenCategoriesForEveryStrategy() {
    val base = playingState(dice = listOf(1, 2, 3, 4, 5), rollCount = 1)
    val completed = playingState(dice = listOf(1, 2, 3, 4, 5), rollCount = 1, open = emptySet())

    for (strategy in allStrategies) {
      shouldThrow<IllegalArgumentException> {
        strategy.decide(base.copy(phase = GamePhase.SETUP), Random(1))
      }
      shouldThrow<IllegalArgumentException> {
        strategy.decide(base.copy(phase = GamePhase.GAME_OVER), Random(1))
      }
      shouldThrow<IllegalArgumentException> {
        strategy.decide(base.copy(rollCount = 0), Random(1))
      }
      shouldThrow<IllegalArgumentException> {
        strategy.decide(base.copy(rollCount = YahtzeeRules.MAX_ROLLS_PER_TURN + 1), Random(1))
      }
      shouldThrow<IllegalArgumentException> {
        strategy.decide(base.copy(currentPlayerIndex = 1), Random(1))
      }
      shouldThrow<IllegalArgumentException> { strategy.decide(completed, Random(1)) }
    }
  }

  @Test
  fun rollCountThreeAlwaysScoresAnOpenCategoryForEveryStrategy() {
    val state =
      playingState(
        dice = listOf(2, 2, 4, 5, 6),
        rollCount = YahtzeeRules.MAX_ROLLS_PER_TURN,
        open = setOf(YahtzeeCategory.TWOS, YahtzeeCategory.CHANCE, YahtzeeCategory.YAHTZEE),
      )

    for (strategy in allStrategies) {
      val decision = strategy.decide(state, Random(42))
      val score = decision.shouldBeInstanceOf<BotDecision.Score>()
      state.eligibleScores.keys shouldContain score.category
    }
  }

  @Test
  fun decideOneArgOverloadDelegatesToDefaultRandomAndSupportsSamConversion() {
    val state =
      playingState(
        dice = listOf(1, 2, 3, 4, 5),
        rollCount = YahtzeeRules.MAX_ROLLS_PER_TURN,
      )

    for (strategy in allStrategies) {
      val score = strategy.decide(state).shouldBeInstanceOf<BotDecision.Score>()
      state.eligibleScores.keys shouldContain score.category
    }

    var capturedRandom: Random? = null
    val customStrategy = BotStrategy { _, random ->
      capturedRandom = random
      BotDecision.Score(YahtzeeCategory.CHANCE)
    }
    customStrategy.decide(state) shouldBe BotDecision.Score(YahtzeeCategory.CHANCE)
    capturedRandom shouldBe Random.Default
  }

  @Test
  fun full13RoundSingleBotGameCompletesCleanlyForEveryStrategy() {
    val players = listOf(SetupPlayer("Solo Bot", PlayerType.Bot(BotIntelligence.BEGINNER)))

    for ((index, strategy) in allStrategies.withIndex()) {
      val result = simulateBotGame(players, Random(2026 + index)) { strategy }

      result.finalState.phase shouldBe GamePhase.GAME_OVER
      result.turnsScored shouldBe YahtzeeCategory.entries.size
      result.finalState.canUndo shouldBe false

      val scorecard = result.finalState.players.single()
      scorecard.isComplete shouldBe true
      scorecard.scores.keys shouldBe YahtzeeCategory.entries.toSet()
      scorecard.scores.values.all { it >= 0 } shouldBe true
      scorecard.grandTotal shouldBe scorecard.upperTotal + scorecard.lowerSubtotal
    }
  }

  @Test
  fun full13RoundSixBotGameCompletesCleanlyAcrossAllIntelligenceTiers() {
    val players =
      List(YahtzeeRules.MAX_PLAYERS) { idx ->
        SetupPlayer(
          name = "Bot ${idx + 1}",
          type = PlayerType.Bot(BotIntelligence.entries[idx % BotIntelligence.entries.size]),
        )
      }
    val result = simulateBotGame(players, Random(9001))

    result.finalState.phase shouldBe GamePhase.GAME_OVER
    result.turnsScored shouldBe YahtzeeRules.MAX_PLAYERS * YahtzeeCategory.entries.size
    result.finalState.canUndo shouldBe false
    result.finalState.players.size shouldBe YahtzeeRules.MAX_PLAYERS
    result.finalState.players.forEach { scorecard ->
      scorecard.isComplete shouldBe true
      scorecard.scores.keys shouldBe YahtzeeCategory.entries.toSet()
      scorecard.scores.values.all { it >= 0 } shouldBe true
      scorecard.grandTotal shouldBe scorecard.upperTotal + scorecard.lowerSubtotal
    }
  }
}
