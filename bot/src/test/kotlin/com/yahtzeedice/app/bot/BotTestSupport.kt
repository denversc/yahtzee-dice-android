package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import kotlin.random.Random

internal data class SimulatedGameResult(
  val finalState: YahtzeeGameState,
  val turnsScored: Int,
)

internal fun playingState(
  dice: List<Int>,
  rollCount: Int,
  open: Set<YahtzeeCategory> = YahtzeeCategory.entries.toSet(),
  held: List<Boolean> = YahtzeeRules.INITIAL_HELD,
  intelligence: BotIntelligence = BotIntelligence.BEGINNER,
): YahtzeeGameState {
  val closedScores = (YahtzeeCategory.entries.toSet() - open).associateWith { 5 }
  val player =
    PlayerScorecard(
      name = "Bot 1",
      scores = closedScores,
      type = PlayerType.Bot(intelligence),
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

internal fun simulateBotGame(
  players: List<SetupPlayer>,
  random: Random,
  strategyFor: (PlayerScorecard) -> BotStrategy = { player ->
    BotStrategies.resolve(requireNotNull(player.botIntelligence))
  },
): SimulatedGameResult {
  var state = YahtzeeRules.startNewGame(players)
  var turnsScored = 0

  while (state.phase == GamePhase.PLAYING) {
    state = YahtzeeRules.roll(state) { random.nextInt(1, 7) }
    state.rollCount shouldBe 1

    var turnComplete = false
    while (!turnComplete) {
      val currentPlayer = requireNotNull(state.currentPlayer)
      val strategy = strategyFor(currentPlayer)
      when (val decision = strategy.decide(state, random)) {
        is BotDecision.HoldAndRoll -> {
          val previousRollCount = state.rollCount
          state = YahtzeeRules.setHeld(state, decision.targetHeld)
          state.held shouldBe decision.targetHeld
          state = YahtzeeRules.roll(state) { random.nextInt(1, 7) }
          state.rollCount shouldBe previousRollCount + 1
        }
        is BotDecision.Score -> {
          state.eligibleScores.keys shouldContain decision.category
          state = YahtzeeRules.scoreCategory(state, decision.category)
          turnsScored += 1
          turnComplete = true
        }
      }
    }
  }

  return SimulatedGameResult(finalState = state, turnsScored = turnsScored)
}

internal fun simulateAverageGrandTotal(
  strategy: BotStrategy,
  gameCount: Int,
  random: Random,
): Double {
  var totalScore = 0L
  val players = listOf(SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)))
  repeat(gameCount) {
    val result = simulateBotGame(players, random) { strategy }
    val card = result.finalState.players.single()
    card.isComplete shouldBe true
    totalScore += card.grandTotal
  }
  return totalScore.toDouble() / gameCount
}

internal class ScriptedRandom(
  private val intSequence: Iterator<Int> = emptyList<Int>().iterator(),
  private val booleanSequence: Iterator<Boolean> = emptyList<Boolean>().iterator(),
  private val floatSequence: Iterator<Float> = emptyList<Float>().iterator(),
) : Random() {
  var intCalls: Int = 0
    private set

  var booleanCalls: Int = 0
    private set

  var floatCalls: Int = 0
    private set

  val intBounds: MutableList<Int> = mutableListOf()

  override fun nextBits(bitCount: Int): Int {
    error("Unexpected nextBits($bitCount) call")
  }

  override fun nextInt(until: Int): Int {
    intCalls += 1
    intBounds += until
    val next = intSequence.next()
    require(next in 0 until until) { "Scripted int $next out of 0..<$until" }
    return next
  }

  override fun nextBoolean(): Boolean {
    booleanCalls += 1
    return booleanSequence.next()
  }

  override fun nextFloat(): Float {
    floatCalls += 1
    return floatSequence.next()
  }
}
