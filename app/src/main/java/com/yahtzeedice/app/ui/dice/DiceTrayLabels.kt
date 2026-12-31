package com.yahtzeedice.app.ui.dice

import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules

/** Typed header state for the dice tray, resolved to localized text in Compose. */
internal sealed interface DiceTrayHeaderModel {
  data object RollToStart : DiceTrayHeaderModel

  data class HumanTurn(val playerName: String) : DiceTrayHeaderModel

  data class BotTurn(val playerName: String) : DiceTrayHeaderModel

  data class RollProgress(val rollNumber: Int, val maxRolls: Int) : DiceTrayHeaderModel
}

/** Computes the typed [DiceTrayHeaderModel] for the current [game] state. */
internal fun diceTrayHeaderModel(game: YahtzeeGameState): DiceTrayHeaderModel =
  if (game.rollCount <= 0) {
    when {
      game.isCurrentPlayerBot -> DiceTrayHeaderModel.BotTurn(game.currentPlayer?.name.orEmpty())
      game.players.size > 1 -> DiceTrayHeaderModel.HumanTurn(game.currentPlayer?.name.orEmpty())
      else -> DiceTrayHeaderModel.RollToStart
    }
  } else {
    val clampedRoll = game.rollCount.coerceAtMost(YahtzeeRules.MAX_ROLLS_PER_TURN)
    DiceTrayHeaderModel.RollProgress(
      rollNumber = clampedRoll,
      maxRolls = YahtzeeRules.MAX_ROLLS_PER_TURN,
    )
  }

/**
 * Typed accessibility model for a die slot, resolved to localized content description in Compose.
 */
internal sealed interface DieAccessibilityModel {
  val dieNumber: Int

  data class Unrolled(override val dieNumber: Int) : DieAccessibilityModel

  data class Showing(
    override val dieNumber: Int,
    val face: Int,
    val isHeld: Boolean,
  ) : DieAccessibilityModel
}

/** Computes the typed [DieAccessibilityModel] for the die at 0-based [index]. */
internal fun dieAccessibilityModel(
  index: Int,
  face: Int,
  isHeld: Boolean,
  isRolled: Boolean = true,
): DieAccessibilityModel {
  val dieNumber = index + 1
  return if (!isRolled) {
    DieAccessibilityModel.Unrolled(dieNumber = dieNumber)
  } else {
    DieAccessibilityModel.Showing(dieNumber = dieNumber, face = face, isHeld = isHeld)
  }
}
