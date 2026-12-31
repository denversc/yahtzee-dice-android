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
  fun resolveRoutesMonkeyBeginnerProfilesAndPlaceholderTiers() {
    val resolver: BotStrategyResolver = BotStrategies

    assertSame(MonkeyBotStrategy, resolver.resolve(BotIntelligence.MONKEY))
    assertSame(MonkeyBotStrategy, resolver.resolve(BotIntelligence.MONKEY, null))
    assertSame(
      MonkeyBotStrategy,
      resolver.resolve(
        BotIntelligence.MONKEY,
        BotProfile.Beginner(BeginnerPersonality.SAFE_SCORER),
      ),
    )

    val defaultBeginner =
      resolver.resolve(BotIntelligence.BEGINNER).shouldBeInstanceOf<BeginnerBotStrategy>()
    defaultBeginner.personality shouldBe BeginnerPersonality.BALANCED
    assertSame(
      defaultBeginner,
      resolver.resolve(BotIntelligence.BEGINNER, BotProfile.Beginner(BeginnerPersonality.BALANCED)),
    )

    for (personality in BeginnerPersonality.entries) {
      val profile = BotProfile.Beginner(personality)
      val first =
        resolver
          .resolve(BotIntelligence.BEGINNER, profile)
          .shouldBeInstanceOf<BeginnerBotStrategy>()
      val second = resolver.resolve(BotIntelligence.BEGINNER, profile)
      first.personality shouldBe personality
      assertSame(first, second)
    }

    // Mismatched profile type on Beginner falls back to BALANCED.
    assertSame(
      defaultBeginner,
      resolver.resolve(
        BotIntelligence.BEGINNER,
        BotProfile.Intermediate(IntermediateTemperament.AGGRESSIVE),
      ),
    )

    val defaultIntermediate =
      resolver.resolve(BotIntelligence.INTERMEDIATE).shouldBeInstanceOf<IntermediateBotStrategy>()
    defaultIntermediate.temperament shouldBe IntermediateTemperament.BALANCED
    assertSame(
      defaultIntermediate,
      resolver.resolve(
        BotIntelligence.INTERMEDIATE,
        BotProfile.Intermediate(IntermediateTemperament.BALANCED),
      ),
    )
    assertSame(
      defaultIntermediate,
      resolver.resolve(
        BotIntelligence.INTERMEDIATE,
        BotProfile.Beginner(BeginnerPersonality.SAFE_SCORER),
      ),
    )

    for (temperament in IntermediateTemperament.entries) {
      val profile = BotProfile.Intermediate(temperament)
      val first =
        resolver
          .resolve(BotIntelligence.INTERMEDIATE, profile)
          .shouldBeInstanceOf<IntermediateBotStrategy>()
      val second = resolver.resolve(BotIntelligence.INTERMEDIATE, profile)
      first.temperament shouldBe temperament
      assertSame(first, second)
    }

    assertSame(MonkeyBotStrategy, resolver.resolve(BotIntelligence.ADVANCED))
    assertSame(
      MonkeyBotStrategy,
      resolver.resolve(
        BotIntelligence.ADVANCED,
        BotProfile.Intermediate(IntermediateTemperament.AGGRESSIVE),
      ),
    )
    assertSame(MonkeyBotStrategy, resolver.resolve(BotIntelligence.EXPERT))
  }

  @Test
  fun botStrategyResolverSupportsSamConversionAndOneArgOverload() {
    var capturedTier: BotIntelligence? = null
    var capturedProfile: BotProfile? = BotProfile.Beginner(BeginnerPersonality.HIGH_ROLLER)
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
  fun assignProfilesDealsUniqueBeginnerAndIntermediateProfilesAndPreservesValidExistingEntries() {
    val sixBeginnerBots =
      List(YahtzeeRules.MAX_PLAYERS) { idx ->
        PlayerScorecard("Bot ${idx + 1}", type = PlayerType.Bot(BotIntelligence.BEGINNER))
      }
    val dealt = BotStrategies.assignProfiles(sixBeginnerBots, random = Random(99))
    dealt.keys shouldBe (0 until 6).toSet()
    dealt.values.toSet() shouldBe BeginnerPersonality.entries.map(BotProfile::Beginner).toSet()

    val fourIntermediateBots =
      List(4) { idx ->
        PlayerScorecard(
          "Intermediate ${idx + 1}",
          type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
        )
      }
    val dealtIntermediate = BotStrategies.assignProfiles(fourIntermediateBots, random = Random(42))
    dealtIntermediate.keys shouldBe (0 until 4).toSet()
    dealtIntermediate.values.toSet() shouldBe
      IntermediateTemperament.entries.map(BotProfile::Intermediate).toSet()

    val mixed =
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Bot 2", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Bot 3", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Bot 4", type = PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        PlayerScorecard("Bot 5", type = PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
      )
    val preserved =
      BotStrategies.assignProfiles(
        players = mixed,
        existing =
          mapOf(
            0 to BotProfile.Beginner(BeginnerPersonality.BALANCED), // Human -> ignored
            1 to BotProfile.Beginner(BeginnerPersonality.SAFE_SCORER), // Monkey -> ignored
            2 to BotProfile.Beginner(BeginnerPersonality.YAHTZEE_DREAMER), // Kept
            4 to BotProfile.Intermediate(IntermediateTemperament.BONUS_MINDED), // Kept
            5 to BotProfile.Beginner(BeginnerPersonality.HIGH_ROLLER), // Wrong tier -> replaced
            9 to BotProfile.Beginner(BeginnerPersonality.HIGH_ROLLER), // Out of range -> ignored
          ),
        random = Random(7),
      )
    preserved.keys shouldBe setOf(2, 3, 4, 5)
    preserved[2] shouldBe BotProfile.Beginner(BeginnerPersonality.YAHTZEE_DREAMER)
    (preserved[3] != BotProfile.Beginner(BeginnerPersonality.YAHTZEE_DREAMER)).shouldBeTrue()
    preserved[4] shouldBe BotProfile.Intermediate(IntermediateTemperament.BONUS_MINDED)
    val seat5 = preserved[5].shouldBeInstanceOf<BotProfile.Intermediate>()
    (seat5.temperament != IntermediateTemperament.BONUS_MINDED).shouldBeTrue()

    BotStrategies.assignProfiles(
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Monkey", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Advanced", type = PlayerType.Bot(BotIntelligence.ADVANCED)),
        PlayerScorecard("Expert", type = PlayerType.Bot(BotIntelligence.EXPERT)),
      ),
    ) shouldBe emptyMap()
  }

  @Test
  fun encodeAndDecodeProfilePreserveExactWireTokensAndValidateTier() {
    for (personality in BeginnerPersonality.entries) {
      val profile = BotProfile.Beginner(personality)
      val token = BotStrategies.encodeProfile(profile)
      token shouldBe personality.name
      BotStrategies.decodeProfile(BotIntelligence.BEGINNER, token) shouldBe profile
    }

    for (temperament in IntermediateTemperament.entries) {
      val profile = BotProfile.Intermediate(temperament)
      val token = BotStrategies.encodeProfile(profile)
      token shouldBe temperament.name
      BotStrategies.decodeProfile(BotIntelligence.INTERMEDIATE, token) shouldBe profile
    }

    BotStrategies.decodeProfile(BotIntelligence.BEGINNER, "UNKNOWN") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.BEGINNER, "balanced") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.BEGINNER, "AGGRESSIVE") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.MONKEY, "BALANCED") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.INTERMEDIATE, "SAFE_SCORER") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.INTERMEDIATE, "balanced") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.ADVANCED, "UPPER_HUNTER") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.ADVANCED, "AGGRESSIVE") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.EXPERT, "HIGH_ROLLER") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.EXPERT, "CONSERVATIVE") shouldBe null
  }
}
