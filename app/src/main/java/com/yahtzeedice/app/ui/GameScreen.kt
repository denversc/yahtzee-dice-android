package com.yahtzeedice.app.ui

import android.view.SoundEffectConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.data.GameStateStore.LastScoredCell
import com.yahtzeedice.app.data.GameStateStore.SoundSettings
import com.yahtzeedice.app.data.GameStateStore.VibrationSettings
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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.launch

private val MinIconColumnWidth = 44.dp
private val MaxIconColumnWidth = 54.dp
private val MinRowHeight = 36.dp
private val ScoreCardShape = RoundedCornerShape(16.dp)
private val ConfettiGold = Color(0xFFEFC152)
private const val CONFETTI_COUNT = 36
private const val CONFETTI_DURATION_MS = 1200

private data class ConfettiParticle(
  val angleRad: Float,
  val speedPx: Float,
  val widthDp: Float,
  val heightDp: Float,
  val isCircle: Boolean,
  val rotationSpeedDeg: Float,
  val initialRotationDeg: Float,
  val colorIndex: Int,
)

private val BonusConfettiParticles: List<ConfettiParticle> =
  List(CONFETTI_COUNT) { idx ->
    // Deterministic fan upward/outward from the Bonus (+35) cell.
    val frac = idx.toFloat() / (CONFETTI_COUNT - 1).coerceAtLeast(1)
    val hash = ((idx * 1103515245 + 12345) ushr 16) and 0x7FFF
    val hash2 = ((idx * 214013 + 2531011) ushr 16) and 0x7FFF
    val jitter = (hash / 32767f) - 0.5f
    val speedFrac = hash2 / 32767f
    val spreadDeg = -165f + frac * 150f + jitter * 14f
    ConfettiParticle(
      angleRad = (spreadDeg * PI / 180.0).toFloat(),
      speedPx = 220f + speedFrac * 260f,
      widthDp = 4.5f + (idx % 3) * 1.5f,
      heightDp = 7.5f + ((idx + 1) % 3) * 2f,
      isCircle = idx % 4 == 0,
      rotationSpeedDeg = (if (idx % 2 == 0) 1f else -1f) * (240f + speedFrac * 360f),
      initialRotationDeg = (hash % 360).toFloat(),
      colorIndex = idx % 4,
    )
  }

@Composable
fun GameScreen(
  game: YahtzeeGameState,
  fullScreenEnabled: Boolean,
  rollAnimationEnabled: Boolean,
  vibrationSettings: VibrationSettings,
  soundSettings: SoundSettings,
  lastScored: LastScoredCell?,
  onRoll: () -> Unit,
  onToggleHold: (Int) -> Unit,
  onScoreCategory: (YahtzeeCategory) -> Unit,
  onUndo: () -> Unit,
  onNewGameClick: () -> Unit,
  onPlayAgain: () -> Unit,
  onHelpClick: () -> Unit,
  onSettingsClick: () -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val view = LocalView.current
  var helpSheetTarget by remember { mutableStateOf<ScoringHelpTarget?>(null) }

  // Manage preview pill reveal timing across Roll 1 (AfterSettle) and Rolls 2-3 (KeepUntilSettled).
  var isRolling by remember { mutableStateOf(false) }
  var displayedEligibleScores by remember { mutableStateOf(game.eligibleScores) }
  var lastSeenRollSeq by remember { mutableIntStateOf(game.rollSequence) }

  LaunchedEffect(game.rollSequence, game.rollCount, game.dice, game.players, rollAnimationEnabled) {
    if (game.phase != GamePhase.PLAYING || game.rollCount == 0) {
      lastSeenRollSeq = game.rollSequence
      isRolling = false
      displayedEligibleScores = game.eligibleScores
      return@LaunchedEffect
    }
    val isNewRoll = game.rollSequence != lastSeenRollSeq
    lastSeenRollSeq = game.rollSequence
    if (!isNewRoll || !rollAnimationEnabled) {
      isRolling = false
      displayedEligibleScores = game.eligibleScores
    } else {
      isRolling = true
      if (game.rollCount == 1) {
        displayedEligibleScores = emptyMap()
      }
      // On Rolls 2 & 3, keep previous displayedEligibleScores until onRollAnimationSettled fires.
    }
  }

  // Spring lock-in pop on the just-recorded pill (live tap only; never on app restart).
  var scorePopSeq by remember { mutableIntStateOf(0) }
  val scorePopScale = remember { Animatable(1f) }
  LaunchedEffect(scorePopSeq) {
    if (scorePopSeq <= 0) return@LaunchedEffect
    scorePopScale.snapTo(1.14f)
    scorePopScale.animateTo(
      targetValue = 1f,
      animationSpec = spring(dampingRatio = 0.48f, stiffness = Spring.StiffnessMediumLow),
    )
  }

  fun playClickIf(enabled: Boolean) {
    if (enabled) view.playSoundEffect(SoundEffectConstants.CLICK)
  }

  // Track live upper-bonus transitions (0 -> 35) without firing on load, undo, or restart.
  val previousBonuses = remember {
    mutableStateListOf<Int>().apply { addAll(game.players.map { it.upperBonus }) }
  }
  var celebratingPlayerIndex by remember { mutableIntStateOf(-1) }
  var celebrationSeq by remember { mutableIntStateOf(0) }
  var rootOffsetInRoot by remember { mutableStateOf(Offset.Zero) }
  val bonusCellCentersInRoot = remember { mutableStateListOf<Offset>() }
  val confettiProgress = remember { Animatable(0f) }
  val bonusPopScale = remember { Animatable(1f) }

  LaunchedEffect(game.players) {
    if (previousBonuses.size != game.players.size) {
      previousBonuses.clear()
      previousBonuses.addAll(game.players.map { it.upperBonus })
      celebratingPlayerIndex = -1
      return@LaunchedEffect
    }
    var newlyAchieved = -1
    for (i in game.players.indices) {
      val oldBonus = previousBonuses[i]
      val newBonus = game.players[i].upperBonus
      if (oldBonus == 0 && newBonus > 0) {
        newlyAchieved = i
      }
      previousBonuses[i] = newBonus
    }
    if (newlyAchieved >= 0) {
      celebratingPlayerIndex = newlyAchieved
      celebrationSeq++
    }
  }

  LaunchedEffect(celebrationSeq) {
    if (celebrationSeq <= 0) return@LaunchedEffect
    launch {
      bonusPopScale.snapTo(1.45f)
      bonusPopScale.animateTo(
        targetValue = 1f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMediumLow),
      )
    }
    confettiProgress.snapTo(0f)
    confettiProgress.animateTo(
      targetValue = 1f,
      animationSpec = tween(durationMillis = CONFETTI_DURATION_MS, easing = LinearEasing),
    )
  }

  val confettiColors =
    listOf(
      MaterialTheme.colorScheme.primary,
      MaterialTheme.colorScheme.secondary,
      MaterialTheme.colorScheme.tertiary,
      ConfettiGold,
    )

  // Always preserve bottom navigation bar padding; only skip status bar padding in full-screen.
  val rootModifier =
    Modifier.fillMaxSize()
      .background(MaterialTheme.colorScheme.background)
      .navigationBarsPadding()
      .then(if (fullScreenEnabled) Modifier else Modifier.statusBarsPadding())
      .onGloballyPositioned { coords -> rootOffsetInRoot = coords.positionInRoot() }

  Box(modifier = rootModifier) {
    Column(modifier = Modifier.fillMaxSize()) {
      GameTopBar(
        game = game,
        onUndo = {
          playClickIf(soundSettings.undoScore)
          if (vibrationSettings.undoScore) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          }
          onUndo()
        },
        onNewGameClick = onNewGameClick,
        onHelpClick = onHelpClick,
        onSettingsClick = onSettingsClick,
      )

      ScorecardSection(
        game = game,
        eligibleScores = displayedEligibleScores,
        scoringEnabled = !isRolling,
        lastScored = lastScored,
        lastScoredPopScale = scorePopScale.value,
        celebratingPlayerIndex = celebratingPlayerIndex,
        bonusPopScale = bonusPopScale.value,
        onBonusCellPositioned = { playerIndex, centerInRoot ->
          while (bonusCellCentersInRoot.size <= playerIndex) {
            bonusCellCentersInRoot.add(Offset.Zero)
          }
          bonusCellCentersInRoot[playerIndex] = centerInRoot
        },
        onScoreCategory = { category ->
          playClickIf(soundSettings.scoreCategory)
          if (vibrationSettings.scoreCategory) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          }
          scorePopSeq++
          onScoreCategory(category)
        },
        onRowLongPress = { target ->
          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          helpSheetTarget = target
        },
        modifier =
          Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp),
      )

      if (game.phase == GamePhase.GAME_OVER) {
        // Reserve the exact height of DiceTrayCard + RollButton so scorecard rows never resize.
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
          BottomActionSlotSpacer()
          GameOverBanner(
            onPlayAgain = onPlayAgain,
            modifier = Modifier.padding(horizontal = 12.dp),
          )
        }
      } else {
        DiceTrayCard(
          game = game,
          rollAnimationEnabled = rollAnimationEnabled,
          onRollAnimationSettled = {
            isRolling = false
            displayedEligibleScores = game.eligibleScores
          },
          onToggleHold = { index ->
            playClickIf(soundSettings.holdDie)
            if (vibrationSettings.holdDie) {
              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            onToggleHold(index)
          },
          modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp),
        )

        RollButton(
          rollCount = game.rollCount,
          enabled = game.canRoll,
          onClick = {
            playClickIf(soundSettings.rollDice)
            if (vibrationSettings.rollDice) {
              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            onRoll()
          },
          modifier =
            Modifier.fillMaxWidth()
              .padding(horizontal = 12.dp)
              .padding(bottom = 12.dp)
              .heightIn(min = 52.dp),
        )
      }
    }

    // Non-blocking confetti burst originating from the celebrating Bonus (+35) cell.
    val progress = confettiProgress.value
    if (progress > 0.001f && progress < 0.999f) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        val targetCenter = bonusCellCentersInRoot.getOrNull(celebratingPlayerIndex) ?: Offset.Zero
        val origin =
          if (targetCenter != Offset.Zero) {
            targetCenter - rootOffsetInRoot
          } else {
            Offset(size.width * 0.5f, size.height * 0.42f)
          }
        val tSec = progress * (CONFETTI_DURATION_MS / 1000f)
        val gravityPx = 560f * density / 2.5f
        val fade = ((1f - progress) / 0.30f).coerceIn(0f, 1f)
        val scaleSpeed = density / 2.5f

        BonusConfettiParticles.forEach { p ->
          val vx = cos(p.angleRad) * p.speedPx * scaleSpeed
          val vy = sin(p.angleRad) * p.speedPx * scaleSpeed
          // Gentle horizontal drag so particles spread and drift down naturally.
          val drag = 1f - 0.32f * progress
          val px = origin.x + vx * tSec * drag
          val py = origin.y + vy * tSec + 0.5f * gravityPx * tSec * tSec
          val color = confettiColors[p.colorIndex].copy(alpha = fade)
          val w = p.widthDp.dp.toPx()
          val h = p.heightDp.dp.toPx()
          if (p.isCircle) {
            drawCircle(color = color, radius = w * 0.5f, center = Offset(px, py))
          } else {
            rotate(
              degrees = p.initialRotationDeg + p.rotationSpeedDeg * tSec,
              pivot = Offset(px, py),
            ) {
              drawRoundRect(
                color = color,
                topLeft = Offset(px - w * 0.5f, py - h * 0.5f),
                size = Size(w, h),
                cornerRadius = CornerRadius(1.5.dp.toPx()),
              )
            }
          }
        }
      }
    }
  }

  helpSheetTarget?.let { target ->
    ScoringHelpBottomSheet(
      target = target,
      fullScreenEnabled = fullScreenEnabled,
      onDismiss = { helpSheetTarget = null },
    )
  }
}

@Composable
private fun BottomActionSlotSpacer(modifier: Modifier = Modifier) {
  Column(modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
    // Matches DiceTrayCard vertical geometry without spinning up the AGSL shader.
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier =
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 14.dp),
    ) {
      Text(
        text = "Roll 1 of 3",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.alpha(0f),
      )
      Spacer(modifier = Modifier.height(14.dp))
      Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        repeat(YahtzeeRules.DICE_COUNT) {
          Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
        }
      }
    }
    Spacer(modifier = Modifier.height(8.dp))
    Spacer(modifier = Modifier.height(52.dp))
    Spacer(modifier = Modifier.height(12.dp))
  }
}

@Composable
private fun RollButton(
  rollCount: Int,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val latestOnClick by rememberUpdatedState(onClick)
  val containerColor =
    if (enabled) {
      MaterialTheme.colorScheme.primary
    } else {
      MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    }
  val contentColor =
    if (enabled) {
      MaterialTheme.colorScheme.onPrimary
    } else {
      MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }
  val label =
    when (rollCount) {
      0 -> "Roll Dice"
      1,
      2 -> "Roll Again"
      else -> "Pick a box to score"
    }

  // Use pointerInput + ripple indication so click sound is gated strictly by
  // soundSettings.rollDice.
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = containerColor,
    contentColor = contentColor,
    modifier =
      modifier
        .clip(RoundedCornerShape(14.dp))
        .indication(interactionSource, if (enabled) ripple() else null)
        .semantics(mergeDescendants = true) {
          role = Role.Button
          if (!enabled) {
            disabled()
          } else {
            onClick {
              latestOnClick()
              true
            }
          }
        }
        .pointerInput(enabled) {
          if (enabled) {
            detectTapGestures(
              onPress = { offset ->
                val press = PressInteraction.Press(offset)
                interactionSource.emit(press)
                val released = tryAwaitRelease()
                interactionSource.emit(
                  if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press),
                )
              },
              onTap = { latestOnClick() },
            )
          }
        },
  ) {
    Row(
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
    ) {
      if (enabled) {
        Icon(
          imageVector = Icons.Filled.Casino,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
      }
      Text(
        text = label,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
    }
  }
}

@Composable
private fun GameTopBar(
  game: YahtzeeGameState,
  onUndo: () -> Unit,
  onNewGameClick: () -> Unit,
  onHelpClick: () -> Unit,
  onSettingsClick: () -> Unit,
) {
  val activeName = game.currentPlayer?.name ?: "Yahtzee"
  val titleText =
    if (game.phase == GamePhase.GAME_OVER && game.players.size > 1) {
      "Final Scores"
    } else {
      activeName
    }
  var menuExpanded by remember { mutableStateOf(false) }

  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = titleText,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    Box {
      IconButton(onClick = { menuExpanded = true }) {
        Icon(
          imageVector = Icons.Rounded.Menu,
          contentDescription = "Menu",
        )
      }
      DropdownMenu(
        expanded = menuExpanded,
        onDismissRequest = { menuExpanded = false },
      ) {
        UndoMenuItem(
          enabled = game.canUndo,
          onClick = {
            menuExpanded = false
            onUndo()
          },
        )
        DropdownMenuItem(
          text = { Text("New Game") },
          leadingIcon = {
            Icon(
              imageVector = Icons.Filled.Refresh,
              contentDescription = null,
            )
          },
          onClick = {
            menuExpanded = false
            onNewGameClick()
          },
        )
        DropdownMenuItem(
          text = { Text("How to Score") },
          leadingIcon = {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
              contentDescription = null,
            )
          },
          onClick = {
            menuExpanded = false
            onHelpClick()
          },
        )
        DropdownMenuItem(
          text = { Text("Settings") },
          leadingIcon = {
            Icon(
              imageVector = Icons.Rounded.Settings,
              contentDescription = null,
            )
          },
          onClick = {
            menuExpanded = false
            onSettingsClick()
          },
        )
      }
    }
  }
}

@Composable
private fun UndoMenuItem(
  enabled: Boolean,
  onClick: () -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val latestOnClick by rememberUpdatedState(onClick)
  val contentColor =
    if (enabled) {
      MaterialTheme.colorScheme.onSurface
    } else {
      MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }

  // Avoid DropdownMenuItem's unconditional click sound so soundSettings.undoScore can silence it.
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 48.dp)
        .indication(interactionSource, if (enabled) ripple() else null)
        .semantics(mergeDescendants = true) {
          role = Role.Button
          if (!enabled) {
            disabled()
          } else {
            onClick {
              latestOnClick()
              true
            }
          }
        }
        .pointerInput(enabled) {
          if (enabled) {
            detectTapGestures(
              onPress = { offset ->
                val press = PressInteraction.Press(offset)
                interactionSource.emit(press)
                val released = tryAwaitRelease()
                interactionSource.emit(
                  if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press),
                )
              },
              onTap = { latestOnClick() },
            )
          }
        }
        .padding(horizontal = 12.dp),
  ) {
    Icon(
      imageVector = Icons.AutoMirrored.Filled.Undo,
      contentDescription = null,
      tint = contentColor,
      modifier = Modifier.size(24.dp),
    )
    Spacer(modifier = Modifier.width(12.dp))
    Text(
      text = "Undo Last Score",
      style = MaterialTheme.typography.labelLarge,
      color = contentColor,
    )
  }
}

@Composable
private fun DiceTrayCard(
  game: YahtzeeGameState,
  rollAnimationEnabled: Boolean,
  onRollAnimationSettled: () -> Unit,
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
  val latestOnToggleHold by rememberUpdatedState(onToggleHold)
  val latestOnRollAnimationSettled by rememberUpdatedState(onRollAnimationSettled)

  val heldProgress =
    List(YahtzeeRules.DICE_COUNT) { idx ->
      animateFloatAsState(
          targetValue = if (game.rollCount > 0 && game.held.getOrElse(idx) { false }) 1f else 0f,
          animationSpec = spring(),
          label = "held_progress_$idx",
        )
        .value
    }

  LaunchedEffect(game.rollSequence, game.rollCount, game.dice, rollAnimationEnabled) {
    val isRolled = game.rollCount > 0
    if (!isRolled) {
      lastAnimatedSeq = game.rollSequence
      for (i in 0 until YahtzeeRules.DICE_COUNT) {
        diePoses[i] = DiePose(rotation = Quat.targetForFace(game.dice.getOrElse(i) { 1 }))
      }
      frameTick++
      latestOnRollAnimationSettled()
      return@LaunchedEffect
    }

    if (game.rollSequence == lastAnimatedSeq || !rollAnimationEnabled) {
      lastAnimatedSeq = game.rollSequence
      for (i in 0 until YahtzeeRules.DICE_COUNT) {
        diePoses[i] = DiePose(rotation = Quat.targetForFace(game.dice.getOrElse(i) { 1 }))
      }
      frameTick++
      latestOnRollAnimationSettled()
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
      latestOnRollAnimationSettled()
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
    latestOnRollAnimationSettled()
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
        if (game.rollCount > 0) {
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
        }
        Text(
          text =
            when (game.rollCount) {
              0 ->
                if (game.players.size > 1) {
                  "Your turn, ${game.currentPlayer?.name.orEmpty()}"
                } else {
                  "Roll to start turn"
                }
              1 -> "Roll 1 of 3"
              2 -> "Roll 2 of 3"
              else -> "Roll 3 of 3"
            },
          style = MaterialTheme.typography.labelLarge,
          fontWeight = FontWeight.SemiBold,
          color = rollHeaderColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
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

          // Use pointerInput instead of clickable so holding/unholding skips system click sounds.
          Box(
            modifier =
              Modifier.weight(1f)
                .aspectRatio(1f)
                .semantics {
                  contentDescription = description
                  role = Role.Checkbox
                  if (!game.canHold) {
                    disabled()
                  } else {
                    onClick {
                      latestOnToggleHold(index)
                      true
                    }
                  }
                }
                .pointerInput(game.canHold, index) {
                  if (game.canHold) {
                    detectTapGestures { latestOnToggleHold(index) }
                  }
                }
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
  onPlayAgain: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val fontScale = LocalDensity.current.fontScale
  ElevatedCard(
    shape = RoundedCornerShape(18.dp),
    modifier = modifier.fillMaxWidth(),
  ) {
    BoxWithConstraints(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
      val useStacked = maxWidth < 340.dp || fontScale >= 1.35f
      if (useStacked) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Icon(
              imageVector = Icons.Filled.EmojiEvents,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(28.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
              text = "Game Complete!",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Button(
            onClick = onPlayAgain,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text("Play Again", maxLines = 1, softWrap = false)
          }
        }
      } else {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Icon(
            imageVector = Icons.Filled.EmojiEvents,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(32.dp),
          )
          Spacer(modifier = Modifier.width(12.dp))
          Text(
            text = "Game Complete!",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          Spacer(modifier = Modifier.width(12.dp))
          Button(onClick = onPlayAgain, shape = RoundedCornerShape(10.dp)) {
            Text("Play Again", maxLines = 1, softWrap = false)
          }
        }
      }
    }
  }
}

@Composable
private fun ScorecardSection(
  game: YahtzeeGameState,
  eligibleScores: Map<YahtzeeCategory, Int>,
  scoringEnabled: Boolean,
  lastScored: LastScoredCell?,
  lastScoredPopScale: Float,
  celebratingPlayerIndex: Int,
  bonusPopScale: Float,
  onBonusCellPositioned: (Int, Offset) -> Unit,
  onScoreCategory: (YahtzeeCategory) -> Unit,
  onRowLongPress: (ScoringHelpTarget) -> Unit,
  modifier: Modifier = Modifier,
) {
  val isDark = LocalIsDarkTheme.current
  val fontScale = LocalDensity.current.fontScale
  val verticalScroll = rememberScrollState()
  val playerCount = game.players.size.coerceAtLeast(1)
  val activePlayerIndex = if (game.phase == GamePhase.PLAYING) game.currentPlayerIndex else -1
  val highlightedPlayerIndices: Set<Int> =
    when {
      playerCount <= 1 -> emptySet()
      game.phase == GamePhase.PLAYING -> setOf(game.currentPlayerIndex)
      game.phase == GamePhase.GAME_OVER -> {
        val topScore = game.players.maxOfOrNull { it.grandTotal } ?: 0
        val winners =
          game.players.indices.filter { game.players[it].grandTotal == topScore }.toSet()
        if (winners.size == game.players.size) emptySet() else winners
      }
      else -> emptySet()
    }
  val activeColumnTint =
    if (playerCount > 1) {
      MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.24f else 0.30f)
    } else {
      Color.Transparent
    }
  val lastScoredRowTint =
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.12f else 0.16f)
  val columnOutlineColor = MaterialTheme.colorScheme.primary
  val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
  val cardBg = MaterialTheme.colorScheme.surface
  val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
  val bonusRowBg = MaterialTheme.colorScheme.surfaceContainerLow

  // Track coordinates for drawing continuous 2.dp primary frames around highlighted columns.
  var sectionRootOffset by remember { mutableStateOf(Offset.Zero) }
  var upperCardTopPx by remember { mutableFloatStateOf(0f) }
  var totalCardBottomPx by remember { mutableFloatStateOf(0f) }
  val columnLeftPx = remember { mutableStateListOf<Float>() }
  val columnRightPx = remember { mutableStateListOf<Float>() }

  @Composable
  fun UpperCard(
    iconColWidth: Dp,
    iconSize: Dp,
    rowHeight: Dp,
    estimatedColWidthDp: Float,
    isSinglePlayer: Boolean,
    useScroll: Boolean,
    cardModifier: Modifier,
  ) {
    val safeFontScale = fontScale.coerceAtLeast(1f)
    val dieBoxHeightDp = (iconSize.value - 3.4f).coerceAtLeast(14f)
    val matchIconDp = dieBoxHeightDp / 0.71f
    val maxRowFontDp = rowHeight.value * (if (isSinglePlayer) 0.56f else 0.64f)
    val baseDp = (if (isSinglePlayer || playerCount == 2) 14f else 13f) * safeFontScale
    val targetFontDp =
      if (isSinglePlayer) {
        min(matchIconDp, maxRowFontDp).coerceAtLeast(14f)
      } else {
        min(maxOf(matchIconDp, baseDp), maxRowFontDp).coerceAtLeast(14f)
      }
    val cellFontSize = (targetFontDp / safeFontScale).sp
    val soloBonusProgressFontSize = (cellFontSize.value * 0.62f).coerceAtLeast(13f).sp
    val fitProgressDp = ((estimatedColWidthDp - 8f) / 3.05f).coerceAtLeast(11f)
    val bonusProgressFontSize =
      if (isSinglePlayer) {
        soloBonusProgressFontSize
      } else {
        (min(targetFontDp, fitProgressDp) / safeFontScale).sp
      }
    val pillHeight =
      if (isSinglePlayer) {
        (rowHeight * 0.72f).coerceIn(28.dp, 54.dp)
      } else {
        (rowHeight - 8.dp).coerceAtLeast((targetFontDp + 8f).dp).coerceAtMost(rowHeight - 4.dp)
      }
    val pillWidth =
      if (isSinglePlayer) {
        (rowHeight * 1.25f).coerceIn(56.dp, 96.dp)
      } else {
        (estimatedColWidthDp * 0.80f).coerceIn(42f, 90f).dp
      }
    val effectiveMinRowHeight =
      if (isSinglePlayer) MinRowHeight else maxOf(MinRowHeight, (14f * safeFontScale + 18f).dp)

    Surface(
      shape = ScoreCardShape,
      color = cardBg,
      border = cardBorder,
      modifier =
        cardModifier.onGloballyPositioned { coords ->
          upperCardTopPx = coords.positionInRoot().y - sectionRootOffset.y
        },
    ) {
      Column(
        modifier =
          Modifier.fillMaxWidth().then(if (useScroll) Modifier else Modifier.fillMaxHeight()),
      ) {
        YahtzeeCategory.upperCategories.forEach { category ->
          val rowModifier =
            if (useScroll) Modifier.fillMaxWidth().height(effectiveMinRowHeight)
            else Modifier.fillMaxWidth().weight(1f)
          ScorecardCategoryRow(
            category = category,
            players = game.players,
            activePlayerIndex = activePlayerIndex,
            highlightedPlayerIndices = highlightedPlayerIndices,
            lastScored = lastScored,
            lastScoredPopScale = lastScoredPopScale,
            lastScoredRowTint = lastScoredRowTint,
            eligibleScore = eligibleScores[category],
            scoringEnabled = scoringEnabled,
            activeColumnTint = activeColumnTint,
            dividerColor = dividerColor,
            isCompact = playerCount >= 3,
            iconColWidth = iconColWidth,
            iconSize = iconSize,
            customValueFontSize = cellFontSize,
            customPillWidth = pillWidth,
            customPillHeight = pillHeight,
            onScoreClick = { onScoreCategory(category) },
            onLongPress = { onRowLongPress(ScoringHelpTarget.Category(category)) },
            onColumnPositioned = { colIndex, leftInRoot, rightInRoot ->
              while (columnLeftPx.size <= colIndex) {
                columnLeftPx.add(0f)
                columnRightPx.add(0f)
              }
              columnLeftPx[colIndex] = leftInRoot - sectionRootOffset.x
              columnRightPx[colIndex] = rightInRoot - sectionRootOffset.x
            },
            modifier = rowModifier,
          )
          HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        }

        // Bonus (+35) footer row (long-press opens Upper Bonus help sheet).
        val bonusRowModifier =
          if (useScroll) Modifier.fillMaxWidth().height(effectiveMinRowHeight)
          else Modifier.fillMaxWidth().weight(1f)
        val latestOnBonusLongPress by rememberUpdatedState {
          onRowLongPress(ScoringHelpTarget.UpperBonus)
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier =
            bonusRowModifier.background(bonusRowBg).pointerInput(Unit) {
              detectTapGestures(onLongPress = { latestOnBonusLongPress() })
            },
        ) {
          ScorecardBonusLabel(
            iconSize = iconSize,
            modifier = Modifier.width(iconColWidth).fillMaxHeight(),
          )
          Box(modifier = Modifier.width(0.5.dp).fillMaxHeight().background(dividerColor))
          game.players.forEachIndexed { index, card ->
            val isHighlighted = index in highlightedPlayerIndices
            val text =
              when {
                card.upperBonus > 0 -> "35"
                card.upperComplete -> "0"
                else -> "${card.upperSubtotal}/63"
              }
            val isResolved = card.upperBonus > 0 || card.upperComplete
            val scale =
              if (card.upperBonus > 0 && index == celebratingPlayerIndex) bonusPopScale else 1f
            val bonusFontSize = if (isResolved) cellFontSize else bonusProgressFontSize
            val bonusStyle =
              MaterialTheme.typography.bodyMedium.copy(
                fontSize = bonusFontSize,
                lineHeight = bonusFontSize,
                letterSpacing = if (playerCount >= 3 && !isResolved) (-0.3).sp else 0.sp,
                fontFeatureSettings = "tnum",
                platformStyle = PlatformTextStyle(includeFontPadding = false),
              )
            Box(
              contentAlignment = Alignment.Center,
              modifier =
                Modifier.weight(1f)
                  .fillMaxHeight()
                  .background(if (isHighlighted) activeColumnTint else Color.Transparent)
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
  fun LowerCard(
    iconColWidth: Dp,
    iconSize: Dp,
    rowHeight: Dp,
    estimatedColWidthDp: Float,
    isSinglePlayer: Boolean,
    useScroll: Boolean,
    cardModifier: Modifier,
  ) {
    val safeFontScale = fontScale.coerceAtLeast(1f)
    val dieBoxHeightDp = (iconSize.value - 3.4f).coerceAtLeast(14f)
    val matchIconDp = dieBoxHeightDp / 0.71f
    val maxRowFontDp = rowHeight.value * (if (isSinglePlayer) 0.56f else 0.64f)
    val baseDp = (if (isSinglePlayer || playerCount == 2) 14f else 13f) * safeFontScale
    val targetFontDp =
      if (isSinglePlayer) {
        min(matchIconDp, maxRowFontDp).coerceAtLeast(14f)
      } else {
        min(maxOf(matchIconDp, baseDp), maxRowFontDp).coerceAtLeast(14f)
      }
    val cellFontSize = (targetFontDp / safeFontScale).sp
    val pillHeight =
      if (isSinglePlayer) {
        (rowHeight * 0.72f).coerceIn(28.dp, 54.dp)
      } else {
        (rowHeight - 8.dp).coerceAtLeast((targetFontDp + 8f).dp).coerceAtMost(rowHeight - 4.dp)
      }
    val pillWidth =
      if (isSinglePlayer) {
        (rowHeight * 1.25f).coerceIn(56.dp, 96.dp)
      } else {
        (estimatedColWidthDp * 0.80f).coerceIn(42f, 90f).dp
      }
    val effectiveMinRowHeight =
      if (isSinglePlayer) MinRowHeight else maxOf(MinRowHeight, (14f * safeFontScale + 18f).dp)

    Surface(
      shape = ScoreCardShape,
      color = cardBg,
      border = cardBorder,
      modifier = cardModifier,
    ) {
      Column(
        modifier =
          Modifier.fillMaxWidth().then(if (useScroll) Modifier else Modifier.fillMaxHeight()),
      ) {
        YahtzeeCategory.lowerCategories.forEachIndexed { idx, category ->
          val rowModifier =
            if (useScroll) Modifier.fillMaxWidth().height(effectiveMinRowHeight)
            else Modifier.fillMaxWidth().weight(1f)
          ScorecardCategoryRow(
            category = category,
            players = game.players,
            activePlayerIndex = activePlayerIndex,
            highlightedPlayerIndices = highlightedPlayerIndices,
            lastScored = lastScored,
            lastScoredPopScale = lastScoredPopScale,
            lastScoredRowTint = lastScoredRowTint,
            eligibleScore = eligibleScores[category],
            scoringEnabled = scoringEnabled,
            activeColumnTint = activeColumnTint,
            dividerColor = dividerColor,
            isCompact = playerCount >= 3,
            iconColWidth = iconColWidth,
            iconSize = iconSize,
            customValueFontSize = cellFontSize,
            customPillWidth = pillWidth,
            customPillHeight = pillHeight,
            onScoreClick = { onScoreCategory(category) },
            onLongPress = { onRowLongPress(ScoringHelpTarget.Category(category)) },
            onColumnPositioned = null,
            modifier = rowModifier,
          )
          if (idx < YahtzeeCategory.lowerCategories.lastIndex) {
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
          }
        }
      }
    }
  }

  @Composable
  fun TotalCard(
    iconColWidth: Dp,
    iconSize: Dp,
    rowHeight: Dp,
    isSinglePlayer: Boolean,
    useScroll: Boolean,
    cardModifier: Modifier,
  ) {
    val safeFontScale = fontScale.coerceAtLeast(1f)
    val dieBoxHeightDp = (iconSize.value - 3.4f).coerceAtLeast(14f)
    val matchIconDp = dieBoxHeightDp / 0.71f
    val maxRowFontDp = rowHeight.value * (if (isSinglePlayer) 0.56f else 0.64f)
    val baseDp = (if (isSinglePlayer || playerCount == 2) 14f else 13f) * safeFontScale
    val targetFontDp =
      if (isSinglePlayer) {
        min(matchIconDp, maxRowFontDp).coerceAtLeast(14f)
      } else {
        min(maxOf(matchIconDp, baseDp), maxRowFontDp).coerceAtLeast(14f)
      }
    val totalFontSize = (targetFontDp / safeFontScale).sp
    val effectiveMinRowHeight =
      if (isSinglePlayer) MinRowHeight else maxOf(MinRowHeight, (14f * safeFontScale + 18f).dp)

    Surface(
      shape = ScoreCardShape,
      color = cardBg,
      border = cardBorder,
      modifier =
        cardModifier.onGloballyPositioned { coords ->
          val pos = coords.positionInRoot()
          totalCardBottomPx = pos.y - sectionRootOffset.y + coords.size.height
        },
    ) {
      val totalRowModifier =
        if (useScroll) Modifier.fillMaxWidth().height(effectiveMinRowHeight)
        else Modifier.fillMaxSize()
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = totalRowModifier,
      ) {
        ScorecardTotalLabel(
          iconSize = iconSize,
          modifier = Modifier.width(iconColWidth).fillMaxHeight(),
        )
        Box(modifier = Modifier.width(0.5.dp).fillMaxHeight().background(dividerColor))
        game.players.forEachIndexed { index, card ->
          val isHighlighted = index in highlightedPlayerIndices
          Box(
            contentAlignment = Alignment.Center,
            modifier =
              Modifier.weight(1f)
                .fillMaxHeight()
                .background(if (isHighlighted) activeColumnTint else Color.Transparent),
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

  BoxWithConstraints(
    modifier = modifier.clipToBounds(),
  ) {
    if (playerCount == 1) {
      // 1-player side-by-side layout: Upper (left) + Lower (right), full-width TOT below both.
      val fixedChrome = 8.dp + 4.dp + 3.dp
      val minTotalHeight = fixedChrome + MinRowHeight * 8
      val useScroll = maxHeight < minTotalHeight
      val rowHeight =
        if (useScroll) MinRowHeight
        else ((maxHeight - fixedChrome) / 8f).coerceAtLeast(MinRowHeight)
      val iconColWidth = (rowHeight * 0.90f).coerceIn(MinIconColumnWidth, 62.dp)
      val iconSize = (rowHeight * 0.48f).coerceIn(21.dp, 34.dp)

      val columnModifier =
        if (useScroll) Modifier.fillMaxWidth().verticalScroll(verticalScroll)
        else Modifier.fillMaxSize()

      Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = columnModifier,
      ) {
        val topRowModifier =
          if (useScroll) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(7f)
        val sideCardModifier =
          if (useScroll) Modifier.weight(1f) else Modifier.weight(1f).fillMaxHeight()
        val totalCardModifier =
          if (useScroll) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(1f)

        Row(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = topRowModifier,
        ) {
          UpperCard(
            iconColWidth = iconColWidth,
            iconSize = iconSize,
            rowHeight = rowHeight,
            estimatedColWidthDp =
              (this@BoxWithConstraints.maxWidth.value - iconColWidth.value) * 0.5f,
            isSinglePlayer = true,
            useScroll = useScroll,
            cardModifier = sideCardModifier,
          )
          LowerCard(
            iconColWidth = iconColWidth,
            iconSize = iconSize,
            rowHeight = rowHeight,
            estimatedColWidthDp =
              (this@BoxWithConstraints.maxWidth.value - iconColWidth.value) * 0.5f,
            isSinglePlayer = true,
            useScroll = useScroll,
            cardModifier = sideCardModifier,
          )
        }
        TotalCard(
          iconColWidth = iconColWidth,
          iconSize = iconSize,
          rowHeight = rowHeight,
          isSinglePlayer = true,
          useScroll = useScroll,
          cardModifier = totalCardModifier,
        )
      }
    } else {
      val safeFontScale = fontScale.coerceAtLeast(1f)
      val effectiveMinRowHeight = maxOf(MinRowHeight, (14f * safeFontScale + 18f).dp)
      val headerChrome = maxOf(34.dp, (12f * safeFontScale + 16f).dp)
      val cardGapsAndBorders = 16.dp + 6.dp + 6.dp
      val fixedChrome = headerChrome + cardGapsAndBorders
      val minTotalHeight = fixedChrome + effectiveMinRowHeight * 15
      val useScroll = maxHeight < minTotalHeight
      val rowHeight =
        if (useScroll) effectiveMinRowHeight
        else ((maxHeight - fixedChrome) / 15f).coerceAtLeast(effectiveMinRowHeight)
      val iconColWidth = (rowHeight * 1.15f).coerceIn(MinIconColumnWidth, MaxIconColumnWidth)
      val iconSize = (rowHeight * 0.58f).coerceIn(21.dp, 26.dp)
      val estimatedColWidthDp = ((maxWidth.value - iconColWidth.value - 2f) / playerCount)
      val compactHeaderMaxSp =
        ((estimatedColWidthDp - 8f) / 1.55f / safeFontScale).coerceAtLeast(9f)
      val headerFontSize = if (playerCount >= 3) min(12f, compactHeaderMaxSp).sp else 12.sp
      val scrollContainerModifier =
        if (useScroll) Modifier.fillMaxWidth().verticalScroll(verticalScroll)
        else Modifier.fillMaxSize()

      // Keep the outline Canvas inside the scrollable Box so it scrolls and clips with the cards.
      Box(
        modifier =
          scrollContainerModifier.onGloballyPositioned { coords ->
            sectionRootOffset = coords.positionInRoot()
          },
      ) {
        Column(
          verticalArrangement = Arrangement.spacedBy(8.dp),
          modifier = if (useScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
        ) {
          val upperCardModifier =
            if (useScroll) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(7f)
          val lowerCardModifier =
            if (useScroll) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(7f)
          val totalCardModifier =
            if (useScroll) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(1f)

          // Player header strip (shows P1..P6 for 3+ players, full names for 2 players).
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 1.dp),
          ) {
            Spacer(modifier = Modifier.width(iconColWidth))
            game.players.forEachIndexed { index, card ->
              val isHighlighted = index in highlightedPlayerIndices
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
                        if (isHighlighted) MaterialTheme.colorScheme.primary else Color.Transparent,
                      )
                      .padding(
                        horizontal = if (playerCount >= 3) 4.dp else 12.dp,
                        vertical = 3.dp,
                      ),
                ) {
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
                    color =
                      if (isHighlighted) MaterialTheme.colorScheme.onPrimary
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }

          UpperCard(
            iconColWidth = iconColWidth,
            iconSize = iconSize,
            rowHeight = rowHeight,
            estimatedColWidthDp = estimatedColWidthDp,
            isSinglePlayer = false,
            useScroll = useScroll,
            cardModifier = upperCardModifier,
          )
          LowerCard(
            iconColWidth = iconColWidth,
            iconSize = iconSize,
            rowHeight = rowHeight,
            estimatedColWidthDp = estimatedColWidthDp,
            isSinglePlayer = false,
            useScroll = useScroll,
            cardModifier = lowerCardModifier,
          )
          TotalCard(
            iconColWidth = iconColWidth,
            iconSize = iconSize,
            rowHeight = rowHeight,
            isSinglePlayer = false,
            useScroll = useScroll,
            cardModifier = totalCardModifier,
          )
        }

        // Continuous 2.dp primary frame around highlighted player column(s) from Upper through TOT.
        if (highlightedPlayerIndices.isNotEmpty() && totalCardBottomPx > upperCardTopPx) {
          Canvas(modifier = Modifier.matchParentSize()) {
            val strokePx = 2.dp.toPx()
            val halfStroke = strokePx * 0.5f
            val cornerPx = 12.dp.toPx()
            highlightedPlayerIndices.forEach { colIndex ->
              val left = columnLeftPx.getOrNull(colIndex) ?: return@forEach
              val right = columnRightPx.getOrNull(colIndex) ?: return@forEach
              if (right <= left) return@forEach
              drawRoundRect(
                color = columnOutlineColor,
                topLeft = Offset(left + halfStroke, upperCardTopPx + halfStroke),
                size =
                  Size(
                    width = (right - left - strokePx).coerceAtLeast(1f),
                    height = (totalCardBottomPx - upperCardTopPx - strokePx).coerceAtLeast(1f),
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
private fun ScorecardCategoryRow(
  category: YahtzeeCategory,
  players: List<PlayerScorecard>,
  activePlayerIndex: Int,
  highlightedPlayerIndices: Set<Int>,
  lastScored: LastScoredCell?,
  lastScoredPopScale: Float,
  lastScoredRowTint: Color,
  eligibleScore: Int?,
  scoringEnabled: Boolean,
  activeColumnTint: Color,
  dividerColor: Color,
  isCompact: Boolean,
  iconColWidth: Dp,
  iconSize: Dp,
  customValueFontSize: androidx.compose.ui.unit.TextUnit?,
  customPillWidth: Dp?,
  customPillHeight: Dp?,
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
  val isLastScoredRow = lastScored != null && lastScored.category == category
  val interactionSource = remember { MutableInteractionSource() }
  val latestOnScoreClick by rememberUpdatedState(onScoreClick)
  val latestOnLongPress by rememberUpdatedState(onLongPress)

  // Full-row tap target (Material ripple + gated sound) AND long-press for instant row help.
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      modifier
        .background(if (isLastScoredRow) lastScoredRowTint else Color.Transparent)
        .indication(interactionSource, if (isScorable) ripple() else null)
        .semantics {
          if (isScorable) {
            role = Role.Button
            onClick {
              latestOnScoreClick()
              true
            }
          }
        }
        .pointerInput(isScorable, category) {
          detectTapGestures(
            onPress = { offset ->
              if (isScorable) {
                val press = PressInteraction.Press(offset)
                interactionSource.emit(press)
                val released = tryAwaitRelease()
                interactionSource.emit(
                  if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press),
                )
              }
            },
            onTap = { if (isScorable) latestOnScoreClick() },
            onLongPress = { latestOnLongPress() },
          )
        },
  ) {
    ScorecardCategoryIcon(
      category = category,
      iconSize = iconSize,
      modifier = Modifier.width(iconColWidth).fillMaxHeight(),
    )
    Box(modifier = Modifier.width(0.5.dp).fillMaxHeight().background(dividerColor))
    players.forEachIndexed { index, card ->
      val isActive = index == activePlayerIndex
      val isHighlighted = index in highlightedPlayerIndices
      val recorded = card.scores[category]
      val preview = if (isActive && recorded == null) eligibleScore else null
      val isLastScored =
        lastScored != null &&
          lastScored.playerIndex == index &&
          lastScored.category == category &&
          recorded != null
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
        pillScale = if (isLastScored) lastScoredPopScale else 1f,
        isHighlightedColumn = isHighlighted,
        activeColumnTint = activeColumnTint,
        isCompact = isCompact,
        customValueFontSize = customValueFontSize,
        customPillWidth = customPillWidth,
        customPillHeight = customPillHeight,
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
  pillScale: Float,
  isHighlightedColumn: Boolean,
  activeColumnTint: Color,
  isCompact: Boolean,
  customValueFontSize: androidx.compose.ui.unit.TextUnit?,
  customPillWidth: Dp?,
  customPillHeight: Dp?,
  modifier: Modifier = Modifier,
) {
  val safeFontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
  val valueFontSize = customValueFontSize ?: if (isCompact) 13.sp else 14.sp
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
        // Uniform fixed-width filled tonal pill; grows cleanly with system fontScale.
        val basePillWidth = if (isCompact) 42.dp else 56.dp
        val scaledPillWidth = (valueFontSize.value * safeFontScale * 1.45f + 12f).dp
        val pillWidthModifier =
          when {
            customPillWidth != null -> Modifier.width(customPillWidth)
            else -> Modifier.width(maxOf(basePillWidth, scaledPillWidth))
          }
        val basePillHeight = if (isCompact) 25.dp else 28.dp
        val scaledPillHeight = (valueFontSize.value * safeFontScale + 8f).dp
        val pillHeight = customPillHeight ?: maxOf(basePillHeight, scaledPillHeight)
        Surface(
          shape = RoundedCornerShape(99.dp),
          color = MaterialTheme.colorScheme.primaryContainer,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
          modifier =
            pillWidthModifier.height(pillHeight).graphicsLayer {
              scaleX = pillScale
              scaleY = pillScale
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
