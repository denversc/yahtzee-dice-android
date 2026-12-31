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
  fun beginnerSitsCleanlyMidpointBetweenMonkeyAndIntermediate() {
    val gameCount = 2_000
    val monkeyAvg = simulateAverageGrandTotal(MonkeyBotStrategy, gameCount, Random(2026))
    val beginnerAvg = simulateAverageGrandTotal(BeginnerBotStrategy, gameCount, Random(2026))

    // Weakened Beginner sits cleanly in the midpoint band (~155–170) between Monkey (~97) and
    // Intermediate (~203).
    monkeyAvg shouldBeLessThan 110.0
    beginnerAvg shouldBeGreaterThan (monkeyAvg + 50.0)
    beginnerAvg shouldBeGreaterThan 155.0
    beginnerAvg shouldBeLessThan 170.0
  }

  @Test
  fun allIntermediateTemperamentsDecisivelyBeatBeginnerAndStayTightlyGrouped() {
    val gameCount = 2_000
    val beginnerStats = simulateSoloStats(BeginnerBotStrategy, gameCount, Random(2026))
    val statsByTemperament =
      IntermediateTemperament.entries.associateWith { temperament ->
        simulateSoloStats(IntermediateBotStrategy(temperament), gameCount, Random(2026))
      }
    val balancedIntermediateAvg =
      statsByTemperament.getValue(IntermediateTemperament.BALANCED).avgGrandTotal

    // Every recalibrated Intermediate temperament sits cleanly around ~200–205 (+35+ pts above
    // Beginner, leaving wide headroom for Advanced ~235–240 and Expert ~246–248), hits the +35
    // Upper Bonus far more often than Beginner, protects Chance better, and stays tightly grouped.
    for ((_, stats) in statsByTemperament) {
      stats.avgGrandTotal shouldBeGreaterThan (beginnerStats.avgGrandTotal + 30.0)
      stats.avgGrandTotal shouldBeGreaterThan 195.0
      stats.avgGrandTotal shouldBeLessThan 212.0
      stats.upperBonusRate shouldBeGreaterThan (beginnerStats.upperBonusRate + 0.03)
      stats.avgChance shouldBeGreaterThan (beginnerStats.avgChance + 2.0)
      (abs(stats.avgGrandTotal - balancedIntermediateAvg) <= 6.0).shouldBeTrue()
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

    winRate2p shouldBeGreaterThan 0.72
    firstPlaceRate4p shouldBeGreaterThan 0.75
  }
}
