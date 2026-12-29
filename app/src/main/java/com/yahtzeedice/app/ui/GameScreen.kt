package com.yahtzeedice.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.dice.DiceTrayShaderController
import com.yahtzeedice.app.ui.dice.DiePose
import com.yahtzeedice.app.ui.dice.DieRollTrajectory
import com.yahtzeedice.app.ui.dice.Quat
import com.yahtzeedice.app.ui.theme.DieFinish
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

private val CategoryColumnWidth = 112.dp
private val MinPlayerColumnWidth = 78.dp

@Composable
fun GameScreen(
  game: YahtzeeGameState,
  showNewGameConfirm: Boolean,
  fullScreenEnabled: Boolean,
  dieFinish: DieFinish,
  onRoll: () -> Unit,
  onToggleHold: (Int) -> Unit,
  onScoreCategory: (YahtzeeCategory) -> Unit,
  onUndo: () -> Unit,
  onNewGameClick: () -> Unit,
  onDismissNewGameConfirm: () -> Unit,
  onConfirmNewGame: () -> Unit,
  onPlayAgain: () -> Unit,
  onSettingsClick: () -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  var showGameOverDialog by
    remember(game.phase) { mutableStateOf(game.phase == GamePhase.GAME_OVER) }

  val rootModifier =
    Modifier.fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .then(if (fullScreenEnabled) Modifier else Modifier.systemBarsPadding())

  Column(
    modifier = rootModifier,
  ) {
    GameTopBar(
      game = game,
      onUndo = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onUndo()
      },
      onNewGameClick = onNewGameClick,
      onSettingsClick = onSettingsClick,
    )

    if (game.phase == GamePhase.GAME_OVER) {
      GameOverBanner(
        game = game,
        onShowStandings = { showGameOverDialog = true },
        onPlayAgain = onPlayAgain,
      )
      Spacer(modifier = Modifier.height(6.dp))
    }

    ScorecardSection(
      game = game,
      onScoreCategory = { category ->
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onScoreCategory(category)
      },
      modifier =
        Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp),
    )

    if (game.phase != GamePhase.GAME_OVER) {
      DiceTrayCard(
        game = game,
        dieFinish = dieFinish,
        onToggleHold = { index ->
          haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          onToggleHold(index)
        },
        modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp),
      )

      Button(
        onClick = {
          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          onRoll()
        },
        enabled = game.canRoll,
        shape = RoundedCornerShape(14.dp),
        modifier =
          Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp).height(52.dp),
      ) {
        if (game.canRoll) {
          Icon(
            imageVector = Icons.Filled.Casino,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
          text =
            when (game.rollCount) {
              0 -> "Roll Dice"
              1,
              2 -> "Roll Again"
              else -> "Pick a box to score"
            },
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
      }
    }
  }

  if (showNewGameConfirm) {
    AlertDialog(
      onDismissRequest = onDismissNewGameConfirm,
      title = { Text("Start a new game?") },
      text = { Text("Your current game scores will be replaced.") },
      confirmButton = {
        Button(onClick = onConfirmNewGame) {
          Text("New Game")
        }
      },
      dismissButton = {
        TextButton(onClick = onDismissNewGameConfirm) {
          Text("Cancel")
        }
      },
    )
  }

  if (game.phase == GamePhase.GAME_OVER && showGameOverDialog) {
    GameOverDialog(
      game = game,
      onDismiss = { showGameOverDialog = false },
      onPlayAgain = onPlayAgain,
      onNewGame = onNewGameClick,
    )
  }
}

@Composable
private fun GameTopBar(
  game: YahtzeeGameState,
  onUndo: () -> Unit,
  onNewGameClick: () -> Unit,
  onSettingsClick: () -> Unit,
) {
  val activeName = game.currentPlayer?.name ?: "Yahtzee"
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = if (game.phase == GamePhase.GAME_OVER) "Final Scores" else activeName,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    IconButton(onClick = onUndo, enabled = game.canUndo) {
      Icon(
        imageVector = Icons.AutoMirrored.Filled.Undo,
        contentDescription = "Undo last score",
      )
    }
    IconButton(onClick = onNewGameClick) {
      Icon(
        imageVector = Icons.Filled.Refresh,
        contentDescription = "New game",
      )
    }
    IconButton(onClick = onSettingsClick) {
      Icon(
        imageVector = Icons.Rounded.Settings,
        contentDescription = "Settings",
      )
    }
  }
}

@Composable
private fun DiceTrayCard(
  game: YahtzeeGameState,
  dieFinish: DieFinish,
  onToggleHold: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val density = LocalDensity.current
  val isDark = LocalIsDarkTheme.current
  val trayTopColor = MaterialTheme.colorScheme.surfaceContainerHighest
  val trayBottomColor = MaterialTheme.colorScheme.surfaceContainerHigh
  val trayBorderColor = MaterialTheme.colorScheme.outlineVariant
  val dashedOutlineColor =
    MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.62f else 0.55f)
  val heldRingColor = MaterialTheme.colorScheme.primary
  val rollDotActiveColor = MaterialTheme.colorScheme.primary
  val rollDotInactiveColor = MaterialTheme.colorScheme.outlineVariant
  val rollHeaderColor = MaterialTheme.colorScheme.onSurface
  val onSurfaceColor = MaterialTheme.colorScheme.onSurface

  val shaderController = remember { DiceTrayShaderController() }
  val shaderBrush = remember(shaderController) { ShaderBrush(shaderController.shader) }

  var trayRootOffset by remember { mutableStateOf(Offset.Zero) }
  val slotCentersInRoot = remember {
    mutableStateListOf(Offset.Zero, Offset.Zero, Offset.Zero, Offset.Zero, Offset.Zero)
  }
  var slotSizePx by remember { mutableFloatStateOf(0f) }

  var lastAnimatedSeq by remember { mutableIntStateOf(game.rollSequence) }
  val diePoses = remember {
    mutableStateListOf<DiePose>().apply {
      repeat(YahtzeeRules.DICE_COUNT) { idx ->
        add(DiePose(rotation = Quat.targetForFace(game.dice.getOrElse(idx) { 1 })))
      }
    }
  }
  var frameTick by remember { mutableIntStateOf(0) }
  val latestHeld by rememberUpdatedState(game.held)
  val latestDice by rememberUpdatedState(game.dice)

  val heldProgress =
    List(YahtzeeRules.DICE_COUNT) { idx ->
      animateFloatAsState(
          targetValue = if (game.rollCount > 0 && game.held.getOrElse(idx) { false }) 1f else 0f,
          animationSpec = spring(),
          label = "held_progress_$idx",
        )
        .value
    }

  LaunchedEffect(game.rollSequence, game.rollCount, game.dice) {
    val isRolled = game.rollCount > 0
    if (!isRolled) {
      lastAnimatedSeq = game.rollSequence
      for (i in 0 until YahtzeeRules.DICE_COUNT) {
        diePoses[i] = DiePose(rotation = Quat.targetForFace(game.dice.getOrElse(i) { 1 }))
      }
      frameTick++
      return@LaunchedEffect
    }

    if (game.rollSequence == lastAnimatedSeq) {
      for (i in 0 until YahtzeeRules.DICE_COUNT) {
        diePoses[i] = DiePose(rotation = Quat.targetForFace(game.dice.getOrElse(i) { 1 }))
      }
      frameTick++
      return@LaunchedEffect
    }

    lastAnimatedSeq = game.rollSequence
    val plan =
      DieRollTrajectory.createTrayPlan(
        diceValues = game.dice,
        held = game.held,
        rollSequence = game.rollSequence,
      )
    val maxFinish = plan.filterNotNull().maxOfOrNull { it.finishTimeSec } ?: 0f
    if (maxFinish <= 0f) {
      for (i in 0 until YahtzeeRules.DICE_COUNT) {
        diePoses[i] = DiePose(rotation = Quat.targetForFace(game.dice.getOrElse(i) { 1 }))
      }
      frameTick++
      return@LaunchedEffect
    }

    val startNanos = withFrameNanos { it }
    var elapsedSec = 0f
    while (elapsedSec < maxFinish) {
      elapsedSec = withFrameNanos { now -> ((now - startNanos) / 1_000_000_000.0).toFloat() }
      for (i in 0 until YahtzeeRules.DICE_COUNT) {
        val traj = plan[i]
        val isHeldNow = latestHeld.getOrElse(i) { false }
        diePoses[i] =
          if (traj != null && !isHeldNow) {
            traj.evaluate(elapsedSec)
          } else {
            DiePose(rotation = Quat.targetForFace(latestDice.getOrElse(i) { 1 }))
          }
      }
      frameTick++
    }

    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      diePoses[i] = DiePose(rotation = Quat.targetForFace(latestDice.getOrElse(i) { 1 }))
    }
    frameTick++
  }

  // Snap any die immediately flat when toggled to HELD mid-roll.
  LaunchedEffect(game.held) {
    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      if (game.held.getOrElse(i) { false }) {
        diePoses[i] = DiePose(rotation = Quat.targetForFace(game.dice.getOrElse(i) { 1 }))
      }
    }
    frameTick++
  }

  val heldShiftPx = with(density) { 2.5.dp.toPx() }

  Box(
    modifier =
      modifier.fillMaxWidth().onGloballyPositioned { coords ->
        trayRootOffset = coords.positionInRoot()
      },
  ) {
    // Layer 1: Recessed DynamicSurface tray + permanent transparent dashed outlines + Primary
    // rings.
    Canvas(modifier = Modifier.matchParentSize()) {
      val cornerPx = 20.dp.toPx()
      val corner = CornerRadius(cornerPx, cornerPx)
      val trayPath =
        Path().apply {
          addRoundRect(RoundRect(0f, 0f, size.width, size.height, corner))
        }

      // DynamicSurface tonal gradient (recessed slightly toward top).
      drawRoundRect(
        brush =
          Brush.verticalGradient(
            colors = listOf(trayTopColor, trayBottomColor),
            startY = 0f,
            endY = size.height,
          ),
        size = size,
        cornerRadius = corner,
      )

      clipPath(trayPath) {
        // Gentle top inner shadow (kept subtle so it doesn't muddy the Roll header).
        drawRect(
          brush =
            Brush.verticalGradient(
              colors =
                listOf(
                  Color.Black.copy(alpha = if (isDark) 0.12f else 0.03f),
                  Color.Transparent,
                ),
              startY = 0f,
              endY = 10.dp.toPx(),
            ),
          size = Size(size.width, 10.dp.toPx()),
        )

        // Subtle 1.dp bottom-edge catchlight matching the overhead light direction.
        drawLine(
          color = Color.White.copy(alpha = if (isDark) 0.06f else 0.45f),
          start = Offset(cornerPx * 0.7f, size.height - 1.dp.toPx()),
          end = Offset(size.width - cornerPx * 0.7f, size.height - 1.dp.toPx()),
          strokeWidth = 1.dp.toPx(),
        )

        // Permanent transparent dashed outlines matching the 3D cube corner radius (CORNER_R=0.175
        // -> ~0.095 of total width). Always visible both before and after rolling.
        if (slotSizePx > 0f) {
          val dashStroke = 1.25.dp.toPx()
          val dashEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 7f), 0f)
          val slotCorner = CornerRadius(slotSizePx * 0.095f)
          val outlineSize = Size(slotSizePx, slotSizePx)
          for (i in 0 until YahtzeeRules.DICE_COUNT) {
            val hp = heldProgress[i]
            val cx = slotCentersInRoot[i].x - trayRootOffset.x
            val cy = slotCentersInRoot[i].y - trayRootOffset.y
            // Fade dashed outline out cleanly beneath the solid Primary ring on held dice.
            if (hp < 0.99f) {
              drawRoundRect(
                color = dashedOutlineColor.copy(alpha = dashedOutlineColor.alpha * (1f - hp)),
                topLeft = Offset(cx - slotSizePx * 0.5f, cy - slotSizePx * 0.5f),
                size = outlineSize,
                cornerRadius = slotCorner,
                style = Stroke(width = dashStroke, pathEffect = dashEffect),
              )
            }
          }
        }

        // Solid Primary held rings around held dice slots (matched corner radius).
        if (game.rollCount > 0 && slotSizePx > 0f) {
          val ringStroke = 2.5.dp.toPx()
          val ringSize = slotSizePx
          val ringCorner = CornerRadius(slotSizePx * 0.095f)
          for (i in 0 until YahtzeeRules.DICE_COUNT) {
            val hp = heldProgress[i]
            if (hp > 0.01f) {
              val cx = slotCentersInRoot[i].x - trayRootOffset.x
              val cy = slotCentersInRoot[i].y - trayRootOffset.y
              drawRoundRect(
                color = heldRingColor.copy(alpha = hp),
                topLeft = Offset(cx - ringSize * 0.5f, cy - ringSize * 0.5f),
                size = Size(ringSize, ringSize),
                cornerRadius = ringCorner,
                style = Stroke(width = ringStroke),
              )
            }
          }
        }
      }

      // Hairline outer tray border.
      drawRoundRect(
        color = trayBorderColor,
        size = size,
        cornerRadius = corner,
        style = Stroke(width = 1.dp.toPx()),
      )
    }

    // Layer 2: Single tray-wide AGSL ray-marched rounded 3D dice shader (PerDie centered camera).
    if (game.rollCount > 0) {
      Canvas(modifier = Modifier.matchParentSize()) {
        // State read guarantees Compose redraws the RuntimeShader on every animation frame.
        val unusedTick = frameTick
        if (unusedTick < 0 || slotSizePx <= 0f) return@Canvas

        // Snug fit inside the dashed frame when active; shrinks distinctly inside Primary ring
        // when held.
        val dieHalfPx = slotSizePx * 0.485f
        shaderController.setDieHalfPx(dieHalfPx)
        shaderController.setCameraZ(9.0f)
        shaderController.setFinish(dieFinish)
        shaderController.setDarkMode(isDark)
        if (isDark) {
          shaderController.setShadowColor(0.02f, 0.03f, 0.05f)
        } else {
          shaderController.setShadowColor(
            r = onSurfaceColor.red * 0.55f,
            g = onSurfaceColor.green * 0.55f,
            b = (onSurfaceColor.blue * 0.65f).coerceAtMost(1f),
          )
        }

        for (i in 0 until YahtzeeRules.DICE_COUNT) {
          val hp = heldProgress[i]
          val cx = slotCentersInRoot[i].x - trayRootOffset.x
          val cy = slotCentersInRoot[i].y - trayRootOffset.y + heldShiftPx * hp * 0.4f
          val dieScale = 1f - 0.10f * hp
          shaderController.updateDie(
            index = i,
            slotX = cx,
            slotY = cy,
            pose = diePoses[i],
            scale = dieScale,
          )
        }

        drawRect(brush = shaderBrush)
      }
    }

    // Layer 3: Header label, clickable accessibility targets, and bottom-straddling HELD pills.
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier =
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 14.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxWidth(),
      ) {
        repeat(YahtzeeRules.MAX_ROLLS_PER_TURN) { idx ->
          val used = idx < game.rollCount
          Box(
            modifier =
              Modifier.size(9.dp)
                .clip(CircleShape)
                .background(if (used) rollDotActiveColor else rollDotInactiveColor),
          )
          if (idx < YahtzeeRules.MAX_ROLLS_PER_TURN - 1) {
            Spacer(modifier = Modifier.width(5.dp))
          }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text =
            when (game.rollCount) {
              0 -> "Roll to start turn"
              1 -> "Roll 1 of 3"
              2 -> "Roll 2 of 3"
              else -> "Roll 3 of 3"
            },
          style = MaterialTheme.typography.labelLarge,
          fontWeight = FontWeight.SemiBold,
          color = rollHeaderColor,
        )
      }

      Spacer(modifier = Modifier.height(14.dp))

      Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        game.dice.forEachIndexed { index, value ->
          val isRolled = game.rollCount > 0
          val isHeld = game.held[index]
          val description =
            if (!isRolled) {
              "Die ${index + 1}, not rolled yet"
            } else if (isHeld) {
              "Die ${index + 1}, showing $value, held"
            } else {
              "Die ${index + 1}, showing $value"
            }

          Box(
            modifier =
              Modifier.weight(1f)
                .aspectRatio(1f)
                .semantics { contentDescription = description }
                .clickable(
                  enabled = game.canHold,
                  role = Role.Checkbox,
                  interactionSource = remember { MutableInteractionSource() },
                  indication = null,
                  onClick = { onToggleHold(index) },
                )
                .onGloballyPositioned { coords ->
                  val pos = coords.positionInRoot()
                  slotSizePx = coords.size.width.toFloat()
                  slotCentersInRoot[index] =
                    Offset(
                      pos.x + coords.size.width * 0.5f,
                      pos.y + coords.size.height * 0.5f,
                    )
                },
          ) {
            if (isRolled && isHeld) {
              HeldBadge(modifier = Modifier.align(Alignment.BottomCenter).offset(y = 7.dp))
            }
          }
        }
      }
    }
  }
}

@Composable
private fun GameOverBanner(
  game: YahtzeeGameState,
  onShowStandings: () -> Unit,
  onPlayAgain: () -> Unit,
) {
  val winner = game.rankings().firstOrNull()
  ElevatedCard(
    shape = RoundedCornerShape(18.dp),
    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
      Icon(
        imageVector = Icons.Filled.EmojiEvents,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(32.dp),
      )
      Spacer(modifier = Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text =
            if (game.players.size == 1) "Game Complete!"
            else "${winner?.scorecard?.name.orEmpty()} wins!",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
        Text(
          text = "Top score: ${winner?.scorecard?.grandTotal ?: 0}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      TextButton(onClick = onShowStandings) {
        Text("Results")
      }
      Button(onClick = onPlayAgain, shape = RoundedCornerShape(10.dp)) {
        Text("Again")
      }
    }
  }
}

@Composable
private fun ScorecardSection(
  game: YahtzeeGameState,
  onScoreCategory: (YahtzeeCategory) -> Unit,
  modifier: Modifier = Modifier,
) {
  val eligibleScores = game.eligibleScores
  val horizontalScroll = rememberScrollState()
  val verticalScroll = rememberScrollState()
  val density = LocalDensity.current

  Surface(
    shape = RoundedCornerShape(16.dp),
    tonalElevation = 1.dp,
    modifier = modifier,
  ) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      val playerCount = game.players.size.coerceAtLeast(1)
      val availableForPlayers = (maxWidth - CategoryColumnWidth).coerceAtLeast(MinPlayerColumnWidth)
      val columnWidth: Dp = maxOf(MinPlayerColumnWidth, availableForPlayers / playerCount)

      LaunchedEffect(game.currentPlayerIndex, columnWidth) {
        if (game.phase == GamePhase.PLAYING && game.players.size > 1) {
          val colPx = with(density) { columnWidth.toPx() }
          val viewportPx = with(density) { availableForPlayers.toPx() }
          val targetStart = game.currentPlayerIndex * colPx
          val targetEnd = targetStart + colPx
          val scrollPos = horizontalScroll.value.toFloat()
          if (targetStart < scrollPos) {
            horizontalScroll.animateScrollTo(targetStart.toInt())
          } else if (targetEnd > scrollPos + viewportPx) {
            horizontalScroll.animateScrollTo((targetEnd - viewportPx).toInt().coerceAtLeast(0))
          }
        }
      }

      Column(modifier = Modifier.fillMaxSize()) {
        // Sticky player header row
        Row(
          modifier =
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
          Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier.width(CategoryColumnWidth).height(46.dp).padding(start = 12.dp),
          ) {
            Text(
              text = "CATEGORY",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              letterSpacing = 0.8.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Row(modifier = Modifier.horizontalScroll(horizontalScroll)) {
            game.players.forEachIndexed { index, card ->
              val isActive = game.phase == GamePhase.PLAYING && index == game.currentPlayerIndex
              PlayerHeaderCell(
                card = card,
                isActive = isActive,
                width = columnWidth,
              )
            }
          }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Scrollable body
        Row(
          modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(verticalScroll),
        ) {
          // Fixed category label column
          Column(modifier = Modifier.width(CategoryColumnWidth)) {
            YahtzeeCategory.upperCategories.forEach { category ->
              CategoryLabelCell(
                label = category.displayName,
                height = 38.dp,
              )
              ThinRowDivider()
            }
            SummaryLabelCell(label = "Upper Sum", height = 31.dp)
            ThinRowDivider()
            SummaryLabelCell(label = "Bonus (63+)", height = 31.dp)
            ThinRowDivider()
            SummaryLabelCell(label = "Upper Total", height = 34.dp, emphasize = true)
            HorizontalDivider(thickness = 1.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

            YahtzeeCategory.lowerCategories.forEach { category ->
              CategoryLabelCell(
                label = category.displayName,
                height = 38.dp,
              )
              ThinRowDivider()
            }
            SummaryLabelCell(label = "Lower Total", height = 34.dp, emphasize = true)
            HorizontalDivider(thickness = 1.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            SummaryLabelCell(
              label = "GRAND TOTAL",
              height = 42.dp,
              emphasize = true,
              isGrand = true,
            )
          }

          // Horizontally scrollable player columns (shared scroll state with header)
          Row(modifier = Modifier.horizontalScroll(horizontalScroll)) {
            game.players.forEachIndexed { playerIndex, card ->
              val isActive =
                game.phase == GamePhase.PLAYING && playerIndex == game.currentPlayerIndex
              Column(
                modifier =
                  Modifier.width(columnWidth)
                    .background(
                      if (isActive) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
                      } else {
                        Color.Transparent
                      },
                    ),
              ) {
                YahtzeeCategory.upperCategories.forEach { category ->
                  ScoreCell(
                    recorded = card.scores[category],
                    preview = if (isActive) eligibleScores[category] else null,
                    isActiveColumn = isActive,
                    isSelectable = isActive && category in eligibleScores,
                    height = 38.dp,
                    onClick = { onScoreCategory(category) },
                  )
                  ThinRowDivider()
                }
                SummaryValueCell(
                  text = "${card.upperSubtotal}",
                  height = 31.dp,
                  muted = card.upperSubtotal == 0,
                )
                ThinRowDivider()
                SummaryValueCell(
                  text =
                    when {
                      card.upperBonus > 0 -> "+${card.upperBonus}"
                      card.upperComplete -> "0"
                      else -> "-${card.pointsToUpperBonus}"
                    },
                  height = 31.dp,
                  accent = card.upperBonus > 0,
                  muted = card.upperBonus == 0,
                )
                ThinRowDivider()
                SummaryValueCell(
                  text = "${card.upperTotal}",
                  height = 34.dp,
                  emphasize = true,
                )
                HorizontalDivider(
                  thickness = 1.5.dp,
                  color = MaterialTheme.colorScheme.outlineVariant,
                )

                YahtzeeCategory.lowerCategories.forEach { category ->
                  ScoreCell(
                    recorded = card.scores[category],
                    preview = if (isActive) eligibleScores[category] else null,
                    isActiveColumn = isActive,
                    isSelectable = isActive && category in eligibleScores,
                    height = 38.dp,
                    onClick = { onScoreCategory(category) },
                  )
                  ThinRowDivider()
                }
                SummaryValueCell(
                  text = "${card.lowerTotal}",
                  height = 34.dp,
                  emphasize = true,
                )
                HorizontalDivider(
                  thickness = 1.5.dp,
                  color = MaterialTheme.colorScheme.outlineVariant,
                )
                SummaryValueCell(
                  text = "${card.grandTotal}",
                  height = 42.dp,
                  emphasize = true,
                  isGrand = true,
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun PlayerHeaderCell(
  card: PlayerScorecard,
  isActive: Boolean,
  width: Dp,
) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
    modifier =
      Modifier.width(width)
        .height(46.dp)
        .background(
          if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
          else Color.Transparent,
        )
        .padding(horizontal = 4.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      if (isActive) {
        Box(
          modifier =
            Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
        )
        Spacer(modifier = Modifier.width(4.dp))
      }
      Text(
        text = card.name,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        color =
          if (isActive) MaterialTheme.colorScheme.onPrimaryContainer
          else MaterialTheme.colorScheme.onSurface,
      )
    }
    Text(
      text = "${card.grandTotal}",
      style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
      fontWeight = FontWeight.SemiBold,
      color =
        if (isActive) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun CategoryLabelCell(label: String, height: Dp) {
  Box(
    contentAlignment = Alignment.CenterStart,
    modifier = Modifier.fillMaxWidth().height(height).padding(start = 12.dp, end = 4.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      color = MaterialTheme.colorScheme.onSurface,
    )
  }
}

@Composable
private fun SummaryLabelCell(
  label: String,
  height: Dp,
  emphasize: Boolean = false,
  isGrand: Boolean = false,
) {
  Box(
    contentAlignment = Alignment.CenterStart,
    modifier =
      Modifier.fillMaxWidth()
        .height(height)
        .background(
          when {
            isGrand -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
            emphasize -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
          },
        )
        .padding(start = 12.dp, end = 4.dp),
  ) {
    Text(
      text = label,
      style =
        if (isGrand) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
      fontWeight = if (emphasize || isGrand) FontWeight.Bold else FontWeight.Medium,
      maxLines = 1,
      color =
        if (isGrand) MaterialTheme.colorScheme.onSecondaryContainer
        else MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun ScoreCell(
  recorded: Int?,
  preview: Int?,
  isActiveColumn: Boolean,
  isSelectable: Boolean,
  height: Dp,
  onClick: () -> Unit,
) {
  val bgColor =
    when {
      isSelectable && preview != null && preview > 0 ->
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
      isSelectable -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.3f)
      else -> Color.Transparent
    }

  Box(
    contentAlignment = Alignment.Center,
    modifier =
      Modifier.fillMaxWidth()
        .height(height)
        .background(bgColor)
        .clickable(enabled = isSelectable, onClick = onClick),
  ) {
    when {
      recorded != null -> {
        Text(
          text = "$recorded",
          style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
          fontWeight = FontWeight.Bold,
          color =
            if (recorded == 0) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            else MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
        )
      }
      preview != null -> {
        Text(
          text = "$preview",
          style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
          fontWeight = if (preview > 0) FontWeight.SemiBold else FontWeight.Normal,
          fontStyle = FontStyle.Italic,
          color =
            if (preview > 0) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
          textAlign = TextAlign.Center,
        )
      }
      isActiveColumn -> {
        Text(
          text = "·",
          color = MaterialTheme.colorScheme.outlineVariant,
          style = MaterialTheme.typography.bodySmall,
        )
      }
    }
  }
}

@Composable
private fun SummaryValueCell(
  text: String,
  height: Dp,
  emphasize: Boolean = false,
  accent: Boolean = false,
  muted: Boolean = false,
  isGrand: Boolean = false,
) {
  Box(
    contentAlignment = Alignment.Center,
    modifier =
      Modifier.fillMaxWidth()
        .height(height)
        .background(
          when {
            isGrand -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
            emphasize -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
          },
        ),
  ) {
    Text(
      text = text,
      style =
        (if (isGrand) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall)
          .copy(fontFeatureSettings = "tnum"),
      fontWeight = if (emphasize || isGrand || accent) FontWeight.Bold else FontWeight.Medium,
      color =
        when {
          isGrand -> MaterialTheme.colorScheme.onSecondaryContainer
          accent -> MaterialTheme.colorScheme.primary
          muted -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
          else -> MaterialTheme.colorScheme.onSurface
        },
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun ThinRowDivider() {
  HorizontalDivider(
    thickness = 0.5.dp,
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
  )
}

@Composable
private fun GameOverDialog(
  game: YahtzeeGameState,
  onDismiss: () -> Unit,
  onPlayAgain: () -> Unit,
  onNewGame: () -> Unit,
) {
  val rankings = game.rankings()
  AlertDialog(
    onDismissRequest = onDismiss,
    icon = {
      Icon(
        imageVector = Icons.Filled.EmojiEvents,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(32.dp),
      )
    },
    title = {
      Text(
        text =
          if (rankings.size == 1) "Final Score" else "${rankings.first().scorecard.name} Wins!",
        textAlign = TextAlign.Center,
      )
    },
    text = {
      Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        rankings.forEach { entry ->
          Surface(
            shape = RoundedCornerShape(12.dp),
            color =
              if (entry.rank == 1) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
              else MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
              Text(
                text = "#${entry.rank}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(30.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = entry.scorecard.name,
                  style = MaterialTheme.typography.bodyLarge,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text =
                    "Upper ${entry.scorecard.upperTotal} · Lower ${entry.scorecard.lowerTotal}",
                  style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Text(
                text = "${entry.scorecard.grandTotal}",
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
              )
            }
          }
        }
        Spacer(modifier = Modifier.height(4.dp))
        OutlinedButton(onClick = onNewGame, modifier = Modifier.fillMaxWidth()) {
          Text("Change Players / New Game")
        }
      }
    },
    confirmButton = {
      Button(onClick = onPlayAgain) {
        Text("Play Again")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("View Card")
      }
    },
  )
}
