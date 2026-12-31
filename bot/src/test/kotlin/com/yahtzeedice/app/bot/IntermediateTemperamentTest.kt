package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlin.random.Random
import org.junit.Test

class IntermediateTemperamentTest {

  @Test
  fun assignForPlayersDealsAllFourUniqueTemperamentsAcrossFourSeats() {
    val fourBots =
      List(4) { idx ->
        PlayerScorecard(
          "Intermediate ${idx + 1}",
          type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
        )
      }

    val dealt = IntermediateTemperament.assignForPlayers(fourBots, random = Random(42))
    dealt.keys shouldBe setOf(0, 1, 2, 3)
    dealt.values.toSet() shouldBe IntermediateTemperament.entries.toSet()
  }

  @Test
  fun assignForPlayersRefillsShuffledDeckWhenMoreThanFourIntermediateBotsAreSeated() {
    val sixBots =
      List(YahtzeeRules.MAX_PLAYERS) { idx ->
        PlayerScorecard(
          "Intermediate ${idx + 1}",
          type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
        )
      }

    for (seed in 1..20) {
      val dealt = IntermediateTemperament.assignForPlayers(sixBots, random = Random(seed))
      dealt.keys shouldBe (0 until 6).toSet()
      // First 4 seats exhaust the full deck without replacement.
      listOf(dealt.getValue(0), dealt.getValue(1), dealt.getValue(2), dealt.getValue(3))
        .toSet() shouldBe IntermediateTemperament.entries.toSet()
      // Refilled deck deals seats 4 and 5 without replacement as well.
      dealt.getValue(4) shouldNotBe dealt.getValue(5)
    }
  }

  @Test
  fun assignForPlayersPreservesValidExistingEntriesAndIgnoresNonIntermediateSeats() {
    val mixed =
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Monkey 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Beginner 1", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Intermediate 1", type = PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        PlayerScorecard("Intermediate 2", type = PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        PlayerScorecard("Expert 1", type = PlayerType.Bot(BotIntelligence.EXPERT)),
      )

    val assigned =
      IntermediateTemperament.assignForPlayers(
        players = mixed,
        existing =
          mapOf(
            0 to IntermediateTemperament.BALANCED, // Human -> ignored
            1 to IntermediateTemperament.AGGRESSIVE, // Monkey -> ignored
            2 to IntermediateTemperament.CONSERVATIVE, // Beginner -> ignored
            3 to IntermediateTemperament.BONUS_MINDED, // Preserved
            5 to IntermediateTemperament.AGGRESSIVE, // Expert -> ignored
            99 to IntermediateTemperament.BALANCED, // Out of bounds -> ignored
          ),
        random = Random(7),
      )

    assigned.keys shouldBe setOf(3, 4)
    assigned[3] shouldBe IntermediateTemperament.BONUS_MINDED
    (assigned[4] != IntermediateTemperament.BONUS_MINDED).shouldBeTrue()
  }

  @Test
  fun assignForPlayersPreservesFullExistingDeckAndRefillsForExtraSeats() {
    val sixBots =
      List(YahtzeeRules.MAX_PLAYERS) { idx ->
        PlayerScorecard(
          "Intermediate ${idx + 1}",
          type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
        )
      }
    val existing =
      mapOf(
        0 to IntermediateTemperament.BALANCED,
        1 to IntermediateTemperament.AGGRESSIVE,
        2 to IntermediateTemperament.CONSERVATIVE,
        3 to IntermediateTemperament.BONUS_MINDED,
      )

    val assigned =
      IntermediateTemperament.assignForPlayers(sixBots, existing = existing, random = Random(13))
    assigned.keys shouldBe (0 until 6).toSet()
    assigned[0] shouldBe IntermediateTemperament.BALANCED
    assigned[1] shouldBe IntermediateTemperament.AGGRESSIVE
    assigned[2] shouldBe IntermediateTemperament.CONSERVATIVE
    assigned[3] shouldBe IntermediateTemperament.BONUS_MINDED
    assigned.getValue(4) shouldNotBe assigned.getValue(5)
  }

  @Test
  fun assignForPlayersReturnsEmptyMapWhenNoIntermediateBotsAreSeated() {
    IntermediateTemperament.assignForPlayers(emptyList()) shouldBe emptyMap()

    val noIntermediate =
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Monkey 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Beginner 1", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Expert 1", type = PlayerType.Bot(BotIntelligence.EXPERT)),
      )
    IntermediateTemperament.assignForPlayers(noIntermediate) shouldBe emptyMap()
  }

  @Test
  fun temperamentProfilesEncodeDistinctSkillNeutralTendencies() {
    val balanced = IntermediateTemperamentProfile.forTemperament(IntermediateTemperament.BALANCED)
    val aggressive =
      IntermediateTemperamentProfile.forTemperament(IntermediateTemperament.AGGRESSIVE)
    val conservative =
      IntermediateTemperamentProfile.forTemperament(IntermediateTemperament.CONSERVATIVE)
    val bonusMinded =
      IntermediateTemperamentProfile.forTemperament(IntermediateTemperament.BONUS_MINDED)

    // Bonus-Minded leans harder into the Upper Bonus than the other temperaments.
    bonusMinded.upperBonusWeight shouldBeGreaterThan balanced.upperBonusWeight
    aggressive.upperBonusWeight shouldBe balanced.upperBonusWeight
    conservative.upperBonusWeight shouldBe balanced.upperBonusWeight

    // Chance voluntary thresholds reflect risk appetite.
    conservative.chanceVoluntaryThreshold shouldBeLessThan balanced.chanceVoluntaryThreshold
    aggressive.chanceVoluntaryThreshold shouldBeGreaterThan balanced.chanceVoluntaryThreshold
    bonusMinded.chanceVoluntaryThreshold shouldBe balanced.chanceVoluntaryThreshold

    // All temperaments activate scoreboard adjustments exclusively within Rounds 9-13 (1..5 left).
    for (temperament in IntermediateTemperament.entries) {
      val profile = IntermediateTemperamentProfile.forTemperament(temperament)
      profile.lateGameActivationTurns shouldBeInRange 4..5
    }
    aggressive.lateGameActivationTurns shouldBe 5
    conservative.lateGameActivationTurns shouldBe 5
    balanced.lateGameActivationTurns shouldBe 4
    bonusMinded.lateGameActivationTurns shouldBe 4

    // Comeback and protect biases match risk posture.
    aggressive.comebackMarginBias shouldBeGreaterThan balanced.comebackMarginBias
    conservative.comebackMarginBias shouldBeLessThan balanced.comebackMarginBias
    conservative.protectLeadMarginBias shouldBeGreaterThan balanced.protectLeadMarginBias
    aggressive.protectLeadMarginBias shouldBeLessThan balanced.protectLeadMarginBias

    // Final-turn tie attitudes match design decisions.
    conservative.finalTurnTieAttitude shouldBe FinalTurnTieAttitude.LOCK_TIE
    aggressive.finalTurnTieAttitude shouldBe FinalTurnTieAttitude.PUSH_FOR_WIN
    balanced.finalTurnTieAttitude shouldBe FinalTurnTieAttitude.HIGH_ODDS_UPGRADE_ONLY
    bonusMinded.finalTurnTieAttitude shouldBe FinalTurnTieAttitude.HIGH_ODDS_UPGRADE_ONLY
  }
}
