package com.yahtzeedice.app.engine

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.Test

class YahtzeeScoringTest {

  @Test
  fun upperSectionScoresMatchingFacesOnly() {
    val dice = listOf(1, 2, 2, 5, 6)
    YahtzeeRules.standardScore(dice, YahtzeeCategory.ONES) shouldBe 1
    YahtzeeRules.standardScore(dice, YahtzeeCategory.TWOS) shouldBe 4
    YahtzeeRules.standardScore(dice, YahtzeeCategory.THREES) shouldBe 0
    YahtzeeRules.standardScore(dice, YahtzeeCategory.FOURS) shouldBe 0
    YahtzeeRules.standardScore(dice, YahtzeeCategory.FIVES) shouldBe 5
    YahtzeeRules.standardScore(dice, YahtzeeCategory.SIXES) shouldBe 6
  }

  @Test
  fun threeAndFourOfAKindScoreSumWhenMatched() {
    YahtzeeRules.standardScore(listOf(3, 3, 3, 2, 5), YahtzeeCategory.THREE_OF_A_KIND) shouldBe 16
    YahtzeeRules.standardScore(listOf(3, 3, 3, 2, 5), YahtzeeCategory.FOUR_OF_A_KIND) shouldBe 0
    YahtzeeRules.standardScore(listOf(4, 4, 4, 4, 2), YahtzeeCategory.THREE_OF_A_KIND) shouldBe 18
    YahtzeeRules.standardScore(listOf(4, 4, 4, 4, 2), YahtzeeCategory.FOUR_OF_A_KIND) shouldBe 18
    YahtzeeRules.standardScore(listOf(6, 6, 6, 6, 6), YahtzeeCategory.FOUR_OF_A_KIND) shouldBe 30
    YahtzeeRules.standardScore(listOf(2, 2, 4, 4, 6), YahtzeeCategory.THREE_OF_A_KIND) shouldBe 0
  }

  @Test
  fun fullHouseRequiresExactThreeAndTwo() {
    YahtzeeRules.standardScore(listOf(2, 2, 5, 5, 5), YahtzeeCategory.FULL_HOUSE) shouldBe
      YahtzeeRules.FULL_HOUSE_POINTS
    YahtzeeRules.standardScore(listOf(5, 5, 5, 5, 5), YahtzeeCategory.FULL_HOUSE) shouldBe 0
    YahtzeeRules.standardScore(listOf(2, 2, 2, 2, 5), YahtzeeCategory.FULL_HOUSE) shouldBe 0
    YahtzeeRules.standardScore(listOf(3, 3, 3, 4, 5), YahtzeeCategory.FULL_HOUSE) shouldBe 0
    YahtzeeRules.standardScore(listOf(2, 2, 5, 5, 6), YahtzeeCategory.FULL_HOUSE) shouldBe 0
  }

  @Test
  fun straightsHandleAllValidRunsDuplicatesOutOfOrderAndNearMisses() {
    // All three Small Straight runs (1-2-3-4, 2-3-4-5, 3-4-5-6) with duplicates and scrambling.
    YahtzeeRules.standardScore(listOf(4, 2, 3, 1, 2), YahtzeeCategory.SMALL_STRAIGHT) shouldBe
      YahtzeeRules.SMALL_STRAIGHT_POINTS
    YahtzeeRules.standardScore(listOf(4, 2, 3, 1, 2), YahtzeeCategory.LARGE_STRAIGHT) shouldBe 0
    YahtzeeRules.standardScore(listOf(5, 2, 4, 3, 5), YahtzeeCategory.SMALL_STRAIGHT) shouldBe
      YahtzeeRules.SMALL_STRAIGHT_POINTS
    YahtzeeRules.standardScore(listOf(5, 2, 4, 3, 5), YahtzeeCategory.LARGE_STRAIGHT) shouldBe 0
    YahtzeeRules.standardScore(listOf(6, 3, 5, 4, 3), YahtzeeCategory.SMALL_STRAIGHT) shouldBe
      YahtzeeRules.SMALL_STRAIGHT_POINTS
    YahtzeeRules.standardScore(listOf(6, 3, 5, 4, 3), YahtzeeCategory.LARGE_STRAIGHT) shouldBe 0

    // Both Large Straight runs (1-2-3-4-5 and 2-3-4-5-6) also qualify for Small Straight.
    YahtzeeRules.standardScore(listOf(5, 1, 4, 2, 3), YahtzeeCategory.SMALL_STRAIGHT) shouldBe
      YahtzeeRules.SMALL_STRAIGHT_POINTS
    YahtzeeRules.standardScore(listOf(5, 1, 4, 2, 3), YahtzeeCategory.LARGE_STRAIGHT) shouldBe
      YahtzeeRules.LARGE_STRAIGHT_POINTS
    YahtzeeRules.standardScore(listOf(6, 2, 5, 4, 3), YahtzeeCategory.SMALL_STRAIGHT) shouldBe
      YahtzeeRules.SMALL_STRAIGHT_POINTS
    YahtzeeRules.standardScore(listOf(6, 2, 5, 4, 3), YahtzeeCategory.LARGE_STRAIGHT) shouldBe
      YahtzeeRules.LARGE_STRAIGHT_POINTS

    // 4-in-a-row with a disconnected 5th die (1-3-4-5-6, 1-2-3-4-6) is a Small Straight only.
    YahtzeeRules.standardScore(listOf(1, 3, 4, 5, 6), YahtzeeCategory.SMALL_STRAIGHT) shouldBe
      YahtzeeRules.SMALL_STRAIGHT_POINTS
    YahtzeeRules.standardScore(listOf(1, 3, 4, 5, 6), YahtzeeCategory.LARGE_STRAIGHT) shouldBe 0
    YahtzeeRules.standardScore(listOf(1, 2, 3, 4, 6), YahtzeeCategory.SMALL_STRAIGHT) shouldBe
      YahtzeeRules.SMALL_STRAIGHT_POINTS
    YahtzeeRules.standardScore(listOf(1, 2, 3, 4, 6), YahtzeeCategory.LARGE_STRAIGHT) shouldBe 0

    // Near misses with no 4-consecutive run.
    YahtzeeRules.standardScore(listOf(1, 2, 4, 5, 6), YahtzeeCategory.SMALL_STRAIGHT) shouldBe 0
    YahtzeeRules.standardScore(listOf(1, 2, 3, 5, 6), YahtzeeCategory.SMALL_STRAIGHT) shouldBe 0
    YahtzeeRules.standardScore(listOf(2, 2, 3, 3, 4), YahtzeeCategory.SMALL_STRAIGHT) shouldBe 0
    YahtzeeRules.standardScore(listOf(1, 2, 4, 5, 6), YahtzeeCategory.LARGE_STRAIGHT) shouldBe 0
  }

  @Test
  fun yahtzeeAndChanceScoreCorrectly() {
    YahtzeeRules.standardScore(listOf(1, 1, 1, 1, 1), YahtzeeCategory.YAHTZEE) shouldBe
      YahtzeeRules.YAHTZEE_POINTS
    YahtzeeRules.standardScore(listOf(6, 6, 6, 6, 6), YahtzeeCategory.YAHTZEE) shouldBe
      YahtzeeRules.YAHTZEE_POINTS
    YahtzeeRules.standardScore(listOf(6, 6, 6, 6, 5), YahtzeeCategory.YAHTZEE) shouldBe 0

    YahtzeeRules.standardScore(listOf(1, 2, 3, 4, 5), YahtzeeCategory.CHANCE) shouldBe 15
    YahtzeeRules.standardScore(listOf(6, 6, 6, 6, 6), YahtzeeCategory.CHANCE) shouldBe 30
    YahtzeeRules.standardScore(listOf(1, 1, 1, 1, 1), YahtzeeCategory.CHANCE) shouldBe 5
  }

  @Test
  fun validateDiceRejectsInvalidCountsAndFaces() {
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.standardScore(emptyList(), YahtzeeCategory.CHANCE)
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.standardScore(listOf(1, 2, 3, 4), YahtzeeCategory.CHANCE)
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.standardScore(listOf(1, 2, 3, 4, 5, 6), YahtzeeCategory.CHANCE)
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.standardScore(listOf(0, 2, 3, 4, 5), YahtzeeCategory.CHANCE)
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.standardScore(listOf(1, 2, 3, 4, 7), YahtzeeCategory.CHANCE)
    }
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.eligibleScores(listOf(1, 2, 3), PlayerScorecard(name = "A"))
    }
    val completeCard =
      PlayerScorecard(name = "A", scores = YahtzeeCategory.entries.associateWith { 0 })
    shouldThrow<IllegalArgumentException> {
      YahtzeeRules.eligibleScores(listOf(1, 2, 3, 4, 7), completeCard)
    }
  }

  @Test
  fun eligibleScoresReturnsOnlyOpenCategoriesInOfficialOrderAndEmptyWhenComplete() {
    val dice = listOf(2, 2, 5, 5, 5)
    val partial =
      PlayerScorecard(
        name = "Alice",
        scores = mapOf(YahtzeeCategory.TWOS to 4, YahtzeeCategory.FULL_HOUSE to 25),
      )

    val eligible = YahtzeeRules.eligibleScores(dice, partial)
    eligible.keys.toList() shouldBe
      YahtzeeCategory.entries.filter {
        it != YahtzeeCategory.TWOS && it != YahtzeeCategory.FULL_HOUSE
      }
    for ((category, score) in eligible) {
      score shouldBe YahtzeeRules.standardScore(dice, category)
    }
    eligible[YahtzeeCategory.FIVES] shouldBe 15
    eligible[YahtzeeCategory.THREE_OF_A_KIND] shouldBe 19
    eligible[YahtzeeCategory.CHANCE] shouldBe 19

    val complete =
      PlayerScorecard(name = "Alice", scores = YahtzeeCategory.entries.associateWith { 10 })
    YahtzeeRules.eligibleScores(dice, complete) shouldBe emptyMap()
  }

  @Test
  fun subsequentYahtzeeAfter50UsesStandardScoringWithoutBonusOrJoker() {
    val alice =
      PlayerScorecard(
        name = "Alice",
        scores = mapOf(YahtzeeCategory.YAHTZEE to 50),
      )
    val dice = listOf(4, 4, 4, 4, 4)

    val eligible = YahtzeeRules.eligibleScores(dice, alice)
    eligible.size shouldBe 12
    eligible[YahtzeeCategory.FOURS] shouldBe 20
    eligible[YahtzeeCategory.THREE_OF_A_KIND] shouldBe 20
    eligible[YahtzeeCategory.FOUR_OF_A_KIND] shouldBe 20
    eligible[YahtzeeCategory.CHANCE] shouldBe 20
    eligible[YahtzeeCategory.FULL_HOUSE] shouldBe 0
    eligible[YahtzeeCategory.SMALL_STRAIGHT] shouldBe 0
    eligible[YahtzeeCategory.LARGE_STRAIGHT] shouldBe 0

    var state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(alice),
        currentPlayerIndex = 0,
        dice = dice,
        rollCount = 1,
      )
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.FOURS)
    state.players[0].scores[YahtzeeCategory.FOURS] shouldBe 20
    state.players[0].grandTotal shouldBe 70
  }

  @Test
  fun upperBonusAwards35AtExactly63AndComputesPointsRemaining() {
    val empty = PlayerScorecard(name = "A")
    empty.upperSubtotal shouldBe 0
    empty.upperBonus shouldBe 0
    empty.upperTotal shouldBe 0
    empty.pointsToUpperBonus shouldBe 63
    empty.upperComplete shouldBe false

    val at62 =
      PlayerScorecard(
        name = "A",
        scores =
          mapOf(
            YahtzeeCategory.ONES to 2,
            YahtzeeCategory.TWOS to 6,
            YahtzeeCategory.THREES to 9,
            YahtzeeCategory.FOURS to 12,
            YahtzeeCategory.FIVES to 15,
            YahtzeeCategory.SIXES to 18,
          ),
      )
    at62.upperSubtotal shouldBe 62
    at62.upperBonus shouldBe 0
    at62.upperTotal shouldBe 62
    at62.pointsToUpperBonus shouldBe 1
    at62.upperComplete shouldBe true

    val at63 =
      at62.copy(
        scores = at62.scores + (YahtzeeCategory.ONES to 3) + (YahtzeeCategory.CHANCE to 22),
      )
    at63.upperSubtotal shouldBe 63
    at63.upperBonus shouldBe 35
    at63.upperTotal shouldBe 98
    at63.pointsToUpperBonus shouldBe 0
    at63.lowerSubtotal shouldBe 22
    at63.grandTotal shouldBe 120

    val above63 = at63.copy(scores = at63.scores + (YahtzeeCategory.SIXES to 30))
    above63.upperSubtotal shouldBe 75
    above63.upperBonus shouldBe 35
    above63.upperTotal shouldBe 110
    above63.pointsToUpperBonus shouldBe 0
    above63.grandTotal shouldBe 132
  }

  @Test
  fun playerScorecardExposesOpenCategoriesIsOpenAndToSetupPlayer() {
    val human = PlayerScorecard(name = "Alice", type = PlayerType.Human)
    human.openCategories.toList() shouldBe YahtzeeCategory.entries
    human.isOpen(YahtzeeCategory.ONES) shouldBe true
    human.isComplete shouldBe false
    human.toSetupPlayer() shouldBe SetupPlayer(name = "Alice", type = PlayerType.Human)

    val bot =
      PlayerScorecard(
        name = "Robo",
        scores = mapOf(YahtzeeCategory.ONES to 3, YahtzeeCategory.YAHTZEE to 50),
        type = PlayerType.Bot(BotIntelligence.EXPERT),
      )
    bot.isOpen(YahtzeeCategory.ONES) shouldBe false
    bot.isOpen(YahtzeeCategory.YAHTZEE) shouldBe false
    bot.isOpen(YahtzeeCategory.CHANCE) shouldBe true
    bot.openCategories.toList() shouldBe
      YahtzeeCategory.entries.filter { it != YahtzeeCategory.ONES && it != YahtzeeCategory.YAHTZEE }
    bot.isComplete shouldBe false
    bot.toSetupPlayer() shouldBe
      SetupPlayer(name = "Robo", type = PlayerType.Bot(BotIntelligence.EXPERT))

    val complete = bot.copy(scores = YahtzeeCategory.entries.associateWith { 10 })
    complete.isComplete shouldBe true
    complete.openCategories shouldBe emptySet()
    YahtzeeCategory.entries.all { !complete.isOpen(it) } shouldBe true
  }

  @Test
  fun categoriesExposeFullDisplayNamesAndOfficialSectionPartitions() {
    YahtzeeCategory.upperCategories shouldBe
      listOf(
        YahtzeeCategory.ONES,
        YahtzeeCategory.TWOS,
        YahtzeeCategory.THREES,
        YahtzeeCategory.FOURS,
        YahtzeeCategory.FIVES,
        YahtzeeCategory.SIXES,
      )
    YahtzeeCategory.lowerCategories shouldBe
      listOf(
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.YAHTZEE,
        YahtzeeCategory.CHANCE,
      )
    YahtzeeCategory.entries.map { it.displayName } shouldBe
      listOf(
        "Ones",
        "Twos",
        "Threes",
        "Fours",
        "Fives",
        "Sixes",
        "Three of a Kind",
        "Four of a Kind",
        "Full House",
        "Small Straight",
        "Large Straight",
        "Yahtzee",
        "Chance",
      )
  }

  @Test
  fun forFaceMapsValidFacesAndRejectsOutOfRangeFaces() {
    YahtzeeCategory.forFace(1) shouldBe YahtzeeCategory.ONES
    YahtzeeCategory.forFace(2) shouldBe YahtzeeCategory.TWOS
    YahtzeeCategory.forFace(3) shouldBe YahtzeeCategory.THREES
    YahtzeeCategory.forFace(4) shouldBe YahtzeeCategory.FOURS
    YahtzeeCategory.forFace(5) shouldBe YahtzeeCategory.FIVES
    YahtzeeCategory.forFace(6) shouldBe YahtzeeCategory.SIXES

    shouldThrow<IllegalArgumentException> { YahtzeeCategory.forFace(0) }
    shouldThrow<IllegalArgumentException> { YahtzeeCategory.forFace(-1) }
    shouldThrow<IllegalArgumentException> { YahtzeeCategory.forFace(7) }
    shouldThrow<IllegalArgumentException> { YahtzeeCategory.forFace(Int.MIN_VALUE) }
    shouldThrow<IllegalArgumentException> { YahtzeeCategory.forFace(Int.MAX_VALUE) }
  }
}
