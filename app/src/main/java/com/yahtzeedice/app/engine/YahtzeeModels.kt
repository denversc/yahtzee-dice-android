package com.yahtzeedice.app.engine

enum class GamePhase {
  SETUP,
  PLAYING,
  GAME_OVER,
}

data class PlayerScorecard(
  val name: String,
  val scores: Map<YahtzeeCategory, Int> = emptyMap(),
  val yahtzeeBonusCount: Int = 0,
) {
  val upperSubtotal: Int
    get() = YahtzeeCategory.upperCategories.sumOf { scores[it] ?: 0 }

  val upperBonus: Int
    get() =
      if (upperSubtotal >= YahtzeeRules.UPPER_BONUS_THRESHOLD) YahtzeeRules.UPPER_BONUS_POINTS
      else 0

  val upperTotal: Int
    get() = upperSubtotal + upperBonus

  val lowerSubtotal: Int
    get() = YahtzeeCategory.lowerCategories.sumOf { scores[it] ?: 0 }

  val yahtzeeBonusPoints: Int
    get() = yahtzeeBonusCount * YahtzeeRules.YAHTZEE_BONUS_POINTS

  val lowerTotal: Int
    get() = lowerSubtotal + yahtzeeBonusPoints

  val grandTotal: Int
    get() = upperTotal + lowerTotal

  val isComplete: Boolean
    get() = scores.size == YahtzeeCategory.entries.size

  val hasScoredYahtzee50: Boolean
    get() = scores[YahtzeeCategory.YAHTZEE] == YahtzeeRules.YAHTZEE_POINTS

  val upperComplete: Boolean
    get() = YahtzeeCategory.upperCategories.all { it in scores }

  /** Remaining points needed to reach the 63-point upper section bonus threshold. */
  val pointsToUpperBonus: Int
    get() = (YahtzeeRules.UPPER_BONUS_THRESHOLD - upperSubtotal).coerceAtLeast(0)
}

/** Snapshot captured immediately before a score is committed so Undo can restore it cleanly. */
data class TurnSnapshot(
  val players: List<PlayerScorecard>,
  val currentPlayerIndex: Int,
  val dice: List<Int>,
  val held: List<Boolean>,
  val rollCount: Int,
)

data class PlayerRanking(val rank: Int, val playerIndex: Int, val scorecard: PlayerScorecard)

data class YahtzeeGameState(
  val phase: GamePhase = GamePhase.SETUP,
  val players: List<PlayerScorecard> = emptyList(),
  val currentPlayerIndex: Int = 0,
  val dice: List<Int> = List(YahtzeeRules.DICE_COUNT) { 1 },
  val held: List<Boolean> = List(YahtzeeRules.DICE_COUNT) { false },
  val rollCount: Int = 0,
  val rollSequence: Int = 0,
  val lastEventMessage: String? = null,
  val undoHistory: List<TurnSnapshot> = emptyList(),
) {
  val currentPlayer: PlayerScorecard?
    get() = players.getOrNull(currentPlayerIndex)

  val canRoll: Boolean
    get() = phase == GamePhase.PLAYING && rollCount < YahtzeeRules.MAX_ROLLS_PER_TURN

  val canHold: Boolean
    get() = phase == GamePhase.PLAYING && rollCount in 1 until YahtzeeRules.MAX_ROLLS_PER_TURN

  val canScore: Boolean
    get() = phase == GamePhase.PLAYING && rollCount > 0 && currentPlayer != null

  val canUndo: Boolean
    get() = undoHistory.isNotEmpty()

  val diceSum: Int
    get() = if (rollCount > 0) dice.sum() else 0

  val isBonusYahtzeeRoll: Boolean
    get() {
      val player = currentPlayer ?: return false
      return rollCount > 0 && YahtzeeRules.isBonusYahtzee(dice, player)
    }

  val isJokerActive: Boolean
    get() = isBonusYahtzeeRoll

  val eligibleScores: Map<YahtzeeCategory, Int>
    get() {
      val player = currentPlayer ?: return emptyMap()
      if (phase != GamePhase.PLAYING || rollCount == 0) return emptyMap()
      return YahtzeeRules.eligibleScores(dice, player)
    }

  val currentRound: Int
    get() {
      if (players.isEmpty()) return 1
      val maxCompleted = players.minOf { it.scores.size }
      return (maxCompleted + 1).coerceAtMost(YahtzeeCategory.entries.size)
    }

  fun rankings(): List<PlayerRanking> {
    val sorted =
      players.mapIndexed { idx, card -> idx to card }.sortedByDescending { it.second.grandTotal }
    var currentRank = 1
    return sorted.mapIndexed { pos, (playerIndex, card) ->
      if (pos > 0 && card.grandTotal < sorted[pos - 1].second.grandTotal) {
        currentRank = pos + 1
      }
      PlayerRanking(rank = currentRank, playerIndex = playerIndex, scorecard = card)
    }
  }
}
