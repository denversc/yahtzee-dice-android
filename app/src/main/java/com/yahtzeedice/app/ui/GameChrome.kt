package com.yahtzeedice.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.StartOffsetType
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.input.pointer.PointerInputEventHandler
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.invalidateSemantics
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.dice.DiceTrayLayoutDefaults
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme

/**
 * Click/long-click modifier backed by [detectTapGestures] and Material ripple without invoking
 * Android's unconditional `clickable` sound effect, so gameplay click sounds remain strictly gated
 * by `soundSettings`.
 *
 * Uses a persistent [Modifier.Node] so toggling [enabled] never restarts pointer input (preserving
 * in-flight long-press help gestures) and always balances [PressInteraction.Press] with
 * [PressInteraction.Release] or [PressInteraction.Cancel].
 */
internal fun Modifier.soundGatedClickable(
  enabled: Boolean,
  role: Role? = null,
  mergeDescendants: Boolean = false,
  contentDescription: String? = null,
  onClickLabel: String? = null,
  onLongClickLabel: String? = null,
  onClick: () -> Unit,
  onLongClick: (() -> Unit)? = null,
): Modifier =
  this then
    SoundGatedClickableElement(
      enabled = enabled,
      role = role,
      mergeDescendants = mergeDescendants,
      contentDescription = contentDescription,
      onClickLabel = onClickLabel,
      onLongClickLabel = onLongClickLabel,
      onClick = onClick,
      onLongClick = onLongClick,
    )

private data class SoundGatedClickableElement(
  val enabled: Boolean,
  val role: Role?,
  val mergeDescendants: Boolean,
  val contentDescription: String?,
  val onClickLabel: String?,
  val onLongClickLabel: String?,
  val onClick: () -> Unit,
  val onLongClick: (() -> Unit)?,
) : ModifierNodeElement<SoundGatedClickableNode>() {
  override fun create(): SoundGatedClickableNode =
    SoundGatedClickableNode(
      enabled = enabled,
      nodeRole = role,
      mergeDescendants = mergeDescendants,
      nodeContentDescription = contentDescription,
      onClickLabel = onClickLabel,
      onLongClickLabel = onLongClickLabel,
      onClickAction = onClick,
      onLongClickAction = onLongClick,
    )

  override fun update(node: SoundGatedClickableNode) {
    node.update(
      enabled = enabled,
      role = role,
      mergeDescendants = mergeDescendants,
      contentDescription = contentDescription,
      onClickLabel = onClickLabel,
      onLongClickLabel = onLongClickLabel,
      onClick = onClick,
      onLongClick = onLongClick,
    )
  }

  override fun InspectorInfo.inspectableProperties() {
    name = "soundGatedClickable"
    properties["enabled"] = enabled
    properties["role"] = role
    properties["mergeDescendants"] = mergeDescendants
    properties["contentDescription"] = contentDescription
    properties["onClickLabel"] = onClickLabel
    properties["onLongClickLabel"] = onLongClickLabel
    properties["onClick"] = onClick
    properties["onLongClick"] = onLongClick
  }
}

private class SoundGatedClickableNode(
  private var enabled: Boolean,
  private var nodeRole: Role?,
  private var mergeDescendants: Boolean,
  private var nodeContentDescription: String?,
  private var onClickLabel: String?,
  private var onLongClickLabel: String?,
  private var onClickAction: () -> Unit,
  private var onLongClickAction: (() -> Unit)?,
) : DelegatingNode(), SemanticsModifierNode {
  private val interactionSource = MutableInteractionSource()
  private var activePress: PressInteraction.Press? = null
  private var hasLongClick: Boolean = onLongClickAction != null

  init {
    delegate(ripple().create(interactionSource))
  }

  private val pointerInputNode =
    delegate(
      SuspendingPointerInputModifierNode(
        PointerInputEventHandler {
          if (!enabled && !hasLongClick) return@PointerInputEventHandler
          val longPressHandler: ((Offset) -> Unit)? =
            if (hasLongClick) {
              { onLongClickAction?.invoke() }
            } else {
              null
            }
          detectTapGestures(
            onPress = { offset ->
              if (!enabled) return@detectTapGestures
              val press = PressInteraction.Press(offset)
              interactionSource.emit(press)
              activePress = press
              var released = false
              try {
                released = tryAwaitRelease()
              } finally {
                if (activePress === press) {
                  activePress = null
                  interactionSource.tryEmit(
                    if (released) {
                      PressInteraction.Release(press)
                    } else {
                      PressInteraction.Cancel(press)
                    },
                  )
                }
              }
            },
            onTap = { if (enabled) onClickAction() },
            onLongPress = longPressHandler,
          )
        },
      ),
    )

  override val shouldMergeDescendantSemantics: Boolean
    get() = mergeDescendants

  override fun onDetach() {
    disposeActivePress()
  }

  fun update(
    enabled: Boolean,
    role: Role?,
    mergeDescendants: Boolean,
    contentDescription: String?,
    onClickLabel: String?,
    onLongClickLabel: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
  ) {
    val nowHasLongClick = onLongClick != null
    val wasPointerActive = this.enabled || this.hasLongClick
    val nowPointerActive = enabled || nowHasLongClick
    val longClickPresenceChanged = this.hasLongClick != nowHasLongClick
    val semanticsChanged =
      this.enabled != enabled ||
        this.nodeRole != role ||
        this.mergeDescendants != mergeDescendants ||
        this.nodeContentDescription != contentDescription ||
        this.onClickLabel != onClickLabel ||
        this.onLongClickLabel != onLongClickLabel ||
        longClickPresenceChanged

    if (this.enabled && !enabled) {
      disposeActivePress()
    }

    this.enabled = enabled
    this.nodeRole = role
    this.mergeDescendants = mergeDescendants
    this.nodeContentDescription = contentDescription
    this.onClickLabel = onClickLabel
    this.onLongClickLabel = onLongClickLabel
    this.onClickAction = onClick
    this.onLongClickAction = onLongClick
    this.hasLongClick = nowHasLongClick

    if (longClickPresenceChanged || wasPointerActive != nowPointerActive) {
      pointerInputNode.resetPointerInputHandler()
    }
    if (semanticsChanged) {
      invalidateSemantics()
    }
  }

  private fun disposeActivePress() {
    val press = activePress ?: return
    activePress = null
    interactionSource.tryEmit(PressInteraction.Cancel(press))
  }

  override fun SemanticsPropertyReceiver.applySemantics() {
    nodeRole?.let { role = it }
    nodeContentDescription?.let { contentDescription = it }
    if (enabled) {
      onClick(label = onClickLabel) {
        onClickAction()
        true
      }
    } else if (onLongClickAction == null) {
      disabled()
    }
    if (onLongClickAction != null) {
      onLongClick(label = onLongClickLabel) {
        onLongClickAction?.invoke()
        true
      }
    }
  }
}

@Composable
internal fun GameTopBar(
  game: YahtzeeGameState,
  onUndo: () -> Unit,
  onNewGameClick: () -> Unit,
  onHelpClick: () -> Unit,
  onSettingsClick: () -> Unit,
) {
  val titleText = gameTopBarTitle(game)
  val showBotTitle =
    !(game.phase == GamePhase.GAME_OVER && game.players.size > 1) && game.isCurrentPlayerBot
  var menuExpanded by remember { mutableStateOf(false) }

  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
      Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
  ) {
    if (showBotTitle) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.weight(1f),
      ) {
        Icon(
          imageVector = Icons.Rounded.SmartToy,
          contentDescription = "Bot player",
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = titleText,
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        game.currentPlayer?.botIntelligence?.let { tier ->
          Spacer(modifier = Modifier.width(8.dp))
          Surface(
            shape = RoundedCornerShape(99.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
          ) {
            Text(
              text = tier.displayName,
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              maxLines = 1,
              softWrap = false,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            )
          }
        }
      }
    } else {
      Text(
        text = titleText,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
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
          text = { Text(stringResource(R.string.settings_title)) },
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
        .soundGatedClickable(
          enabled = enabled,
          role = Role.Button,
          mergeDescendants = true,
          onClick = onClick,
        )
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
internal fun RollButton(
  label: String,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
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
  val shape = RoundedCornerShape(DiceTrayLayoutDefaults.RollButtonCornerRadius)

  // Use soundGatedClickable so click sound is gated strictly by soundSettings.rollDice.
  Surface(
    shape = shape,
    color = containerColor,
    contentColor = contentColor,
    modifier =
      modifier
        .heightIn(min = DiceTrayLayoutDefaults.RollButtonMinHeight)
        .clip(shape)
        .soundGatedClickable(
          enabled = enabled,
          role = Role.Button,
          mergeDescendants = true,
          onClick = onClick,
        ),
  ) {
    Row(
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        Modifier.fillMaxWidth()
          .padding(
            horizontal = 16.dp,
            vertical = DiceTrayLayoutDefaults.RollButtonVerticalPadding,
          ),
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
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

private const val BORDER_TRACE_ORBIT_DURATION_MS = 5_000
private const val BOT_HANDOFF_SWEEP_DURATION_MS = 1_000
private const val BOT_COLOR_TRANSITION_DURATION_MS = 450
private const val SURFACE_SWEEP_SLANT_RAD = 20.0 * Math.PI / 180.0
private val SURFACE_SWEEP_COS = kotlin.math.cos(SURFACE_SWEEP_SLANT_RAD).toFloat()
private val SURFACE_SWEEP_SIN = kotlin.math.sin(SURFACE_SWEEP_SLANT_RAD).toFloat()
private val SURFACE_SWEEP_TAN = SURFACE_SWEEP_SIN / SURFACE_SWEEP_COS
private val BotHandoffSweepEasing = CubicBezierEasing(0.30f, 0f, 0.70f, 1f)

/** Computes the fast-forward start offset in ms to resume the border trace at [initialProgress]. */
internal fun borderTraceStartOffsetMs(
  initialProgress: Float,
  durationMs: Int = BORDER_TRACE_ORBIT_DURATION_MS,
): Int {
  if (durationMs <= 0) return 0
  val normalized = ((initialProgress % 1f) + 1f) % 1f
  return (normalized * durationMs).toInt().coerceIn(0, durationMs - 1)
}

/**
 * Computes the angled linear-gradient endpoints for a one-time left-to-right surface sheen across a
 * `[width] x [height]` card so the entire band starts completely off the left edge at `progress =
 * 0f` and exits completely past the right edge at `progress = 1f`.
 */
internal fun surfaceSweepGradientEndpoints(
  width: Float,
  height: Float,
  progress: Float,
): Pair<Offset, Offset> {
  val halfWidth = maxOf(width * 0.26f, height * 1.35f)
  val margin = (halfWidth / SURFACE_SWEEP_COS) + (height * 0.5f) * SURFACE_SWEEP_TAN
  val centerX = -margin + (width + 2f * margin) * progress
  val centerY = height * 0.5f
  val dx = halfWidth * SURFACE_SWEEP_COS
  val dy = halfWidth * SURFACE_SWEEP_SIN
  return Offset(centerX - dx, centerY - dy) to Offset(centerX + dx, centerY + dy)
}

/** Raised-cosine (`sin²`) color stops for a smooth, edge-free [BotStatusCard] handoff sheen. */
internal fun surfaceSweepColorStops(
  color: Color,
  peakAlpha: Float,
): Array<Pair<Float, Color>> =
  Array(9) { index ->
    val t = index / 8f
    val weight =
      if (index == 0 || index == 8) {
        0f
      } else {
        val sinVal = kotlin.math.sin(Math.PI * t)
        (sinVal * sinVal).toFloat()
      }
    t to color.copy(alpha = (peakAlpha * weight).coerceIn(0f, 1f))
  }

@Composable
internal fun BotStatusCard(
  label: String,
  borderTraceEnabled: Boolean,
  modifier: Modifier = Modifier,
  accentColor: Color = MaterialTheme.colorScheme.primary,
  scoreEventSequence: Int = 0,
  initialBorderTraceProgress: Float = 0f,
  onSaveBorderTraceProgress: (Float) -> Unit = {},
) {
  val shape = RoundedCornerShape(DiceTrayLayoutDefaults.RollButtonCornerRadius)
  val isDark = LocalIsDarkTheme.current
  val latestOnSaveProgress by rememberUpdatedState(onSaveBorderTraceProgress)
  val latestSweepEnabled by rememberUpdatedState(borderTraceEnabled)

  // Smoothly crossfade BorderTrace and the SmartToy icon across consecutive bot handoffs while
  // SurfaceSweep washes across immediately in the incoming bot's target color.
  val animatedAccentColorState =
    if (borderTraceEnabled) {
      animateColorAsState(
        targetValue = accentColor,
        animationSpec =
          tween(durationMillis = BOT_COLOR_TRANSITION_DURATION_MS, easing = FastOutSlowInEasing),
        label = "bot_accent_color",
      )
    } else {
      null
    }

  // One-time left-to-right interior sheen when a bot finishes scoring and hands off directly to
  // another bot (never fires on fresh mount from a human turn, rotation, or app resume).
  var lastSweepScoreSeq by remember { mutableIntStateOf(scoreEventSequence) }
  val sweepProgress = remember { Animatable(0f) }
  LaunchedEffect(scoreEventSequence) {
    if (scoreEventSequence > lastSweepScoreSeq) {
      lastSweepScoreSeq = scoreEventSequence
      if (latestSweepEnabled) {
        sweepProgress.snapTo(0f)
        sweepProgress.animateTo(
          targetValue = 1f,
          animationSpec =
            tween(durationMillis = BOT_HANDOFF_SWEEP_DURATION_MS, easing = BotHandoffSweepEasing),
        )
      }
    } else {
      lastSweepScoreSeq = scoreEventSequence
    }
  }
  val sweepStops =
    remember(accentColor, isDark) {
      surfaceSweepColorStops(color = accentColor, peakAlpha = if (isDark) 0.22f else 0.18f)
    }

  val traceProgressState =
    if (borderTraceEnabled) {
      val startOffsetMs = remember { borderTraceStartOffsetMs(initialBorderTraceProgress) }
      val infiniteTransition = rememberInfiniteTransition(label = "bot_border_trace")
      infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec =
          infiniteRepeatable(
            animation =
              tween(durationMillis = BORDER_TRACE_ORBIT_DURATION_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
            initialStartOffset = StartOffset(startOffsetMs, StartOffsetType.FastForward),
          ),
        label = "bot_border_trace_progress",
      )
    } else {
      null
    }

  if (traceProgressState != null) {
    DisposableEffect(traceProgressState) {
      onDispose { latestOnSaveProgress(traceProgressState.value) }
    }
  }

  val borderTraceModifier =
    if (traceProgressState != null) {
      val shaderController = remember { BotBorderTraceShaderController() }
      val shaderBrush = remember(shaderController) { ShaderBrush(shaderController.shader) }
      Modifier.drawWithContent {
        drawContent()
        if (size.width > 0f && size.height > 0f) {
          val bleedPx = 5.dp.toPx()
          shaderController.update(
            widthPx = size.width,
            heightPx = size.height,
            cornerRadiusPx = DiceTrayLayoutDefaults.RollButtonCornerRadius.toPx(),
            insetPx = 0.5.dp.toPx(),
            density = density,
            progress = traceProgressState.value,
            isDark = isDark,
            color = animatedAccentColorState?.value ?: accentColor,
          )
          drawRect(
            brush = shaderBrush,
            topLeft = Offset(-bleedPx, -bleedPx),
            size = Size(size.width + bleedPx * 2f, size.height + bleedPx * 2f),
          )
        }
      }
    } else {
      Modifier
    }

  // Matches RollButton's exact box height so dice tray and scorecard rows never shift on bot turns.
  Surface(
    shape = shape,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor = MaterialTheme.colorScheme.onSurface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier =
      modifier.heightIn(min = DiceTrayLayoutDefaults.RollButtonMinHeight).then(borderTraceModifier),
  ) {
    Row(
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        Modifier.fillMaxWidth()
          .drawBehind {
            val progress = sweepProgress.value
            if (
              latestSweepEnabled &&
                progress > 0f &&
                progress < 1f &&
                size.width > 0f &&
                size.height > 0f
            ) {
              val (start, end) =
                surfaceSweepGradientEndpoints(
                  width = size.width,
                  height = size.height,
                  progress = progress,
                )
              drawRect(
                brush = Brush.linearGradient(*sweepStops, start = start, end = end),
              )
            }
          }
          .padding(
            horizontal = 16.dp,
            vertical = DiceTrayLayoutDefaults.RollButtonVerticalPadding,
          ),
    ) {
      Icon(
        imageVector = Icons.Rounded.SmartToy,
        contentDescription = null,
        tint = animatedAccentColorState?.value ?: accentColor,
        modifier = Modifier.size(20.dp),
      )
      Spacer(modifier = Modifier.width(8.dp))
      AnimatedContent(
        targetState = label,
        transitionSpec = {
          fadeIn(animationSpec = tween(durationMillis = 160)) togetherWith
            fadeOut(animationSpec = tween(durationMillis = 100))
        },
        contentAlignment = Alignment.Center,
        label = "bot_status_text",
      ) { statusText ->
        Text(
          text = statusText,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
internal fun GameOverBanner(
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
      if (shouldStackGameOverBanner(maxWidthDp = maxWidth.value, fontScale = fontScale)) {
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
            GameOverTrophyIcon(size = 28.dp)
            Spacer(modifier = Modifier.width(10.dp))
            GameOverTitleText()
          }
          PlayAgainButton(onPlayAgain = onPlayAgain, modifier = Modifier.fillMaxWidth())
        }
      } else {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth(),
        ) {
          GameOverTrophyIcon(size = 32.dp)
          Spacer(modifier = Modifier.width(12.dp))
          GameOverTitleText(modifier = Modifier.weight(1f))
          Spacer(modifier = Modifier.width(12.dp))
          PlayAgainButton(onPlayAgain = onPlayAgain)
        }
      }
    }
  }
}

@Composable
private fun GameOverTrophyIcon(size: Dp) {
  Icon(
    imageVector = Icons.Filled.EmojiEvents,
    contentDescription = null,
    tint = MaterialTheme.colorScheme.primary,
    modifier = Modifier.size(size),
  )
}

@Composable
private fun GameOverTitleText(modifier: Modifier = Modifier) {
  Text(
    text = "Game Complete!",
    style = MaterialTheme.typography.titleMedium,
    fontWeight = FontWeight.Bold,
    maxLines = 1,
    softWrap = false,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier,
  )
}

@Composable
private fun PlayAgainButton(
  onPlayAgain: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Button(
    onClick = onPlayAgain,
    shape = RoundedCornerShape(10.dp),
    modifier = modifier,
  ) {
    Text("Play Again", maxLines = 1, softWrap = false)
  }
}

@Composable
internal fun BottomActionSlotSpacer(modifier: Modifier = Modifier) {
  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .clearAndSetSemantics {}
        .padding(horizontal = DiceTrayLayoutDefaults.ScreenHorizontalPadding),
  ) {
    // Matches DiceTrayCard vertical geometry without spinning up the AGSL shader.
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier =
        Modifier.fillMaxWidth()
          .padding(
            start = DiceTrayLayoutDefaults.TrayHorizontalPadding,
            end = DiceTrayLayoutDefaults.TrayHorizontalPadding,
            top = DiceTrayLayoutDefaults.TrayTopPadding,
            bottom = DiceTrayLayoutDefaults.TrayBottomPadding,
          ),
    ) {
      Text(
        text = "Roll 1 of ${YahtzeeRules.MAX_ROLLS_PER_TURN}",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier.alpha(0f),
      )
      Spacer(modifier = Modifier.height(DiceTrayLayoutDefaults.HeaderDiceGap))
      Row(
        horizontalArrangement = Arrangement.spacedBy(DiceTrayLayoutDefaults.DiceSpacing),
        modifier = Modifier.fillMaxWidth(),
      ) {
        repeat(YahtzeeRules.DICE_COUNT) {
          Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
        }
      }
    }
    Spacer(modifier = Modifier.height(DiceTrayLayoutDefaults.TrayBottomGap))
    // Mirrors RollButton's text-measured height so scorecard rows never resize at large fontScale.
    Box(
      contentAlignment = Alignment.Center,
      modifier =
        Modifier.fillMaxWidth()
          .heightIn(min = DiceTrayLayoutDefaults.RollButtonMinHeight)
          .padding(vertical = DiceTrayLayoutDefaults.RollButtonVerticalPadding),
    ) {
      Text(
        text = "Roll Again",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.alpha(0f),
      )
    }
    Spacer(modifier = Modifier.height(DiceTrayLayoutDefaults.RollButtonBottomPadding))
  }
}
