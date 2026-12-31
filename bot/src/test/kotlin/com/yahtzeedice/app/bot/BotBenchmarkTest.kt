package com.yahtzeedice.app.bot

import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.doubles.shouldBeGreaterThan
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Test

class BotBenchmarkTest {

  @Test
  fun allBeginnerPersonalitiesDecisivelyBeatMonkeyAndStayInBeginnerBand() {
    val gameCount = 1_500
    val monkeyAvg = simulateAverageGrandTotal(MonkeyBotStrategy, gameCount, Random(2026))
    val averagesByPersonality =
      BeginnerPersonality.entries.associateWith { personality ->
        simulateAverageGrandTotal(BeginnerBotStrategy(personality), gameCount, Random(2026))
      }
    val balancedAvg = averagesByPersonality.getValue(BeginnerPersonality.BALANCED)

    // Balanced Beginner should decisively outperform Monkey (~155-185 avg vs ~75-100 avg).
    balancedAvg shouldBeGreaterThan (monkeyAvg + 50.0)
    balancedAvg shouldBeGreaterThan 140.0

    // Every personality must remain genuinely skill-neutral within the Beginner band.
    for ((_, avg) in averagesByPersonality) {
      avg shouldBeGreaterThan (monkeyAvg + 45.0)
      avg shouldBeGreaterThan 140.0
      (abs(avg - balancedAvg) < 15.0).shouldBeTrue()
    }
  }
}
