package com.yahtzeedice.app.ui.bot

import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.engine.YahtzeeCategory
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlin.random.Random
import org.junit.Test

class BotIntentFormatterTest {

  @Test
  fun everySituationHasTwentyUniqueExpandedNonBlankPhrases() {
    val allSampleIntents =
      listOf(
        BotIntent.ChaseYahtzee,
        BotIntent.ChaseLargeStraight,
        BotIntent.ChaseFullHouse,
        BotIntent.ChaseStraight,
        BotIntent.KeepFace(1),
        BotIntent.KeepFace(2),
        BotIntent.KeepFace(3),
        BotIntent.KeepFace(4),
        BotIntent.KeepFace(5),
        BotIntent.KeepFace(6),
        BotIntent.KeepHighDice,
        BotIntent.ChaseChance,
        BotIntent.BoostKickers,
        BotIntent.RerollAll,
        BotIntent.ScoreYahtzee,
        BotIntent.ScoreLargeStraight,
        BotIntent.ScoreFullHouse,
        BotIntent.ScratchZero(YahtzeeCategory.ONES),
        BotIntent.ScratchZero(YahtzeeCategory.LARGE_STRAIGHT),
        BotIntent.ScratchZero(YahtzeeCategory.YAHTZEE),
        BotIntent.ChaseUpperBonus(1),
        BotIntent.ChaseUpperBonus(2),
        BotIntent.ChaseUpperBonus(3),
        BotIntent.ChaseUpperBonus(4),
        BotIntent.ChaseUpperBonus(5),
        BotIntent.ChaseUpperBonus(6),
        BotIntent.ClinchUpperBonus,
        BotIntent.SmartDump(YahtzeeCategory.ONES),
        BotIntent.SmartDump(YahtzeeCategory.TWOS),
        BotIntent.SmartDump(YahtzeeCategory.LARGE_STRAIGHT),
        BotIntent.SmartDump(YahtzeeCategory.YAHTZEE),
        BotIntent.ComebackSwing,
        BotIntent.ProtectLead,
        BotIntent.BreakFullHouse(1),
        BotIntent.BreakFullHouse(2),
        BotIntent.BreakFullHouse(3),
        BotIntent.BreakFullHouse(4),
        BotIntent.BreakFullHouse(5),
        BotIntent.BreakFullHouse(6),
        BotIntent.SealWin,
        BotIntent.BreakSmallStraight,
      )

    for (intent in allSampleIntents) {
      val phrases = CuratedBotIntentFormatter.phrasesFor(intent)
      phrases shouldHaveSize 20
      phrases.toSet() shouldHaveSize 20
      for (phrase in phrases) {
        phrase.isNotBlank() shouldBe true
        phrase shouldNotContain "{face}"
        phrase shouldNotContain "{category}"
        phrase shouldNotContain "{"
        phrase shouldNotContain "}"
      }
    }
  }

  @Test
  fun keepFaceAndScratchZeroExpandCategoryDisplayNames() {
    for (face in 1..6) {
      val expectedFaceName = YahtzeeCategory.forFace(face).displayName
      for (phrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.KeepFace(face))) {
        phrase shouldContain expectedFaceName
      }
    }

    for (category in YahtzeeCategory.entries) {
      for (phrase in CuratedBotIntentFormatter.phrasesFor(BotIntent.ScratchZero(category))) {
        phrase shouldContain category.displayName
      }
    }
  }

  @Test
  fun chaseUpperBonusAndSmartDumpExpandTemplatedPlaceholders() {
    for (face in 1..6) {
      val expectedFaceName = YahtzeeCategory.forFace(face).displayName
      val phrases = CuratedBotIntentFormatter.phrasesFor(BotIntent.ChaseUpperBonus(face))
      phrases.count { expectedFaceName in it } shouldBe 7
      phrases.contains("Hunting $expectedFaceName for +35") shouldBe true
      phrases.contains("Leaning into $expectedFaceName (+35)") shouldBe true
    }

    for (category in YahtzeeCategory.entries) {
      val phrases = CuratedBotIntentFormatter.phrasesFor(BotIntent.SmartDump(category))
      phrases.count { category.displayName in it } shouldBe 9
      phrases.contains("Smart dump: ${category.displayName}") shouldBe true
      phrases.contains("Smart pass on ${category.displayName}") shouldBe true
    }
  }

  @Test
  fun breakFullHouseExpandsTemplatedPlaceholders() {
    for (face in 1..6) {
      val expectedFaceName = YahtzeeCategory.forFace(face).displayName
      val phrases = CuratedBotIntentFormatter.phrasesFor(BotIntent.BreakFullHouse(face))
      phrases.count { expectedFaceName in it } shouldBe 8
      phrases.contains("Passing on 25 for $expectedFaceName") shouldBe true
      phrases.contains("Keeping $expectedFaceName—aiming higher") shouldBe true
      phrases.contains("Trading Full House for $expectedFaceName") shouldBe true
      phrases.contains("Breaking Full House!") shouldBe true
    }
  }

  @Test
  fun chaseChanceAndKeepHighDiceHaveDisjointFocusedPhraseBanks() {
    val chaseChance = CuratedBotIntentFormatter.phrasesFor(BotIntent.ChaseChance)
    val keepHighDice = CuratedBotIntentFormatter.phrasesFor(BotIntent.KeepHighDice)

    (chaseChance.toSet() intersect keepHighDice.toSet()).shouldBeEmpty()
    for (phrase in chaseChance) {
      phrase shouldContain "Chance"
    }
    for (phrase in keepHighDice) {
      phrase shouldNotContain "Chance"
    }
  }

  @Test
  fun sealWinAndBreakSmallStraightHaveConciseDisjointPhraseBanks() {
    val sealWin = CuratedBotIntentFormatter.phrasesFor(BotIntent.SealWin)
    val breakSmallStraight = CuratedBotIntentFormatter.phrasesFor(BotIntent.BreakSmallStraight)

    sealWin shouldHaveSize 20
    sealWin.toSet() shouldHaveSize 20
    breakSmallStraight shouldHaveSize 20
    breakSmallStraight.toSet() shouldHaveSize 20

    for (phrase in sealWin + breakSmallStraight) {
      phrase.isNotBlank() shouldBe true
      phrase.length shouldBeLessThanOrEqual 32
      phrase shouldNotContain "\n"
    }

    val existingBanks =
      (CuratedBotIntentFormatter.phrasesFor(BotIntent.ScoreYahtzee) +
          CuratedBotIntentFormatter.phrasesFor(BotIntent.ScoreLargeStraight) +
          CuratedBotIntentFormatter.phrasesFor(BotIntent.ClinchUpperBonus) +
          (1..6).flatMap { CuratedBotIntentFormatter.phrasesFor(BotIntent.BreakFullHouse(it)) })
        .toSet()

    (sealWin.toSet() intersect breakSmallStraight.toSet()).shouldBeEmpty()
    (sealWin.toSet() intersect existingBanks).shouldBeEmpty()
    (breakSmallStraight.toSet() intersect existingBanks).shouldBeEmpty()
  }

  @Test
  fun formatAvoidsImmediateBackToBackRepeat() {
    val random = Random(1234)
    val intents =
      listOf(BotIntent.ChaseYahtzee, BotIntent.SealWin, BotIntent.BreakSmallStraight) +
        (1..6).map { BotIntent.BreakFullHouse(it) }
    for (intent in intents) {
      var previous: String? = null
      repeat(100) {
        val next =
          CuratedBotIntentFormatter.format(intent, previousText = previous, random = random)
        next shouldNotBe previous
        previous = next
      }
    }
  }
}
