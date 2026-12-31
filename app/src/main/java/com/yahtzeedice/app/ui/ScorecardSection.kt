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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.ui.bot.BotAccentPalette
import com.yahtzeedice.app.ui.help.ScoringHelpTarget
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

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
  activeBotPalette: BotAccentPalette? = null,
) {
  val isDark = LocalIsDarkTheme.current
  val fontScale = LocalDensity.current.fontScale
  val verticalScroll = rememberScrollState()
  val playerCount = game.players.size.coerceAtLeast(1)
  val isSinglePlayer = playerCount == 1
  val activePlayerIndex = if (game.phase == GamePhase.PLAYING) game.currentPlayerIndex else -1
  val highlightedPlayers = highlightedPlayerIndices(game)
  val columnAccentColor = activeBotPalette?.accent ?: MaterialTheme.colorScheme.primary
  val columnOnAccentColor = activeBotPalette?.onAccent ?: MaterialTheme.colorScheme.onPrimary
  val columnContainerColor =
    activeBotPalette?.container ?: MaterialTheme.colorScheme.primaryContainer
  val colors =
    ScorecardColors(
      cardBg = MaterialTheme.colorScheme.surface,
      cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
      bonusRowBg = MaterialTheme.colorScheme.surfaceContainerLow,
      activeColumnTint =
        if (playerCount > 1) {
          columnContainerColor.copy(alpha = if (isDark) 0.24f else 0.30f)
        } else {
          Color.Transparent
        },
      lastScoredRowTint =
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.12f else 0.16f),
      columnAccentColor = columnAccentColor,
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
    val tableState =
      ScorecardTableState(
        players = game.players,
        activePlayerIndex = activePlayerIndex,
        highlightedPlayerIndices = highlightedPlayers,
        lastScoredCells = lastScoredCells,
        eligibleScores = eligibleScores,
        scoringEnabled = scoringEnabled,
        celebratingPlayerIndex = celebratingPlayerIndex,
        metrics = metrics,
        colors = colors,
      )

    if (isSinglePlayer) {
      val callbacks =
        ScorecardCallbacks(
          scorePopScaleProvider = scorePopScaleProvider,
          bonusPopScaleProvider = bonusPopScaleProvider,
          onBonusCellPositioned = onBonusCellPositioned,
          onScoreCategory = onScoreCategory,
          onRowLongPress = onRowLongPress,
        )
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
            tableState = tableState,
            callbacks = callbacks,
            modifier = sideCardModifier,
          )
          LowerScorecardCard(
            tableState = tableState,
            callbacks = callbacks,
            modifier = sideCardModifier,
          )
        }
        TotalScorecardCard(
          tableState = tableState,
          callbacks = callbacks,
          modifier = totalCardModifier,
        )
      }
    } else {
      val callbacks =
        ScorecardCallbacks(
          scorePopScaleProvider = scorePopScaleProvider,
          bonusPopScaleProvider = bonusPopScaleProvider,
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
          onTotalBottomPositioned = { bottomInRoot ->
            if (outlineCoords.updateTotalBottom(bottomInRoot)) {
              outlineLayoutTick++
            }
          },
        )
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
            highlightContainerColor = columnAccentColor,
            highlightContentColor = columnOnAccentColor,
            iconColWidth = metrics.iconColWidthDp.dp,
            headerFontSize = metrics.headerFontSizeSp.sp,
          )

          UpperScorecardCard(
            tableState = tableState,
            callbacks = callbacks,
            modifier = upperCardModifier,
          )
          LowerScorecardCard(
            tableState = tableState,
            callbacks = callbacks,
            modifier = lowerCardModifier,
          )
          TotalScorecardCard(
            tableState = tableState,
            callbacks = callbacks,
            modifier = totalCardModifier,
          )
        }

        // Continuous 2.dp accent frame around highlighted player column(s) from Upper through TOT.
        if (highlightedPlayers.isNotEmpty()) {
          Canvas(modifier = Modifier.matchParentSize()) {
            // Read layout tick so Compose redraws when measured column bounds change.
            @Suppress("UNUSED_EXPRESSION") outlineLayoutTick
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
                color = columnAccentColor,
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
  highlightContainerColor: Color,
  highlightContentColor: Color,
  iconColWidth: Dp,
  headerFontSize: TextUnit,
) {
  val playerCount = players.size
  val headerLabels = multiplayerHeaderLabels(players)
  val botIconSize =
    with(LocalDensity.current) { (headerFontSize * 1.05f).toDp() }.coerceIn(10.dp, 16.dp)
  val botColumnDescription = stringResource(R.string.cd_bot_column)
  val headerTextStyle =
    MaterialTheme.typography.labelMedium.copy(
      fontSize = headerFontSize,
      lineHeight = headerFontSize,
      platformStyle = PlatformTextStyle(includeFontPadding = false),
    )

  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 1.dp),
  ) {
    Spacer(modifier = Modifier.width(iconColWidth))
    players.forEachIndexed { index, card ->
      val isHighlighted = index in highlightedPlayerIndices
      val headerLabel = headerLabels[index]
      val contentColor =
        if (isHighlighted) highlightContentColor else MaterialTheme.colorScheme.onSurfaceVariant
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.weight(1f).padding(horizontal = 2.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
          modifier =
            Modifier.clip(RoundedCornerShape(99.dp))
              .background(if (isHighlighted) highlightContainerColor else Color.Transparent)
              .padding(
                horizontal = if (playerCount >= 3) 4.dp else 12.dp,
                vertical = 3.dp,
              ),
        ) {
          if (card.isBot) {
            Icon(
              imageVector = Icons.Rounded.SmartToy,
              contentDescription = botColumnDescription,
              tint = contentColor,
              modifier = Modifier.size(botIconSize),
            )
            Spacer(modifier = Modifier.width(if (playerCount >= 3) 2.dp else 4.dp))
          }
          Text(
            text = headerLabel,
            style = headerTextStyle,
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
