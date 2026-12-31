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

class BotTemperamentTest {

  @Test
  fun assignForPlayersDealsAllFourUniqueTemperamentsAcrossFourSeatsForIntermediateAndAdvanced() {
    for (tier in listOf(BotIntelligence.INTERMEDIATE, BotIntelligence.ADVANCED)) {
      val fourBots =
        List(4) { idx ->
          PlayerScorecard(
            "${tier.name} ${idx + 1}",
            type = PlayerType.Bot(tier),
          )
        }

      val dealt = BotTemperament.assignForPlayers(fourBots, tier = tier, random = Random(42))
      dealt.keys shouldBe setOf(0, 1, 2, 3)
      dealt.values.toSet() shouldBe BotTemperament.entries.toSet()
    }
  }

  @Test
  fun assignForPlayersRefillsShuffledDeckWhenMoreThanFourMatchingBotsAreSeated() {
    for (tier in listOf(BotIntelligence.INTERMEDIATE, BotIntelligence.ADVANCED)) {
      val sixBots =
        List(YahtzeeRules.MAX_PLAYERS) { idx ->
          PlayerScorecard(
            "${tier.name} ${idx + 1}",
            type = PlayerType.Bot(tier),
          )
        }

      for (seed in 1..20) {
        val dealt = BotTemperament.assignForPlayers(sixBots, tier = tier, random = Random(seed))
        dealt.keys shouldBe (0 until 6).toSet()
        // First 4 seats exhaust the full deck without replacement.
        listOf(dealt.getValue(0), dealt.getValue(1), dealt.getValue(2), dealt.getValue(3))
          .toSet() shouldBe BotTemperament.entries.toSet()
        // Refilled deck deals seats 4 and 5 without replacement as well.
        dealt.getValue(4) shouldNotBe dealt.getValue(5)
      }
    }
  }

  @Test
  fun assignForPlayersPreservesValidExistingEntriesAndIgnoresOtherTiers() {
    val mixed =
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Monkey 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Beginner 1", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Intermediate 1", type = PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        PlayerScorecard("Intermediate 2", type = PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        PlayerScorecard("Advanced 1", type = PlayerType.Bot(BotIntelligence.ADVANCED)),
      )

    val assignedIntermediate =
      BotTemperament.assignForPlayers(
        players = mixed,
        tier = BotIntelligence.INTERMEDIATE,
        existing =
          mapOf(
            0 to BotTemperament.BALANCED, // Human -> ignored
            1 to BotTemperament.AGGRESSIVE, // Monkey -> ignored
            2 to BotTemperament.CONSERVATIVE, // Beginner -> ignored
            3 to BotTemperament.BONUS_MINDED, // Preserved
            5 to BotTemperament.AGGRESSIVE, // Advanced -> ignored when assigning Intermediate
            99 to BotTemperament.BALANCED, // Out of bounds -> ignored
          ),
        random = Random(7),
      )

    assignedIntermediate.keys shouldBe setOf(3, 4)
    assignedIntermediate[3] shouldBe BotTemperament.BONUS_MINDED
    (assignedIntermediate[4] != BotTemperament.BONUS_MINDED).shouldBeTrue()

    val assignedAdvanced =
      BotTemperament.assignForPlayers(
        players = mixed,
        tier = BotIntelligence.ADVANCED,
        existing = mapOf(5 to BotTemperament.AGGRESSIVE),
        random = Random(7),
      )
    assignedAdvanced shouldBe mapOf(5 to BotTemperament.AGGRESSIVE)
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
        0 to BotTemperament.BALANCED,
        1 to BotTemperament.AGGRESSIVE,
        2 to BotTemperament.CONSERVATIVE,
        3 to BotTemperament.BONUS_MINDED,
      )

    val assigned =
      BotTemperament.assignForPlayers(
        players = sixBots,
        tier = BotIntelligence.INTERMEDIATE,
        existing = existing,
        random = Random(13),
      )
    assigned.keys shouldBe (0 until 6).toSet()
    assigned[0] shouldBe BotTemperament.BALANCED
    assigned[1] shouldBe BotTemperament.AGGRESSIVE
    assigned[2] shouldBe BotTemperament.CONSERVATIVE
    assigned[3] shouldBe BotTemperament.BONUS_MINDED
    assigned.getValue(4) shouldNotBe assigned.getValue(5)
  }

  @Test
  fun assignForPlayersReturnsEmptyMapWhenNoMatchingBotsAreSeated() {
    BotTemperament.assignForPlayers(emptyList(), tier = BotIntelligence.INTERMEDIATE) shouldBe
      emptyMap()
    BotTemperament.assignForPlayers(emptyList(), tier = BotIntelligence.ADVANCED) shouldBe
      emptyMap()

    val noIntermediateOrAdvanced =
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Monkey 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Beginner 1", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Expert 1", type = PlayerType.Bot(BotIntelligence.EXPERT)),
      )
    BotTemperament.assignForPlayers(
      noIntermediateOrAdvanced,
      tier = BotIntelligence.INTERMEDIATE,
    ) shouldBe emptyMap()
    BotTemperament.assignForPlayers(
      noIntermediateOrAdvanced,
      tier = BotIntelligence.ADVANCED,
    ) shouldBe emptyMap()
  }

  @Test
  fun intermediateTemperamentProfilesEncodeDistinctSkillNeutralTendencies() {
    val balanced = BotTemperamentProfile.forIntermediate(BotTemperament.BALANCED)
    val aggressive = BotTemperamentProfile.forIntermediate(BotTemperament.AGGRESSIVE)
    val conservative = BotTemperamentProfile.forIntermediate(BotTemperament.CONSERVATIVE)
    val bonusMinded = BotTemperamentProfile.forIntermediate(BotTemperament.BONUS_MINDED)

    // Bonus-Minded leans harder into the Upper Bonus than the other temperaments.
    bonusMinded.upperBonusWeight shouldBeGreaterThan balanced.upperBonusWeight
    aggressive.upperBonusWeight shouldBe balanced.upperBonusWeight
    conservative.upperBonusWeight shouldBe balanced.upperBonusWeight

    // Chance voluntary thresholds reflect risk appetite.
    conservative.chanceVoluntaryThreshold shouldBeLessThan balanced.chanceVoluntaryThreshold
    aggressive.chanceVoluntaryThreshold shouldBeGreaterThan balanced.chanceVoluntaryThreshold
    bonusMinded.chanceVoluntaryThreshold shouldBe balanced.chanceVoluntaryThreshold

    // All temperaments activate scoreboard adjustments exclusively within Rounds 9-13 (1..5 left).
    for (temperament in BotTemperament.entries) {
      val profile: BotScoreboardConfig = BotTemperamentProfile.forIntermediate(temperament)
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

  @Test
  fun advancedTemperamentProfilesEncodeTighterAdvancedParametersAndSharedScoreboardConfig() {
    val balanced = AdvancedTemperamentProfile.forAdvanced(BotTemperament.BALANCED)
    val aggressive = AdvancedTemperamentProfile.forAdvanced(BotTemperament.AGGRESSIVE)
    val conservative = AdvancedTemperamentProfile.forAdvanced(BotTemperament.CONSERVATIVE)
    val bonusMinded = AdvancedTemperamentProfile.forAdvanced(BotTemperament.BONUS_MINDED)

    // Stronger Upper Bonus weighting than Intermediate across all temperaments.
    for (temperament in BotTemperament.entries) {
      val intProfile = BotTemperamentProfile.forIntermediate(temperament)
      val advProfile = AdvancedTemperamentProfile.forAdvanced(temperament)
      advProfile.upperBonusWeight shouldBeGreaterThan intProfile.upperBonusWeight
      advProfile.chanceVoluntaryThreshold shouldBeGreaterThan intProfile.chanceVoluntaryThreshold
      // Shared LateGame scoreboard config matches Intermediate per temperament.
      advProfile.lateGameActivationTurns shouldBe intProfile.lateGameActivationTurns
      advProfile.comebackMarginBias shouldBe intProfile.comebackMarginBias
      advProfile.protectLeadMarginBias shouldBe intProfile.protectLeadMarginBias
      advProfile.finalTurnTieAttitude shouldBe intProfile.finalTurnTieAttitude
    }

    bonusMinded.isBonusMinded shouldBe true
    balanced.isBonusMinded shouldBe false
    aggressive.isBonusMinded shouldBe false
    conservative.isBonusMinded shouldBe false

    bonusMinded.upperBonusWeight shouldBeGreaterThan balanced.upperBonusWeight
    conservative.chanceVoluntaryThreshold shouldBeLessThan balanced.chanceVoluntaryThreshold
    aggressive.chanceVoluntaryThreshold shouldBeGreaterThan balanced.chanceVoluntaryThreshold
    bonusMinded.chanceVoluntaryThreshold shouldBe balanced.chanceVoluntaryThreshold

    aggressive.allowRoll2BreakFullHouseForKindAndYahtzee shouldBe true
    balanced.allowRoll2BreakFullHouseForKindAndYahtzee shouldBe false
    conservative.allowRoll2BreakFullHouseForKindAndYahtzee shouldBe false
    bonusMinded.allowRoll2BreakFullHouseForKindAndYahtzee shouldBe false
  }
}
