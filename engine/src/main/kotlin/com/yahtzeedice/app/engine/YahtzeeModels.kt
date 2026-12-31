package com.yahtzeedice.app.engine

import java.util.EnumSet

enum class GamePhase {
  SETUP,
  PLAYING,
  GAME_OVER,
}

data class PlayerScorecard(
  val name: String,
  val scores: Map<YahtzeeCategory, Int> = emptyMap(),
  val type: PlayerType = PlayerType.Human,
  val colorIndex: Int = 0,
  val profileId: Long? = null,
) {
  val isBot: Boolean
    get() = type.isBot

  val botIntelligence: BotIntelligence?
    get() = type.botIntelligenceOrNull

  val upperSubtotal: Int
    get() = YahtzeeCategory.upperCategories.sumOf { scores[it] ?: 0 }

  val upperBonus: Int
    get() = upperBonusFor(upperSubtotal)

  val upperTotal: Int
    get() {
      val subtotal = upperSubtotal
      return subtotal + upperBonusFor(subtotal)
    }

  val pointsToUpperBonus: Int
    get() = (YahtzeeRules.UPPER_BONUS_THRESHOLD - upperSubtotal).coerceAtLeast(0)

  val lowerSubtotal: Int
    get() = YahtzeeCategory.lowerCategories.sumOf { scores[it] ?: 0 }

  val grandTotal: Int
    get() = upperTotal + lowerSubtotal

  val isComplete: Boolean
    get() = scores.size == YahtzeeCategory.entries.size

  val upperComplete: Boolean
    get() = YahtzeeCategory.upperCategories.all { it in scores }

  val openCategories: Set<YahtzeeCategory>
    get() {
      val open = EnumSet.allOf(YahtzeeCategory::class.java)
      for (category in scores.keys) {
        open.remove(category)
      }
      return open
    }

  fun isOpen(category: YahtzeeCategory): Boolean = category !in scores

  fun toSetupPlayer(): SetupPlayer =
    SetupPlayer(name = name, type = type, colorIndex = colorIndex, profileId = profileId)

  private fun upperBonusFor(subtotal: Int): Int =
    if (subtotal >= YahtzeeRules.UPPER_BONUS_THRESHOLD) YahtzeeRules.UPPER_BONUS_POINTS else 0
}

/** Snapshot captured immediately before a score is committed so Undo can restore it cleanly. */
data class TurnSnapshot(
  val players: List<PlayerScorecard>,
  val currentPlayerIndex: Int,
  val dice: List<Int>,
  val held: List<Boolean>,
  val rollCount: Int,
)

data class YahtzeeGameState(
  val phase: GamePhase = GamePhase.SETUP,
  val players: List<PlayerScorecard> = emptyList(),
  val currentPlayerIndex: Int = 0,
  val dice: List<Int> = YahtzeeRules.INITIAL_DICE,
  val held: List<Boolean> = YahtzeeRules.INITIAL_HELD,
  val rollCount: Int = 0,
  val rollSequence: Int = 0,
  val showDiceBeforeRoll: Boolean = false,
  val lastScoreSnapshot: TurnSnapshot? = null,
) {
  val currentPlayer: PlayerScorecard?
    get() = players.getOrNull(currentPlayerIndex)

  val hasBots: Boolean
    get() = players.any { it.isBot }

  val isCurrentPlayerBot: Boolean
    get() = currentPlayer?.isBot == true

  val hasVisibleDice: Boolean
    get() = rollCount > 0 || showDiceBeforeRoll

  val canRoll: Boolean
    get() =
      phase == GamePhase.PLAYING &&
        currentPlayer != null &&
        rollCount in 0 until YahtzeeRules.MAX_ROLLS_PER_TURN

  /** Number of rolls left in the active turn (`0` whenever [canRoll] is `false`). */
  val rollsRemaining: Int
    get() = if (canRoll) YahtzeeRules.MAX_ROLLS_PER_TURN - rollCount else 0

  val canHold: Boolean
    get() =
      phase == GamePhase.PLAYING &&
        currentPlayer != null &&
        rollCount in 1 until YahtzeeRules.MAX_ROLLS_PER_TURN

  val canScore: Boolean
    get() =
      phase == GamePhase.PLAYING &&
        currentPlayer != null &&
        rollCount in 1..YahtzeeRules.MAX_ROLLS_PER_TURN

  val canUndo: Boolean
    get() = phase != GamePhase.SETUP && !hasBots && lastScoreSnapshot != null && rollCount == 0

  val eligibleScores: Map<YahtzeeCategory, Int>
    get() {
      if (!canScore) return emptyMap()
      val player = currentPlayer ?: return emptyMap()
      return YahtzeeRules.eligibleScores(dice, player)
    }
}
