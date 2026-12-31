package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import org.junit.Test

class BeginnerPersonalityTest {

  @Test
  fun tieBreakAndZeroSacrificeOrdersCoverAllCategoriesExactlyOnce() {
    BeginnerPersonalityProfile.SPECIFICITY_TIE_BREAK_ORDER.size shouldBe
      YahtzeeCategory.entries.size
    BeginnerPersonalityProfile.SPECIFICITY_TIE_BREAK_ORDER.toSet() shouldBe
      YahtzeeCategory.entries.toSet()

    BeginnerPersonalityProfile.UPPER_HUNTER_TIE_BREAK_ORDER.size shouldBe
      YahtzeeCategory.entries.size
    BeginnerPersonalityProfile.UPPER_HUNTER_TIE_BREAK_ORDER.toSet() shouldBe
      YahtzeeCategory.entries.toSet()

    for (personality in BeginnerPersonality.entries) {
      val profile = BeginnerPersonalityProfile.forPersonality(personality)
      profile.positiveTieBreakOrder.size shouldBe YahtzeeCategory.entries.size
      profile.positiveTieBreakOrder.toSet() shouldBe YahtzeeCategory.entries.toSet()

      val flattened = profile.zeroSacrificeBands.flatten()
      flattened.size shouldBe YahtzeeCategory.entries.size
      flattened.toSet() shouldBe YahtzeeCategory.entries.toSet()
    }
  }

  @Test
  fun eachBeginnerPersonalityExhibitsItsSignatureQuirk() {
    // StraightFan prefers 3-in-a-row over low pairs (1s-3s), keeps high pairs (4s-6s), and respects
    // already-held low pairs on Roll 2.
    val straightFan = BeginnerBotStrategy(BeginnerPersonality.STRAIGHT_FAN)
    straightFan.decide(
      playingState(dice = listOf(1, 2, 2, 3, 6), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(true, true, false, true, false),
        intent = BotIntent.ChaseStraight,
      )
    straightFan
      .decide(playingState(dice = listOf(2, 3, 4, 5, 5), rollCount = 1), Random(1))
      .intent shouldBe BotIntent.ChaseLargeStraight
    straightFan
      .decide(playingState(dice = listOf(1, 2, 3, 5, 5), rollCount = 1), Random(1))
      .intent shouldBe BotIntent.KeepFace(5)
    straightFan
      .decide(
        playingState(
          dice = listOf(1, 2, 2, 3, 6),
          rollCount = 2,
          held = listOf(false, true, true, false, false),
        ),
        Random(1),
      )
      .intent shouldBe BotIntent.KeepFace(2)

    // SafeScorer early-stops on Small Straight even with Large Straight open and scratches
    // Yahtzee/Large Straight before Ones/Twos.
    val safeScorer = BeginnerBotStrategy(BeginnerPersonality.SAFE_SCORER)
    safeScorer.decide(playingState(dice = listOf(2, 3, 4, 5, 5), rollCount = 1), Random(1)) shouldBe
      BotDecision.Score(YahtzeeCategory.SMALL_STRAIGHT)
    val safeScratch =
      safeScorer.decide(
        playingState(
          dice = listOf(4, 4, 5, 6, 6),
          rollCount = 3,
          open =
            setOf(
              YahtzeeCategory.ONES,
              YahtzeeCategory.TWOS,
              YahtzeeCategory.YAHTZEE,
              YahtzeeCategory.LARGE_STRAIGHT,
            ),
        ),
        Random(1),
      ) as BotDecision.Score
    setOf(YahtzeeCategory.YAHTZEE, YahtzeeCategory.LARGE_STRAIGHT) shouldContain
      safeScratch.category

    // YahtzeeDreamer protects Yahtzee past Three of a Kind during zero scratches and swings with a
    // 5s/6s pair on Roll 1 Two Pair when Yahtzee is open.
    val dreamer = BeginnerBotStrategy(BeginnerPersonality.YAHTZEE_DREAMER)
    dreamer.decide(
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 3,
        open = setOf(YahtzeeCategory.YAHTZEE, YahtzeeCategory.THREE_OF_A_KIND),
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.THREE_OF_A_KIND,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScratchZero(YahtzeeCategory.THREE_OF_A_KIND),
      )
    dreamer.decide(playingState(dice = listOf(2, 6, 2, 1, 6), rollCount = 1), Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, true, false, false, true),
        intent = BotIntent.KeepFace(6),
      )
    dreamer
      .decide(playingState(dice = listOf(2, 6, 2, 1, 6), rollCount = 2), Random(1))
      .intent shouldBe BotIntent.ChaseFullHouse

    // UpperHunter prefers an open high upper pair (4s-6s) over Two Pair Full House, favors upper
    // boxes on equal-score ties, and scratches lower longshots before Fours.
    val upperHunter = BeginnerBotStrategy(BeginnerPersonality.UPPER_HUNTER)
    upperHunter.decide(
      playingState(dice = listOf(2, 4, 2, 1, 4), rollCount = 1),
      Random(1),
    ) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, true, false, false, true),
        intent = BotIntent.KeepFace(4),
      )
    val noYahtzee = YahtzeeCategory.entries.toSet() - YahtzeeCategory.YAHTZEE
    upperHunter.decide(
      playingState(dice = listOf(4, 4, 4, 4, 4), rollCount = 1, open = noYahtzee),
      Random(1),
    ) shouldBe BotDecision.Score(YahtzeeCategory.FOURS)
    upperHunter.decide(
      playingState(
        dice = listOf(1, 2, 3, 5, 6),
        rollCount = 3,
        open = setOf(YahtzeeCategory.FOURS, YahtzeeCategory.THREE_OF_A_KIND),
      ),
      Random(1),
    ) shouldBe
      BotDecision.Score(
        YahtzeeCategory.THREE_OF_A_KIND,
        pacing = BotDecisionPacing.MODERATE,
        intent = BotIntent.ScratchZero(YahtzeeCategory.THREE_OF_A_KIND),
      )

    // HighRoller snubs low pairs (1s-2s) to keep a 6 when Sixes/3oK/4oK is open, unless the low
    // pair is already held on Roll 2.
    val highRoller = BeginnerBotStrategy(BeginnerPersonality.HIGH_ROLLER)
    highRoller.decide(playingState(dice = listOf(1, 2, 6, 4, 2), rollCount = 1), Random(1)) shouldBe
      BotDecision.HoldAndRoll(
        listOf(false, false, true, false, false),
        intent = BotIntent.KeepFace(6),
      )
    highRoller
      .decide(
        playingState(
          dice = listOf(1, 2, 6, 4, 2),
          rollCount = 2,
          held = listOf(false, true, false, false, true),
        ),
        Random(1),
      )
      .intent shouldBe BotIntent.KeepFace(2)
    highRoller
      .decide(playingState(dice = listOf(1, 3, 6, 4, 3), rollCount = 1), Random(1))
      .intent shouldBe BotIntent.KeepFace(3)
  }

  @Test
  fun assignForPlayersDealsUniquePersonalitiesAndPreservesValidExistingEntries() {
    val sixBots =
      List(YahtzeeRules.MAX_PLAYERS) { idx ->
        PlayerScorecard("Bot ${idx + 1}", type = PlayerType.Bot(BotIntelligence.BEGINNER))
      }
    val dealt = BeginnerPersonality.assignForPlayers(sixBots, random = Random(99))
    dealt.keys shouldBe (0 until 6).toSet()
    dealt.values.toSet() shouldBe BeginnerPersonality.entries.toSet()

    val mixed =
      listOf(
        PlayerScorecard("Alice", type = PlayerType.Human),
        PlayerScorecard("Bot 1", type = PlayerType.Bot(BotIntelligence.MONKEY)),
        PlayerScorecard("Bot 2", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
        PlayerScorecard("Bot 3", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
      )
    val preserved =
      BeginnerPersonality.assignForPlayers(
        players = mixed,
        existing =
          mapOf(
            0 to BeginnerPersonality.BALANCED, // Human -> ignored
            1 to BeginnerPersonality.SAFE_SCORER, // Monkey -> ignored
            2 to BeginnerPersonality.YAHTZEE_DREAMER, // Kept
          ),
        random = Random(7),
      )
    preserved.keys shouldBe setOf(2, 3)
    preserved[2] shouldBe BeginnerPersonality.YAHTZEE_DREAMER
    (preserved[3] != BeginnerPersonality.YAHTZEE_DREAMER).shouldBeTrue()
  }
}
