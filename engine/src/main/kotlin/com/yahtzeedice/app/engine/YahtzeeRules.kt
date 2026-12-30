package com.yahtzeedice.app.engine

import kotlin.random.Random

/** Yahtzee scoring rules and pure game state transitions (no +100 Yahtzee bonus or Joker rules). */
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

  val INITIAL_DICE: List<Int> = List(DICE_COUNT) { 1 }
  val INITIAL_HELD: List<Boolean> = List(DICE_COUNT) { false }

  /** Standard score for [category] given [dice]. */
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
      YahtzeeCategory.SIXES -> {
        val face = requireNotNull(category.faceValue)
        dice.count { it == face } * face
      }
      YahtzeeCategory.THREE_OF_A_KIND -> if (counts.values.any { it >= 3 }) sum else 0
      YahtzeeCategory.FOUR_OF_A_KIND -> if (counts.values.any { it >= 4 }) sum else 0
      YahtzeeCategory.FULL_HOUSE -> {
        val sortedCounts = counts.values.sorted()
        if (sortedCounts == listOf(2, 3)) FULL_HOUSE_POINTS else 0
      }
      YahtzeeCategory.SMALL_STRAIGHT ->
        if (hasStraightOfLength(dice, 4)) SMALL_STRAIGHT_POINTS else 0
      YahtzeeCategory.LARGE_STRAIGHT ->
        if (hasStraightOfLength(dice, 5)) LARGE_STRAIGHT_POINTS else 0
      YahtzeeCategory.YAHTZEE -> if (counts.size == 1) YAHTZEE_POINTS else 0
      YahtzeeCategory.CHANCE -> sum
    }
  }

  /** Returns every open category mapped to its standard score for [dice]. */
  fun eligibleScores(dice: List<Int>, scorecard: PlayerScorecard): Map<YahtzeeCategory, Int> {
    validateDice(dice)
    return YahtzeeCategory.entries
      .filter { it !in scorecard.scores }
      .associateWith { standardScore(dice, it) }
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

  fun startNewGame(players: List<SetupPlayer>): YahtzeeGameState {
    val clamped = players.take(MAX_PLAYERS)
    require(clamped.isNotEmpty()) { "At least one player is required" }
    val scorecards = clamped.mapIndexed { index, raw ->
      val trimmed = raw.name.trim()
      val fallback = if (raw.isBot) "Bot ${index + 1}" else "Player ${index + 1}"
      PlayerScorecard(
        name = trimmed.ifEmpty { fallback },
        type = raw.type,
      )
    }
    return YahtzeeGameState(
      phase = GamePhase.PLAYING,
      players = scorecards,
      currentPlayerIndex = 0,
      dice = INITIAL_DICE,
      held = INITIAL_HELD,
      rollCount = 0,
      rollSequence = 0,
      showDiceBeforeRoll = false,
      lastScoreSnapshot = null,
    )
  }

  @JvmName("startNewGameWithNames")
  fun startNewGame(playerNames: List<String>): YahtzeeGameState =
    startNewGame(playerNames.map { SetupPlayer(name = it, type = PlayerType.Human) })

  fun playAgain(state: YahtzeeGameState): YahtzeeGameState =
    startNewGame(state.players.map { SetupPlayer(name = it.name, type = it.type) })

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
    val newHeld = if (state.rollCount == 0) INITIAL_HELD else state.held
    return state.copy(
      dice = newDice,
      held = newHeld,
      rollCount = nextRollCount,
      rollSequence = state.rollSequence + 1,
      showDiceBeforeRoll = false,
      lastScoreSnapshot = null,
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

    val updatedPlayer = player.copy(scores = player.scores + (category to points))
    val updatedPlayers =
      state.players.toMutableList().apply { this[state.currentPlayerIndex] = updatedPlayer }

    val snapshot =
      if (state.hasBots) {
        null
      } else {
        TurnSnapshot(
          players = state.players,
          currentPlayerIndex = state.currentPlayerIndex,
          dice = state.dice,
          held = state.held,
          rollCount = state.rollCount,
        )
      }

    val allDone = updatedPlayers.all { it.isComplete }
    val preserveBotDice = !allDone && player.isBot
    return state.copy(
      phase = if (allDone) GamePhase.GAME_OVER else GamePhase.PLAYING,
      players = updatedPlayers,
      currentPlayerIndex =
        if (allDone) {
          state.currentPlayerIndex
        } else {
          findNextPlayerIndex(updatedPlayers, state.currentPlayerIndex)
        },
      dice = if (preserveBotDice) state.dice else INITIAL_DICE,
      held = if (preserveBotDice) state.held else INITIAL_HELD,
      rollCount = 0,
      showDiceBeforeRoll = preserveBotDice,
      lastScoreSnapshot = snapshot,
    )
  }

  fun undoLastScore(state: YahtzeeGameState): YahtzeeGameState {
    if (!state.canUndo) return state
    val snapshot = state.lastScoreSnapshot ?: return state
    return state.copy(
      phase = GamePhase.PLAYING,
      players = snapshot.players,
      currentPlayerIndex = snapshot.currentPlayerIndex,
      dice = snapshot.dice,
      held = snapshot.held,
      rollCount = snapshot.rollCount,
      showDiceBeforeRoll = false,
      lastScoreSnapshot = null,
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
