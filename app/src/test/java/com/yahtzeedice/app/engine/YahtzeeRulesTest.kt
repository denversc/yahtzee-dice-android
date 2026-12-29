package com.yahtzeedice.app.engine

import io.kotest.matchers.shouldBe
import org.junit.Test

class YahtzeeRulesTest {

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
  }

  @Test
  fun fullHouseRequiresExactThreeAndTwo() {
    YahtzeeRules.standardScore(listOf(2, 2, 5, 5, 5), YahtzeeCategory.FULL_HOUSE) shouldBe 25
    YahtzeeRules.standardScore(listOf(5, 5, 5, 5, 5), YahtzeeCategory.FULL_HOUSE) shouldBe 0
    YahtzeeRules.standardScore(listOf(2, 2, 2, 2, 5), YahtzeeCategory.FULL_HOUSE) shouldBe 0
  }

  @Test
  fun straightsHandleDuplicatesAndOutOfOrderDice() {
    YahtzeeRules.standardScore(listOf(4, 2, 3, 1, 2), YahtzeeCategory.SMALL_STRAIGHT) shouldBe 30
    YahtzeeRules.standardScore(listOf(4, 2, 3, 1, 2), YahtzeeCategory.LARGE_STRAIGHT) shouldBe 0
    YahtzeeRules.standardScore(listOf(6, 3, 5, 4, 3), YahtzeeCategory.SMALL_STRAIGHT) shouldBe 30
    YahtzeeRules.standardScore(listOf(6, 2, 5, 4, 3), YahtzeeCategory.SMALL_STRAIGHT) shouldBe 30
    YahtzeeRules.standardScore(listOf(6, 2, 5, 4, 3), YahtzeeCategory.LARGE_STRAIGHT) shouldBe 40
    YahtzeeRules.standardScore(listOf(1, 2, 4, 5, 6), YahtzeeCategory.SMALL_STRAIGHT) shouldBe 0
  }

  @Test
  fun upperBonusAwards35AtExactly63() {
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
    at62.pointsToUpperBonus shouldBe 1

    val at63 = at62.copy(scores = at62.scores + (YahtzeeCategory.ONES to 3))
    at63.upperSubtotal shouldBe 63
    at63.upperBonus shouldBe 35
    at63.upperTotal shouldBe 98
    at63.pointsToUpperBonus shouldBe 0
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
  fun rollHoldScoreAndUndoFlowWorksAcrossMultiplePlayers() {
    var state = YahtzeeRules.startNewGame(listOf("Alice", "Bob"))
    state.canRoll shouldBe true
    state.canHold shouldBe false
    state.canScore shouldBe false

    val firstRoll = listOf(2, 5, 3, 5, 1).iterator()
    state = YahtzeeRules.roll(state) { firstRoll.next() }
    state.rollCount shouldBe 1
    state.dice shouldBe listOf(2, 5, 3, 5, 1)
    state.canHold shouldBe true

    state = YahtzeeRules.toggleHold(state, 1)
    state = YahtzeeRules.toggleHold(state, 3)
    val secondRoll = listOf(5, 5, 5).iterator()
    state = YahtzeeRules.roll(state) { secondRoll.next() }
    state.dice shouldBe listOf(5, 5, 5, 5, 5)
    state.rollCount shouldBe 2

    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.YAHTZEE)
    state.currentPlayerIndex shouldBe 1
    state.rollCount shouldBe 0
    state.players[0].scores[YahtzeeCategory.YAHTZEE] shouldBe 50
    state.canUndo shouldBe true

    // Undo restores Alice's exact roll state so she can choose a different box, and disables
    // itself.
    state = YahtzeeRules.undoLastScore(state)
    state.currentPlayerIndex shouldBe 0
    state.rollCount shouldBe 2
    state.dice shouldBe listOf(5, 5, 5, 5, 5)
    state.players[0].scores.isEmpty() shouldBe true
    state.canUndo shouldBe false
  }

  @Test
  fun undoIsDisabledAsSoonAsDiceAreRolledAgain() {
    var state = YahtzeeRules.startNewGame(listOf("Alice", "Bob"))
    state.canUndo shouldBe false

    val aliceRoll = listOf(1, 1, 1, 2, 3).iterator()
    state = YahtzeeRules.roll(state) { aliceRoll.next() }
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.ONES)
    state.canUndo shouldBe true

    val bobRoll = listOf(2, 3, 4, 5, 6).iterator()
    state = YahtzeeRules.roll(state) { bobRoll.next() }
    state.canUndo shouldBe false
    state.lastScoreSnapshot shouldBe null
    YahtzeeRules.undoLastScore(state) shouldBe state
  }

  @Test
  fun undoRemainsEnabledOnGameOverImmediatelyAfterFinalScore() {
    val almostDone =
      YahtzeeCategory.entries.filter { it != YahtzeeCategory.CHANCE }.associateWith { 10 }
    var state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(PlayerScorecard(name = "Alice", scores = almostDone)),
        currentPlayerIndex = 0,
        dice = listOf(3, 4, 5, 6, 6),
        rollCount = 2,
      )
    state = YahtzeeRules.scoreCategory(state, YahtzeeCategory.CHANCE)
    state.phase shouldBe GamePhase.GAME_OVER
    state.canUndo shouldBe true

    state = YahtzeeRules.undoLastScore(state)
    state.phase shouldBe GamePhase.PLAYING
    state.rollCount shouldBe 2
    state.dice shouldBe listOf(3, 4, 5, 6, 6)
    state.players[0].scores.containsKey(YahtzeeCategory.CHANCE) shouldBe false
    state.canUndo shouldBe false
  }
}
