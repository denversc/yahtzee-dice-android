package com.yahtzeedice.app.ui.setup

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.yahtzeedice.app.BuildConfig
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.db.PlayerProfileRecord
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.dice.StaticDicePreviewRow
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.launch

@Composable
fun SetupScreen(
  players: List<SetupPlayer>,
  activeProfiles: List<PlayerProfileRecord>,
  orderRandomized: Boolean,
  defaultBotIntelligence: BotIntelligence?,
  canCancel: Boolean,
  onOrderRandomizedChange: (Boolean) -> Unit,
  onNameChange: (Int, String) -> Unit,
  onBotIntelligenceChange: (Int, BotIntelligence) -> Unit,
  onColorChange: (Int, Int) -> Unit,
  onMovePlayer: (Int, Int) -> Unit,
  onAddGuest: (String) -> Boolean,
  onAddProfile: (PlayerProfileRecord) -> Boolean,
  onCreateAndAddProfile: (String, Int?) -> Unit,
  onAddBot: (BotIntelligence) -> Unit,
  onRemovePlayer: (Int) -> Unit,
  onStartGame: () -> Unit,
  onCancel: () -> Unit,
  onSettingsClick: () -> Unit,
) {
  BackHandler(enabled = canCancel, onBack = onCancel)

  Box(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier =
        Modifier.fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp, vertical = 28.dp),
    ) {
      Spacer(modifier = Modifier.height(12.dp))

      StaticDicePreviewRow(
        faces = listOf(1, 2, 3, 4, 5),
        tiltsDeg = listOf(-8f, 5f, -3f, 6f, -5f),
        modifier = Modifier.fillMaxWidth(0.92f),
      )

      Spacer(modifier = Modifier.height(24.dp))

      Text(
        text = stringResource(R.string.app_name),
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
      )

      Spacer(modifier = Modifier.height(28.dp))

      PlayerSetupCard(
        players = players,
        activeProfiles = activeProfiles,
        orderRandomized = orderRandomized,
        defaultBotIntelligence = defaultBotIntelligence,
        onOrderRandomizedChange = onOrderRandomizedChange,
        onNameChange = onNameChange,
        onBotIntelligenceChange = onBotIntelligenceChange,
        onColorChange = onColorChange,
        onMovePlayer = onMovePlayer,
        onAddGuest = onAddGuest,
        onAddProfile = onAddProfile,
        onCreateAndAddProfile = onCreateAndAddProfile,
        onAddBot = onAddBot,
        onRemovePlayer = onRemovePlayer,
      )

      Spacer(modifier = Modifier.height(24.dp))

      Button(
        onClick = onStartGame,
        enabled = players.isNotEmpty(),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
      ) {
        Text(
          text = stringResource(R.string.setup_start_game),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.padding(vertical = 4.dp),
        )
      }

      if (canCancel) {
        Spacer(modifier = Modifier.height(8.dp))
        TextButton(onClick = onCancel) { Text(stringResource(R.string.setup_back_to_current_game)) }
      }

      Spacer(modifier = Modifier.height(20.dp))
      Text(
        text = stringResource(R.string.setup_version_short, BuildConfig.VERSION_NAME),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
      )
    }

    IconButton(
      onClick = onSettingsClick,
      modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
    ) {
      Icon(
        imageVector = Icons.Rounded.Settings,
        contentDescription = stringResource(R.string.settings_title),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

private const val DRAG_SWAP_THRESHOLD_FRACTION = 0.65f

@Composable
private fun PlayerSetupCard(
  players: List<SetupPlayer>,
  activeProfiles: List<PlayerProfileRecord>,
  orderRandomized: Boolean,
  defaultBotIntelligence: BotIntelligence?,
  onOrderRandomizedChange: (Boolean) -> Unit,
  onNameChange: (Int, String) -> Unit,
  onBotIntelligenceChange: (Int, BotIntelligence) -> Unit,
  onColorChange: (Int, Int) -> Unit,
  onMovePlayer: (Int, Int) -> Unit,
  onAddGuest: (String) -> Boolean,
  onAddProfile: (PlayerProfileRecord) -> Boolean,
  onCreateAndAddProfile: (String, Int?) -> Unit,
  onAddBot: (BotIntelligence) -> Unit,
  onRemovePlayer: (Int) -> Unit,
) {
  val focusManager = LocalFocusManager.current
  val density = LocalDensity.current
  val fontScale = density.fontScale
  val haptics = LocalHapticFeedback.current
  val rowGapPx = with(density) { 2.dp.toPx() }
  val focusRequesters = remember(players.size) { List(players.size) { FocusRequester() } }
  var pendingAutoFocusIndex by remember { mutableStateOf<Int?>(null) }
  var showAddPlayerSheet by remember { mutableStateOf(false) }
  var draggingIndex by remember { mutableStateOf<Int?>(null) }
  var dragOffsetY by remember { mutableFloatStateOf(0f) }
  val rowHeightsPx = remember { mutableStateMapOf<Int, Int>() }
  val neighborOffsets = remember { mutableStateMapOf<Int, Animatable<Float, *>>() }
  val scope = rememberCoroutineScope()
  val isDark = LocalIsDarkTheme.current
  val dragCardColor =
    if (isDark) {
      MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
      MaterialTheme.colorScheme.surfaceContainerLowest
    }
  val dragCardShape = RoundedCornerShape(12.dp)
  val latestPlayers by rememberUpdatedState(players)
  val latestOnMovePlayer by rememberUpdatedState(onMovePlayer)

  ElevatedCard(
    shape = RoundedCornerShape(20.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    BoxWithConstraints(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
    ) {
      val stackCompact =
        shouldStackSetupControls(maxWidthDp = maxWidth.value, fontScale = fontScale)

      Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
          modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
        ) {
          Text(
            text =
              "${stringResource(R.string.setup_players_heading)} (${players.size}/${YahtzeeRules.MAX_PLAYERS})",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          FilterChip(
            selected = orderRandomized,
            onClick = { onOrderRandomizedChange(!orderRandomized) },
            label = {
              Text(
                text = stringResource(R.string.setup_randomize_order),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
              )
            },
            leadingIcon = {
              Icon(
                imageVector = if (orderRandomized) Icons.Rounded.Check else Icons.Rounded.SwapHoriz,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
              )
            },
          )
        }

        if (players.isEmpty()) {
          Text(
            text = stringResource(R.string.setup_empty_players_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          val lastHumanIndex = players.indexOfLast { !it.isBot }
          val canReorder = players.size > 1 && !orderRandomized
          players.forEachIndexed { index, player ->
            val nextHumanIndex = (index + 1..players.lastIndex).firstOrNull { !players[it].isBot }
            val isDragging = draggingIndex == index
            val dragHandleModifier =
              if (canReorder) {
                Modifier.pointerInput(index) {
                  awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    focusManager.clearFocus()
                    draggingIndex = index
                    dragOffsetY = 0f
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    try {
                      while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val dragAmount = change.positionChange().y
                        if (dragAmount == 0f) continue
                        change.consume()
                        var currentIdx = draggingIndex ?: break
                        dragOffsetY += dragAmount
                        while (currentIdx < latestPlayers.lastIndex) {
                          val nextHeight =
                            rowHeightsPx[currentIdx + 1]?.toFloat()
                              ?: rowHeightsPx[currentIdx]?.toFloat()
                              ?: break
                          val stride = nextHeight + rowGapPx
                          if (dragOffsetY >= stride * DRAG_SWAP_THRESHOLD_FRACTION) {
                            val displacedSlot = currentIdx
                            latestOnMovePlayer(currentIdx, currentIdx + 1)
                            scope.launch {
                              val anim = neighborOffsets.getOrPut(displacedSlot) { Animatable(0f) }
                              anim.snapTo(stride)
                              anim.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                            }
                            currentIdx++
                            draggingIndex = currentIdx
                            dragOffsetY -= stride
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                          } else {
                            break
                          }
                        }
                        while (currentIdx > 0) {
                          val prevHeight =
                            rowHeightsPx[currentIdx - 1]?.toFloat()
                              ?: rowHeightsPx[currentIdx]?.toFloat()
                              ?: break
                          val stride = prevHeight + rowGapPx
                          if (dragOffsetY <= -stride * DRAG_SWAP_THRESHOLD_FRACTION) {
                            val displacedSlot = currentIdx
                            latestOnMovePlayer(currentIdx, currentIdx - 1)
                            scope.launch {
                              val anim = neighborOffsets.getOrPut(displacedSlot) { Animatable(0f) }
                              anim.snapTo(-stride)
                              anim.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                            }
                            currentIdx--
                            draggingIndex = currentIdx
                            dragOffsetY += stride
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                          } else {
                            break
                          }
                        }
                        if (currentIdx == 0 && dragOffsetY < 0f) {
                          dragOffsetY = 0f
                        } else if (currentIdx == latestPlayers.lastIndex && dragOffsetY > 0f) {
                          dragOffsetY = 0f
                        }
                      }
                    } finally {
                      draggingIndex = null
                      dragOffsetY = 0f
                    }
                  }
                }
              } else {
                Modifier
              }

            val rowTranslationY =
              if (isDragging) dragOffsetY else (neighborOffsets[index]?.value ?: 0f)
            Box(
              modifier =
                Modifier.fillMaxWidth()
                  .zIndex(if (isDragging) 1f else 0f)
                  .onSizeChanged { rowHeightsPx[index] = it.height }
                  .graphicsLayer {
                    translationY = rowTranslationY
                    val scale = if (isDragging) 1.02f else 1f
                    scaleX = scale
                    scaleY = scale
                    shape = dragCardShape
                    shadowElevation = if (isDragging) 14f else 0f
                  }
                  .background(
                    color = if (isDragging) dragCardColor else Color.Transparent,
                    shape = dragCardShape,
                  )
                  .padding(vertical = 4.dp),
            ) {
              PlayerSetupRow(
                index = index,
                isLast = index == lastHumanIndex,
                player = player,
                canReorder = canReorder,
                isDragging = isDragging,
                dragHandleModifier = dragHandleModifier,
                stackTierChipBelow = stackCompact,
                focusRequester = focusRequesters[index],
                autoFocusAndSelectAll = index == pendingAutoFocusIndex,
                onAutoFocusHandled = {
                  if (pendingAutoFocusIndex == index) {
                    pendingAutoFocusIndex = null
                  }
                },
                onNextFocus = { nextHumanIndex?.let { focusRequesters[it].requestFocus() } },
                onDoneFocus = { focusManager.clearFocus() },
                onNameChange = { onNameChange(index, it) },
                onBotIntelligenceChange = { onBotIntelligenceChange(index, it) },
                onColorChange = { onColorChange(index, it) },
                onRemove = {
                  pendingAutoFocusIndex = null
                  draggingIndex = null
                  dragOffsetY = 0f
                  onRemovePlayer(index)
                },
              )
            }
          }
        }

        if (SetupPlayers.canAdd(players)) {
          Spacer(modifier = Modifier.height(6.dp))
          AddPlayerButton(
            label = stringResource(R.string.setup_add_player),
            icon = Icons.Filled.Add,
            onClick = {
              focusManager.clearFocus()
              showAddPlayerSheet = true
            },
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    }
  }

  if (showAddPlayerSheet) {
    AddPlayerBottomSheet(
      players = players,
      activeProfiles = activeProfiles,
      defaultBotIntelligence = defaultBotIntelligence,
      onAddGuest = onAddGuest,
      onAddBot = onAddBot,
      onAddProfile = onAddProfile,
      onCreateAndAddProfile = onCreateAndAddProfile,
      onDismiss = { showAddPlayerSheet = false },
    )
  }
}
