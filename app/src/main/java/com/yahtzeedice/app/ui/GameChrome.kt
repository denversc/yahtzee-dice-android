package com.yahtzeedice.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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

private const val BORDER_TRACE_ORBIT_DURATION_MS = 10_000
private const val BORDER_TRACE_COMET_FRACTION = 0.25f
private const val BORDER_TRACE_SLICE_COUNT = 20
private const val BORDER_TRACE_PEAK_POSITION = 0.85f
private const val BORDER_TRACE_PEAK_ALPHA = 0.90f
private const val BORDER_TRACE_HALO_ALPHA = 0.22f

/** Smooth tapered intensity envelope in `[0, 1]` along the comet from tail (`0`) to nose (`1`). */
internal fun borderTraceEnvelope(u: Float): Float {
  val clamped = u.coerceIn(0f, 1f)
  return if (clamped <= BORDER_TRACE_PEAK_POSITION) {
    val t = clamped / BORDER_TRACE_PEAK_POSITION
    t * t
  } else {
    val t = (clamped - BORDER_TRACE_PEAK_POSITION) / (1f - BORDER_TRACE_PEAK_POSITION)
    1f - t * t
  }
}

private fun DrawScope.drawWrappedPathSegment(
  pathMeasure: PathMeasure,
  segmentPath: Path,
  totalLength: Float,
  rawStart: Float,
  segmentLength: Float,
  color: Color,
  stroke: Stroke,
) {
  if (totalLength <= 0f || segmentLength <= 0f) return
  val start = ((rawStart % totalLength) + totalLength) % totalLength
  val end = start + segmentLength
  if (end <= totalLength) {
    segmentPath.reset()
    pathMeasure.getSegment(start, end, segmentPath, startWithMoveTo = true)
    drawPath(path = segmentPath, color = color, style = stroke)
  } else {
    segmentPath.reset()
    pathMeasure.getSegment(start, totalLength, segmentPath, startWithMoveTo = true)
    drawPath(path = segmentPath, color = color, style = stroke)

    val wrappedEnd = (end - totalLength).coerceAtMost(totalLength)
    if (wrappedEnd > 0f) {
      segmentPath.reset()
      pathMeasure.getSegment(0f, wrappedEnd, segmentPath, startWithMoveTo = true)
      drawPath(path = segmentPath, color = color, style = stroke)
    }
  }
}

@Composable
internal fun BotStatusCard(
  label: String,
  borderTraceEnabled: Boolean,
  modifier: Modifier = Modifier,
) {
  val shape = RoundedCornerShape(DiceTrayLayoutDefaults.RollButtonCornerRadius)
  val primaryColor = MaterialTheme.colorScheme.primary
  val traceProgressState =
    if (borderTraceEnabled) {
      val infiniteTransition = rememberInfiniteTransition(label = "bot_border_trace")
      infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec =
          infiniteRepeatable(
            animation =
              tween(durationMillis = BORDER_TRACE_ORBIT_DURATION_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
          ),
        label = "bot_border_trace_progress",
      )
    } else {
      null
    }

  val borderTraceModifier =
    if (traceProgressState != null) {
      Modifier.drawWithCache {
        val maxStrokePx = 1.75.dp.toPx()
        val minStrokePx = 1.05.dp.toPx()
        val haloStrokePx = 3.5.dp.toPx()
        val inset = maxStrokePx / 2f
        val cornerPx =
          (DiceTrayLayoutDefaults.RollButtonCornerRadius.toPx() - inset).coerceAtLeast(0f)
        val perimeterPath =
          Path().apply {
            addRoundRect(
              RoundRect(
                left = inset,
                top = inset,
                right = (size.width - inset).coerceAtLeast(inset),
                bottom = (size.height - inset).coerceAtLeast(inset),
                cornerRadius = CornerRadius(cornerPx, cornerPx),
              ),
            )
          }
        val pathMeasure = PathMeasure().apply { setPath(perimeterPath, forceClosed = true) }
        val totalLength = pathMeasure.length
        val segmentPath = Path()
        val haloStroke = Stroke(width = haloStrokePx, cap = StrokeCap.Round)
        val coreStrokes =
          List(BORDER_TRACE_SLICE_COUNT) { idx ->
            val u = (idx + 0.5f) / BORDER_TRACE_SLICE_COUNT
            val env = borderTraceEnvelope(u)
            Stroke(
              width = minStrokePx + (maxStrokePx - minStrokePx) * env,
              cap = StrokeCap.Round,
            )
          }

        onDrawWithContent {
          drawContent()
          if (totalLength > 0f) {
            val cometLength = totalLength * BORDER_TRACE_COMET_FRACTION
            val sliceLength = cometLength / BORDER_TRACE_SLICE_COUNT
            val headDistance = traceProgressState.value * totalLength
            val tailDistance = headDistance - cometLength
            for (i in 0 until BORDER_TRACE_SLICE_COUNT) {
              val u = (i + 0.5f) / BORDER_TRACE_SLICE_COUNT
              val env = borderTraceEnvelope(u)
              if (env <= 0.005f) continue
              val segStart = tailDistance + i * sliceLength
              // Overlap slightly (+0.75px) so consecutive round-capped slices blend seamlessly.
              val drawLen = sliceLength + 0.75f
              drawWrappedPathSegment(
                pathMeasure = pathMeasure,
                segmentPath = segmentPath,
                totalLength = totalLength,
                rawStart = segStart,
                segmentLength = drawLen,
                color = primaryColor.copy(alpha = env * BORDER_TRACE_HALO_ALPHA),
                stroke = haloStroke,
              )
              drawWrappedPathSegment(
                pathMeasure = pathMeasure,
                segmentPath = segmentPath,
                totalLength = totalLength,
                rawStart = segStart,
                segmentLength = drawLen,
                color = primaryColor.copy(alpha = env * BORDER_TRACE_PEAK_ALPHA),
                stroke = coreStrokes[i],
              )
            }
          }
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
          .padding(
            horizontal = 16.dp,
            vertical = DiceTrayLayoutDefaults.RollButtonVerticalPadding,
          ),
    ) {
      Icon(
        imageVector = Icons.Rounded.SmartToy,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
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
