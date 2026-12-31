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

    assertSame(MonkeyBotStrategy, resolver.resolve(BotIntelligence.INTERMEDIATE))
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
  fun forIntelligenceBridgeMatchesResolveAcrossTiersAndPersonalities() {
    assertSame(MonkeyBotStrategy, BotStrategies.forIntelligence(BotIntelligence.MONKEY))
    assertSame(
      BotStrategies.resolve(BotIntelligence.BEGINNER),
      BotStrategies.forIntelligence(BotIntelligence.BEGINNER),
    )
    for (personality in BeginnerPersonality.entries) {
      assertSame(
        BotStrategies.resolve(BotIntelligence.BEGINNER, BotProfile.Beginner(personality)),
        BotStrategies.forIntelligence(BotIntelligence.BEGINNER, personality),
      )
    }
    assertSame(MonkeyBotStrategy, BotStrategies.forIntelligence(BotIntelligence.INTERMEDIATE))
    assertSame(MonkeyBotStrategy, BotStrategies.forIntelligence(BotIntelligence.EXPERT))
  }

  @Test
  fun assignProfilesDealsUniqueBeginnerProfilesAndPreservesValidExistingEntries() {
    val sixBeginnerBots =
      List(YahtzeeRules.MAX_PLAYERS) { idx ->
        PlayerScorecard("Bot ${idx + 1}", type = PlayerType.Bot(BotIntelligence.BEGINNER))
      }
    val dealt = BotStrategies.assignProfiles(sixBeginnerBots, random = Random(99))
    dealt.keys shouldBe (0 until 6).toSet()
    dealt.values.toSet() shouldBe BeginnerPersonality.entries.map(BotProfile::Beginner).toSet()

    val mixed =
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Bot 2", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Bot 3", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
      )
    val preserved =
      BotStrategies.assignProfiles(
        players = mixed,
        existing =
          mapOf(
            0 to BotProfile.Beginner(BeginnerPersonality.BALANCED), // Human -> ignored
            1 to BotProfile.Beginner(BeginnerPersonality.SAFE_SCORER), // Monkey -> ignored
            2 to BotProfile.Beginner(BeginnerPersonality.YAHTZEE_DREAMER), // Kept
            9 to BotProfile.Beginner(BeginnerPersonality.HIGH_ROLLER), // Out of range -> ignored
          ),
        random = Random(7),
      )
    preserved.keys shouldBe setOf(2, 3)
    preserved[2] shouldBe BotProfile.Beginner(BeginnerPersonality.YAHTZEE_DREAMER)
    (preserved[3] != BotProfile.Beginner(BeginnerPersonality.YAHTZEE_DREAMER)).shouldBeTrue()

    BotStrategies.assignProfiles(
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Monkey", type = PlayerType.Bot(BotIntelligence.MONKEY)),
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

    BotStrategies.decodeProfile(BotIntelligence.BEGINNER, "UNKNOWN") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.BEGINNER, "balanced") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.MONKEY, "BALANCED") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.INTERMEDIATE, "SAFE_SCORER") shouldBe null
    BotStrategies.decodeProfile(BotIntelligence.EXPERT, "HIGH_ROLLER") shouldBe null
  }
}
