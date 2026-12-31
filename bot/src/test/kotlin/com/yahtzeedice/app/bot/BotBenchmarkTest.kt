package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Test

class BotBenchmarkTest {

  private data class SoloStats(
    val avgGrandTotal: Double,
    val upperBonusRate: Double,
    val avgChance: Double,
  )

  private fun simulateSoloStats(
    strategy: BotStrategy,
    gameCount: Int,
    random: Random,
  ): SoloStats {
    var totalScore = 0L
    var upperBonuses = 0
    var totalChance = 0L
    val players = listOf(SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.INTERMEDIATE)))
    repeat(gameCount) {
      val result = simulateBotGame(players, random) { strategy }
      val card = result.finalState.players.single()
      totalScore += card.grandTotal
      if (card.upperBonus > 0) upperBonuses += 1
      totalChance += card.scores.getValue(YahtzeeCategory.CHANCE)
    }
    return SoloStats(
      avgGrandTotal = totalScore.toDouble() / gameCount,
      upperBonusRate = upperBonuses.toDouble() / gameCount,
      avgChance = totalChance.toDouble() / gameCount,
    )
  }

  @Test
  fun allBeginnerPersonalitiesDecisivelyBeatMonkeyAndStayInBeginnerBand() {
    val gameCount = 1_500
    val monkeyAvg = simulateAverageGrandTotal(MonkeyBotStrategy, gameCount, Random(2026))
    val averagesByPersonality =
      BeginnerPersonality.entries.associateWith { personality ->
        simulateAverageGrandTotal(BeginnerBotStrategy(personality), gameCount, Random(2026))
      }
    val balancedAvg = averagesByPersonality.getValue(BeginnerPersonality.BALANCED)

    // Balanced Beginner should decisively outperform Monkey (~204 avg vs ~97 avg).
    balancedAvg shouldBeGreaterThan (monkeyAvg + 50.0)
    balancedAvg shouldBeGreaterThan 140.0

    // Every personality must remain genuinely skill-neutral within the Beginner band.
    for ((_, avg) in averagesByPersonality) {
      avg shouldBeGreaterThan (monkeyAvg + 45.0)
      avg shouldBeGreaterThan 140.0
      (abs(avg - balancedAvg) < 15.0).shouldBeTrue()
    }
  }

  @Test
  fun allIntermediateTemperamentsDecisivelyBeatBeginnerAndStayTightlyGrouped() {
    val gameCount = 2_000
    val beginnerStats = simulateSoloStats(BeginnerBotStrategy.DEFAULT, gameCount, Random(2026))
    val statsByTemperament =
      IntermediateTemperament.entries.associateWith { temperament ->
        simulateSoloStats(IntermediateBotStrategy(temperament), gameCount, Random(2026))
      }
    val balancedIntermediateAvg =
      statsByTemperament.getValue(IntermediateTemperament.BALANCED).avgGrandTotal

    // Every Intermediate temperament decisively outperforms Beginner (+15+ pts above Beginner,
    // staying below ~235 so crisp headroom remains for Advanced and Expert), hits the +35 Upper
    // Bonus dramatically more often, protects Chance better, and stays within +-8 pts of BALANCED.
    for ((_, stats) in statsByTemperament) {
      stats.avgGrandTotal shouldBeGreaterThan (beginnerStats.avgGrandTotal + 15.0)
      stats.avgGrandTotal shouldBeLessThan 235.0
      stats.upperBonusRate shouldBeGreaterThan (beginnerStats.upperBonusRate + 0.25)
      stats.avgChance shouldBeGreaterThan (beginnerStats.avgChance + 2.0)
      (abs(stats.avgGrandTotal - balancedIntermediateAvg) <= 8.0).shouldBeTrue()
    }
  }

  @Test
  fun intermediateDecisivelyBeatsBeginnerHeadToHeadInTwoAndFourPlayerTables() {
    val twoPlayerGames = 1_500
    val rng2p = Random(4040)
    var intermediateWins2p = 0
    val players2p =
      listOf(
        SetupPlayer("Intermediate 1", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        SetupPlayer("Beginner 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
      )
    repeat(twoPlayerGames) { gameIndex ->
      val ordered = if (gameIndex % 2 == 0) players2p else players2p.reversed()
      val result = simulateBotGame(ordered, rng2p)
      val intScore =
        result.finalState.players
          .single { it.botIntelligence == BotIntelligence.INTERMEDIATE }
          .grandTotal
      val begScore =
        result.finalState.players
          .single { it.botIntelligence == BotIntelligence.BEGINNER }
          .grandTotal
      if (intScore > begScore) intermediateWins2p += 1
    }
    val winRate2p = intermediateWins2p.toDouble() / twoPlayerGames

    val fourPlayerGames = 1_000
    val rng4p = Random(8080)
    var intermediateFirsts4p = 0
    val players4p =
      listOf(
        SetupPlayer("Intermediate 1", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        SetupPlayer("Intermediate 2", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        SetupPlayer("Beginner 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
        SetupPlayer("Beginner 2", PlayerType.Bot(BotIntelligence.BEGINNER)),
      )
    repeat(fourPlayerGames) {
      val result = simulateBotGame(players4p, rng4p)
      val maxScore = result.finalState.players.maxOf { it.grandTotal }
      val intWonOrTiedFirst =
        result.finalState.players.any {
          it.botIntelligence == BotIntelligence.INTERMEDIATE && it.grandTotal == maxScore
        }
      if (intWonOrTiedFirst) intermediateFirsts4p += 1
    }
    val firstPlaceRate4p = intermediateFirsts4p.toDouble() / fourPlayerGames

    winRate2p shouldBeGreaterThan 0.60
    firstPlaceRate4p shouldBeGreaterThan 0.62
  }
}
