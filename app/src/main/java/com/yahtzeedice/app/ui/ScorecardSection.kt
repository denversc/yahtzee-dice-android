package com.yahtzeedice.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.ScoringHelpTarget
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

private val ScoreCardShape = RoundedCornerShape(16.dp)

@Immutable
private data class ScorecardColors(
  val cardBg: Color,
  val cardBorder: BorderStroke,
  val dividerColor: Color,
  val bonusRowBg: Color,
  val activeColumnTint: Color,
  val lastScoredRowTint: Color,
)

/**
 * Plain root-coordinate holder for the continuous multiplayer highlight frame so updating layout
 * coordinates never triggers [ScorecardSection] recomposition and remains order-independent across
 * `onGloballyPositioned` callbacks.
 */
private class ColumnOutlineCoords {
  var sectionRootOffset: Offset = Offset.Zero
  var upperCardTopInRoot: Float = Float.NaN
  var totalCardBottomInRoot: Float = Float.NaN
  val columnLeftInRoot: MutableList<Float> = mutableListOf()
  val columnRightInRoot: MutableList<Float> = mutableListOf()

  fun updateSectionRoot(offset: Offset): Boolean {
    if (sectionRootOffset == offset) return false
    sectionRootOffset = offset
    return true
  }

  fun updateUpperTop(topInRoot: Float): Boolean {
    if (upperCardTopInRoot == topInRoot) return false
    upperCardTopInRoot = topInRoot
    return true
  }

  fun updateTotalBottom(bottomInRoot: Float): Boolean {
    if (totalCardBottomInRoot == bottomInRoot) return false
    totalCardBottomInRoot = bottomInRoot
    return true
  }

  fun updateColumn(colIndex: Int, leftInRoot: Float, rightInRoot: Float): Boolean {
    while (columnLeftInRoot.size <= colIndex) {
      columnLeftInRoot.add(0f)
      columnRightInRoot.add(0f)
    }
    if (columnLeftInRoot[colIndex] == leftInRoot && columnRightInRoot[colIndex] == rightInRoot) {
      return false
    }
    columnLeftInRoot[colIndex] = leftInRoot
    columnRightInRoot[colIndex] = rightInRoot
    return true
  }
}

@Composable
internal fun ScorecardSection(
  game: YahtzeeGameState,
  eligibleScores: Map<YahtzeeCategory, Int>,
  scoringEnabled: Boolean,
  lastScoredCells: List<LastScoredCell>,
  scorePopScaleProvider: () -> Float,
  celebratingPlayerIndex: Int,
  bonusPopScaleProvider: () -> Float,
  onBonusCellPositioned: (Int, Offset) -> Unit,
  onScoreCategory: (YahtzeeCategory) -> Unit,
  onRowLongPress: (ScoringHelpTarget) -> Unit,
  modifier: Modifier = Modifier,
) {
  val isDark = LocalIsDarkTheme.current
  val fontScale = LocalDensity.current.fontScale
  val verticalScroll = rememberScrollState()
  val playerCount = game.players.size.coerceAtLeast(1)
  val isSinglePlayer = playerCount == 1
  val activePlayerIndex = if (game.phase == GamePhase.PLAYING) game.currentPlayerIndex else -1
  val highlightedPlayers = highlightedPlayerIndices(game)
  val columnOutlineColor = MaterialTheme.colorScheme.primary
  val colors =
    ScorecardColors(
      cardBg = MaterialTheme.colorScheme.surface,
      cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
      bonusRowBg = MaterialTheme.colorScheme.surfaceContainerLow,
      activeColumnTint =
        if (playerCount > 1) {
          MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.24f else 0.30f)
        } else {
          Color.Transparent
        },
      lastScoredRowTint =
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.12f else 0.16f),
    )

  val outlineCoords = remember { ColumnOutlineCoords() }
  var outlineLayoutTick by remember { mutableIntStateOf(0) }

  BoxWithConstraints(
    modifier = modifier.clipToBounds(),
  ) {
    val metrics =
      computeScorecardMetrics(
        maxWidthDp = maxWidth.value,
        maxHeightDp = maxHeight.value,
        playerCount = playerCount,
        fontScale = fontScale,
        iconFrameInsetTotalDp = ScorecardIconGeometry.FrameInsetTotalDp,
        baseIconSizeDp = ScorecardIconGeometry.BaseIconSizeDp,
      )

    if (isSinglePlayer) {
      // 1-player side-by-side layout: Upper (left) + Lower (right), full-width TOT below both.
      val columnModifier =
        if (metrics.useScroll) Modifier.fillMaxWidth().verticalScroll(verticalScroll)
        else Modifier.fillMaxSize()

      Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = columnModifier,
      ) {
        val topRowModifier =
          if (metrics.useScroll) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(7f)
        val sideCardModifier =
          if (metrics.useScroll) Modifier.weight(1f) else Modifier.weight(1f).fillMaxHeight()
        val totalCardModifier =
          if (metrics.useScroll) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(1f)

        Row(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = topRowModifier,
        ) {
          UpperScorecardCard(
            players = game.players,
            activePlayerIndex = activePlayerIndex,
            highlightedPlayerIndices = highlightedPlayers,
            lastScoredCells = lastScoredCells,
            scorePopScaleProvider = scorePopScaleProvider,
            eligibleScores = eligibleScores,
            scoringEnabled = scoringEnabled,
            celebratingPlayerIndex = celebratingPlayerIndex,
            bonusPopScaleProvider = bonusPopScaleProvider,
            metrics = metrics,
            colors = colors,
            isSinglePlayer = true,
            onBonusCellPositioned = onBonusCellPositioned,
            onScoreCategory = onScoreCategory,
            onRowLongPress = onRowLongPress,
            onUpperTopPositioned = null,
            onColumnPositioned = null,
            modifier = sideCardModifier,
          )
          LowerScorecardCard(
            players = game.players,
            activePlayerIndex = activePlayerIndex,
            highlightedPlayerIndices = highlightedPlayers,
            lastScoredCells = lastScoredCells,
            scorePopScaleProvider = scorePopScaleProvider,
            eligibleScores = eligibleScores,
            scoringEnabled = scoringEnabled,
            metrics = metrics,
            colors = colors,
            onScoreCategory = onScoreCategory,
            onRowLongPress = onRowLongPress,
            modifier = sideCardModifier,
          )
        }
        TotalScorecardCard(
          players = game.players,
          highlightedPlayerIndices = highlightedPlayers,
          metrics = metrics,
          colors = colors,
          onTotalBottomPositioned = null,
          modifier = totalCardModifier,
        )
      }
    } else {
      val scrollContainerModifier =
        if (metrics.useScroll) Modifier.fillMaxWidth().verticalScroll(verticalScroll)
        else Modifier.fillMaxSize()

      // Keep the outline Canvas inside the scrollable Box and keep `.onGloballyPositioned` AFTER
      // `.verticalScroll` so the outline scrolls and clips cleanly with the cards.
      Box(
        modifier =
          scrollContainerModifier.onGloballyPositioned { coords ->
            if (outlineCoords.updateSectionRoot(coords.positionInRoot())) {
              outlineLayoutTick++
            }
          },
      ) {
        Column(
          verticalArrangement = Arrangement.spacedBy(8.dp),
          modifier = if (metrics.useScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
        ) {
          val upperCardModifier =
            if (metrics.useScroll) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(7f)
          val lowerCardModifier =
            if (metrics.useScroll) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(7f)
          val totalCardModifier =
            if (metrics.useScroll) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(1f)

          MultiplayerHeaderStrip(
            players = game.players,
            highlightedPlayerIndices = highlightedPlayers,
            iconColWidth = metrics.iconColWidthDp.dp,
            headerFontSize = metrics.headerFontSizeSp.sp,
          )

          UpperScorecardCard(
            players = game.players,
            activePlayerIndex = activePlayerIndex,
            highlightedPlayerIndices = highlightedPlayers,
            lastScoredCells = lastScoredCells,
            scorePopScaleProvider = scorePopScaleProvider,
            eligibleScores = eligibleScores,
            scoringEnabled = scoringEnabled,
            celebratingPlayerIndex = celebratingPlayerIndex,
            bonusPopScaleProvider = bonusPopScaleProvider,
            metrics = metrics,
            colors = colors,
            isSinglePlayer = false,
            onBonusCellPositioned = onBonusCellPositioned,
            onScoreCategory = onScoreCategory,
            onRowLongPress = onRowLongPress,
            onUpperTopPositioned = { topInRoot ->
              if (outlineCoords.updateUpperTop(topInRoot)) {
                outlineLayoutTick++
              }
            },
            onColumnPositioned = { colIndex, leftInRoot, rightInRoot ->
              if (outlineCoords.updateColumn(colIndex, leftInRoot, rightInRoot)) {
                outlineLayoutTick++
              }
            },
            modifier = upperCardModifier,
          )
          LowerScorecardCard(
            players = game.players,
            activePlayerIndex = activePlayerIndex,
            highlightedPlayerIndices = highlightedPlayers,
            lastScoredCells = lastScoredCells,
            scorePopScaleProvider = scorePopScaleProvider,
            eligibleScores = eligibleScores,
            scoringEnabled = scoringEnabled,
            metrics = metrics,
            colors = colors,
            onScoreCategory = onScoreCategory,
            onRowLongPress = onRowLongPress,
            modifier = lowerCardModifier,
          )
          TotalScorecardCard(
            players = game.players,
            highlightedPlayerIndices = highlightedPlayers,
            metrics = metrics,
            colors = colors,
            onTotalBottomPositioned = { bottomInRoot ->
              if (outlineCoords.updateTotalBottom(bottomInRoot)) {
                outlineLayoutTick++
              }
            },
            modifier = totalCardModifier,
          )
        }

        // Continuous 2.dp primary frame around highlighted player column(s) from Upper through TOT.
        if (highlightedPlayers.isNotEmpty()) {
          Canvas(modifier = Modifier.matchParentSize()) {
            val tick = outlineLayoutTick
            if (tick < 0) return@Canvas
            val rootOffset = outlineCoords.sectionRootOffset
            val upperTop = outlineCoords.upperCardTopInRoot - rootOffset.y
            val totalBottom = outlineCoords.totalCardBottomInRoot - rootOffset.y
            if (upperTop.isNaN() || totalBottom.isNaN() || totalBottom <= upperTop) return@Canvas

            val strokePx = 2.dp.toPx()
            val halfStroke = strokePx * 0.5f
            val cornerPx = 12.dp.toPx()
            highlightedPlayers.forEach { colIndex ->
              val leftInRoot = outlineCoords.columnLeftInRoot.getOrNull(colIndex) ?: return@forEach
              val rightInRoot =
                outlineCoords.columnRightInRoot.getOrNull(colIndex) ?: return@forEach
              val left = leftInRoot - rootOffset.x
              val right = rightInRoot - rootOffset.x
              if (right <= left) return@forEach
              drawRoundRect(
                color = columnOutlineColor,
                topLeft = Offset(left + halfStroke, upperTop + halfStroke),
                size =
                  Size(
                    width = (right - left - strokePx).coerceAtLeast(1f),
                    height = (totalBottom - upperTop - strokePx).coerceAtLeast(1f),
                  ),
                cornerRadius = CornerRadius(cornerPx, cornerPx),
                style = Stroke(width = strokePx),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun MultiplayerHeaderStrip(
  players: List<PlayerScorecard>,
  highlightedPlayerIndices: Set<Int>,
  iconColWidth: Dp,
  headerFontSize: TextUnit,
) {
  val playerCount = players.size
  val headerLabels = multiplayerHeaderLabels(players)
  val botIconSize = (headerFontSize.value * 1.05f).dp.coerceIn(10.dp, 14.dp)

  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 1.dp),
  ) {
    Spacer(modifier = Modifier.width(iconColWidth))
    players.forEachIndexed { index, card ->
      val isHighlighted = index in highlightedPlayerIndices
      val headerLabel = headerLabels[index]
      val contentColor =
        if (isHighlighted) MaterialTheme.colorScheme.onPrimary
        else MaterialTheme.colorScheme.onSurfaceVariant
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.weight(1f).padding(horizontal = 2.dp),
      ) {
        Box(
          contentAlignment = Alignment.Center,
          modifier =
            Modifier.clip(RoundedCornerShape(99.dp))
              .background(
                if (isHighlighted) MaterialTheme.colorScheme.primary else Color.Transparent,
              )
              .padding(
                horizontal = if (playerCount >= 3) 4.dp else 12.dp,
                vertical = 3.dp,
              ),
        ) {
          if (card.isBot) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
            ) {
              Icon(
                imageVector = Icons.Rounded.SmartToy,
                contentDescription = "Bot",
                tint = contentColor,
                modifier = Modifier.size(botIconSize),
              )
              Spacer(modifier = Modifier.width(if (playerCount >= 3) 2.dp else 4.dp))
              Text(
                text = headerLabel,
                style =
                  MaterialTheme.typography.labelMedium.copy(
                    fontSize = headerFontSize,
                    lineHeight = headerFontSize,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                  ),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                color = contentColor,
              )
            }
          } else {
            Text(
              text = headerLabel,
              style =
                MaterialTheme.typography.labelMedium.copy(
                  fontSize = headerFontSize,
                  lineHeight = headerFontSize,
                  platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
              color = contentColor,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun UpperScorecardCard(
  players: List<PlayerScorecard>,
  activePlayerIndex: Int,
  highlightedPlayerIndices: Set<Int>,
  lastScoredCells: List<LastScoredCell>,
  scorePopScaleProvider: () -> Float,
  eligibleScores: Map<YahtzeeCategory, Int>,
  scoringEnabled: Boolean,
  celebratingPlayerIndex: Int,
  bonusPopScaleProvider: () -> Float,
  metrics: ScorecardMetrics,
  colors: ScorecardColors,
  isSinglePlayer: Boolean,
  onBonusCellPositioned: (Int, Offset) -> Unit,
  onScoreCategory: (YahtzeeCategory) -> Unit,
  onRowLongPress: (ScoringHelpTarget) -> Unit,
  onUpperTopPositioned: ((Float) -> Unit)?,
  onColumnPositioned: ((Int, Float, Float) -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val iconColWidth = metrics.iconColWidthDp.dp
  val iconSize = metrics.iconSizeDp.dp
  val cellFontSize = metrics.cellFontSizeSp.sp
  val bonusProgressFontSize = metrics.bonusProgressFontSizeSp(isSinglePlayer).sp
  val minRowHeight = metrics.minRowHeightDp.dp
  val surfaceModifier =
    if (onUpperTopPositioned != null) {
      modifier.onGloballyPositioned { coords -> onUpperTopPositioned(coords.positionInRoot().y) }
    } else {
      modifier
    }

  Surface(
    shape = ScoreCardShape,
    color = colors.cardBg,
    border = colors.cardBorder,
    modifier = surfaceModifier,
  ) {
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
          players = players,
          activePlayerIndex = activePlayerIndex,
          highlightedPlayerIndices = highlightedPlayerIndices,
          lastScoredCells = lastScoredCells,
          scorePopScaleProvider = scorePopScaleProvider,
          eligibleScore = eligibleScores[category],
          scoringEnabled = scoringEnabled,
          metrics = metrics,
          colors = colors,
          onScoreClick = { onScoreCategory(category) },
          onLongPress = { onRowLongPress(ScoringHelpTarget.Category(category)) },
          onColumnPositioned = if (category == YahtzeeCategory.ONES) onColumnPositioned else null,
          modifier = rowModifier,
        )
        HorizontalDivider(thickness = 0.5.dp, color = colors.dividerColor)
      }

      // Bonus (+35) footer row (long-press or TalkBack long-click opens Upper Bonus help sheet).
      val bonusRowModifier =
        if (metrics.useScroll) Modifier.fillMaxWidth().height(minRowHeight)
        else Modifier.fillMaxWidth().weight(1f)
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
          bonusRowModifier
            .background(colors.bonusRowBg)
            .soundGatedClickable(
              enabled = false,
              role = null,
              onLongClickLabel = "Scoring help for Upper Bonus",
              onClick = {},
              onLongClick = { onRowLongPress(ScoringHelpTarget.UpperBonus) },
            ),
      ) {
        ScorecardBonusLabel(
          iconSize = iconSize,
          modifier = Modifier.width(iconColWidth).fillMaxHeight(),
        )
        Box(modifier = Modifier.width(0.5.dp).fillMaxHeight().background(colors.dividerColor))
        players.forEachIndexed { index, card ->
          val isHighlighted = index in highlightedPlayerIndices
          val text =
            when {
              card.upperBonus > 0 -> "${YahtzeeRules.UPPER_BONUS_POINTS}"
              card.upperComplete -> "0"
              else -> "${card.upperSubtotal}/${YahtzeeRules.UPPER_BONUS_THRESHOLD}"
            }
          val isResolved = card.upperBonus > 0 || card.upperComplete
          val isCelebratingBonus = card.upperBonus > 0 && index == celebratingPlayerIndex
          val bonusFontSize = if (isResolved) cellFontSize else bonusProgressFontSize
          val bonusStyle =
            MaterialTheme.typography.bodyMedium.copy(
              fontSize = bonusFontSize,
              lineHeight = bonusFontSize,
              letterSpacing = if (players.size >= 3 && !isResolved) (-0.3).sp else 0.sp,
              fontFeatureSettings = "tnum",
              platformStyle = PlatformTextStyle(includeFontPadding = false),
            )
          Box(
            contentAlignment = Alignment.Center,
            modifier =
              Modifier.weight(1f)
                .fillMaxHeight()
                .background(if (isHighlighted) colors.activeColumnTint else Color.Transparent)
                .onGloballyPositioned { coords ->
                  val pos = coords.positionInRoot()
                  onBonusCellPositioned(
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
                  val scale = if (isCelebratingBonus) bonusPopScaleProvider() else 1f
                  scaleX = scale
                  scaleY = scale
                },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun LowerScorecardCard(
  players: List<PlayerScorecard>,
  activePlayerIndex: Int,
  highlightedPlayerIndices: Set<Int>,
  lastScoredCells: List<LastScoredCell>,
  scorePopScaleProvider: () -> Float,
  eligibleScores: Map<YahtzeeCategory, Int>,
  scoringEnabled: Boolean,
  metrics: ScorecardMetrics,
  colors: ScorecardColors,
  onScoreCategory: (YahtzeeCategory) -> Unit,
  onRowLongPress: (ScoringHelpTarget) -> Unit,
  modifier: Modifier = Modifier,
) {
  val minRowHeight = metrics.minRowHeightDp.dp

  Surface(
    shape = ScoreCardShape,
    color = colors.cardBg,
    border = colors.cardBorder,
    modifier = modifier,
  ) {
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
          players = players,
          activePlayerIndex = activePlayerIndex,
          highlightedPlayerIndices = highlightedPlayerIndices,
          lastScoredCells = lastScoredCells,
          scorePopScaleProvider = scorePopScaleProvider,
          eligibleScore = eligibleScores[category],
          scoringEnabled = scoringEnabled,
          metrics = metrics,
          colors = colors,
          onScoreClick = { onScoreCategory(category) },
          onLongPress = { onRowLongPress(ScoringHelpTarget.Category(category)) },
          onColumnPositioned = null,
          modifier = rowModifier,
        )
        if (idx < YahtzeeCategory.lowerCategories.lastIndex) {
          HorizontalDivider(thickness = 0.5.dp, color = colors.dividerColor)
        }
      }
    }
  }
}

@Composable
private fun TotalScorecardCard(
  players: List<PlayerScorecard>,
  highlightedPlayerIndices: Set<Int>,
  metrics: ScorecardMetrics,
  colors: ScorecardColors,
  onTotalBottomPositioned: ((Float) -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val iconColWidth = metrics.iconColWidthDp.dp
  val iconSize = metrics.iconSizeDp.dp
  val totalFontSize = metrics.cellFontSizeSp.sp
  val minRowHeight = metrics.minRowHeightDp.dp
  val playerCount = players.size
  val surfaceModifier =
    if (onTotalBottomPositioned != null) {
      modifier.onGloballyPositioned { coords ->
        onTotalBottomPositioned(coords.positionInRoot().y + coords.size.height)
      }
    } else {
      modifier
    }

  Surface(
    shape = ScoreCardShape,
    color = colors.cardBg,
    border = colors.cardBorder,
    modifier = surfaceModifier,
  ) {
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
      Box(modifier = Modifier.width(0.5.dp).fillMaxHeight().background(colors.dividerColor))
      players.forEachIndexed { index, card ->
        val isHighlighted = index in highlightedPlayerIndices
        Box(
          contentAlignment = Alignment.Center,
          modifier =
            Modifier.weight(1f)
              .fillMaxHeight()
              .background(if (isHighlighted) colors.activeColumnTint else Color.Transparent),
        ) {
          Text(
            text = "${card.grandTotal}",
            style =
              MaterialTheme.typography.titleSmall.copy(
                fontSize = totalFontSize,
                lineHeight = totalFontSize,
                fontFeatureSettings = "tnum",
                platformStyle = PlatformTextStyle(includeFontPadding = false),
              ),
            fontWeight = FontWeight.Bold,
            color =
              if (playerCount > 1 && isHighlighted) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
          )
        }
      }
    }
  }
}

@Composable
private fun ScorecardCategoryRow(
  category: YahtzeeCategory,
  players: List<PlayerScorecard>,
  activePlayerIndex: Int,
  highlightedPlayerIndices: Set<Int>,
  lastScoredCells: List<LastScoredCell>,
  scorePopScaleProvider: () -> Float,
  eligibleScore: Int?,
  scoringEnabled: Boolean,
  metrics: ScorecardMetrics,
  colors: ScorecardColors,
  onScoreClick: () -> Unit,
  onLongPress: () -> Unit,
  onColumnPositioned: ((Int, Float, Float) -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val isScorable =
    scoringEnabled &&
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

  // Full-row tap target (Material ripple + gated sound) AND long-press for instant row help.
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      modifier
        .background(if (isLastScoredRow) colors.lastScoredRowTint else Color.Transparent)
        .soundGatedClickable(
          enabled = isScorable,
          role = if (isScorable) Role.Button else null,
          onLongClickLabel = "Scoring help for ${category.displayName}",
          onClick = onScoreClick,
          onLongClick = onLongPress,
        ),
  ) {
    ScorecardCategoryIcon(
      category = category,
      iconSize = iconSize,
      modifier = Modifier.width(iconColWidth).fillMaxHeight(),
    )
    Box(modifier = Modifier.width(0.5.dp).fillMaxHeight().background(colors.dividerColor))
    players.forEachIndexed { index, card ->
      val isActive = index == activePlayerIndex
      val isHighlighted = index in highlightedPlayerIndices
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
        scorePopScaleProvider = scorePopScaleProvider,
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
  val cellTextStyle =
    MaterialTheme.typography.bodyMedium.copy(
      fontSize = valueFontSize,
      lineHeight = valueFontSize,
      fontFeatureSettings = "tnum",
      platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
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
