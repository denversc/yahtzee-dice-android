package com.yahtzeedice.app.engine

import kotlin.random.Random

/** Official Hasbro Yahtzee scoring rules and pure game state transitions. */
object YahtzeeRules {
  const val DICE_COUNT = 5
  const val MAX_ROLLS_PER_TURN = 3
  const val MIN_PLAYERS = 1
  const val MAX_PLAYERS = 6
  const val UPPER_BONUS_THRESHOLD = 63
  const val UPPER_BONUS_POINTS = 35
  const val FULL_HOUSE_POINTS = 25
  const val SMALL_STRAIGHT_POINTS = 30
  const val LARGE_STRAIGHT_POINTS = 40
  const val YAHTZEE_POINTS = 50
  const val YAHTZEE_BONUS_POINTS = 100

  fun isYahtzee(dice: List<Int>): Boolean {
    validateDice(dice)
    return dice.distinct().size == 1
  }

  /**
   * True when the player rolled 5 of a kind and has already scored 50 (not 0) in the Yahtzee box.
   * Per official rules, this awards a +100 Yahtzee bonus and activates Joker placement rules.
   */
  fun isBonusYahtzee(dice: List<Int>, scorecard: PlayerScorecard): Boolean =
    isYahtzee(dice) && scorecard.hasScoredYahtzee50

  /** Standard score for [category] given [dice], ignoring Joker overrides. */
  fun standardScore(dice: List<Int>, category: YahtzeeCategory): Int {
    validateDice(dice)
    val counts = dice.groupingBy { it }.eachCount()
    val sum = dice.sum()
    return when (category) {
      YahtzeeCategory.ONES,
      YahtzeeCategory.TWOS,
      YahtzeeCategory.THREES,
      YahtzeeCategory.FOURS,
      YahtzeeCategory.FIVES,
      YahtzeeCategory.SIXES, -> {
        val face = requireNotNull(category.faceValue)
        dice.count { it == face } * face
      }
      YahtzeeCategory.THREE_OF_A_KIND -> if (counts.values.any { it >= 3 }) sum else 0
      YahtzeeCategory.FOUR_OF_A_KIND -> if (counts.values.any { it >= 4 }) sum else 0
      YahtzeeCategory.FULL_HOUSE -> {
        val sortedCounts = counts.values.sorted()
        if (sortedCounts == listOf(2, 3)) FULL_HOUSE_POINTS else 0
      }
      YahtzeeCategory.SMALL_STRAIGHT -> if (hasStraightOfLength(dice, 4)) SMALL_STRAIGHT_POINTS else 0
      YahtzeeCategory.LARGE_STRAIGHT -> if (hasStraightOfLength(dice, 5)) LARGE_STRAIGHT_POINTS else 0
      YahtzeeCategory.YAHTZEE -> if (counts.size == 1) YAHTZEE_POINTS else 0
      YahtzeeCategory.CHANCE -> sum
    }
  }

  /**
   * Returns every category the player is legally allowed to score with [dice], mapped to the points
   * they will earn in that category (excluding the separate +100 Yahtzee bonus).
   *
   * Applies official Joker rules when [isBonusYahtzee] is true:
   * 1. If the matching upper-section box is open, it MUST be used.
   * 2. Otherwise, if any lower-section box is open, it may be used (Full House = 25,
   *    Sm. Straight = 30, Lg. Straight = 40, 3/4 of a Kind & Chance = sum of all 5 dice).
   * 3. Otherwise, any remaining open upper-section box must be used and scores 0.
   */
  fun eligibleScores(dice: List<Int>, scorecard: PlayerScorecard): Map<YahtzeeCategory, Int> {
    validateDice(dice)
    val openCategories = YahtzeeCategory.entries.filter { it !in scorecard.scores }
    if (openCategories.isEmpty()) return emptyMap()

    if (!isBonusYahtzee(dice, scorecard)) {
      return openCategories.associateWith { standardScore(dice, it) }
    }

    val matchingUpper = YahtzeeCategory.upperForFace(dice.first())
    if (matchingUpper !in scorecard.scores) {
      return mapOf(matchingUpper to dice.sum())
    }

    val openLower = openCategories.filter { it.isLower }
    if (openLower.isNotEmpty()) {
      return openLower.associateWith { jokerLowerScore(dice, it) }
    }

    // All lower boxes and the matching upper box are filled: must take 0 in another upper box.
    return openCategories.associateWith { 0 }
  }

  private fun jokerLowerScore(dice: List<Int>, category: YahtzeeCategory): Int {
    val sum = dice.sum()
    return when (category) {
      YahtzeeCategory.FULL_HOUSE -> FULL_HOUSE_POINTS
      YahtzeeCategory.SMALL_STRAIGHT -> SMALL_STRAIGHT_POINTS
      YahtzeeCategory.LARGE_STRAIGHT -> LARGE_STRAIGHT_POINTS
      YahtzeeCategory.THREE_OF_A_KIND,
      YahtzeeCategory.FOUR_OF_A_KIND,
      YahtzeeCategory.CHANCE, -> sum
      else -> standardScore(dice, category)
    }
  }

  private fun hasStraightOfLength(dice: List<Int>, requiredLength: Int): Boolean {
    val distinctSorted = dice.toSet().sorted()
    var bestRun = 1
    var currentRun = 1
    for (i in 1 until distinctSorted.size) {
      if (distinctSorted[i] == distinctSorted[i - 1] + 1) {
        currentRun += 1
        if (currentRun > bestRun) bestRun = currentRun
      } else {
        currentRun = 1
      }
    }
    return bestRun >= requiredLength
  }

  fun startNewGame(playerNames: List<String>): YahtzeeGameState {
    val clamped = playerNames.take(MAX_PLAYERS)
    require(clamped.isNotEmpty()) { "At least one player is required" }
    val players =
      clamped.mapIndexed { index, raw ->
        val trimmed = raw.trim()
        PlayerScorecard(name = trimmed.ifEmpty { "Player ${index + 1}" })
      }
    return YahtzeeGameState(
      phase = GamePhase.PLAYING,
      players = players,
      currentPlayerIndex = 0,
      dice = List(DICE_COUNT) { 1 },
      held = List(DICE_COUNT) { false },
      rollCount = 0,
      rollSequence = 0,
      lastEventMessage = null,
      undoHistory = emptyList(),
    )
  }

  fun playAgain(state: YahtzeeGameState): YahtzeeGameState =
    startNewGame(state.players.map { it.name })

  fun roll(
    state: YahtzeeGameState,
    nextDie: () -> Int = { Random.nextInt(1, 7) },
  ): YahtzeeGameState {
    if (!state.canRoll) return state
    val nextRollCount = state.rollCount + 1
    val newDice =
      if (state.rollCount == 0) {
        List(DICE_COUNT) { nextDie().also(::validateDieFace) }
      } else {
        state.dice.mapIndexed { idx, value ->
          if (state.held[idx]) value else nextDie().also(::validateDieFace)
        }
      }
    val newHeld = if (state.rollCount == 0) List(DICE_COUNT) { false } else state.held
    val player = state.currentPlayer
    val message =
      when {
        player != null && isBonusYahtzee(newDice, player) ->
          "Bonus Yahtzee! +100 & Joker rule"
        isYahtzee(newDice) && player != null && YahtzeeCategory.YAHTZEE !in player.scores ->
          "Yahtzee!"
        isYahtzee(newDice) -> "Five of a kind!"
        else -> null
      }
    return state.copy(
      dice = newDice,
      held = newHeld,
      rollCount = nextRollCount,
      rollSequence = state.rollSequence + 1,
      lastEventMessage = message,
    )
  }

  fun toggleHold(state: YahtzeeGameState, index: Int): YahtzeeGameState {
    if (!state.canHold || index !in 0 until DICE_COUNT) return state
    val newHeld = state.held.toMutableList().apply { this[index] = !this[index] }
    return state.copy(held = newHeld)
  }

  fun scoreCategory(state: YahtzeeGameState, category: YahtzeeCategory): YahtzeeGameState {
    if (!state.canScore) return state
    val player = state.currentPlayer ?: return state
    val eligible = eligibleScores(state.dice, player)
    val points = eligible[category] ?: return state

    val bonusEarned = isBonusYahtzee(state.dice, player)
    val updatedPlayer =
      player.copy(
        scores = player.scores + (category to points),
        yahtzeeBonusCount = player.yahtzeeBonusCount + if (bonusEarned) 1 else 0,
      )
    val updatedPlayers =
      state.players.toMutableList().apply { this[state.currentPlayerIndex] = updatedPlayer }

    val snapshot =
      TurnSnapshot(
        players = state.players,
        currentPlayerIndex = state.currentPlayerIndex,
        dice = state.dice,
        held = state.held,
        rollCount = state.rollCount,
      )

    val allDone = updatedPlayers.all { it.isComplete }
    if (allDone) {
      return state.copy(
        phase = GamePhase.GAME_OVER,
        players = updatedPlayers,
        dice = List(DICE_COUNT) { 1 },
        held = List(DICE_COUNT) { false },
        rollCount = 0,
        lastEventMessage = if (bonusEarned) "+100 Yahtzee Bonus!" else null,
        undoHistory = state.undoHistory + snapshot,
      )
    }

    val nextIndex = findNextPlayerIndex(updatedPlayers, state.currentPlayerIndex)
    val message =
      when {
        bonusEarned -> "${updatedPlayer.name}: +$points & +100 Yahtzee Bonus"
        else -> null
      }
    return state.copy(
      phase = GamePhase.PLAYING,
      players = updatedPlayers,
      currentPlayerIndex = nextIndex,
      dice = List(DICE_COUNT) { 1 },
      held = List(DICE_COUNT) { false },
      rollCount = 0,
      lastEventMessage = message,
      undoHistory = state.undoHistory + snapshot,
    )
  }

  fun undoLastScore(state: YahtzeeGameState): YahtzeeGameState {
    val snapshot = state.undoHistory.lastOrNull() ?: return state
    return state.copy(
      phase = GamePhase.PLAYING,
      players = snapshot.players,
      currentPlayerIndex = snapshot.currentPlayerIndex,
      dice = snapshot.dice,
      held = snapshot.held,
      rollCount = snapshot.rollCount,
      lastEventMessage = "Undid last score",
      undoHistory = state.undoHistory.dropLast(1),
    )
  }

  private fun findNextPlayerIndex(players: List<PlayerScorecard>, currentIndex: Int): Int {
    for (offset in 1..players.size) {
      val candidate = (currentIndex + offset) % players.size
      if (!players[candidate].isComplete) return candidate
    }
    return currentIndex
  }

  private fun validateDice(dice: List<Int>) {
    require(dice.size == DICE_COUNT) { "Expected $DICE_COUNT dice, got ${dice.size}" }
    dice.forEach(::validateDieFace)
  }

  private fun validateDieFace(face: Int) {
    require(face in 1..6) { "Die face must be in 1..6, got $face" }
  }
}
