package com.yahtzeedice.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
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
  var headerTopInRoot: Float = Float.NaN
  var headerBottomInRoot: Float = Float.NaN
  var upperCardTopInRoot: Float = Float.NaN
  var bonusRowTopInRoot: Float = Float.NaN
  var bonusRowBottomInRoot: Float = Float.NaN
  var totalCardBottomInRoot: Float = Float.NaN
  val columnLeftInRoot: MutableList<Float> = mutableListOf()
  val columnRightInRoot: MutableList<Float> = mutableListOf()

  fun updateSectionRoot(offset: Offset): Boolean {
    if (sectionRootOffset == offset) return false
    sectionRootOffset = offset
    return true
  }

  fun updateHeaderBounds(topInRoot: Float, bottomInRoot: Float): Boolean {
    if (headerTopInRoot == topInRoot && headerBottomInRoot == bottomInRoot) return false
    headerTopInRoot = topInRoot
    headerBottomInRoot = bottomInRoot
    return true
  }

  fun updateUpperTop(topInRoot: Float): Boolean {
    if (upperCardTopInRoot == topInRoot) return false
    upperCardTopInRoot = topInRoot
    return true
  }

  fun updateBonusRowBounds(topInRoot: Float, bottomInRoot: Float): Boolean {
    if (bonusRowTopInRoot == topInRoot && bonusRowBottomInRoot == bottomInRoot) return false
    bonusRowTopInRoot = topInRoot
    bonusRowBottomInRoot = bottomInRoot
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
  turnTransitionAnimationEnabled: Boolean = true,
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
  val outlineCoords = remember { ColumnOutlineCoords() }
  var outlineLayoutTick by remember { mutableIntStateOf(0) }

  var fromPlayerIndex by remember { mutableIntStateOf(activePlayerIndex) }
  var fromAccentColor by remember { mutableStateOf(columnAccentColor) }
  var fromOnAccentColor by remember { mutableStateOf(columnOnAccentColor) }
  var fromContainerColor by remember { mutableStateOf(columnContainerColor) }
  var transitionIsForward by remember { mutableStateOf(true) }
  var transitionIsWrap by remember { mutableStateOf(false) }
  val transitionProgress = remember { Animatable(1f) }
  var trackedActiveIndex by remember { mutableIntStateOf(activePlayerIndex) }
  var trackedAccentColor by remember { mutableStateOf(columnAccentColor) }
  var trackedOnAccentColor by remember { mutableStateOf(columnOnAccentColor) }
  var trackedContainerColor by remember { mutableStateOf(columnContainerColor) }

  val isPendingTransition =
    turnTransitionAnimationEnabled &&
      playerCount > 1 &&
      game.phase == GamePhase.PLAYING &&
      trackedActiveIndex in 0 until playerCount &&
      activePlayerIndex in 0 until playerCount &&
      trackedActiveIndex != activePlayerIndex

  val effectiveProgress = if (isPendingTransition) 0f else transitionProgress.value
  val effectiveFromIndex = if (isPendingTransition) trackedActiveIndex else fromPlayerIndex
  val effectiveFromAccent = if (isPendingTransition) trackedAccentColor else fromAccentColor
  val effectiveFromOnAccent = if (isPendingTransition) trackedOnAccentColor else fromOnAccentColor
  val effectiveFromContainer =
    if (isPendingTransition) trackedContainerColor else fromContainerColor
  val effectiveIsWrap =
    if (isPendingTransition) {
      playerCount > 2 &&
        ((trackedActiveIndex == playerCount - 1 && activePlayerIndex == 0) ||
          (trackedActiveIndex == 0 && activePlayerIndex == playerCount - 1))
    } else {
      transitionIsWrap
    }
  val effectiveIsForward =
    if (isPendingTransition) {
      when {
        playerCount > 2 && trackedActiveIndex == playerCount - 1 && activePlayerIndex == 0 -> true
        playerCount > 2 && trackedActiveIndex == 0 && activePlayerIndex == playerCount - 1 -> false
        else -> activePlayerIndex > trackedActiveIndex
      }
    } else {
      transitionIsForward
    }

  val activeFillAlpha = if (isDark) 0.24f else 0.30f
  val bonusRowSurfaceColor = MaterialTheme.colorScheme.surfaceContainerLow
  val colors =
    ScorecardColors(
      cardBg = if (isSinglePlayer) MaterialTheme.colorScheme.surface else Color.Transparent,
      cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
      bonusRowBg = if (isSinglePlayer) bonusRowSurfaceColor else Color.Transparent,
      activeColumnTint = Color.Transparent,
      lastScoredRowTint =
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.12f else 0.16f),
      columnAccentColor = columnAccentColor,
    )

  LaunchedEffect(activePlayerIndex, playerCount, turnTransitionAnimationEnabled) {
    val prev = trackedActiveIndex
    val prevColor = trackedAccentColor
    val prevOnAccent = trackedOnAccentColor
    val prevContainer = trackedContainerColor
    trackedActiveIndex = activePlayerIndex
    trackedAccentColor = columnAccentColor
    trackedOnAccentColor = columnOnAccentColor
    trackedContainerColor = columnContainerColor

    if (
      !turnTransitionAnimationEnabled ||
        playerCount <= 1 ||
        prev !in 0 until playerCount ||
        activePlayerIndex !in 0 until playerCount ||
        prev == activePlayerIndex
    ) {
      fromPlayerIndex = activePlayerIndex
      fromAccentColor = columnAccentColor
      fromOnAccentColor = columnOnAccentColor
      fromContainerColor = columnContainerColor
      transitionIsWrap = false
      transitionProgress.snapTo(1f)
      return@LaunchedEffect
    }

    val isWrapForward = playerCount > 2 && prev == playerCount - 1 && activePlayerIndex == 0
    val isWrapBackward = playerCount > 2 && prev == 0 && activePlayerIndex == playerCount - 1
    fromPlayerIndex = prev
    fromAccentColor = prevColor
    fromOnAccentColor = prevOnAccent
    fromContainerColor = prevContainer
    transitionIsWrap = isWrapForward || isWrapBackward
    transitionIsForward =
      when {
        isWrapForward -> true
        isWrapBackward -> false
        else -> activePlayerIndex > prev
      }
    transitionProgress.snapTo(0f)
    transitionProgress.animateTo(
      targetValue = 1f,
      animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
    )
  }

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
          onBonusRowBoundsPositioned = { topInRoot, bottomInRoot ->
            if (outlineCoords.updateBonusRowBounds(topInRoot, bottomInRoot)) {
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
        fun DrawScope.drawHighlightFrames(
          drawFill: Boolean,
          drawOutline: Boolean,
        ) {
          // Read layout tick so Compose redraws when measured column bounds change.
          @Suppress("UNUSED_EXPRESSION") outlineLayoutTick
          val rootOffset = outlineCoords.sectionRootOffset
          val headerTop = outlineCoords.headerTopInRoot - rootOffset.y
          val headerBottom = outlineCoords.headerBottomInRoot - rootOffset.y
          val hasHeaderBounds =
            !headerTop.isNaN() && !headerBottom.isNaN() && headerBottom > headerTop
          val upperTop = outlineCoords.upperCardTopInRoot - rootOffset.y
          val totalBottom = outlineCoords.totalCardBottomInRoot - rootOffset.y
          if (upperTop.isNaN() || totalBottom.isNaN() || totalBottom <= upperTop) return

          val strokePx = 2.dp.toPx()
          val halfStroke = strokePx * 0.5f
          val cornerPx = 12.dp.toPx()

          fun drawColumnFrame(
            left: Float,
            width: Float,
            outlineColor: Color,
            fillColor: Color,
          ) {
            val corner = CornerRadius(cornerPx, cornerPx)
            val topLeft = Offset(left + halfStroke, upperTop + halfStroke)
            val frameSize =
              Size(
                width = (width - strokePx).coerceAtLeast(1f),
                height = (totalBottom - upperTop - strokePx).coerceAtLeast(1f),
              )
            if (drawFill) {
              drawRoundRect(
                color = fillColor,
                topLeft = topLeft,
                size = frameSize,
                cornerRadius = corner,
              )
              if (hasHeaderBounds) {
                val pillHeight = (headerBottom - headerTop).coerceAtLeast(1f)
                val pillCorner = CornerRadius(pillHeight * 0.5f, pillHeight * 0.5f)
                drawRoundRect(
                  color = outlineColor,
                  topLeft = Offset(left, headerTop),
                  size = Size(width = width.coerceAtLeast(1f), height = pillHeight),
                  cornerRadius = pillCorner,
                )
              }
            }
            if (drawOutline) {
              drawRoundRect(
                color = outlineColor,
                topLeft = topLeft,
                size = frameSize,
                cornerRadius = corner,
                style = Stroke(width = strokePx),
              )
            }
          }

          if (
            playerCount > 1 &&
              game.phase == GamePhase.PLAYING &&
              turnTransitionAnimationEnabled &&
              effectiveFromIndex in 0 until playerCount &&
              activePlayerIndex in 0 until playerCount &&
              effectiveFromIndex != activePlayerIndex &&
              effectiveProgress < 1f
          ) {
            val t = effectiveProgress
            val areaLeft = (outlineCoords.columnLeftInRoot.getOrNull(0) ?: return) - rootOffset.x
            val areaRight =
              (outlineCoords.columnRightInRoot.getOrNull(playerCount - 1) ?: return) - rootOffset.x
            val fromLeft =
              (outlineCoords.columnLeftInRoot.getOrNull(effectiveFromIndex) ?: return) -
                rootOffset.x
            val fromRight =
              (outlineCoords.columnRightInRoot.getOrNull(effectiveFromIndex) ?: return) -
                rootOffset.x
            val toLeft =
              (outlineCoords.columnLeftInRoot.getOrNull(activePlayerIndex) ?: return) - rootOffset.x
            val toRight =
              (outlineCoords.columnRightInRoot.getOrNull(activePlayerIndex) ?: return) -
                rootOffset.x
            val fromWidth = (fromRight - fromLeft).coerceAtLeast(1f)
            val toWidth = (toRight - toLeft).coerceAtLeast(1f)
            val frameColor = lerp(effectiveFromAccent, columnAccentColor, t)
            val fillColor =
              lerp(effectiveFromContainer, columnContainerColor, t).copy(alpha = activeFillAlpha)

            clipRect(left = areaLeft, top = 0f, right = areaRight, bottom = size.height) {
              if (effectiveIsWrap) {
                if (effectiveIsForward) {
                  val exitLeft = fromLeft + (areaRight - fromLeft) * t
                  val enterLeft = (areaLeft - toWidth) + (toLeft - (areaLeft - toWidth)) * t
                  drawColumnFrame(exitLeft, fromWidth, frameColor, fillColor)
                  drawColumnFrame(enterLeft, toWidth, frameColor, fillColor)
                } else {
                  val exitLeft = fromLeft + ((areaLeft - fromWidth) - fromLeft) * t
                  val enterLeft = areaRight + (toLeft - areaRight) * t
                  drawColumnFrame(exitLeft, fromWidth, frameColor, fillColor)
                  drawColumnFrame(enterLeft, toWidth, frameColor, fillColor)
                }
              } else {
                val curLeft = fromLeft + (toLeft - fromLeft) * t
                val curWidth = fromWidth + (toWidth - fromWidth) * t
                drawColumnFrame(curLeft, curWidth, frameColor, fillColor)
              }
            }
          } else {
            highlightedPlayers.forEach { colIndex ->
              val leftInRoot = outlineCoords.columnLeftInRoot.getOrNull(colIndex) ?: return@forEach
              val rightInRoot =
                outlineCoords.columnRightInRoot.getOrNull(colIndex) ?: return@forEach
              val left = leftInRoot - rootOffset.x
              val right = rightInRoot - rootOffset.x
              if (right <= left) return@forEach
              val restFill =
                if (playerCount > 1) {
                  columnContainerColor.copy(alpha = activeFillAlpha)
                } else {
                  Color.Transparent
                }
              drawColumnFrame(left, right - left, columnAccentColor, restFill)
            }
          }
        }

        // Draw +35 row tint and active column fill behind the cards so text, pills, and column
        // tint stay completely uniform and crisp.
        Canvas(modifier = Modifier.matchParentSize()) {
          @Suppress("UNUSED_EXPRESSION") outlineLayoutTick
          val rootOffset = outlineCoords.sectionRootOffset
          val bonusTop = outlineCoords.bonusRowTopInRoot - rootOffset.y
          val bonusBottom = outlineCoords.bonusRowBottomInRoot - rootOffset.y
          if (!bonusTop.isNaN() && !bonusBottom.isNaN() && bonusBottom > bonusTop) {
            val cardCorner = CornerRadius(16.dp.toPx(), 16.dp.toPx())
            val bonusPath =
              Path().apply {
                addRoundRect(
                  RoundRect(
                    rect = Rect(0f, bonusTop, size.width, bonusBottom),
                    bottomLeft = cardCorner,
                    bottomRight = cardCorner,
                  ),
                )
              }
            drawPath(path = bonusPath, color = bonusRowSurfaceColor)
          }
          if (highlightedPlayers.isNotEmpty()) {
            drawHighlightFrames(drawFill = true, drawOutline = false)
          }
        }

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

          val isHeaderTransitioning =
            playerCount > 1 &&
              game.phase == GamePhase.PLAYING &&
              turnTransitionAnimationEnabled &&
              effectiveFromIndex in 0 until playerCount &&
              activePlayerIndex in 0 until playerCount &&
              effectiveFromIndex != activePlayerIndex &&
              effectiveProgress < 1f

          MultiplayerHeaderStrip(
            players = game.players,
            highlightedPlayerIndices = highlightedPlayers,
            activePlayerIndex = activePlayerIndex,
            fromPlayerIndex = effectiveFromIndex,
            isTransitioning = isHeaderTransitioning,
            transitionProgress = effectiveProgress,
            highlightContentColor = columnOnAccentColor,
            fromHighlightContentColor = effectiveFromOnAccent,
            iconColWidth = metrics.iconColWidthDp.dp,
            headerFontSize = metrics.headerFontSizeSp.sp,
            onHeaderBoundsPositioned = { topInRoot, bottomInRoot ->
              if (outlineCoords.updateHeaderBounds(topInRoot, bottomInRoot)) {
                outlineLayoutTick++
              }
            },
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
            drawHighlightFrames(drawFill = false, drawOutline = true)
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
  activePlayerIndex: Int,
  fromPlayerIndex: Int,
  isTransitioning: Boolean,
  transitionProgress: Float,
  highlightContentColor: Color,
  fromHighlightContentColor: Color,
  iconColWidth: Dp,
  headerFontSize: TextUnit,
  onHeaderBoundsPositioned: (Float, Float) -> Unit,
) {
  val playerCount = players.size
  val headerLabels = multiplayerHeaderLabels(players)
  val botIconSize =
    with(LocalDensity.current) { (headerFontSize * 1.05f).toDp() }.coerceIn(10.dp, 16.dp)
  val botColumnDescription = stringResource(R.string.cd_bot_column)
  val inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant
  val headerTextStyle =
    MaterialTheme.typography.labelMedium.copy(
      fontSize = headerFontSize,
      lineHeight = headerFontSize,
      platformStyle = PlatformTextStyle(includeFontPadding = false),
    )

  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier.fillMaxWidth().padding(horizontal = 1.dp).onGloballyPositioned { coords ->
        val top = coords.positionInRoot().y
        onHeaderBoundsPositioned(top, top + coords.size.height)
      },
  ) {
    Spacer(modifier = Modifier.width(iconColWidth))
    players.forEachIndexed { index, card ->
      val isHighlighted = index in highlightedPlayerIndices
      val headerLabel = headerLabels[index]
      val contentColor =
        when {
          isTransitioning && index == fromPlayerIndex ->
            lerp(fromHighlightContentColor, inactiveContentColor, transitionProgress)
          isTransitioning && index == activePlayerIndex ->
            lerp(inactiveContentColor, highlightContentColor, transitionProgress)
          isTransitioning -> inactiveContentColor
          isHighlighted -> highlightContentColor
          else -> inactiveContentColor
        }
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier =
          Modifier.weight(1f)
            .padding(
              horizontal = if (playerCount >= 3) 4.dp else 12.dp,
              vertical = 4.dp,
            ),
      ) {
        if (card.isBot) {
          Icon(
            imageVector = Icons.Rounded.SmartToy,
            contentDescription = botColumnDescription,
            tint = contentColor,
            modifier = Modifier.size(botIconSize),
          )
          Spacer(modifier = Modifier.width(if (playerCount >= 3) 3.dp else 4.dp))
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
