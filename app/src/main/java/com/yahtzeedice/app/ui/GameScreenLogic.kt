package com.yahtzeedice.app.ui

import com.yahtzeedice.app.engine.BotIntelligence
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
 * - Undo, animation disabled, all-5-held, or bot turns: skips rolling preview state immediately.
 */
internal data class RollPreviewState(
  val isRolling: Boolean,
  val displayedEligibleScores: Map<YahtzeeCategory, Int>,
  val lastSeenRollSeq: Int,
) {
  fun onGameChanged(game: YahtzeeGameState, rollAnimationEnabled: Boolean): RollPreviewState {
    if (game.isCurrentPlayerBot) {
      return RollPreviewState(
        isRolling = false,
        displayedEligibleScores = emptyMap(),
        lastSeenRollSeq = game.rollSequence,
      )
    }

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
    if (game.isCurrentPlayerBot) {
      copy(
        isRolling = false,
        displayedEligibleScores = emptyMap(),
      )
    } else {
      copy(
        isRolling = false,
        displayedEligibleScores = game.eligibleScores,
      )
    }

  companion object {
    fun initial(game: YahtzeeGameState): RollPreviewState =
      RollPreviewState(
        isRolling = false,
        displayedEligibleScores = if (game.isCurrentPlayerBot) emptyMap() else game.eligibleScores,
        lastSeenRollSeq = game.rollSequence,
      )
  }
}

/**
 * Returns the index of the first player whose [PlayerScorecard.upperBonus] transitioned from `0` to
 * `> 0` when the player count matches, or `null` on initial load, player count change, undo, or
 * restart.
 */
internal fun detectNewUpperBonusPlayer(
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
 * Returns the player column indices to highlight with a tint and accent outline.
 *
 * In single-player mode or when all players tie on [GamePhase.GAME_OVER], returns [emptySet].
 */
internal fun highlightedPlayerIndices(game: YahtzeeGameState): Set<Int> {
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

/** Typed title model for [GameTopBar], resolved to localized text in Compose. */
internal sealed interface GameTopBarTitle {
  data object Yahtzee : GameTopBarTitle

  data object FinalScores : GameTopBarTitle

  data class Player(val name: String) : GameTopBarTitle
}

/** Typed presentation model driving [GameTopBar]'s single-row title and optional bot chrome. */
internal data class GameTopBarModel(
  val title: GameTopBarTitle,
  val botTier: BotIntelligence?,
  val showBotChrome: Boolean,
)

internal fun gameTopBarModel(game: YahtzeeGameState): GameTopBarModel {
  val isMultiplayerGameOver = game.phase == GamePhase.GAME_OVER && game.players.size > 1
  val currentPlayer = game.currentPlayer
  val title =
    when {
      isMultiplayerGameOver -> GameTopBarTitle.FinalScores
      currentPlayer != null -> GameTopBarTitle.Player(currentPlayer.name)
      else -> GameTopBarTitle.Yahtzee
    }
  val showBotChrome = !isMultiplayerGameOver && game.isCurrentPlayerBot
  val botTier = if (showBotChrome) currentPlayer?.botIntelligence else null
  return GameTopBarModel(
    title = title,
    botTier = botTier,
    showBotChrome = showBotChrome,
  )
}

/** Typed label model for the human [RollButton], resolved via string resources in Compose. */
internal enum class RollButtonLabel {
  RollDice,
  RollAgain,
  ChooseCategory,
}

internal fun rollButtonLabel(game: YahtzeeGameState): RollButtonLabel =
  when {
    game.rollCount <= 0 -> RollButtonLabel.RollDice
    game.rollCount < YahtzeeRules.MAX_ROLLS_PER_TURN -> RollButtonLabel.RollAgain
    else -> RollButtonLabel.ChooseCategory
  }

/** Typed status model for [com.yahtzeedice.app.ui.bot.BotStatusCard]. */
internal sealed interface BotStatusLabel {
  data class Playing(val playerName: String) : BotStatusLabel

  data class Custom(val text: String) : BotStatusLabel
}

internal fun botStatusLabel(
  game: YahtzeeGameState,
  botStatusText: String? = null,
): BotStatusLabel {
  val custom = botStatusText?.takeIf { it.isNotBlank() }
  return if (custom != null) {
    BotStatusLabel.Custom(custom)
  } else {
    BotStatusLabel.Playing(game.currentPlayer?.name.orEmpty())
  }
}

/**
 * Computes column header labels for multiplayer scorecards: full names for 2 players, and compact
 * per-type 1-based labels (`P1`, `P2`, … for humans; `B1`, `B2`, … for bots) for 3–6 players.
 */
internal fun multiplayerHeaderLabels(players: List<PlayerScorecard>): List<String> {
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

internal fun shouldStackSetupControls(maxWidthDp: Float, fontScale: Float): Boolean =
  maxWidthDp < 300f || fontScale >= 1.35f

internal fun shouldStackGameOverBanner(maxWidthDp: Float, fontScale: Float): Boolean =
  maxWidthDp < 340f || fontScale >= 1.35f

internal fun encodeScoringHelpTarget(target: ScoringHelpTarget?): String? =
  when (target) {
    null -> null
    ScoringHelpTarget.UpperBonus -> SAVED_UPPER_BONUS_KEY
    is ScoringHelpTarget.Category -> "$SAVED_CATEGORY_PREFIX${target.category.name}"
  }

internal fun decodeScoringHelpTarget(raw: String?): ScoringHelpTarget? {
  if (raw == null) return null
  if (raw == SAVED_UPPER_BONUS_KEY) return ScoringHelpTarget.UpperBonus
  if (!raw.startsWith(SAVED_CATEGORY_PREFIX)) return null
  val categoryName = raw.removePrefix(SAVED_CATEGORY_PREFIX)
  val category = YahtzeeCategory.entries.firstOrNull { it.name == categoryName } ?: return null
  return ScoringHelpTarget.Category(category)
}
