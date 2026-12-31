package com.yahtzeedice.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.help.ScoringHelpTarget

private val ScoreCardShape = RoundedCornerShape(16.dp)

@Immutable
internal data class ScorecardColors(
  val cardBg: Color,
  val cardBorder: BorderStroke,
  val dividerColor: Color,
  val bonusRowBg: Color,
  val activeColumnTint: Color,
  val lastScoredRowTint: Color,
  val columnAccentColor: Color,
)

@Immutable
internal data class ScorecardTableState(
  val players: List<PlayerScorecard>,
  val activePlayerIndex: Int,
  val highlightedPlayerIndices: Set<Int>,
  val lastScoredCells: List<LastScoredCell>,
  val eligibleScores: Map<YahtzeeCategory, Int>,
  val scoringEnabled: Boolean,
  val celebratingPlayerIndex: Int,
  val metrics: ScorecardMetrics,
  val colors: ScorecardColors,
)

@Immutable
internal data class ScorecardCallbacks(
  val scorePopScaleProvider: () -> Float,
  val bonusPopScaleProvider: () -> Float,
  val onBonusCellPositioned: (Int, Offset) -> Unit,
  val onScoreCategory: (YahtzeeCategory) -> Unit,
  val onRowLongPress: (ScoringHelpTarget) -> Unit,
  val onUpperTopPositioned: ((Float) -> Unit)? = null,
  val onBonusRowBoundsPositioned: ((Float, Float) -> Unit)? = null,
  val onColumnPositioned: ((Int, Float, Float) -> Unit)? = null,
  val onTotalBottomPositioned: ((Float) -> Unit)? = null,
)

@Composable
internal fun UpperScorecardCard(
  tableState: ScorecardTableState,
  callbacks: ScorecardCallbacks,
  modifier: Modifier = Modifier,
) {
  val metrics = tableState.metrics
  val minRowHeight = metrics.minRowHeightDp.dp
  val onUpperTopPositioned = callbacks.onUpperTopPositioned
  val surfaceModifier =
    if (onUpperTopPositioned != null) {
      modifier.onGloballyPositioned { coords -> onUpperTopPositioned(coords.positionInRoot().y) }
    } else {
      modifier
    }

  ScorecardCardSurface(colors = tableState.colors, modifier = surfaceModifier) {
    Column(
      modifier =
        Modifier.fillMaxWidth().then(if (metrics.useScroll) Modifier else Modifier.fillMaxHeight()),
    ) {
      YahtzeeCategory.upperCategories.forEach { category ->
        val rowModifier =
          if (metrics.useScroll) Modifier.fillMaxWidth().height(minRowHeight)
          else Modifier.fillMaxWidth().weight(1f)
        ScorecardCategoryRow(
          category = category,
          tableState = tableState,
          callbacks = callbacks,
          onColumnPositioned =
            if (category == YahtzeeCategory.ONES) callbacks.onColumnPositioned else null,
          modifier = rowModifier,
        )
        HorizontalDivider(thickness = 0.5.dp, color = tableState.colors.dividerColor)
      }

      val bonusRowModifier =
        if (metrics.useScroll) Modifier.fillMaxWidth().height(minRowHeight)
        else Modifier.fillMaxWidth().weight(1f)
      ScorecardBonusRow(
        tableState = tableState,
        callbacks = callbacks,
        modifier = bonusRowModifier,
      )
    }
  }
}

@Composable
internal fun LowerScorecardCard(
  tableState: ScorecardTableState,
  callbacks: ScorecardCallbacks,
  modifier: Modifier = Modifier,
) {
  val metrics = tableState.metrics
  val minRowHeight = metrics.minRowHeightDp.dp

  ScorecardCardSurface(colors = tableState.colors, modifier = modifier) {
    Column(
      modifier =
        Modifier.fillMaxWidth().then(if (metrics.useScroll) Modifier else Modifier.fillMaxHeight()),
    ) {
      YahtzeeCategory.lowerCategories.forEachIndexed { idx, category ->
        val rowModifier =
          if (metrics.useScroll) Modifier.fillMaxWidth().height(minRowHeight)
          else Modifier.fillMaxWidth().weight(1f)
        ScorecardCategoryRow(
          category = category,
          tableState = tableState,
          callbacks = callbacks,
          onColumnPositioned = null,
          modifier = rowModifier,
        )
        if (idx < YahtzeeCategory.lowerCategories.lastIndex) {
          HorizontalDivider(thickness = 0.5.dp, color = tableState.colors.dividerColor)
        }
      }
    }
  }
}

@Composable
internal fun TotalScorecardCard(
  tableState: ScorecardTableState,
  callbacks: ScorecardCallbacks,
  modifier: Modifier = Modifier,
) {
  val metrics = tableState.metrics
  val colors = tableState.colors
  val players = tableState.players
  val iconColWidth = metrics.iconColWidthDp.dp
  val iconSize = metrics.iconSizeDp.dp
  val totalFontSize = metrics.cellFontSizeSp.sp
  val minRowHeight = metrics.minRowHeightDp.dp
  val onTotalBottomPositioned = callbacks.onTotalBottomPositioned
  val surfaceModifier =
    if (onTotalBottomPositioned != null) {
      modifier.onGloballyPositioned { coords ->
        onTotalBottomPositioned(coords.positionInRoot().y + coords.size.height)
      }
    } else {
      modifier
    }

  ScorecardCardSurface(colors = colors, modifier = surfaceModifier) {
    val totalRowModifier =
      if (metrics.useScroll) Modifier.fillMaxWidth().height(minRowHeight)
      else Modifier.fillMaxSize()
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = totalRowModifier,
    ) {
      ScorecardTotalLabel(
        iconSize = iconSize,
        modifier = Modifier.width(iconColWidth).fillMaxHeight(),
      )
      ScorecardVerticalDivider(color = colors.dividerColor)
      players.forEachIndexed { index, card ->
        val isHighlighted = index in tableState.highlightedPlayerIndices
        Box(
          contentAlignment = Alignment.Center,
          modifier =
            Modifier.weight(1f)
              .fillMaxHeight()
              .background(if (isHighlighted) colors.activeColumnTint else Color.Transparent),
        ) {
          Text(
            text = "${card.grandTotal}",
            style = tabularScoreTextStyle(MaterialTheme.typography.titleSmall, totalFontSize),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
          )
        }
      }
    }
  }
}

@Composable
private fun ScorecardCardSurface(
  colors: ScorecardColors,
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  Surface(
    shape = ScoreCardShape,
    color = colors.cardBg,
    border = colors.cardBorder,
    modifier = modifier,
    content = content,
  )
}

@Composable
private fun ScorecardVerticalDivider(color: Color) {
  Box(modifier = Modifier.width(0.5.dp).fillMaxHeight().background(color))
}

@Composable
private fun ScorecardBonusRow(
  tableState: ScorecardTableState,
  callbacks: ScorecardCallbacks,
  modifier: Modifier = Modifier,
) {
  val metrics = tableState.metrics
  val colors = tableState.colors
  val players = tableState.players
  val iconColWidth = metrics.iconColWidthDp.dp
  val iconSize = metrics.iconSizeDp.dp
  val cellFontSize = metrics.cellFontSizeSp.sp
  val bonusProgressFontSize = metrics.bonusProgressFontSizeSp.sp
  val upperBonusHelpLabel = stringResource(R.string.cd_scoring_help_upper_bonus)

  val bonusBoundsModifier =
    callbacks.onBonusRowBoundsPositioned?.let { onBounds ->
      Modifier.onGloballyPositioned { coords ->
        val top = coords.positionInRoot().y
        onBounds(top, top + coords.size.height)
      }
    } ?: Modifier

  // Bonus (+35) footer row (long-press or TalkBack long-click opens Upper Bonus help sheet).
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      modifier
        .then(bonusBoundsModifier)
        .background(colors.bonusRowBg)
        .soundGatedClickable(
          enabled = false,
          role = null,
          onLongClickLabel = upperBonusHelpLabel,
          onClick = {},
          onLongClick = { callbacks.onRowLongPress(ScoringHelpTarget.UpperBonus) },
        ),
  ) {
    ScorecardBonusLabel(
      iconSize = iconSize,
      modifier = Modifier.width(iconColWidth).fillMaxHeight(),
    )
    ScorecardVerticalDivider(color = colors.dividerColor)
    players.forEachIndexed { index, card ->
      val isHighlighted = index in tableState.highlightedPlayerIndices
      val text =
        when {
          card.upperBonus > 0 -> "${YahtzeeRules.UPPER_BONUS_POINTS}"
          card.upperComplete -> "0"
          else ->
            stringResource(
              R.string.scorecard_bonus_progress,
              card.upperSubtotal,
              YahtzeeRules.UPPER_BONUS_THRESHOLD,
            )
        }
      val isResolved = card.upperBonus > 0 || card.upperComplete
      val isCelebratingBonus = card.upperBonus > 0 && index == tableState.celebratingPlayerIndex
      val bonusFontSize = if (isResolved) cellFontSize else bonusProgressFontSize
      val bonusStyle =
        tabularScoreTextStyle(
          base = MaterialTheme.typography.bodyMedium,
          fontSize = bonusFontSize,
          letterSpacing = if (players.size >= 3 && !isResolved) (-0.3).sp else 0.sp,
        )
      Box(
        contentAlignment = Alignment.Center,
        modifier =
          Modifier.weight(1f)
            .fillMaxHeight()
            .background(if (isHighlighted) colors.activeColumnTint else Color.Transparent)
            .onGloballyPositioned { coords ->
              val pos = coords.positionInRoot()
              callbacks.onBonusCellPositioned(
                index,
                Offset(
                  pos.x + coords.size.width * 0.5f,
                  pos.y + coords.size.height * 0.5f,
                ),
              )
            },
      ) {
        Text(
          text = text,
          style = bonusStyle,
          fontWeight = if (isResolved) FontWeight.SemiBold else FontWeight.Medium,
          color =
            if (isResolved) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          softWrap = false,
          modifier =
            Modifier.graphicsLayer {
              val scale = if (isCelebratingBonus) callbacks.bonusPopScaleProvider() else 1f
              scaleX = scale
              scaleY = scale
            },
        )
      }
    }
  }
}

@Composable
private fun ScorecardCategoryRow(
  category: YahtzeeCategory,
  tableState: ScorecardTableState,
  callbacks: ScorecardCallbacks,
  onColumnPositioned: ((Int, Float, Float) -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val players = tableState.players
  val activePlayerIndex = tableState.activePlayerIndex
  val eligibleScore = tableState.eligibleScores[category]
  val lastScoredCells = tableState.lastScoredCells
  val metrics = tableState.metrics
  val colors = tableState.colors
  val isScorable =
    tableState.scoringEnabled &&
      activePlayerIndex in players.indices &&
      players[activePlayerIndex].scores[category] == null &&
      eligibleScore != null
  val isLastScoredRow = lastScoredCells.size == 1 && lastScoredCells[0].category == category
  val mostRecentScored = lastScoredCells.lastOrNull()
  val iconColWidth = metrics.iconColWidthDp.dp
  val iconSize = metrics.iconSizeDp.dp
  val valueFontSize = metrics.cellFontSizeSp.sp
  val pillWidth = metrics.pillWidthDp.dp
  val pillHeight = metrics.pillHeightDp.dp
  val helpLabel = stringResource(R.string.cd_scoring_help_category, category.displayName)

  // Full-row tap target (Material ripple + gated sound) AND long-press for instant row help.
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      modifier
        .background(if (isLastScoredRow) colors.lastScoredRowTint else Color.Transparent)
        .soundGatedClickable(
          enabled = isScorable,
          role = if (isScorable) Role.Button else null,
          onLongClickLabel = helpLabel,
          onClick = { callbacks.onScoreCategory(category) },
          onLongClick = { callbacks.onRowLongPress(ScoringHelpTarget.Category(category)) },
        ),
  ) {
    ScorecardCategoryIcon(
      category = category,
      iconSize = iconSize,
      modifier = Modifier.width(iconColWidth).fillMaxHeight(),
    )
    ScorecardVerticalDivider(color = colors.dividerColor)
    players.forEachIndexed { index, card ->
      val isActive = index == activePlayerIndex
      val isHighlighted = index in tableState.highlightedPlayerIndices
      val recorded = card.scores[category]
      val preview = if (isActive && recorded == null) eligibleScore else null
      val isLastScored =
        recorded != null &&
          lastScoredCells.any { it.playerIndex == index && it.category == category }
      val isMostRecentScored =
        recorded != null &&
          mostRecentScored != null &&
          mostRecentScored.playerIndex == index &&
          mostRecentScored.category == category
      val cellModifier =
        Modifier.weight(1f).fillMaxHeight().let { base ->
          if (onColumnPositioned != null) {
            base.onGloballyPositioned { coords ->
              val pos = coords.positionInRoot()
              onColumnPositioned(index, pos.x, pos.x + coords.size.width)
            }
          } else {
            base
          }
        }
      ScoreCell(
        recorded = recorded,
        preview = preview,
        isLastScored = isLastScored,
        isMostRecentScored = isMostRecentScored,
        scorePopScaleProvider = callbacks.scorePopScaleProvider,
        isHighlightedColumn = isHighlighted,
        activeColumnTint = colors.activeColumnTint,
        valueFontSize = valueFontSize,
        pillWidth = pillWidth,
        pillHeight = pillHeight,
        modifier = cellModifier,
      )
    }
  }
}

@Composable
private fun ScoreCell(
  recorded: Int?,
  preview: Int?,
  isLastScored: Boolean,
  isMostRecentScored: Boolean,
  scorePopScaleProvider: () -> Float,
  isHighlightedColumn: Boolean,
  activeColumnTint: Color,
  valueFontSize: TextUnit,
  pillWidth: Dp,
  pillHeight: Dp,
  modifier: Modifier = Modifier,
) {
  val pillValue = preview ?: if (isLastScored) recorded else null
  val cellTextStyle = tabularScoreTextStyle(MaterialTheme.typography.bodyMedium, valueFontSize)
  Box(
    contentAlignment = Alignment.Center,
    modifier =
      modifier.background(if (isHighlightedColumn) activeColumnTint else Color.Transparent),
  ) {
    when {
      pillValue != null -> {
        Surface(
          shape = RoundedCornerShape(99.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
          modifier =
            Modifier.width(pillWidth).height(pillHeight).graphicsLayer {
              val scale = if (isMostRecentScored) scorePopScaleProvider() else 1f
              scaleX = scale
              scaleY = scale
            },
        ) {
          Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(
              text = "$pillValue",
              style = cellTextStyle,
              fontWeight = if (pillValue == 0) FontWeight.Normal else FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              textAlign = TextAlign.Center,
              maxLines = 1,
              softWrap = false,
            )
          }
        }
      }
      recorded != null -> {
        Text(
          text = "$recorded",
          style = cellTextStyle,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
          maxLines = 1,
          softWrap = false,
        )
      }
    }
  }
}

private fun tabularScoreTextStyle(
  base: TextStyle,
  fontSize: TextUnit,
  letterSpacing: TextUnit = 0.sp,
): TextStyle =
  base.copy(
    fontSize = fontSize,
    lineHeight = fontSize,
    letterSpacing = letterSpacing,
    fontFeatureSettings = "tnum",
    platformStyle = PlatformTextStyle(includeFontPadding = false),
  )
