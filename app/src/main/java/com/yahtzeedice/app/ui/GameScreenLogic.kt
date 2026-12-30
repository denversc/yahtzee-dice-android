package com.yahtzeedice.app.ui

import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.ScoringHelpTarget
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.math.min

internal const val MIN_ICON_COLUMN_WIDTH_DP = 44f
internal const val MAX_ICON_COLUMN_WIDTH_DP = 54f
internal const val SINGLE_PLAYER_MAX_ICON_COLUMN_WIDTH_DP = 62f
internal const val MIN_ROW_HEIGHT_DP = 36f

private const val SAVED_UPPER_BONUS_KEY = "UPPER_BONUS"
private const val SAVED_CATEGORY_PREFIX = "CAT:"

/** Precomputed scorecard sizing and typography metrics in pure dp/sp units. */
data class ScorecardMetrics(
  val useScroll: Boolean,
  val rowHeightDp: Float,
  val minRowHeightDp: Float,
  val iconSizeDp: Float,
  val iconColWidthDp: Float,
  val cellFontSizeSp: Float,
  val soloBonusProgressFontSizeSp: Float,
  val multiBonusProgressFontSizeSp: Float,
  val headerFontSizeSp: Float,
  val pillWidthDp: Float,
  val pillHeightDp: Float,
) {
  fun bonusProgressFontSizeSp(isSinglePlayer: Boolean): Float =
    if (isSinglePlayer) soloBonusProgressFontSizeSp else multiBonusProgressFontSizeSp
}

/**
 * Computes responsive scorecard geometry and typography for [playerCount] players within the
 * available [maxWidthDp] × [maxHeightDp] viewport at [fontScale].
 */
fun computeScorecardMetrics(
  maxWidthDp: Float,
  maxHeightDp: Float,
  playerCount: Int,
  fontScale: Float,
  iconFrameInsetTotalDp: Float = 3.4f,
  baseIconSizeDp: Float = 21f,
): ScorecardMetrics {
  val safePlayerCount = playerCount.coerceAtLeast(1)
  val isSinglePlayer = safePlayerCount == 1
  val safeFontScale = fontScale.coerceAtLeast(1f)

  if (isSinglePlayer) {
    val fixedChrome = 8f + 4f + 3f
    val minRowHeightDp = MIN_ROW_HEIGHT_DP
    val minTotalHeight = fixedChrome + minRowHeightDp * 8f
    val useScroll = maxHeightDp < minTotalHeight
    val rowHeightDp =
      if (useScroll) {
        minRowHeightDp
      } else {
        ((maxHeightDp - fixedChrome) / 8f).coerceAtLeast(minRowHeightDp)
      }
    val iconColWidthDp =
      (rowHeightDp * 0.90f).coerceIn(
        MIN_ICON_COLUMN_WIDTH_DP,
        SINGLE_PLAYER_MAX_ICON_COLUMN_WIDTH_DP,
      )
    val iconSizeDp = (rowHeightDp * 0.48f).coerceIn(baseIconSizeDp, maxOf(baseIconSizeDp, 34f))
    val dieBoxHeightDp = (iconSizeDp - iconFrameInsetTotalDp).coerceAtLeast(14f)
    val matchIconDp = dieBoxHeightDp / 0.71f
    val maxRowFontDp = rowHeightDp * 0.56f
    val targetFontDp = min(matchIconDp, maxRowFontDp).coerceAtLeast(14f)
    val cellFontSizeSp = targetFontDp / safeFontScale
    // Clamp bonus progress floor in dp BEFORE dividing by fontScale so "36/63" never exceeds
    // regular score text at large system font scales.
    val soloBonusProgressFontSizeSp = (targetFontDp * 0.62f).coerceAtLeast(13f) / safeFontScale
    val pillHeightDp = (rowHeightDp * 0.72f).coerceIn(28f, 54f)
    val pillWidthDp = (rowHeightDp * 1.25f).coerceIn(56f, 96f)

    return ScorecardMetrics(
      useScroll = useScroll,
      rowHeightDp = rowHeightDp,
      minRowHeightDp = minRowHeightDp,
      iconSizeDp = iconSizeDp,
      iconColWidthDp = iconColWidthDp,
      cellFontSizeSp = cellFontSizeSp,
      soloBonusProgressFontSizeSp = soloBonusProgressFontSizeSp,
      multiBonusProgressFontSizeSp = soloBonusProgressFontSizeSp,
      headerFontSizeSp = 12f,
      pillWidthDp = pillWidthDp,
      pillHeightDp = pillHeightDp,
    )
  }

  val minRowHeightDp = maxOf(MIN_ROW_HEIGHT_DP, 14f * safeFontScale + 18f)
  val headerChrome = maxOf(34f, 12f * safeFontScale + 16f)
  val cardGapsAndBorders = 16f + 6f + 6f
  val fixedChrome = headerChrome + cardGapsAndBorders
  val minTotalHeight = fixedChrome + minRowHeightDp * 15f
  val useScroll = maxHeightDp < minTotalHeight
  val rowHeightDp =
    if (useScroll) {
      minRowHeightDp
    } else {
      ((maxHeightDp - fixedChrome) / 15f).coerceAtLeast(minRowHeightDp)
    }
  val iconColWidthDp =
    (rowHeightDp * 1.15f).coerceIn(MIN_ICON_COLUMN_WIDTH_DP, MAX_ICON_COLUMN_WIDTH_DP)
  val iconSizeDp = (rowHeightDp * 0.58f).coerceIn(baseIconSizeDp, maxOf(baseIconSizeDp, 26f))
  val estimatedColWidthDp = (maxWidthDp - iconColWidthDp - 2f) / safePlayerCount
  val compactHeaderMaxSp = ((estimatedColWidthDp - 8f) / 1.55f / safeFontScale).coerceAtLeast(9f)
  val headerFontSizeSp = if (safePlayerCount >= 3) min(12f, compactHeaderMaxSp) else 12f

  val dieBoxHeightDp = (iconSizeDp - iconFrameInsetTotalDp).coerceAtLeast(14f)
  val matchIconDp = dieBoxHeightDp / 0.71f
  val maxRowFontDp = rowHeightDp * 0.64f
  val baseDp = (if (safePlayerCount == 2) 14f else 13f) * safeFontScale
  val targetFontDp = min(maxOf(matchIconDp, baseDp), maxRowFontDp).coerceAtLeast(14f)
  val cellFontSizeSp = targetFontDp / safeFontScale
  val soloBonusProgressFontSizeSp = (targetFontDp * 0.62f).coerceAtLeast(13f) / safeFontScale
  val fitProgressDp = ((estimatedColWidthDp - 8f) / 3.05f).coerceAtLeast(11f)
  val multiBonusProgressFontSizeSp = min(targetFontDp, fitProgressDp) / safeFontScale
  val pillHeightDp =
    (rowHeightDp - 8f).coerceAtLeast(targetFontDp + 8f).coerceAtMost(rowHeightDp - 4f)
  val pillWidthDp = (estimatedColWidthDp * 0.80f).coerceIn(42f, 90f)

  return ScorecardMetrics(
    useScroll = useScroll,
    rowHeightDp = rowHeightDp,
    minRowHeightDp = minRowHeightDp,
    iconSizeDp = iconSizeDp,
    iconColWidthDp = iconColWidthDp,
    cellFontSizeSp = cellFontSizeSp,
    soloBonusProgressFontSizeSp = soloBonusProgressFontSizeSp,
    multiBonusProgressFontSizeSp = multiBonusProgressFontSizeSp,
    headerFontSizeSp = headerFontSizeSp,
    pillWidthDp = pillWidthDp,
    pillHeightDp = pillHeightDp,
  )
}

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

/** Returns whether recording [category] on the current turn will fill the final open cell. */
fun willScoringFinishGame(game: YahtzeeGameState, category: YahtzeeCategory): Boolean {
  val player = game.currentPlayer ?: return false
  if (category in player.scores) return false
  val totalSlots = game.players.size * YahtzeeCategory.entries.size
  val filledSlots = game.players.sumOf { it.scores.size }
  return filledSlots + 1 >= totalSlots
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

fun diceTrayHeaderText(game: YahtzeeGameState): String =
  if (game.rollCount <= 0) {
    when {
      game.isCurrentPlayerBot -> "${game.currentPlayer?.name.orEmpty()}'s turn"
      game.players.size > 1 -> "Your turn, ${game.currentPlayer?.name.orEmpty()}"
      else -> "Roll to start turn"
    }
  } else {
    val clampedRoll = game.rollCount.coerceAtMost(YahtzeeRules.MAX_ROLLS_PER_TURN)
    "Roll $clampedRoll of ${YahtzeeRules.MAX_ROLLS_PER_TURN}"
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

fun dieContentDescription(
  index: Int,
  face: Int,
  isHeld: Boolean,
  isRolled: Boolean = true,
): String =
  when {
    !isRolled -> "Die ${index + 1}, not rolled yet"
    isHeld -> "Die ${index + 1}, showing $face, held"
    else -> "Die ${index + 1}, showing $face"
  }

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
