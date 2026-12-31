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

  private const val SMALL_STRAIGHT_1_TO_4 = 0b001111
  private const val SMALL_STRAIGHT_2_TO_5 = 0b011110
  private const val SMALL_STRAIGHT_3_TO_6 = 0b111100
  private const val LARGE_STRAIGHT_1_TO_5 = 0b011111
  private const val LARGE_STRAIGHT_2_TO_6 = 0b111110

  private class FaceProfile(
    val counts: IntArray,
    val sum: Int,
    val faceMask: Int,
    val maxCount: Int,
    val hasFullHouse: Boolean,
  )

  /** Standard score for [category] given [dice]. */
  fun standardScore(dice: List<Int>, category: YahtzeeCategory): Int =
    scoreProfile(profileDice(dice), category)

  /** Returns every open category mapped to its standard score for [dice]. */
  fun eligibleScores(dice: List<Int>, scorecard: PlayerScorecard): Map<YahtzeeCategory, Int> {
    if (scorecard.isComplete) {
      validateDice(dice)
      return emptyMap()
    }
    val profile = profileDice(dice)
    val openCount = YahtzeeCategory.entries.size - scorecard.scores.size
    val result = LinkedHashMap<YahtzeeCategory, Int>(openCount * 2)
    for (category in YahtzeeCategory.entries) {
      if (scorecard.isOpen(category)) {
        result[category] = scoreProfile(profile, category)
      }
    }
    return result
  }

  private fun profileDice(dice: List<Int>): FaceProfile {
    require(dice.size == DICE_COUNT) { "Expected $DICE_COUNT dice, got ${dice.size}" }
    val counts = IntArray(7)
    var sum = 0
    var faceMask = 0
    for (i in 0 until DICE_COUNT) {
      val face = dice[i]
      validateDieFace(face)
      counts[face] += 1
      sum += face
      faceMask = faceMask or (1 shl (face - 1))
    }
    var maxCount = 0
    var hasPair = false
    var hasTriple = false
    for (face in 1..6) {
      val count = counts[face]
      if (count > maxCount) maxCount = count
      if (count == 2) hasPair = true
      if (count == 3) hasTriple = true
    }
    return FaceProfile(
      counts = counts,
      sum = sum,
      faceMask = faceMask,
      maxCount = maxCount,
      hasFullHouse = hasTriple && hasPair,
    )
  }

  private fun scoreProfile(profile: FaceProfile, category: YahtzeeCategory): Int =
    when (category) {
      YahtzeeCategory.ONES -> profile.counts[1]
      YahtzeeCategory.TWOS -> profile.counts[2] * 2
      YahtzeeCategory.THREES -> profile.counts[3] * 3
      YahtzeeCategory.FOURS -> profile.counts[4] * 4
      YahtzeeCategory.FIVES -> profile.counts[5] * 5
      YahtzeeCategory.SIXES -> profile.counts[6] * 6
      YahtzeeCategory.THREE_OF_A_KIND -> if (profile.maxCount >= 3) profile.sum else 0
      YahtzeeCategory.FOUR_OF_A_KIND -> if (profile.maxCount >= 4) profile.sum else 0
      YahtzeeCategory.FULL_HOUSE -> if (profile.hasFullHouse) FULL_HOUSE_POINTS else 0
      YahtzeeCategory.SMALL_STRAIGHT ->
        if (hasSmallStraight(profile.faceMask)) SMALL_STRAIGHT_POINTS else 0
      YahtzeeCategory.LARGE_STRAIGHT ->
        if (hasLargeStraight(profile.faceMask)) LARGE_STRAIGHT_POINTS else 0
      YahtzeeCategory.YAHTZEE -> if (profile.maxCount == DICE_COUNT) YAHTZEE_POINTS else 0
      YahtzeeCategory.CHANCE -> profile.sum
    }

  private fun hasSmallStraight(faceMask: Int): Boolean =
    (faceMask and SMALL_STRAIGHT_1_TO_4) == SMALL_STRAIGHT_1_TO_4 ||
      (faceMask and SMALL_STRAIGHT_2_TO_5) == SMALL_STRAIGHT_2_TO_5 ||
      (faceMask and SMALL_STRAIGHT_3_TO_6) == SMALL_STRAIGHT_3_TO_6

  private fun hasLargeStraight(faceMask: Int): Boolean =
    faceMask == LARGE_STRAIGHT_1_TO_5 || faceMask == LARGE_STRAIGHT_2_TO_6

  fun startNewGame(players: List<SetupPlayer>): YahtzeeGameState {
    val clamped = players.take(MAX_PLAYERS)
    require(clamped.isNotEmpty()) { "At least one player is required" }
    val botCountsByTier = mutableMapOf<BotIntelligence, Int>()
    val scorecards = clamped.mapIndexed { index, raw ->
      val name =
        when (val type = raw.type) {
          is PlayerType.Bot -> {
            val number = (botCountsByTier[type.intelligence] ?: 0) + 1
            botCountsByTier[type.intelligence] = number
            "${type.intelligence.displayName} $number"
          }
          PlayerType.Human -> {
            val trimmed = raw.name.trim().take(SetupPlayers.MAX_PLAYER_NAME_LENGTH)
            trimmed.ifEmpty { SetupPlayers.defaultName(PlayerType.Human, index + 1) }
          }
        }
      PlayerScorecard(
        name = name,
        type = raw.type,
        colorIndex = Math.floorMod(raw.colorIndex, SetupPlayers.COLOR_SLOT_COUNT),
        profileId = raw.profileId,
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

  fun playAgain(state: YahtzeeGameState): YahtzeeGameState =
    startNewGame(state.players.map(PlayerScorecard::toSetupPlayer))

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

  fun setHeld(state: YahtzeeGameState, targetHeld: List<Boolean>): YahtzeeGameState {
    if (!state.canHold) return state
    require(targetHeld.size == DICE_COUNT) {
      "Expected $DICE_COUNT hold flags, got ${targetHeld.size}"
    }
    if (targetHeld == state.held) return state
    return state.copy(held = targetHeld.toList())
  }

  fun scoreCategory(state: YahtzeeGameState, category: YahtzeeCategory): YahtzeeGameState {
    if (!state.canScore) return state
    val player = state.currentPlayer ?: return state
    if (!player.isOpen(category)) {
      validateDice(state.dice)
      return state
    }
    val points = standardScore(state.dice, category)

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
    val preservePreviousDice = !allDone
    return state.copy(
      phase = if (allDone) GamePhase.GAME_OVER else GamePhase.PLAYING,
      players = updatedPlayers,
      currentPlayerIndex =
        if (allDone) {
          state.currentPlayerIndex
        } else {
          findNextPlayerIndex(updatedPlayers, state.currentPlayerIndex)
        },
      dice = if (preservePreviousDice) state.dice else INITIAL_DICE,
      held = if (preservePreviousDice) state.held else INITIAL_HELD,
      rollCount = 0,
      showDiceBeforeRoll = preservePreviousDice,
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
    for (i in 0 until DICE_COUNT) {
      validateDieFace(dice[i])
    }
  }

  private fun validateDieFace(face: Int) {
    require(face in 1..6) { "Die face must be in 1..6, got $face" }
  }
}
