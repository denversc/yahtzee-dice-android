package com.yahtzeedice.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.dice.DiceTrayShaderController
import com.yahtzeedice.app.ui.dice.DiePose
import com.yahtzeedice.app.ui.dice.DieRollTrajectory
import com.yahtzeedice.app.ui.dice.Quat
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

private val IconColumnWidth = 44.dp
private val ScoreRowHeight = 36.dp
private val BonusRowHeight = 36.dp
private val GrandTotalRowHeight = 42.dp
private val ScoreCardShape = RoundedCornerShape(16.dp)

@Composable
fun GameScreen(
  game: YahtzeeGameState,
  showNewGameConfirm: Boolean,
  fullScreenEnabled: Boolean,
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
  onToggleHold: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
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

        // Dashed outlines slightly inset behind the resting dice so settled dice completely cover
        // them, while unrolled or airborne dice reveal the subtle empty slot underneath.
        if (slotSizePx > 0f) {
          val dashStroke = 1.25.dp.toPx()
          val dashInset = 1.5.dp.toPx()
          val dashSizePx = (slotSizePx - dashInset * 2f).coerceAtLeast(1f)
          val dashEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 7f), 0f)
          val slotCorner = CornerRadius(dashSizePx * 0.095f)
          val outlineSize = Size(dashSizePx, dashSizePx)
          for (i in 0 until YahtzeeRules.DICE_COUNT) {
            val hp = heldProgress[i]
            val cx = slotCentersInRoot[i].x - trayRootOffset.x
            val cy = slotCentersInRoot[i].y - trayRootOffset.y
            if (hp < 0.99f) {
              drawRoundRect(
                color = dashedOutlineColor.copy(alpha = dashedOutlineColor.alpha * (1f - hp)),
                topLeft = Offset(cx - dashSizePx * 0.5f, cy - dashSizePx * 0.5f),
                size = outlineSize,
                cornerRadius = slotCorner,
                style = Stroke(width = dashStroke, pathEffect = dashEffect),
              )
            }
          }
        }

        // OuterRing: solid Primary outline positioned slightly outside the full 1.0x held die.
        if (game.rollCount > 0 && slotSizePx > 0f) {
          val ringStroke = 2.5.dp.toPx()
          val ringOutset = 3.dp.toPx()
          val ringSize = slotSizePx + ringOutset * 2f
          val ringCorner = CornerRadius(slotSizePx * 0.095f + ringOutset)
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

        // Settled dice fill the full slot (1.0x) to cover dashed outlines completely; held dice
        // stay at the exact same 1.0x size inside their OuterRing.
        val dieHalfPx = slotSizePx * 0.50f
        shaderController.setDieHalfPx(dieHalfPx)
        shaderController.setCameraZ(9.0f)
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
          val cx = slotCentersInRoot[i].x - trayRootOffset.x
          val cy = slotCentersInRoot[i].y - trayRootOffset.y
          shaderController.updateDie(
            index = i,
            slotX = cx,
            slotY = cy,
            pose = diePoses[i],
            scale = 1f,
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
              HeldBadge(modifier = Modifier.align(Alignment.BottomCenter).offset(y = 10.dp))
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
  val isDark = LocalIsDarkTheme.current
  val eligibleScores = game.eligibleScores
  val verticalScroll = rememberScrollState()
  val playerCount = game.players.size.coerceAtLeast(1)
  val activePlayerIndex = if (game.phase == GamePhase.PLAYING) game.currentPlayerIndex else -1
  val activeColumnTint =
    if (playerCount > 1) {
      MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.24f else 0.30f)
    } else {
      Color.Transparent
    }
  val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
  val cardBg = MaterialTheme.colorScheme.surface
  val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
  val bonusRowBg = MaterialTheme.colorScheme.surfaceContainerLow

  Column(
    verticalArrangement = Arrangement.spacedBy(8.dp),
    modifier = modifier.verticalScroll(verticalScroll),
  ) {
    // Player header strip (omitted for 1P per NoHeader decision).
    if (playerCount > 1) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 1.dp),
      ) {
        Spacer(modifier = Modifier.width(IconColumnWidth))
        game.players.forEachIndexed { index, card ->
          val isActive = index == activePlayerIndex
          val headerLabel = if (playerCount >= 3) "P${index + 1}" else card.name
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.weight(1f).padding(horizontal = 2.dp),
          ) {
            Box(
              contentAlignment = Alignment.Center,
              modifier =
                Modifier.clip(RoundedCornerShape(99.dp))
                  .background(
                    if (isActive) MaterialTheme.colorScheme.primary else Color.Transparent,
                  )
                  .padding(horizontal = if (playerCount >= 3) 8.dp else 12.dp, vertical = 3.dp),
            ) {
              Text(
                text = headerLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color =
                  if (isActive) MaterialTheme.colorScheme.onPrimary
                  else MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }

    // Upper card (no "Upper" header; ends with Bonus (+35) row).
    Surface(
      shape = ScoreCardShape,
      color = cardBg,
      border = cardBorder,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.fillMaxWidth()) {
        YahtzeeCategory.upperCategories.forEach { category ->
          ScorecardCategoryRow(
            category = category,
            players = game.players,
            activePlayerIndex = activePlayerIndex,
            eligibleScore = eligibleScores[category],
            activeColumnTint = activeColumnTint,
            dividerColor = dividerColor,
            isCompact = playerCount >= 3,
            onScoreClick = { onScoreCategory(category) },
          )
          HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        }

        // Bonus (+35) footer row.
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth().height(BonusRowHeight).background(bonusRowBg),
        ) {
          ScorecardBonusLabel(modifier = Modifier.width(IconColumnWidth).fillMaxHeight())
          Box(modifier = Modifier.width(0.5.dp).fillMaxHeight().background(dividerColor))
          game.players.forEachIndexed { index, card ->
            val isActive = index == activePlayerIndex
            val text =
              when {
                card.upperBonus > 0 -> "35"
                card.upperComplete -> "0"
                else -> "${card.upperSubtotal}/63"
              }
            val isResolved = card.upperBonus > 0 || card.upperComplete
            Box(
              contentAlignment = Alignment.Center,
              modifier =
                Modifier.weight(1f)
                  .fillMaxHeight()
                  .background(if (isActive) activeColumnTint else Color.Transparent),
            ) {
              Text(
                text = text,
                style =
                  (if (playerCount >= 3 && !isResolved) {
                      MaterialTheme.typography.labelSmall
                    } else {
                      MaterialTheme.typography.bodyMedium
                    })
                    .copy(fontFeatureSettings = "tnum"),
                fontWeight = if (isResolved) FontWeight.SemiBold else FontWeight.Medium,
                color =
                  if (isResolved) MaterialTheme.colorScheme.onSurface
                  else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
              )
            }
          }
        }
      }
    }

    // Lower card (no "Lower" header, no footer).
    Surface(
      shape = ScoreCardShape,
      color = cardBg,
      border = cardBorder,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.fillMaxWidth()) {
        YahtzeeCategory.lowerCategories.forEachIndexed { idx, category ->
          ScorecardCategoryRow(
            category = category,
            players = game.players,
            activePlayerIndex = activePlayerIndex,
            eligibleScore = eligibleScores[category],
            activeColumnTint = activeColumnTint,
            dividerColor = dividerColor,
            isCompact = playerCount >= 3,
            onScoreClick = { onScoreCategory(category) },
          )
          if (idx < YahtzeeCategory.lowerCategories.lastIndex) {
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
          }
        }
      }
    }

    // Dedicated Grand Total card.
    Surface(
      shape = ScoreCardShape,
      color = cardBg,
      border = cardBorder,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().height(GrandTotalRowHeight),
      ) {
        ScorecardTotalLabel(modifier = Modifier.width(IconColumnWidth).fillMaxHeight())
        Box(modifier = Modifier.width(0.5.dp).fillMaxHeight().background(dividerColor))
        game.players.forEachIndexed { index, card ->
          val isActive = index == activePlayerIndex
          Box(
            contentAlignment = Alignment.Center,
            modifier =
              Modifier.weight(1f)
                .fillMaxHeight()
                .background(if (isActive) activeColumnTint else Color.Transparent),
          ) {
            Text(
              text = "${card.grandTotal}",
              style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
              fontWeight = FontWeight.Bold,
              color =
                if (playerCount > 1 && isActive) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
            )
          }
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
  eligibleScore: Int?,
  activeColumnTint: Color,
  dividerColor: Color,
  isCompact: Boolean,
  onScoreClick: () -> Unit,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth().height(ScoreRowHeight),
  ) {
    ScorecardCategoryIcon(
      category = category,
      modifier = Modifier.width(IconColumnWidth).fillMaxHeight(),
    )
    Box(modifier = Modifier.width(0.5.dp).fillMaxHeight().background(dividerColor))
    players.forEachIndexed { index, card ->
      val isActive = index == activePlayerIndex
      val recorded = card.scores[category]
      val preview = if (isActive && recorded == null) eligibleScore else null
      ScoreCell(
        recorded = recorded,
        preview = preview,
        isActiveColumn = isActive,
        activeColumnTint = activeColumnTint,
        isCompact = isCompact,
        onClick = onScoreClick,
        modifier = Modifier.weight(1f).fillMaxHeight(),
      )
    }
  }
}

@Composable
private fun ScoreCell(
  recorded: Int?,
  preview: Int?,
  isActiveColumn: Boolean,
  activeColumnTint: Color,
  isCompact: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    contentAlignment = Alignment.Center,
    modifier =
      modifier
        .background(if (isActiveColumn) activeColumnTint else Color.Transparent)
        .clickable(enabled = preview != null, onClick = onClick),
  ) {
    when {
      recorded != null -> {
        Text(
          text = "$recorded",
          style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
          maxLines = 1,
        )
      }
      preview != null -> {
        // Uniform filled tonal pill with 1.dp primary border for ALL preview values (including 0).
        Surface(
          shape = RoundedCornerShape(99.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
          modifier =
            Modifier.height(if (isCompact) 22.dp else 24.dp)
              .padding(horizontal = if (isCompact) 1.dp else 0.dp),
        ) {
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = if (isCompact) 7.dp else 12.dp),
          ) {
            Text(
              text = "$preview",
              style =
                (if (isCompact) MaterialTheme.typography.labelMedium
                  else MaterialTheme.typography.bodySmall)
                  .copy(fontFeatureSettings = "tnum"),
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              textAlign = TextAlign.Center,
              maxLines = 1,
            )
          }
        }
      }
    }
  }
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
