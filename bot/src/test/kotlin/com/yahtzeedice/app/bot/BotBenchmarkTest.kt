package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Test

class BotBenchmarkTest {

  private companion object {
    private val TURNS_PER_GAME: Int = YahtzeeCategory.entries.size
    private const val ROLLS_PER_TURN: Int = YahtzeeRules.MAX_ROLLS_PER_TURN
    private const val DICE_COUNT: Int = YahtzeeRules.DICE_COUNT
    private val DICE_PER_SEAT: Int = TURNS_PER_GAME * ROLLS_PER_TURN * DICE_COUNT
  }

  private class PairedDealStreams(
    val diceStream: IntArray,
    val decisionSeeds: LongArray,
  )

  private data class PairedSoloOutcome(
    val advancedGrandTotal: Int,
    val advancedHadUpperBonus: Boolean,
    val expertGrandTotal: Int,
    val expertHadUpperBonus: Boolean,
  )

  private fun generatePairedDealStreams(
    playerCount: Int,
    dealRandom: Random,
  ): PairedDealStreams =
    PairedDealStreams(
      diceStream = IntArray(playerCount * DICE_PER_SEAT) { dealRandom.nextInt(1, 7) },
      decisionSeeds = LongArray(playerCount * TURNS_PER_GAME) { dealRandom.nextLong() },
    )

  private fun rollFromStream(
    state: YahtzeeGameState,
    diceStream: IntArray,
    seat: Int,
    turn: Int,
  ): YahtzeeGameState {
    val rollIdx = state.rollCount
    val base = ((seat * TURNS_PER_GAME + turn) * ROLLS_PER_TURN + rollIdx) * DICE_COUNT
    val held = state.held
    var slot = 0
    return YahtzeeRules.roll(state) {
      if (rollIdx == 0) {
        diceStream[base + slot++]
      } else {
        while (held[slot]) {
          slot += 1
        }
        diceStream[base + slot++]
      }
    }
  }

  private fun simulatePairedBotGame(
    players: List<SetupPlayer>,
    streams: PairedDealStreams,
    strategyFor: (PlayerScorecard) -> BotStrategy = { player ->
      BotStrategies.resolve(requireNotNull(player.botIntelligence))
    },
  ): SimulatedGameResult {
    var state = YahtzeeRules.startNewGame(players)
    var turnsScored = 0
    val turnsCompleted = IntArray(players.size)

    while (state.phase == GamePhase.PLAYING) {
      if (Thread.currentThread().isInterrupted) {
        throw InterruptedException("bot-benchmark interrupted")
      }
      val seat = state.currentPlayerIndex
      val turn = turnsCompleted[seat]
      val turnRng = Random(streams.decisionSeeds[seat * TURNS_PER_GAME + turn])

      state = rollFromStream(state, streams.diceStream, seat, turn)
      state.rollCount shouldBe 1

      var turnComplete = false
      while (!turnComplete) {
        val currentPlayer = requireNotNull(state.currentPlayer)
        val strategy = strategyFor(currentPlayer)
        when (val decision = strategy.decide(state, turnRng)) {
          is BotDecision.HoldAndRoll -> {
            val previousRollCount = state.rollCount
            state = YahtzeeRules.setHeld(state, decision.targetHeld)
            state.held shouldBe decision.targetHeld
            state = rollFromStream(state, streams.diceStream, seat, turn)
            state.rollCount shouldBe previousRollCount + 1
          }
          is BotDecision.Score -> {
            state.eligibleScores.keys shouldContain decision.category
            state = YahtzeeRules.scoreCategory(state, decision.category)
            turnsCompleted[seat] = turn + 1
            turnsScored += 1
            turnComplete = true
          }
        }
      }
    }

    return SimulatedGameResult(finalState = state, turnsScored = turnsScored)
  }

  private data class SoloStats(
    val avgGrandTotal: Double,
    val upperBonusRate: Double,
    val avgChance: Double,
    val avgZeros: Double,
    val breakFullHouseCount: Int,
  )

  private fun <T> runParallelGames(
    gameCount: Int,
    seedRandom: Random,
    runGame: (gameIndex: Int, gameRandom: Random) -> T,
  ): List<T> {
    if (gameCount <= 0) return emptyList()
    val gameSeeds = LongArray(gameCount) { seedRandom.nextLong() }
    val workerCount =
      Runtime.getRuntime().availableProcessors().coerceIn(1, 32).coerceAtMost(gameCount)
    if (workerCount == 1) {
      return List(gameCount) { idx -> runGame(idx, Random(gameSeeds[idx])) }
    }
    val nextThreadId = AtomicInteger(1)
    val executor =
      Executors.newFixedThreadPool(workerCount) { runnable ->
        Thread(runnable, "bot-benchmark-worker-${nextThreadId.getAndIncrement()}").apply {
          isDaemon = true
        }
      }
    val futures = ArrayList<Future<List<T>>>(workerCount)
    try {
      val chunkSize = (gameCount + workerCount - 1) / workerCount
      for (worker in 0 until workerCount) {
        val start = worker * chunkSize
        val end = minOf(gameCount, start + chunkSize)
        if (start < end) {
          futures.add(
            executor.submit(
              Callable {
                val results = ArrayList<T>(end - start)
                for (idx in start until end) {
                  if (Thread.currentThread().isInterrupted) {
                    throw InterruptedException("bot-benchmark worker interrupted")
                  }
                  results.add(runGame(idx, Random(gameSeeds[idx])))
                }
                results
              },
            ),
          )
        }
      }
      val combined = ArrayList<T>(gameCount)
      for (future in futures) {
        try {
          combined.addAll(future.get())
        } catch (e: ExecutionException) {
          val cause = e.cause
          when (cause) {
            is RuntimeException -> throw cause
            is Error -> throw cause
            else -> throw RuntimeException(cause ?: e)
          }
        } catch (e: InterruptedException) {
          Thread.currentThread().interrupt()
          throw RuntimeException("bot-benchmark interrupted while awaiting worker results", e)
        }
      }
      return combined
    } catch (t: Throwable) {
      for (future in futures) {
        future.cancel(true)
      }
      throw t
    } finally {
      executor.shutdownNow()
      var wasInterrupted = Thread.interrupted()
      try {
        val deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!executor.isTerminated) {
          val remainingNanos = deadlineNanos - System.nanoTime()
          if (remainingNanos <= 0L) break
          try {
            if (executor.awaitTermination(remainingNanos, TimeUnit.NANOSECONDS)) break
          } catch (_: InterruptedException) {
            wasInterrupted = true
          }
        }
      } finally {
        if (wasInterrupted) {
          Thread.currentThread().interrupt()
        }
      }
    }
  }

  private data class SingleSoloGameOutcome(
    val grandTotal: Int,
    val hadUpperBonus: Boolean,
    val chanceScore: Int,
    val zeroCount: Int,
    val breakFullHouseCount: Int,
  )

  private fun simulateSoloStats(
    strategy: BotStrategy,
    gameCount: Int,
    random: Random,
    intelligence: BotIntelligence = BotIntelligence.INTERMEDIATE,
  ): SoloStats {
    val players = listOf(SetupPlayer("Bot 1", PlayerType.Bot(intelligence)))
    val outcomes =
      runParallelGames(gameCount, random) { _, gameRandom ->
        var breakFullHouseCount = 0
        val countingStrategy = BotStrategy { state, rng ->
          val decision = strategy.decide(state, rng)
          if (decision.intent is BotIntent.BreakFullHouse) {
            breakFullHouseCount += 1
          }
          decision
        }
        val result = simulateBotGame(players, gameRandom) { countingStrategy }
        val card = result.finalState.players.single()
        SingleSoloGameOutcome(
          grandTotal = card.grandTotal,
          hadUpperBonus = card.upperBonus > 0,
          chanceScore = card.scores.getValue(YahtzeeCategory.CHANCE),
          zeroCount = card.scores.values.count { it == 0 },
          breakFullHouseCount = breakFullHouseCount,
        )
      }
    var totalScore = 0L
    var upperBonuses = 0
    var totalChance = 0L
    var totalZeros = 0L
    var breakFullHouseCount = 0
    for (outcome in outcomes) {
      totalScore += outcome.grandTotal
      if (outcome.hadUpperBonus) upperBonuses += 1
      totalChance += outcome.chanceScore
      totalZeros += outcome.zeroCount
      breakFullHouseCount += outcome.breakFullHouseCount
    }
    return SoloStats(
      avgGrandTotal = totalScore.toDouble() / gameCount,
      upperBonusRate = upperBonuses.toDouble() / gameCount,
      avgChance = totalChance.toDouble() / gameCount,
      avgZeros = totalZeros.toDouble() / gameCount,
      breakFullHouseCount = breakFullHouseCount,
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
      BotTemperament.entries.associateWith { temperament ->
        simulateSoloStats(IntermediateBotStrategy(temperament), gameCount, Random(2026))
      }
    val balancedIntermediateAvg = statsByTemperament.getValue(BotTemperament.BALANCED).avgGrandTotal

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

  @Test
  fun allAdvancedTemperamentsDecisivelyBeatIntermediateAndStayTightlyGrouped() {
    val gameCount = 2_000
    val intermediateStats =
      simulateSoloStats(
        strategy = IntermediateBotStrategy.DEFAULT,
        gameCount = gameCount,
        random = Random(2026),
        intelligence = BotIntelligence.INTERMEDIATE,
      )
    val statsByTemperament =
      BotTemperament.entries.associateWith { temperament ->
        simulateSoloStats(
          strategy = AdvancedBotStrategy(temperament),
          gameCount = gameCount,
          random = Random(2026),
          intelligence = BotIntelligence.ADVANCED,
        )
      }
    val balancedAdvancedAvg = statsByTemperament.getValue(BotTemperament.BALANCED).avgGrandTotal

    // Every Advanced temperament sits squarely in the ~229–235 solo avg band (+28–30 pts above
    // Intermediate ~202, leaving clean headroom below Expert ~246), hits the +35 Upper Bonus over
    // 50% of games, fires BreakFullHouse naturally, and stays tightly grouped within ±6.0 pts.
    for ((_, stats) in statsByTemperament) {
      stats.avgGrandTotal shouldBeGreaterThan (intermediateStats.avgGrandTotal + 22.0)
      stats.avgGrandTotal shouldBeGreaterThan 225.0
      stats.avgGrandTotal shouldBeLessThan 244.0
      stats.upperBonusRate shouldBeGreaterThan (intermediateStats.upperBonusRate + 0.30)
      (stats.breakFullHouseCount > 0).shouldBeTrue()
      (abs(stats.avgGrandTotal - balancedAdvancedAvg) <= 6.0).shouldBeTrue()
    }
  }

  @Test
  fun advancedDecisivelyBeatsIntermediateHeadToHeadInTwoAndFourPlayerTables() {
    val twoPlayerGames = 1_500
    val rng2p = Random(5050)
    var advancedWins2p = 0
    val players2p =
      listOf(
        SetupPlayer("Advanced 1", PlayerType.Bot(BotIntelligence.ADVANCED)),
        SetupPlayer("Intermediate 1", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
      )
    repeat(twoPlayerGames) { gameIndex ->
      val ordered = if (gameIndex % 2 == 0) players2p else players2p.reversed()
      val result = simulateBotGame(ordered, rng2p)
      val advScore =
        result.finalState.players
          .single { it.botIntelligence == BotIntelligence.ADVANCED }
          .grandTotal
      val intScore =
        result.finalState.players
          .single { it.botIntelligence == BotIntelligence.INTERMEDIATE }
          .grandTotal
      if (advScore > intScore) advancedWins2p += 1
    }
    val winRate2p = advancedWins2p.toDouble() / twoPlayerGames

    val fourPlayerGames = 1_000
    val rng4p = Random(9090)
    var advancedFirsts4p = 0
    val players4p =
      listOf(
        SetupPlayer("Advanced 1", PlayerType.Bot(BotIntelligence.ADVANCED)),
        SetupPlayer("Advanced 2", PlayerType.Bot(BotIntelligence.ADVANCED)),
        SetupPlayer("Intermediate 1", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        SetupPlayer("Intermediate 2", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
      )
    repeat(fourPlayerGames) {
      val result = simulateBotGame(players4p, rng4p)
      val maxScore = result.finalState.players.maxOf { it.grandTotal }
      val advWonOrTiedFirst =
        result.finalState.players.any {
          it.botIntelligence == BotIntelligence.ADVANCED && it.grandTotal == maxScore
        }
      if (advWonOrTiedFirst) advancedFirsts4p += 1
    }
    val firstPlaceRate4p = advancedFirsts4p.toDouble() / fourPlayerGames

    winRate2p shouldBeGreaterThan 0.65
    firstPlaceRate4p shouldBeGreaterThan 0.70
  }

  @Test
  fun expertDecisivelyBeatsAdvancedInSoloPlay() {
    val gameCount = 600
    val advancedPlayers =
      listOf(SetupPlayer("Advanced 1", PlayerType.Bot(BotIntelligence.ADVANCED)))
    val expertPlayers = listOf(SetupPlayer("Expert 1", PlayerType.Bot(BotIntelligence.EXPERT)))

    val outcomes =
      runParallelGames(gameCount, Random(2026)) { _, dealRandom ->
        val streams = generatePairedDealStreams(playerCount = 1, dealRandom = dealRandom)
        val advCard =
          simulatePairedBotGame(advancedPlayers, streams) { AdvancedBotStrategy.DEFAULT }
            .finalState
            .players
            .single()
        val expCard =
          simulatePairedBotGame(expertPlayers, streams) { ExpertBotStrategy.DEFAULT }
            .finalState
            .players
            .single()
        PairedSoloOutcome(
          advancedGrandTotal = advCard.grandTotal,
          advancedHadUpperBonus = advCard.upperBonus > 0,
          expertGrandTotal = expCard.grandTotal,
          expertHadUpperBonus = expCard.upperBonus > 0,
        )
      }

    val advancedAvg = outcomes.sumOf { it.advancedGrandTotal }.toDouble() / gameCount
    val advancedUpperBonusRate = outcomes.count { it.advancedHadUpperBonus }.toDouble() / gameCount
    val expertAvg = outcomes.sumOf { it.expertGrandTotal }.toDouble() / gameCount
    val expertUpperBonusRate = outcomes.count { it.expertHadUpperBonus }.toDouble() / gameCount

    println(
      String.format(
        Locale.US,
        "BotBenchmarkTest Solo CRN (%d paired games): " +
          "expertAvg=%.2f (upperBonus=%.1f%%) vs advancedAvg=%.2f (upperBonus=%.1f%%), delta=%+.2f",
        gameCount,
        expertAvg,
        expertUpperBonusRate * 100.0,
        advancedAvg,
        advancedUpperBonusRate * 100.0,
        expertAvg - advancedAvg,
      ),
    )

    expertAvg shouldBeGreaterThan (advancedAvg + 8.0)
    expertAvg shouldBeGreaterThan 240.0
    expertAvg shouldBeLessThan 250.0
    expertUpperBonusRate shouldBeGreaterThan (advancedUpperBonusRate + 0.08)
  }

  @Test
  fun expertDecisivelyBeatsAdvancedHeadToHeadInTwoAndFourPlayerTables() {
    val pairedDeals2p = 200
    val players2pA =
      listOf(
        SetupPlayer("Expert 1", PlayerType.Bot(BotIntelligence.EXPERT)),
        SetupPlayer("Advanced 1", PlayerType.Bot(BotIntelligence.ADVANCED)),
      )
    val players2pB = players2pA.reversed()
    val twoPlayerWins =
      runParallelGames(pairedDeals2p, Random(6060)) { _, dealRandom ->
        val streams = generatePairedDealStreams(playerCount = 2, dealRandom = dealRandom)
        var dealWins = 0
        for (ordered in listOf(players2pA, players2pB)) {
          val result = simulatePairedBotGame(ordered, streams)
          val expScore =
            result.finalState.players
              .single { it.botIntelligence == BotIntelligence.EXPERT }
              .grandTotal
          val advScore =
            result.finalState.players
              .single { it.botIntelligence == BotIntelligence.ADVANCED }
              .grandTotal
          if (expScore > advScore) dealWins += 1
        }
        dealWins
      }
    val totalGames2p = pairedDeals2p * 2
    val winRate2p = twoPlayerWins.sum().toDouble() / totalGames2p

    val pairedDeals4p = 150
    val players4pA =
      listOf(
        SetupPlayer("Expert 1", PlayerType.Bot(BotIntelligence.EXPERT)),
        SetupPlayer("Expert 2", PlayerType.Bot(BotIntelligence.EXPERT)),
        SetupPlayer("Advanced 1", PlayerType.Bot(BotIntelligence.ADVANCED)),
        SetupPlayer("Advanced 2", PlayerType.Bot(BotIntelligence.ADVANCED)),
      )
    val players4pB =
      listOf(
        SetupPlayer("Advanced 1", PlayerType.Bot(BotIntelligence.ADVANCED)),
        SetupPlayer("Advanced 2", PlayerType.Bot(BotIntelligence.ADVANCED)),
        SetupPlayer("Expert 1", PlayerType.Bot(BotIntelligence.EXPERT)),
        SetupPlayer("Expert 2", PlayerType.Bot(BotIntelligence.EXPERT)),
      )
    val fourPlayerFirsts =
      runParallelGames(pairedDeals4p, Random(9595)) { _, dealRandom ->
        val streams = generatePairedDealStreams(playerCount = 4, dealRandom = dealRandom)
        var dealFirsts = 0
        for (ordered in listOf(players4pA, players4pB)) {
          val result = simulatePairedBotGame(ordered, streams)
          val maxScore = result.finalState.players.maxOf { it.grandTotal }
          val expWonOrTiedFirst =
            result.finalState.players.any {
              it.botIntelligence == BotIntelligence.EXPERT && it.grandTotal == maxScore
            }
          if (expWonOrTiedFirst) dealFirsts += 1
        }
        dealFirsts
      }
    val totalGames4p = pairedDeals4p * 2
    val firstPlaceRate4p = fourPlayerFirsts.sum().toDouble() / totalGames4p

    println(
      String.format(
        Locale.US,
        "BotBenchmarkTest H2H CRN: 2P winRate=%.2f%% (%d/%d across %d paired deals), " +
          "4P 2v2 firstPlaceRate=%.2f%% (%d/%d across %d paired deals)",
        winRate2p * 100.0,
        twoPlayerWins.sum(),
        totalGames2p,
        pairedDeals2p,
        firstPlaceRate4p * 100.0,
        fourPlayerFirsts.sum(),
        totalGames4p,
        pairedDeals4p,
      ),
    )

    winRate2p shouldBeGreaterThan 0.54
    firstPlaceRate4p shouldBeGreaterThan 0.56
  }
}
