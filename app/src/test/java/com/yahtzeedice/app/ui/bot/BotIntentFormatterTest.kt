package com.yahtzeedice.app.ui.bot

import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.engine.YahtzeeCategory
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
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
      )

    for (intent in allSampleIntents) {
      val phrases = CuratedBotIntentFormatter.phrasesFor(intent)
      phrases shouldHaveSize 20
      phrases.toSet() shouldHaveSize 20
      for (phrase in phrases) {
        phrase.isNotBlank() shouldBe true
        phrase shouldNotContain "{face}"
        phrase shouldNotContain "{category}"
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
  fun formatAvoidsImmediateBackToBackRepeat() {
    val intent = BotIntent.ChaseYahtzee
    val random = Random(1234)
    var previous: String? = null
    repeat(100) {
      val next = CuratedBotIntentFormatter.format(intent, previousText = previous, random = random)
      next shouldNotBe previous
      previous = next
    }
  }
}
