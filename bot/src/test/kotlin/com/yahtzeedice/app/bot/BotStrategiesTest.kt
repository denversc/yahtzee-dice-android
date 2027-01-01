package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.random.Random
import org.junit.Assert.assertSame
import org.junit.Test

class BotStrategiesTest {

  @Test
  fun resolveRoutesAllTiersAndProfiles() {
    val resolver: BotStrategyResolver = BotStrategies

    assertSame(MonkeyBotStrategy, resolver.resolve(BotIntelligence.MONKEY))
    assertSame(MonkeyBotStrategy, resolver.resolve(BotIntelligence.MONKEY, null))
    assertSame(
      MonkeyBotStrategy,
      resolver.resolve(
        BotIntelligence.MONKEY,
        BotProfile.Temperament(BotTemperament.CONSERVATIVE),
      ),
    )

    assertSame(BeginnerBotStrategy, resolver.resolve(BotIntelligence.BEGINNER))
    assertSame(BeginnerBotStrategy, resolver.resolve(BotIntelligence.BEGINNER, null))
    assertSame(
      BeginnerBotStrategy,
      resolver.resolve(
        BotIntelligence.BEGINNER,
        BotProfile.Temperament(BotTemperament.AGGRESSIVE),
      ),
    )

    val defaultIntermediate =
      resolver.resolve(BotIntelligence.INTERMEDIATE).shouldBeInstanceOf<IntermediateBotStrategy>()
    defaultIntermediate.temperament shouldBe BotTemperament.BALANCED
    assertSame(
      defaultIntermediate,
      resolver.resolve(
        BotIntelligence.INTERMEDIATE,
        BotProfile.Temperament(BotTemperament.BALANCED),
      ),
    )

    for (temperament in BotTemperament.entries) {
      val profile = BotProfile.Temperament(temperament)
      val first =
        resolver
          .resolve(BotIntelligence.INTERMEDIATE, profile)
          .shouldBeInstanceOf<IntermediateBotStrategy>()
      val second = resolver.resolve(BotIntelligence.INTERMEDIATE, profile)
      first.temperament shouldBe temperament
      assertSame(first, second)
    }

    val defaultAdvanced =
      resolver.resolve(BotIntelligence.ADVANCED).shouldBeInstanceOf<AdvancedBotStrategy>()
    defaultAdvanced.temperament shouldBe BotTemperament.BALANCED
    assertSame(
      defaultAdvanced,
      resolver.resolve(
        BotIntelligence.ADVANCED,
        BotProfile.Temperament(BotTemperament.BALANCED),
      ),
    )

    for (temperament in BotTemperament.entries) {
      val profile = BotProfile.Temperament(temperament)
      val first =
        resolver
          .resolve(BotIntelligence.ADVANCED, profile)
          .shouldBeInstanceOf<AdvancedBotStrategy>()
      val second = resolver.resolve(BotIntelligence.ADVANCED, profile)
      first.temperament shouldBe temperament
      assertSame(first, second)
    }

    assertSame(ExpertBotStrategy.DEFAULT, resolver.resolve(BotIntelligence.EXPERT))
    assertSame(ExpertBotStrategy.DEFAULT, resolver.resolve(BotIntelligence.EXPERT, null))
    assertSame(
      ExpertBotStrategy.DEFAULT,
      resolver.resolve(
        BotIntelligence.EXPERT,
        BotProfile.Temperament(BotTemperament.AGGRESSIVE),
      ),
    )
  }

  @Test
  fun botStrategyResolverSupportsSamConversionAndOneArgOverload() {
    var capturedTier: BotIntelligence? = null
    var capturedProfile: BotProfile? = BotProfile.Temperament(BotTemperament.AGGRESSIVE)
    val customResolver = BotStrategyResolver { tier, profile ->
      capturedTier = tier
      capturedProfile = profile
      MonkeyBotStrategy
    }

    assertSame(MonkeyBotStrategy, customResolver.resolve(BotIntelligence.EXPERT))
    capturedTier shouldBe BotIntelligence.EXPERT
    capturedProfile shouldBe null
  }

  @Test
  fun assignProfilesDealsIndependentlyForIntermediateAndAdvancedAndPreservesValidExistingEntries() {
    val sixBeginnerBots =
      List(YahtzeeRules.MAX_PLAYERS) { idx ->
        PlayerScorecard("Bot ${idx + 1}", type = PlayerType.Bot(BotIntelligence.BEGINNER))
      }
    BotStrategies.assignProfiles(sixBeginnerBots, random = Random(99)) shouldBe emptyMap()

    // 4 Intermediate + 2 Advanced seats receive independent decks without replacement per tier.
    val fourIntermediateTwoAdvanced =
      List(4) { idx ->
        PlayerScorecard(
          "Intermediate ${idx + 1}",
          type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
        )
      } +
        List(2) { idx ->
          PlayerScorecard(
            "Advanced ${idx + 1}",
            type = PlayerType.Bot(BotIntelligence.ADVANCED),
          )
        }
    val dealtMixedTiers =
      BotStrategies.assignProfiles(fourIntermediateTwoAdvanced, random = Random(42))
    dealtMixedTiers.keys.toList() shouldBe (0 until 6).toList()
    (0 until 4).map { dealtMixedTiers.getValue(it) }.toSet() shouldBe
      BotTemperament.entries.map(BotProfile::Temperament).toSet()
    val adv4 = dealtMixedTiers.getValue(4).shouldBeInstanceOf<BotProfile.Temperament>()
    val adv5 = dealtMixedTiers.getValue(5).shouldBeInstanceOf<BotProfile.Temperament>()
    (adv4.temperament != adv5.temperament).shouldBeTrue()

    val fourAdvancedBots =
      List(4) { idx ->
        PlayerScorecard("Advanced ${idx + 1}", type = PlayerType.Bot(BotIntelligence.ADVANCED))
      }
    val dealtAdvanced = BotStrategies.assignProfiles(fourAdvancedBots, random = Random(17))
    dealtAdvanced.keys shouldBe (0 until 4).toSet()
    dealtAdvanced.values.toSet() shouldBe
      BotTemperament.entries.map(BotProfile::Temperament).toSet()

    val mixed =
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Bot 2", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Bot 3", type = PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        PlayerScorecard("Bot 4", type = PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        PlayerScorecard("Bot 5", type = PlayerType.Bot(BotIntelligence.ADVANCED)),
      )
    val preserved =
      BotStrategies.assignProfiles(
        players = mixed,
        existing =
          mapOf(
            0 to BotProfile.Temperament(BotTemperament.BALANCED), // Human -> ignored
            1 to BotProfile.Temperament(BotTemperament.CONSERVATIVE), // Monkey -> ignored
            2 to BotProfile.Temperament(BotTemperament.AGGRESSIVE), // Beginner -> ignored
            3 to BotProfile.Temperament(BotTemperament.BONUS_MINDED), // Intermediate -> kept
            5 to BotProfile.Temperament(BotTemperament.CONSERVATIVE), // Advanced -> kept
            9 to BotProfile.Temperament(BotTemperament.AGGRESSIVE), // Out of range -> ignored
          ),
        random = Random(7),
      )
    preserved.keys.toList() shouldBe listOf(3, 4, 5)
    preserved[3] shouldBe BotProfile.Temperament(BotTemperament.BONUS_MINDED)
    val seat4 = preserved[4].shouldBeInstanceOf<BotProfile.Temperament>()
    (seat4.temperament != BotTemperament.BONUS_MINDED).shouldBeTrue()
    preserved[5] shouldBe BotProfile.Temperament(BotTemperament.CONSERVATIVE)

    BotStrategies.assignProfiles(
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Monkey", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Beginner", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Expert", type = PlayerType.Bot(BotIntelligence.EXPERT)),
      ),
    ) shouldBe emptyMap()
  }

  @Test
  fun encodeAndDecodeProfileSupportIntermediateAndAdvancedAndRejectOtherTiersOrInvalidTokens() {
    for (temperament in BotTemperament.entries) {
      val profile = BotProfile.Temperament(temperament)
      val token = BotStrategies.encodeProfile(profile)
      token shouldBe temperament.name
      BotStrategies.decodeProfile(BotIntelligence.INTERMEDIATE, token) shouldBe profile
      BotStrategies.decodeProfile(BotIntelligence.ADVANCED, token) shouldBe profile
      BotStrategies.decodeProfile(BotIntelligence.MONKEY, token) shouldBe null
      BotStrategies.decodeProfile(BotIntelligence.BEGINNER, token) shouldBe null
      BotStrategies.decodeProfile(BotIntelligence.EXPERT, token) shouldBe null
    }

    BotStrategies.decodeProfile(BotIntelligence.INTERMEDIATE, "UNKNOWN") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.INTERMEDIATE, "balanced") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.ADVANCED, "UNKNOWN") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.ADVANCED, "aggressive") shouldBe null
  }
}
