package com.yahtzeedice.app.ui

import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.ScoringHelpTarget
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules

private const val SAVED_UPPER_BONUS_KEY = "UPPER_BONUS"
private const val SAVED_CATEGORY_PREFIX = "CAT:"

/**
 * Pure state machine governing scorecard preview pill timing across animated rolls:
 * - Roll 1 (`AfterSettle`): hides previews until dice settle.
 * - Rolls 2–3 (`KeepUntilSettled`): keeps prior roll's previews visible until dice settle.
 * - Undo, animation disabled, or all-5-held: reveals scores immediately with no roll animation.
 */
data class RollPreviewState(
  val isRolling: Boolean,
  val displayedEligibleScores: Map<YahtzeeCategory, Int>,
  val lastSeenRollSeq: Int,
) {
  fun onGameChanged(game: YahtzeeGameState, rollAnimationEnabled: Boolean): RollPreviewState {
    if (game.phase != GamePhase.PLAYING || game.rollCount == 0) {
      return RollPreviewState(
        isRolling = false,
        displayedEligibleScores = game.eligibleScores,
        lastSeenRollSeq = game.rollSequence,
      )
    }

    val isNewRoll = game.rollSequence != lastSeenRollSeq
    val allHeld = game.held.isNotEmpty() && game.held.all { it }
    if (!rollAnimationEnabled || allHeld) {
      return RollPreviewState(
        isRolling = false,
        displayedEligibleScores = game.eligibleScores,
        lastSeenRollSeq = game.rollSequence,
      )
    }

    if (!isNewRoll) {
      return if (isRolling) {
        this
      } else {
        copy(displayedEligibleScores = game.eligibleScores)
      }
    }

    val nextDisplayedScores =
      if (game.rollCount == 1) {
        emptyMap()
      } else {
        displayedEligibleScores
      }
    return RollPreviewState(
      isRolling = true,
      displayedEligibleScores = nextDisplayedScores,
      lastSeenRollSeq = game.rollSequence,
    )
  }

  fun onRollSettled(game: YahtzeeGameState): RollPreviewState =
    copy(
      isRolling = false,
      displayedEligibleScores = game.eligibleScores,
    )

  companion object {
    fun initial(game: YahtzeeGameState): RollPreviewState =
      RollPreviewState(
        isRolling = false,
        displayedEligibleScores = game.eligibleScores,
        lastSeenRollSeq = game.rollSequence,
      )
  }
}

/**
 * Returns the index of the first player whose [PlayerScorecard.upperBonus] transitioned from `0` to
 * `> 0` when the player count matches, or `null` on initial load, player count change, undo, or
 * restart.
 */
fun detectNewUpperBonusPlayer(
  previousBonuses: List<Int>,
  players: List<PlayerScorecard>,
): Int? {
  if (previousBonuses.size != players.size) return null
  for (i in players.indices) {
    if (previousBonuses[i] == 0 && players[i].upperBonus > 0) {
      return i
    }
  }
  return null
}

/**
 * Returns the player column indices to highlight with a tint and primary outline.
 *
 * In single-player mode or when all players tie on [GamePhase.GAME_OVER], returns [emptySet].
 */
fun highlightedPlayerIndices(game: YahtzeeGameState): Set<Int> {
  val playerCount = game.players.size
  return when {
    playerCount <= 1 -> emptySet()
    game.phase == GamePhase.PLAYING ->
      if (game.currentPlayerIndex in game.players.indices) {
        setOf(game.currentPlayerIndex)
      } else {
        emptySet()
      }
    game.phase == GamePhase.GAME_OVER -> {
      val topScore = game.players.maxOfOrNull { it.grandTotal } ?: 0
      val winners = game.players.indices.filter { game.players[it].grandTotal == topScore }.toSet()
      if (winners.size == playerCount) emptySet() else winners
    }
    else -> emptySet()
  }
}

fun gameTopBarTitle(game: YahtzeeGameState): String {
  val activeName = game.currentPlayer?.name ?: "Yahtzee"
  return if (game.phase == GamePhase.GAME_OVER && game.players.size > 1) {
    "Final Scores"
  } else {
    activeName
  }
}

fun rollButtonLabel(
  game: YahtzeeGameState,
  botStatusText: String? = null,
): String =
  when {
    game.isCurrentPlayerBot ->
      botStatusText?.takeIf { it.isNotBlank() }
        ?: "${game.currentPlayer?.name.orEmpty()} is playing..."
    game.rollCount <= 0 -> "Roll Dice"
    game.rollCount < YahtzeeRules.MAX_ROLLS_PER_TURN -> "Roll Again"
    else -> "Pick a box to score"
  }

/**
 * Computes column header labels for [MultiplayerHeaderStrip]: full names for 2 players, and compact
 * per-type 1-based labels (`P1`, `P2`, … for humans; `B1`, `B2`, … for bots) for 3–6 players.
 */
fun multiplayerHeaderLabels(players: List<PlayerScorecard>): List<String> {
  if (players.size < 3) return players.map { it.name }
  var humanNum = 0
  var botNum = 0
  return players.map { player ->
    if (player.isBot) {
      botNum++
      "B$botNum"
    } else {
      humanNum++
      "P$humanNum"
    }
  }
}

fun shouldStackSetupControls(maxWidthDp: Float, fontScale: Float): Boolean =
  maxWidthDp < 300f || fontScale >= 1.35f

fun shouldStackGameOverBanner(maxWidthDp: Float, fontScale: Float): Boolean =
  maxWidthDp < 340f || fontScale >= 1.35f

fun encodeScoringHelpTarget(target: ScoringHelpTarget?): String? =
  when (target) {
    null -> null
    ScoringHelpTarget.UpperBonus -> SAVED_UPPER_BONUS_KEY
    is ScoringHelpTarget.Category -> "$SAVED_CATEGORY_PREFIX${target.category.name}"
  }

fun decodeScoringHelpTarget(raw: String?): ScoringHelpTarget? {
  if (raw == null) return null
  if (raw == SAVED_UPPER_BONUS_KEY) return ScoringHelpTarget.UpperBonus
  if (!raw.startsWith(SAVED_CATEGORY_PREFIX)) return null
  val categoryName = raw.removePrefix(SAVED_CATEGORY_PREFIX)
  val category = YahtzeeCategory.entries.firstOrNull { it.name == categoryName } ?: return null
  return ScoringHelpTarget.Category(category)
}
