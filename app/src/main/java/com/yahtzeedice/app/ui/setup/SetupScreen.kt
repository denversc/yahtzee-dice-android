package com.yahtzeedice.app.ui.setup

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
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
  onAddHuman: () -> Unit,
  onAddBot: (BotIntelligence) -> Unit,
  onReplaceWithProfile: (Int, PlayerProfileRecord) -> Boolean,
  onCreateAndReplaceWithProfile:
    (Int, String, Int?, (Result<PlayerProfileRecord>, Int?) -> Unit) -> Unit,
  onRemovePlayer: (Int) -> Unit,
  onStartGame: () -> Unit,
  onCancel: () -> Unit,
  onSettingsClick: () -> Unit,
) {
  BackHandler(enabled = canCancel, onBack = onCancel)
  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  val profileCreateFailedMessage = stringResource(R.string.setup_profile_create_failed)
  val profileCreatedNotAppliedMessage = stringResource(R.string.setup_profile_created_not_applied)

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
        onAddHuman = onAddHuman,
        onAddBot = onAddBot,
        onReplaceWithProfile = onReplaceWithProfile,
        onCreateAndReplaceWithProfile = onCreateAndReplaceWithProfile,
        onShowMessage = { message -> scope.launch { snackbarHostState.showSnackbar(message) } },
        profileCreateFailedMessage = profileCreateFailedMessage,
        profileCreatedNotAppliedMessage = profileCreatedNotAppliedMessage,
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

    SnackbarHost(
      hostState = snackbarHostState,
      modifier =
        Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 12.dp),
    )
  }
}

private const val DRAG_SWAP_THRESHOLD_FRACTION = 0.65f

private data class PulseRequest(
  val index: Int,
  val token: Int,
)

@OptIn(ExperimentalFoundationApi::class)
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
  onAddHuman: () -> Unit,
  onAddBot: (BotIntelligence) -> Unit,
  onReplaceWithProfile: (Int, PlayerProfileRecord) -> Boolean,
  onCreateAndReplaceWithProfile:
    (Int, String, Int?, (Result<PlayerProfileRecord>, Int?) -> Unit) -> Unit,
  onShowMessage: (String) -> Unit,
  profileCreateFailedMessage: String,
  profileCreatedNotAppliedMessage: String,
  onRemovePlayer: (Int) -> Unit,
) {
  val focusManager = LocalFocusManager.current
  val density = LocalDensity.current
  val fontScale = density.fontScale
  val haptics = LocalHapticFeedback.current
  val rowGapPx = with(density) { 2.dp.toPx() }
  val focusRequesters = remember(players.size) { List(players.size) { FocusRequester() } }
  val bringIntoViewRequesters =
    remember(players.size) { List(players.size) { BringIntoViewRequester() } }
  var showAddBotDialog by rememberSaveable { mutableStateOf(false) }
  var editingBotIndex by rememberSaveable { mutableStateOf<Int?>(null) }
  var profilePickerTargetIndex by rememberSaveable { mutableStateOf<Int?>(null) }
  var createProfileTargetIndex by rememberSaveable { mutableStateOf<Int?>(null) }
  var createProfileInitialName by rememberSaveable { mutableStateOf("") }
  var createProfileInitialColorIndex by rememberSaveable { mutableIntStateOf(0) }
  var pulseRequest by remember { mutableStateOf<PulseRequest?>(null) }
  var pulseToken by remember { mutableIntStateOf(0) }
  var draggingIndex by remember { mutableStateOf<Int?>(null) }
  var dragOffsetY by remember { mutableFloatStateOf(0f) }
  val rowHeightsPx = remember { mutableStateMapOf<Int, Int>() }
  val neighborOffsets = remember { mutableStateMapOf<Int, Animatable<Float, *>>() }
  val scope = rememberCoroutineScope()
  val isDark = LocalIsDarkTheme.current
  val palettes = rememberPlayerPalettes()
  val dragCardColor =
    if (isDark) {
      MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
      MaterialTheme.colorScheme.surfaceContainerLowest
    }
  val rowShape = RoundedCornerShape(10.dp)
  val dragCardShape = RoundedCornerShape(12.dp)
  val latestPlayers by rememberUpdatedState(players)
  val latestOnMovePlayer by rememberUpdatedState(onMovePlayer)

  fun triggerPulse(index: Int) {
    pulseToken += 1
    pulseRequest = PulseRequest(index = index, token = pulseToken)
  }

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
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 6.dp),
        ) {
          Text(
            text =
              "${stringResource(R.string.setup_players_heading)} (${players.size}/${YahtzeeRules.MAX_PLAYERS})",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          AnimatedVisibility(
            visible = players.size > 1,
            enter = fadeIn(),
            exit = fadeOut(),
          ) {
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
                  imageVector =
                    if (orderRandomized) Icons.Rounded.Check else Icons.Rounded.SwapHoriz,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
              },
            )
          }
        }

        if (players.isEmpty()) {
          Text(
            text = stringResource(R.string.setup_empty_players_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          val lastEditableHumanIndex = players.indexOfLast { !it.isBot && it.profileId == null }
          val canReorder = players.size > 1 && !orderRandomized
          players.forEachIndexed { index, player ->
            val nextEditableHumanIndex =
              (index + 1..players.lastIndex).firstOrNull {
                !players[it].isBot && players[it].profileId == null
              }
            val isDragging = draggingIndex == index
            val glowAlpha = remember { Animatable(0f) }
            val activePulseToken = pulseRequest?.takeIf { it.index == index }?.token
            val accentColor =
              palettes[Math.floorMod(player.colorIndex, SetupPlayers.COLOR_SLOT_COUNT)].accent

            LaunchedEffect(activePulseToken) {
              if (activePulseToken != null) {
                glowAlpha.snapTo(0f)
                bringIntoViewRequesters[index].bringIntoView()
                glowAlpha.animateTo(
                  targetValue = 1f,
                  animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                )
                glowAlpha.animateTo(
                  targetValue = 0f,
                  animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                )
              } else {
                glowAlpha.snapTo(0f)
              }
            }

            val dragHandleModifier =
              if (canReorder) {
                Modifier.pointerInput(index) {
                  awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    focusManager.clearFocus()
                    pulseRequest = null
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
            val pulseScale = 1f + glowAlpha.value * 0.012f
            Box(
              modifier =
                Modifier.fillMaxWidth()
                  .bringIntoViewRequester(bringIntoViewRequesters[index])
                  .zIndex(if (isDragging) 1f else 0f)
                  .onSizeChanged { rowHeightsPx[index] = it.height }
                  .graphicsLayer {
                    translationY = rowTranslationY
                    val scale = if (isDragging) 1.02f else pulseScale
                    scaleX = scale
                    scaleY = scale
                    shape = dragCardShape
                    shadowElevation = if (isDragging) 14f else 0f
                  }
                  .background(
                    color =
                      when {
                        isDragging -> dragCardColor
                        glowAlpha.value > 0f -> accentColor.copy(alpha = glowAlpha.value * 0.16f)
                        else -> Color.Transparent
                      },
                    shape = if (isDragging) dragCardShape else rowShape,
                  )
                  .then(
                    if (!isDragging && glowAlpha.value > 0f) {
                      Modifier.border(
                        width = 1.5.dp,
                        color = accentColor.copy(alpha = glowAlpha.value * 0.85f),
                        shape = rowShape,
                      )
                    } else {
                      Modifier
                    },
                  )
                  .padding(vertical = 4.dp),
            ) {
              PlayerSetupRow(
                index = index,
                isLast = index == lastEditableHumanIndex,
                player = player,
                canReorder = canReorder,
                isDragging = isDragging,
                dragHandleModifier = dragHandleModifier,
                stackControlsBelow = stackCompact,
                focusRequester = focusRequesters[index],
                onNextFocus = {
                  nextEditableHumanIndex?.let { focusRequesters[it].requestFocus() }
                },
                onDoneFocus = { focusManager.clearFocus() },
                onNameChange = { onNameChange(index, it) },
                onBotClick = {
                  focusManager.clearFocus()
                  editingBotIndex = index
                },
                onSwitchToProfile = {
                  focusManager.clearFocus()
                  profilePickerTargetIndex = index
                },
                onColorChange = { onColorChange(index, it) },
                onRemove = {
                  draggingIndex = null
                  dragOffsetY = 0f
                  pulseRequest = null
                  editingBotIndex = null
                  profilePickerTargetIndex = null
                  createProfileTargetIndex = null
                  onRemovePlayer(index)
                },
              )
            }
          }
        }

        if (SetupPlayers.canAdd(players)) {
          Spacer(modifier = Modifier.height(6.dp))
          Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            AddPlayerButton(
              label = stringResource(R.string.setup_add_human),
              icon = Icons.Rounded.PersonAdd,
              onClick = {
                focusManager.clearFocus()
                val newIndex = players.size
                onAddHuman()
                triggerPulse(newIndex)
              },
              modifier = Modifier.weight(1f),
            )
            AddPlayerButton(
              label = stringResource(R.string.setup_add_bot),
              icon = Icons.Rounded.SmartToy,
              onClick = {
                focusManager.clearFocus()
                if (defaultBotIntelligence != null) {
                  val newIndex = players.size
                  onAddBot(defaultBotIntelligence)
                  triggerPulse(newIndex)
                } else {
                  showAddBotDialog = true
                }
              },
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }
  }

  if (showAddBotDialog) {
    BotDifficultyDialog(
      onSelect = { tier ->
        showAddBotDialog = false
        val newIndex = players.size
        onAddBot(tier)
        triggerPulse(newIndex)
      },
      onDismiss = { showAddBotDialog = false },
    )
  }

  val activeBotIndex = editingBotIndex
  val activeBot = activeBotIndex?.let { players.getOrNull(it) }
  val activeBotTier = activeBot?.botIntelligence
  if (activeBotIndex != null && activeBot != null && activeBotTier != null) {
    BotDifficultyDialog(
      selectedTier = activeBotTier,
      selectedColorIndex = activeBot.colorIndex,
      onSelect = { tier ->
        editingBotIndex = null
        onBotIntelligenceChange(activeBotIndex, tier)
      },
      onDismiss = { editingBotIndex = null },
    )
  }

  val activeProfileTargetIndex = profilePickerTargetIndex
  val activeProfileTarget = activeProfileTargetIndex?.let { players.getOrNull(it) }
  if (activeProfileTargetIndex != null && activeProfileTarget != null) {
    ProfilePickerDialog(
      players = players,
      activeProfiles = activeProfiles,
      onSelectProfile = { profile ->
        profilePickerTargetIndex = null
        if (onReplaceWithProfile(activeProfileTargetIndex, profile)) {
          triggerPulse(activeProfileTargetIndex)
        }
      },
      onCreateNewClick = {
        profilePickerTargetIndex = null
        val prefillName =
          if (
            activeProfileTarget.name.isBlank() ||
              SetupPlayers.isDefaultHumanName(activeProfileTarget.name)
          ) {
            ""
          } else {
            activeProfileTarget.name.trim()
          }
        createProfileTargetIndex = activeProfileTargetIndex
        createProfileInitialName = prefillName
        createProfileInitialColorIndex = activeProfileTarget.colorIndex
      },
      onDismiss = { profilePickerTargetIndex = null },
    )
  }

  val activeCreateTargetIndex = createProfileTargetIndex
  if (activeCreateTargetIndex != null) {
    CreateProfileDialog(
      initialName = createProfileInitialName,
      initialColorIndex = createProfileInitialColorIndex,
      onCreate = { name, colorIndex ->
        createProfileTargetIndex = null
        onCreateAndReplaceWithProfile(activeCreateTargetIndex, name, colorIndex) {
          result,
          replacedIndex ->
          when {
            result.isFailure -> onShowMessage(profileCreateFailedMessage)
            replacedIndex != null -> triggerPulse(replacedIndex)
            else -> onShowMessage(profileCreatedNotAppliedMessage)
          }
        }
      },
      onDismiss = { createProfileTargetIndex = null },
    )
  }
}
