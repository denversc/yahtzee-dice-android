package com.yahtzeedice.app.ui

import androidx.compose.runtime.Immutable
import kotlin.math.min

internal const val MIN_ICON_COLUMN_WIDTH_DP = 44f
internal const val MAX_ICON_COLUMN_WIDTH_DP = 54f
internal const val SINGLE_PLAYER_MAX_ICON_COLUMN_WIDTH_DP = 62f
internal const val MIN_ROW_HEIGHT_DP = 36f

private const val DEFAULT_ICON_FRAME_INSET_TOTAL_DP = 3.4f
private const val DEFAULT_BASE_ICON_SIZE_DP = 21f
private const val DEFAULT_HEADER_FONT_SIZE_SP = 12f
private const val MIN_HEADER_FONT_SIZE_SP = 9f
private const val MIN_DIE_BOX_HEIGHT_DP = 14f
private const val ICON_TO_FONT_CAP_RATIO = 0.71f
private const val MIN_CELL_FONT_DP = 14f

private const val SINGLE_PLAYER_ROW_COUNT = 8f
private const val SINGLE_PLAYER_FIXED_CHROME_DP = 8f + 4f + 3f
private const val SINGLE_PLAYER_ICON_COL_RATIO = 0.90f
private const val SINGLE_PLAYER_ICON_SIZE_RATIO = 0.48f
private const val SINGLE_PLAYER_MAX_ICON_SIZE_DP = 34f
private const val SINGLE_PLAYER_MAX_ROW_FONT_RATIO = 0.56f
private const val SINGLE_PLAYER_BONUS_FONT_RATIO = 0.62f
private const val SINGLE_PLAYER_MIN_BONUS_FONT_DP = 13f
private const val SINGLE_PLAYER_PILL_HEIGHT_RATIO = 0.72f
private const val SINGLE_PLAYER_MIN_PILL_HEIGHT_DP = 28f
private const val SINGLE_PLAYER_MAX_PILL_HEIGHT_DP = 54f
private const val SINGLE_PLAYER_PILL_WIDTH_RATIO = 1.25f
private const val SINGLE_PLAYER_MIN_PILL_WIDTH_DP = 56f
private const val SINGLE_PLAYER_MAX_PILL_WIDTH_DP = 96f

private const val MULTIPLAYER_ROW_COUNT = 15f
private const val MULTIPLAYER_ROW_FONT_BASE_DP = 14f
private const val MULTIPLAYER_ROW_VERTICAL_PADDING_DP = 18f
private const val MULTIPLAYER_MIN_HEADER_CHROME_DP = 34f
private const val MULTIPLAYER_HEADER_VERTICAL_PADDING_DP = 16f
private const val MULTIPLAYER_CARD_GAPS_AND_BORDERS_DP = 16f + 6f + 6f
private const val MULTIPLAYER_ICON_COL_RATIO = 1.15f
private const val MULTIPLAYER_ICON_SIZE_RATIO = 0.58f
private const val MULTIPLAYER_MAX_ICON_SIZE_DP = 26f
private const val MULTIPLAYER_DIVIDER_OVERHEAD_DP = 2f
private const val MULTIPLAYER_COL_HORIZONTAL_INSET_DP = 8f
private const val MULTIPLAYER_COMPACT_HEADER_WIDTH_FACTOR = 1.55f
private const val MULTIPLAYER_MAX_ROW_FONT_RATIO = 0.64f
private const val MULTIPLAYER_TWO_PLAYER_BASE_FONT_DP = 14f
private const val MULTIPLAYER_THREE_PLUS_BASE_FONT_DP = 13f
private const val MULTIPLAYER_BONUS_PROGRESS_WIDTH_FACTOR = 3.05f
private const val MULTIPLAYER_MIN_BONUS_PROGRESS_DP = 11f
private const val MULTIPLAYER_PILL_ROW_INSET_DP = 8f
private const val MULTIPLAYER_PILL_MIN_VERTICAL_INSET_DP = 4f
private const val MULTIPLAYER_PILL_FONT_PADDING_DP = 8f
private const val MULTIPLAYER_PILL_WIDTH_RATIO = 0.80f
private const val MULTIPLAYER_MIN_PILL_WIDTH_DP = 42f
private const val MULTIPLAYER_MAX_PILL_WIDTH_DP = 90f

/** Precomputed scorecard sizing and typography metrics in pure dp/sp units. */
@Immutable
internal data class ScorecardMetrics(
  val useScroll: Boolean,
  val minRowHeightDp: Float,
  val iconSizeDp: Float,
  val iconColWidthDp: Float,
  val cellFontSizeSp: Float,
  val bonusProgressFontSizeSp: Float,
  val headerFontSizeSp: Float,
  val pillWidthDp: Float,
  val pillHeightDp: Float,
)

/**
 * Computes responsive scorecard geometry and typography for [playerCount] players within the
 * available [maxWidthDp] × [maxHeightDp] viewport at [fontScale].
 */
internal fun computeScorecardMetrics(
  maxWidthDp: Float,
  maxHeightDp: Float,
  playerCount: Int,
  fontScale: Float,
  iconFrameInsetTotalDp: Float = DEFAULT_ICON_FRAME_INSET_TOTAL_DP,
  baseIconSizeDp: Float = DEFAULT_BASE_ICON_SIZE_DP,
): ScorecardMetrics {
  val safePlayerCount = playerCount.coerceAtLeast(1)
  val safeFontScale = fontScale.coerceAtLeast(1f)
  return if (safePlayerCount == 1) {
    computeSinglePlayerMetrics(
      maxHeightDp = maxHeightDp,
      safeFontScale = safeFontScale,
      iconFrameInsetTotalDp = iconFrameInsetTotalDp,
      baseIconSizeDp = baseIconSizeDp,
    )
  } else {
    computeMultiplayerMetrics(
      maxWidthDp = maxWidthDp,
      maxHeightDp = maxHeightDp,
      safePlayerCount = safePlayerCount,
      safeFontScale = safeFontScale,
      iconFrameInsetTotalDp = iconFrameInsetTotalDp,
      baseIconSizeDp = baseIconSizeDp,
    )
  }
}

private fun computeSinglePlayerMetrics(
  maxHeightDp: Float,
  safeFontScale: Float,
  iconFrameInsetTotalDp: Float,
  baseIconSizeDp: Float,
): ScorecardMetrics {
  val minRowHeightDp = MIN_ROW_HEIGHT_DP
  val minTotalHeight = SINGLE_PLAYER_FIXED_CHROME_DP + minRowHeightDp * SINGLE_PLAYER_ROW_COUNT
  val useScroll = maxHeightDp < minTotalHeight
  val rowHeightDp =
    if (useScroll) {
      minRowHeightDp
    } else {
      ((maxHeightDp - SINGLE_PLAYER_FIXED_CHROME_DP) / SINGLE_PLAYER_ROW_COUNT).coerceAtLeast(
        minRowHeightDp,
      )
    }
  val iconColWidthDp =
    (rowHeightDp * SINGLE_PLAYER_ICON_COL_RATIO).coerceIn(
      MIN_ICON_COLUMN_WIDTH_DP,
      SINGLE_PLAYER_MAX_ICON_COLUMN_WIDTH_DP,
    )
  val iconSizeDp =
    (rowHeightDp * SINGLE_PLAYER_ICON_SIZE_RATIO).coerceIn(
      baseIconSizeDp,
      maxOf(baseIconSizeDp, SINGLE_PLAYER_MAX_ICON_SIZE_DP),
    )
  val matchIconDp = iconMatchedFontDp(iconSizeDp, iconFrameInsetTotalDp)
  val maxRowFontDp = rowHeightDp * SINGLE_PLAYER_MAX_ROW_FONT_RATIO
  val targetFontDp = min(matchIconDp, maxRowFontDp).coerceAtLeast(MIN_CELL_FONT_DP)
  val cellFontSizeSp = targetFontDp / safeFontScale
  // Clamp bonus progress floor in dp BEFORE dividing by fontScale so "36/63" never exceeds
  // regular score text at large system font scales.
  val bonusProgressFontSizeSp =
    (targetFontDp * SINGLE_PLAYER_BONUS_FONT_RATIO).coerceAtLeast(SINGLE_PLAYER_MIN_BONUS_FONT_DP) /
      safeFontScale
  val pillHeightDp =
    (rowHeightDp * SINGLE_PLAYER_PILL_HEIGHT_RATIO).coerceIn(
      SINGLE_PLAYER_MIN_PILL_HEIGHT_DP,
      SINGLE_PLAYER_MAX_PILL_HEIGHT_DP,
    )
  val pillWidthDp =
    (rowHeightDp * SINGLE_PLAYER_PILL_WIDTH_RATIO).coerceIn(
      SINGLE_PLAYER_MIN_PILL_WIDTH_DP,
      SINGLE_PLAYER_MAX_PILL_WIDTH_DP,
    )

  return ScorecardMetrics(
    useScroll = useScroll,
    minRowHeightDp = minRowHeightDp,
    iconSizeDp = iconSizeDp,
    iconColWidthDp = iconColWidthDp,
    cellFontSizeSp = cellFontSizeSp,
    bonusProgressFontSizeSp = bonusProgressFontSizeSp,
    headerFontSizeSp = DEFAULT_HEADER_FONT_SIZE_SP,
    pillWidthDp = pillWidthDp,
    pillHeightDp = pillHeightDp,
  )
}

private fun computeMultiplayerMetrics(
  maxWidthDp: Float,
  maxHeightDp: Float,
  safePlayerCount: Int,
  safeFontScale: Float,
  iconFrameInsetTotalDp: Float,
  baseIconSizeDp: Float,
): ScorecardMetrics {
  val minRowHeightDp =
    maxOf(
      MIN_ROW_HEIGHT_DP,
      MULTIPLAYER_ROW_FONT_BASE_DP * safeFontScale + MULTIPLAYER_ROW_VERTICAL_PADDING_DP,
    )
  val headerChrome =
    maxOf(
      MULTIPLAYER_MIN_HEADER_CHROME_DP,
      DEFAULT_HEADER_FONT_SIZE_SP * safeFontScale + MULTIPLAYER_HEADER_VERTICAL_PADDING_DP,
    )
  val fixedChrome = headerChrome + MULTIPLAYER_CARD_GAPS_AND_BORDERS_DP
  val minTotalHeight = fixedChrome + minRowHeightDp * MULTIPLAYER_ROW_COUNT
  val useScroll = maxHeightDp < minTotalHeight
  val rowHeightDp =
    if (useScroll) {
      minRowHeightDp
    } else {
      ((maxHeightDp - fixedChrome) / MULTIPLAYER_ROW_COUNT).coerceAtLeast(minRowHeightDp)
    }
  val iconColWidthDp =
    (rowHeightDp * MULTIPLAYER_ICON_COL_RATIO).coerceIn(
      MIN_ICON_COLUMN_WIDTH_DP,
      MAX_ICON_COLUMN_WIDTH_DP,
    )
  val iconSizeDp =
    (rowHeightDp * MULTIPLAYER_ICON_SIZE_RATIO).coerceIn(
      baseIconSizeDp,
      maxOf(baseIconSizeDp, MULTIPLAYER_MAX_ICON_SIZE_DP),
    )
  val estimatedColWidthDp =
    (maxWidthDp - iconColWidthDp - MULTIPLAYER_DIVIDER_OVERHEAD_DP) / safePlayerCount
  val compactHeaderMaxSp =
    ((estimatedColWidthDp - MULTIPLAYER_COL_HORIZONTAL_INSET_DP) /
        MULTIPLAYER_COMPACT_HEADER_WIDTH_FACTOR /
        safeFontScale)
      .coerceAtLeast(MIN_HEADER_FONT_SIZE_SP)
  val headerFontSizeSp =
    if (safePlayerCount >= 3) min(DEFAULT_HEADER_FONT_SIZE_SP, compactHeaderMaxSp)
    else DEFAULT_HEADER_FONT_SIZE_SP

  val matchIconDp = iconMatchedFontDp(iconSizeDp, iconFrameInsetTotalDp)
  val maxRowFontDp = rowHeightDp * MULTIPLAYER_MAX_ROW_FONT_RATIO
  val baseDp =
    (if (safePlayerCount == 2) MULTIPLAYER_TWO_PLAYER_BASE_FONT_DP
    else MULTIPLAYER_THREE_PLUS_BASE_FONT_DP) * safeFontScale
  val targetFontDp = min(maxOf(matchIconDp, baseDp), maxRowFontDp).coerceAtLeast(MIN_CELL_FONT_DP)
  val cellFontSizeSp = targetFontDp / safeFontScale
  val fitProgressDp =
    ((estimatedColWidthDp - MULTIPLAYER_COL_HORIZONTAL_INSET_DP) /
        MULTIPLAYER_BONUS_PROGRESS_WIDTH_FACTOR)
      .coerceAtLeast(MULTIPLAYER_MIN_BONUS_PROGRESS_DP)
  val bonusProgressFontSizeSp = min(targetFontDp, fitProgressDp) / safeFontScale
  val pillHeightDp =
    (rowHeightDp - MULTIPLAYER_PILL_ROW_INSET_DP)
      .coerceAtLeast(targetFontDp + MULTIPLAYER_PILL_FONT_PADDING_DP)
      .coerceAtMost(rowHeightDp - MULTIPLAYER_PILL_MIN_VERTICAL_INSET_DP)
  val pillWidthDp =
    (estimatedColWidthDp * MULTIPLAYER_PILL_WIDTH_RATIO).coerceIn(
      MULTIPLAYER_MIN_PILL_WIDTH_DP,
      MULTIPLAYER_MAX_PILL_WIDTH_DP,
    )

  return ScorecardMetrics(
    useScroll = useScroll,
    minRowHeightDp = minRowHeightDp,
    iconSizeDp = iconSizeDp,
    iconColWidthDp = iconColWidthDp,
    cellFontSizeSp = cellFontSizeSp,
    bonusProgressFontSizeSp = bonusProgressFontSizeSp,
    headerFontSizeSp = headerFontSizeSp,
    pillWidthDp = pillWidthDp,
    pillHeightDp = pillHeightDp,
  )
}

private fun iconMatchedFontDp(
  iconSizeDp: Float,
  iconFrameInsetTotalDp: Float,
): Float {
  val dieBoxHeightDp = (iconSizeDp - iconFrameInsetTotalDp).coerceAtLeast(MIN_DIE_BOX_HEIGHT_DP)
  return dieBoxHeightDp / ICON_TO_FONT_CAP_RATIO
}
