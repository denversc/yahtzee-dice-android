package com.yahtzeedice.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import com.yahtzeedice.app.bot.BotDecisionPacing
import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.bot.BotStrategies
import com.yahtzeedice.app.bot.BotStrategyResolver
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.BotPlayByPlayEntry
import com.yahtzeedice.app.data.BotPlayByPlayRoll
import com.yahtzeedice.app.data.GamePersistence
import com.yahtzeedice.app.data.GameSession
import com.yahtzeedice.app.data.GameStateStore
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.data.db.CompletedGamePlayerRecord
import com.yahtzeedice.app.data.db.CompletedGameRecord
import com.yahtzeedice.app.data.db.MatchupSummary
import com.yahtzeedice.app.data.db.PlayerKind
import com.yahtzeedice.app.data.db.PlayerProfileRecord
import com.yahtzeedice.app.data.db.Rfc3339Timestamps
import com.yahtzeedice.app.data.db.RoomYahtzeeRepository
import com.yahtzeedice.app.data.db.YahtzeeDatabase
import com.yahtzeedice.app.data.db.YahtzeeRepository
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.bot.BotCommentaryState
import com.yahtzeedice.app.ui.bot.BotDecisionSnapshot
import com.yahtzeedice.app.ui.bot.BotIntentFormatter
import com.yahtzeedice.app.ui.bot.BotTurnRunner
import com.yahtzeedice.app.ui.bot.CuratedBotIntentFormatter
import com.yahtzeedice.app.ui.bot.InstantBotBatchResult
import com.yahtzeedice.app.ui.bot.InstantBotBatchSnapshot
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Snappy step-by-step timing intervals governing animated bot turns. */
data class BotTurnTiming(
  val turnStartDelayMs: Long = 450L,
  val postSettleDelayMs: Long = 350L,
  val postSnappedRollDelayMs: Long = 500L,
  val betweenHoldTogglesDelayMs: Long = 100L,
  val afterHoldsBeforeRollDelayMs: Long = 250L,
  val moderateSuspenseDelayMs: Long = 250L,
  val highSuspenseDelayMs: Long = 400L,
  val peakSuspenseDelayMs: Long = 600L,
  val botToBotTurnStartDelayMs: Long = 850L,
) {
  fun suspenseDelayMs(pacing: BotDecisionPacing): Long =
    when (pacing) {
      BotDecisionPacing.ROUTINE -> 0L
      BotDecisionPacing.MODERATE -> moderateSuspenseDelayMs
      BotDecisionPacing.HIGH -> highSuspenseDelayMs
      BotDecisionPacing.PEAK -> peakSuspenseDelayMs
    }
}

/**
 * Visual presentation hint while instant bot turns (`animateTurns == false`) are computing
 * off-Main.
 */
enum class InstantBotVisualState {
  NONE,
  /** Hold the prior GameScreen steady while blocking interactive actions until commit. */
  HOLD_PREVIOUS,
  /** Show a neutral blank GameScreen (no bot chrome, no highlight, height-matched bottom space). */
  BLANK_BOARD,
}

data class YahtzeeUiState(
  val isLoaded: Boolean = false,
  val game: YahtzeeGameState = YahtzeeGameState(),
  val setupPlayers: List<SetupPlayer> = SetupPlayers.DEFAULT_PLAYERS,
  val orderRandomized: Boolean = true,
  val activeProfiles: List<PlayerProfileRecord> = emptyList(),
  val allProfiles: List<PlayerProfileRecord> = emptyList(),
  val defaultBotIntelligence: BotIntelligence? = null,
  val canCancelSetup: Boolean = false,
  val settings: AppSettings = AppSettings(),
  val lastScoredCells: List<LastScoredCell> = emptyList(),
  val scoreEventSequence: Int = 0,
  val turnStartSequence: Int = 0,
  val botHandoffFeedbackSequence: Int = 0,
  val botStatusText: String? = null,
  val botPlayByPlay: List<BotPlayByPlayEntry> = emptyList(),
  val instantBotVisualState: InstantBotVisualState = InstantBotVisualState.NONE,
) {
  val isSimulatingInstantBots: Boolean
    get() = instantBotVisualState != InstantBotVisualState.NONE
}

private data class PendingInstantBatch(
  val gameId: String,
  val orderRandomized: Boolean,
  val startGame: YahtzeeGameState,
  val startLastScoredCells: List<LastScoredCell>,
  val botProfiles: Map<Int, BotProfile>,
  val flushStartGameOnPause: Boolean,
  val isNewSession: Boolean,
)

class YahtzeeViewModel(
  private val persistence: GamePersistence,
  botTurnTiming: BotTurnTiming = BotTurnTiming(),
  private val botRandom: Random = Random.Default,
  botIntentFormatter: BotIntentFormatter = CuratedBotIntentFormatter,
  private val nextDie: () -> Int = { Random.nextInt(1, 7) },
  strategyResolver: BotStrategyResolver = BotStrategies,
  decisionDispatcher: CoroutineDispatcher = Dispatchers.Default,
  botDecisionRandom: Random = Random.Default,
  private val repository: YahtzeeRepository? = null,
  private val orderRandom: Random = Random.Default,
  private val nowProvider: () -> String = Rfc3339Timestamps::now,
  private val gameIdProvider: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {
  val statsRepository: YahtzeeRepository?
    get() = repository

  private val stateLock = Any()
  private val persistenceMutex = Mutex()
  private val statsWriteMutex = Mutex()
  private var latestSettings: AppSettings? = null
  private var latestSession: GameSession? = null
  private var lastPersistedSettings: AppSettings? = null
  private var lastPersistedSession: GameSession? = null
  private var currentGameId: String = gameIdProvider()
  private var currentOrderRandomized: Boolean = false
  private var isBotExecutionActive: Boolean = false
  private var botProfiles: Map<Int, BotProfile> = emptyMap()
  private var pendingInstantBatch: PendingInstantBatch? = null
  private var lastAddedBotIndex: Int? = null
  private var hasAddedBotInSetup: Boolean = false
  private var consumedBotTurnSheenSequence: Int = 0
  private val botCommentary = BotCommentaryState(formatter = botIntentFormatter, random = botRandom)
  private val botLogCommentary =
    BotCommentaryState(formatter = botIntentFormatter, random = botRandom)
  private val pendingBotRolls = mutableListOf<BotPlayByPlayRoll>()

  private val _settledRollSequence = MutableStateFlow(0)
  private val _uiState = MutableStateFlow(YahtzeeUiState())
  val uiState: StateFlow<YahtzeeUiState> = _uiState.asStateFlow()

  private val botTurnRunner =
    BotTurnRunner(
      scope = viewModelScope,
      stateLock = stateLock,
      uiState = uiState,
      settledRollSequence = _settledRollSequence.asStateFlow(),
      timing = botTurnTiming,
      strategyResolver = strategyResolver,
      decisionDispatcher = decisionDispatcher,
      decisionRandom = botDecisionRandom,
      nextDie = nextDie,
      intentFormatter = botIntentFormatter,
      commentaryRandom = botRandom,
      host =
        object : BotTurnRunner.Host {
          override fun shouldRunBotsLocked(): Boolean = shouldRunBotsLocked(_uiState.value)

          override fun captureDecisionSnapshotLocked(): BotDecisionSnapshot? {
            val currentGame = _uiState.value.game
            val tier = currentGame.currentPlayer?.botIntelligence ?: return null
            return BotDecisionSnapshot(
              game = currentGame,
              intelligence = tier,
              profile = botProfiles[currentGame.currentPlayerIndex],
            )
          }

          override fun captureInstantBatchSnapshotLocked(): InstantBotBatchSnapshot? {
            val pending = pendingInstantBatch
            if (pending != null) {
              return InstantBotBatchSnapshot(
                game = pending.startGame,
                lastScoredCells = pending.startLastScoredCells,
                botProfiles = pending.botProfiles,
              )
            }
            val current = _uiState.value
            if (current.game.phase != GamePhase.PLAYING || !current.game.isCurrentPlayerBot) {
              return null
            }
            return InstantBotBatchSnapshot(
              game = current.game,
              lastScoredCells = current.lastScoredCells,
              botProfiles = botProfiles.toMap(),
            )
          }

          override fun commitInstantBatch(
            expectedStartGame: YahtzeeGameState,
            result: InstantBotBatchResult,
            isCurrentJobLocked: () -> Boolean,
          ): Boolean =
            commitInstantBotBatch(
              expectedStartGame = expectedStartGame,
              result = result,
              isCurrentJobLocked = isCurrentJobLocked,
            )

          override fun publishBotIntent(intent: BotIntent?, heldForLog: List<Boolean>?) {
            this@YahtzeeViewModel.publishBotIntent(intent, heldForLog = heldForLog)
          }

          override fun roll(): YahtzeeGameState? = performRoll(allowBot = true)

          override fun toggleHold(index: Int): YahtzeeGameState? =
            performToggleHold(index, allowBot = true, persist = false)

          override fun scoreCategory(category: YahtzeeCategory): YahtzeeGameState? =
            performScoreCategory(category, allowBot = true)
        },
    )

  init {
    viewModelScope.launch {
      persistenceMutex.withLock {
        val persisted = persistence.load()
        val session = persisted.session
        val initialPlayers =
          if (session.state.players.isNotEmpty()) {
            session.state.players.map(PlayerScorecard::toSetupPlayer)
          } else {
            session.lastPlayers
          }
        val resolvedProfiles =
          BotStrategies.assignProfiles(
            players = session.state.players,
            existing = session.botProfiles,
            random = botRandom,
          )
        val restoredIsSetupOpen = session.isSetupOpen
        val restoredCanCancel =
          restoredIsSetupOpen &&
            session.state.phase == GamePhase.PLAYING &&
            session.state.players.isNotEmpty()
        val restoredGame =
          if (restoredIsSetupOpen) {
            session.state.copy(phase = GamePhase.SETUP)
          } else {
            session.state
          }
        val restoredSetupPlayers =
          if (restoredIsSetupOpen) {
            val draft = session.draftSetupPlayers
            when {
              draft == null -> initialPlayers
              draft.isNotEmpty() -> draft
              session.state.players.isNotEmpty() -> initialPlayers
              else -> SetupPlayers.DEFAULT_PLAYERS
            }
          } else {
            initialPlayers
          }
        val restoredDefaultBotIntelligence =
          SetupPlayers.unanimousBotIntelligence(restoredSetupPlayers)
        lastPersistedSettings = persisted.settings
        lastPersistedSession = session.copy(lastPlayers = initialPlayers)
        var shouldPersistRestoredSync = false
        synchronized(stateLock) {
          val syncedSetupPlayers =
            syncSetupProfileNames(restoredSetupPlayers, _uiState.value.allProfiles)
          val setupSyncedChanged = syncedSetupPlayers != restoredSetupPlayers
          val syncedSession =
            if (setupSyncedChanged && restoredIsSetupOpen) {
              shouldPersistRestoredSync = true
              session.copy(
                lastPlayers = initialPlayers,
                draftSetupPlayers = syncedSetupPlayers,
              )
            } else {
              session.copy(lastPlayers = initialPlayers)
            }
          latestSession = syncedSession
          currentGameId = session.gameId
          currentOrderRandomized = session.orderRandomized
          botProfiles = resolvedProfiles
          lastAddedBotIndex = null
          hasAddedBotInSetup = false
          consumedBotTurnSheenSequence = 0
          pendingBotRolls.clear()
          botLogCommentary.clear()
          _settledRollSequence.value = session.state.rollSequence
          _uiState.value =
            YahtzeeUiState(
              isLoaded = true,
              game = restoredGame,
              setupPlayers = syncedSetupPlayers,
              orderRandomized = true,
              activeProfiles = _uiState.value.activeProfiles,
              allProfiles = _uiState.value.allProfiles,
              defaultBotIntelligence = restoredDefaultBotIntelligence,
              canCancelSetup = restoredCanCancel,
              settings = persisted.settings,
              lastScoredCells = session.lastScoredCells,
              botPlayByPlay = session.botPlayByPlay,
              scoreEventSequence = 0,
              turnStartSequence = 0,
              botHandoffFeedbackSequence = 0,
            )
          botTurnRunner.sync()
        }
        if (shouldPersistRestoredSync) {
          persistSession()
        }
      }
    }
    repository?.let { repo ->
      viewModelScope.launch {
        repo.observeAllProfiles(includeArchived = true).collect { all ->
          val active = all.filterNot { it.isArchived }
          val sessionChanged =
            synchronized(stateLock) {
              val current = _uiState.value
              val refreshedSetup = syncSetupProfileNames(current.setupPlayers, all)
              val setupChanged = refreshedSetup != current.setupPlayers
              _uiState.value =
                current.copy(
                  activeProfiles = active,
                  allProfiles = all,
                  setupPlayers = if (setupChanged) refreshedSetup else current.setupPlayers,
                )
              val baseSession = latestSession
              if (setupChanged && current.game.phase == GamePhase.SETUP && baseSession != null) {
                latestSession =
                  baseSession.copy(
                    isSetupOpen = true,
                    draftSetupPlayers = refreshedSetup,
                  )
                true
              } else {
                false
              }
            }
          if (sessionChanged) {
            persistSession()
          }
        }
      }
    }
  }

  fun setBotExecutionActive(active: Boolean) {
    val shouldPersist =
      synchronized(stateLock) {
        if (isBotExecutionActive == active) return
        isBotExecutionActive = active
        val persisted =
          if (!active) {
            abortPendingInstantBatchLocked(clearBlankBoard = false)
          } else {
            false
          }
        botTurnRunner.sync()
        persisted
      }
    if (shouldPersist) {
      persistSession()
    }
  }

  fun onRollAnimationSettled(rollSequence: Int) {
    synchronized(stateLock) {
      if (rollSequence > _settledRollSequence.value) {
        _settledRollSequence.value = rollSequence
      }
    }
  }

  /**
   * Consumes [sequence] for the one-shot bot turn-start sheen so it plays once on every live bot
   * turn start (Human -> Bot, Bot -> Bot, or Turn 1 of a new game / Play Again) without replaying
   * on screen rotation, overlay returns, or cold app resume.
   */
  fun consumeBotTurnSheen(sequence: Int): Boolean =
    synchronized(stateLock) {
      if (sequence > 0 && sequence > consumedBotTurnSheenSequence) {
        consumedBotTurnSheenSequence = sequence
        true
      } else {
        false
      }
    }

  fun updateSettings(transform: (AppSettings) -> AppSettings) {
    var shouldPersistSession = false
    val changed =
      synchronized(stateLock) {
        val current = _uiState.value
        val nextSettings = transform(current.settings)
        if (nextSettings == current.settings) {
          false
        } else {
          val clearCommentary =
            !nextSettings.bots.commentaryEnabled || !nextSettings.bots.animateTurns
          if (clearCommentary) {
            botCommentary.clear()
          }
          if (!nextSettings.bots.animateTurns) {
            pendingBotRolls.clear()
            botLogCommentary.clear()
          }
          if (nextSettings.bots.animateTurns && !current.settings.bots.animateTurns) {
            shouldPersistSession = abortPendingInstantBatchLocked(clearBlankBoard = true)
          }
          val latestUi = _uiState.value
          _uiState.value =
            latestUi.copy(
              settings = nextSettings,
              botStatusText = if (clearCommentary) null else latestUi.botStatusText,
            )
          latestSettings = nextSettings
          if (nextSettings.bots.animateTurns != current.settings.bots.animateTurns) {
            botTurnRunner.restart()
          }
          true
        }
      }
    if (changed) {
      persistSettings()
    }
    if (shouldPersistSession) {
      persistSession()
    }
  }

  fun setOrderRandomized(enabled: Boolean) {
    synchronized(stateLock) {
      val current = _uiState.value
      if (current.orderRandomized == enabled) return
      _uiState.value = current.copy(orderRandomized = enabled)
    }
  }

  fun updateSetupPlayerName(index: Int, name: String) {
    updateSetupPlayers { SetupPlayers.updateName(it, index, name) }
  }

  fun addSetupHuman() {
    updateSetupPlayers { SetupPlayers.addHuman(it) }
  }

  fun addSetupGuest(name: String): Boolean {
    val trimmed = name.trim().take(SetupPlayers.MAX_PLAYER_NAME_LENGTH)
    if (trimmed.isEmpty()) return false
    var added = false
    val sessionChanged =
      synchronized(stateLock) {
        val current = _uiState.value
        if (!SetupPlayers.canAdd(current.setupPlayers)) return@synchronized false
        val colorIndex = nextUnusedColorSlot(current.setupPlayers)
        val guest =
          SetupPlayer(
            name = trimmed,
            type = PlayerType.Human,
            colorIndex = colorIndex,
            profileId = null,
          )
        added = true
        applySetupPlayersLocked(
          current = current,
          updated = current.setupPlayers + guest,
          defaultBotIntelligence = current.defaultBotIntelligence,
        )
      }
    if (sessionChanged) {
      persistSession()
    }
    return added
  }

  fun addSetupProfile(profile: PlayerProfileRecord): Boolean {
    if (profile.playerKind != PlayerKind.HUMAN || profile.isArchived) return false
    var added = false
    val sessionChanged =
      synchronized(stateLock) {
        val current = _uiState.value
        if (!SetupPlayers.canAdd(current.setupPlayers)) return@synchronized false
        if (current.setupPlayers.any { it.profileId == profile.id }) return@synchronized false
        val usedColors =
          current.setupPlayers
            .map { Math.floorMod(it.colorIndex, SetupPlayers.COLOR_SLOT_COUNT) }
            .toSet()
        val preferred = profile.colorIndex?.let { Math.floorMod(it, SetupPlayers.COLOR_SLOT_COUNT) }
        val colorIndex =
          if (preferred != null && preferred !in usedColors) {
            preferred
          } else {
            nextUnusedColorSlot(current.setupPlayers)
          }
        val player =
          SetupPlayer(
            name = profile.displayName.take(SetupPlayers.MAX_PLAYER_NAME_LENGTH),
            type = PlayerType.Human,
            colorIndex = colorIndex,
            profileId = profile.id,
          )
        added = true
        applySetupPlayersLocked(
          current = current,
          updated = current.setupPlayers + player,
          defaultBotIntelligence = current.defaultBotIntelligence,
        )
      }
    if (sessionChanged) {
      persistSession()
    }
    return added
  }

  fun createAndAddHumanProfile(
    name: String,
    colorIndex: Int? = null,
    onResult: ((Result<PlayerProfileRecord>) -> Unit)? = null,
  ) {
    val repo = repository ?: return
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return
    viewModelScope.launch {
      val result = runCatching {
        val resolvedColor =
          colorIndex ?: synchronized(stateLock) { nextUnusedColorSlot(_uiState.value.setupPlayers) }
        repo.createHumanProfile(trimmed, resolvedColor)
      }
      result.onSuccess { created -> addSetupProfile(created) }
      onResult?.invoke(result)
    }
  }

  fun replaceSetupPlayerWithProfile(index: Int, profile: PlayerProfileRecord): Boolean {
    if (profile.playerKind != PlayerKind.HUMAN || profile.isArchived) return false
    var replaced = false
    val sessionChanged =
      synchronized(stateLock) {
        val current = _uiState.value
        val result = replaceSetupPlayerWithProfileLocked(current, index, profile)
        replaced = result.first
        result.second
      }
    if (sessionChanged) {
      persistSession()
    }
    return replaced
  }

  fun createAndReplaceSetupPlayerWithProfile(
    index: Int,
    name: String,
    colorIndex: Int? = null,
    onResult: ((Result<PlayerProfileRecord>, Int?) -> Unit)? = null,
  ) {
    val repo = repository ?: return
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return
    val expectedTarget = synchronized(stateLock) { _uiState.value.setupPlayers.getOrNull(index) }
    if (expectedTarget == null || expectedTarget.isBot || expectedTarget.profileId != null) return
    viewModelScope.launch {
      val result = runCatching {
        val resolvedColor =
          colorIndex ?: Math.floorMod(expectedTarget.colorIndex, SetupPlayers.COLOR_SLOT_COUNT)
        repo.createHumanProfile(trimmed, resolvedColor)
      }
      var replacedIndex: Int? = null
      var sessionChanged = false
      result.onSuccess { created ->
        synchronized(stateLock) {
          val current = _uiState.value
          val targetIndex =
            when {
              current.setupPlayers.getOrNull(index) == expectedTarget -> index
              else ->
                current.setupPlayers.indexOfFirst {
                  !it.isBot &&
                    it.profileId == null &&
                    it.name == expectedTarget.name &&
                    it.colorIndex == expectedTarget.colorIndex
                }
            }
          if (targetIndex >= 0) {
            val (replaced, changed) =
              replaceSetupPlayerWithProfileLocked(current, targetIndex, created)
            if (replaced) {
              replacedIndex = targetIndex
            }
            sessionChanged = changed
          }
        }
      }
      if (sessionChanged) {
        persistSession()
      }
      onResult?.invoke(result, replacedIndex)
    }
  }

  private fun replaceSetupPlayerWithProfileLocked(
    current: YahtzeeUiState,
    index: Int,
    profile: PlayerProfileRecord,
  ): Pair<Boolean, Boolean> {
    if (current.game.phase != GamePhase.SETUP) return false to false
    val target = current.setupPlayers.getOrNull(index) ?: return false to false
    if (target.isBot) return false to false
    if (
      current.setupPlayers.indices.any {
        it != index &&
          !current.setupPlayers[it].isBot &&
          current.setupPlayers[it].profileId == profile.id
      }
    ) {
      return false to false
    }
    val otherUsedColors =
      current.setupPlayers
        .filterIndexed { i, _ -> i != index }
        .map { Math.floorMod(it.colorIndex, SetupPlayers.COLOR_SLOT_COUNT) }
        .toSet()
    val preferred = profile.colorIndex?.let { Math.floorMod(it, SetupPlayers.COLOR_SLOT_COUNT) }
    val targetColor = Math.floorMod(target.colorIndex, SetupPlayers.COLOR_SLOT_COUNT)
    val resolvedColor =
      when {
        preferred != null && preferred !in otherUsedColors -> preferred
        targetColor !in otherUsedColors -> targetColor
        else -> nextUnusedColorSlot(current.setupPlayers.filterIndexed { i, _ -> i != index })
      }
    val updated =
      SetupPlayers.replaceWithProfile(
        players = current.setupPlayers,
        index = index,
        name = profile.displayName,
        profileId = profile.id,
        colorIndex = resolvedColor,
      )
    if (updated == current.setupPlayers) return false to false
    val sessionChanged =
      applySetupPlayersLocked(
        current = current,
        updated = updated,
        defaultBotIntelligence = current.defaultBotIntelligence,
      )
    return true to sessionChanged
  }

  fun addSetupBot(intelligence: BotIntelligence) {
    val sessionChanged = synchronized(stateLock) { addSetupBotLocked(_uiState.value, intelligence) }
    if (sessionChanged) {
      persistSession()
    }
  }

  fun updateSetupBotIntelligence(index: Int, intelligence: BotIntelligence) {
    val sessionChanged =
      synchronized(stateLock) {
        val current = _uiState.value
        val updated = SetupPlayers.updateBotIntelligence(current.setupPlayers, index, intelligence)
        if (updated == current.setupPlayers) return@synchronized false

        val nextDefault =
          when {
            !hasAddedBotInSetup -> SetupPlayers.unanimousBotIntelligence(updated)
            index == lastAddedBotIndex -> intelligence
            else -> current.defaultBotIntelligence
          }
        applySetupPlayersLocked(
          current = current,
          updated = updated,
          defaultBotIntelligence = nextDefault,
        )
      }
    if (sessionChanged) {
      persistSession()
    }
  }

  fun updateSetupPlayerColor(index: Int, colorIndex: Int) {
    updateSetupPlayers { SetupPlayers.updateColor(it, index, colorIndex) }
  }

  fun moveSetupPlayer(fromIndex: Int, toIndex: Int) {
    val sessionChanged =
      synchronized(stateLock) {
        val current = _uiState.value
        val updated = SetupPlayers.movePlayer(current.setupPlayers, fromIndex, toIndex)
        if (updated == current.setupPlayers) return@synchronized false

        lastAddedBotIndex = lastAddedBotIndex?.let { tracked ->
          when {
            tracked == fromIndex -> toIndex
            fromIndex < tracked && toIndex >= tracked -> tracked - 1
            fromIndex > tracked && toIndex <= tracked -> tracked + 1
            else -> tracked
          }
        }
        applySetupPlayersLocked(
          current = current,
          updated = updated,
          defaultBotIntelligence = current.defaultBotIntelligence,
        )
      }
    if (sessionChanged) {
      persistSession()
    }
  }

  fun removeSetupPlayer(index: Int) {
    val sessionChanged =
      synchronized(stateLock) {
        val current = _uiState.value
        val updated = SetupPlayers.removePlayer(current.setupPlayers, index)
        if (updated == current.setupPlayers) return@synchronized false

        lastAddedBotIndex = lastAddedBotIndex?.let { tracked ->
          when {
            tracked == index -> null
            index < tracked -> tracked - 1
            else -> tracked
          }
        }
        val nextDefault =
          if (!hasAddedBotInSetup && updated.any { it.isBot }) {
            SetupPlayers.unanimousBotIntelligence(updated)
          } else {
            current.defaultBotIntelligence
          }
        applySetupPlayersLocked(
          current = current,
          updated = updated,
          defaultBotIntelligence = nextDefault,
        )
      }
    if (sessionChanged) {
      persistSession()
    }
  }

  private fun updateSetupPlayers(transform: (List<SetupPlayer>) -> List<SetupPlayer>) {
    val sessionChanged =
      synchronized(stateLock) {
        val current = _uiState.value
        applySetupPlayersLocked(
          current = current,
          updated = transform(current.setupPlayers),
          defaultBotIntelligence = current.defaultBotIntelligence,
        )
      }
    if (sessionChanged) {
      persistSession()
    }
  }

  private fun addSetupBotLocked(current: YahtzeeUiState, intelligence: BotIntelligence): Boolean {
    val base = SetupPlayers.addBot(current.setupPlayers, intelligence)
    if (base == current.setupPlayers) return false
    val botProfileId =
      current.allProfiles
        .firstOrNull { it.playerKind == PlayerKind.BOT && it.botIntelligence == intelligence }
        ?.id
    val updated =
      if (botProfileId != null) {
        base.dropLast(1) + base.last().copy(profileId = botProfileId)
      } else {
        base
      }
    lastAddedBotIndex = updated.lastIndex
    hasAddedBotInSetup = true
    return applySetupPlayersLocked(
      current = current,
      updated = updated,
      defaultBotIntelligence = intelligence,
    )
  }

  private fun applySetupPlayersLocked(
    current: YahtzeeUiState,
    updated: List<SetupPlayer>,
    defaultBotIntelligence: BotIntelligence?,
  ): Boolean {
    if (
      updated == current.setupPlayers && defaultBotIntelligence == current.defaultBotIntelligence
    ) {
      return false
    }
    _uiState.value =
      current.copy(
        setupPlayers = updated,
        defaultBotIntelligence = defaultBotIntelligence,
      )
    val baseSession = latestSession
    return if (current.game.phase == GamePhase.SETUP && baseSession != null) {
      latestSession =
        baseSession.copy(
          isSetupOpen = true,
          draftSetupPlayers = updated,
        )
      true
    } else {
      false
    }
  }

  fun startGameFromSetup() {
    startSession(
      instantStartVisualState = InstantBotVisualState.BLANK_BOARD,
      orderRandomizedForSession = { it.orderRandomized && it.setupPlayers.size > 1 },
    ) { current ->
      if (current.setupPlayers.isEmpty()) {
        null
      } else {
        val withBotIds = resolveBotProfileIds(current.setupPlayers, current.allProfiles)
        val ordered =
          if (current.orderRandomized && withBotIds.size > 1) {
            withBotIds.shuffled(orderRandom)
          } else {
            withBotIds
          }
        YahtzeeRules.startNewGame(ordered)
      }
    }
  }

  fun startMatchup(matchup: MatchupSummary) {
    if (matchup.players.isEmpty()) return
    startSession(
      instantStartVisualState = InstantBotVisualState.BLANK_BOARD,
      orderRandomizedForSession = { it.orderRandomized && matchup.players.size > 1 },
    ) { current ->
      val setupPlayers = buildSetupPlayersFromProfiles(matchup.players)
      val ordered =
        if (current.orderRandomized && setupPlayers.size > 1) {
          setupPlayers.shuffled(orderRandom)
        } else {
          setupPlayers
        }
      YahtzeeRules.startNewGame(ordered)
    }
  }

  fun openNewGameSetup() {
    synchronized(stateLock) {
      val pending = pendingInstantBatch
      pendingInstantBatch = null
      val current = _uiState.value
      val baseGame = pending?.takeIf { it.flushStartGameOnPause }?.startGame ?: current.game
      val baseCells =
        pending?.takeIf { it.flushStartGameOnPause }?.startLastScoredCells
          ?: current.lastScoredCells
      val rawRoster =
        baseGame.players.map(PlayerScorecard::toSetupPlayer).ifEmpty {
          current.setupPlayers.ifEmpty { SetupPlayers.DEFAULT_PLAYERS }
        }
      val roster = syncSetupProfileNames(rawRoster, current.allProfiles)
      val initialDefault = SetupPlayers.unanimousBotIntelligence(roster)
      lastAddedBotIndex = null
      hasAddedBotInSetup = false
      botCommentary.clear()
      val canCancel = baseGame.phase == GamePhase.PLAYING && baseGame.players.isNotEmpty()
      val baseSession =
        latestSession
          ?: GameSession(
            gameId = currentGameId,
            orderRandomized = currentOrderRandomized,
            state = baseGame,
            lastScoredCells = baseCells,
            lastPlayers = roster,
            botProfiles = botProfiles,
            botPlayByPlay = current.botPlayByPlay,
          )
      latestSession =
        baseSession.copy(
          gameId = currentGameId,
          orderRandomized = currentOrderRandomized,
          state = baseGame,
          lastScoredCells = baseCells,
          isSetupOpen = true,
          draftSetupPlayers = roster,
        )
      _uiState.value =
        current.copy(
          setupPlayers = roster,
          defaultBotIntelligence = initialDefault,
          game = baseGame.copy(phase = GamePhase.SETUP),
          canCancelSetup = canCancel,
          lastScoredCells = baseCells,
          botStatusText = null,
          instantBotVisualState = InstantBotVisualState.NONE,
        )
      botTurnRunner.sync()
    }
    persistSession()
  }

  fun cancelSetup() {
    val cancelled =
      synchronized(stateLock) {
        val current = _uiState.value
        if (!current.canCancelSetup) return@synchronized false
        lastAddedBotIndex = null
        hasAddedBotInSetup = false
        val baseSession = latestSession
        if (baseSession != null) {
          latestSession =
            baseSession.copy(
              isSetupOpen = false,
              draftSetupPlayers = null,
            )
        }
        _uiState.value =
          current.copy(
            game = current.game.copy(phase = GamePhase.PLAYING),
            defaultBotIntelligence = null,
            canCancelSetup = false,
          )
        botTurnRunner.sync()
        true
      }
    if (cancelled) {
      persistSession()
    }
  }

  fun playAgain() {
    startSession(
      instantStartVisualState = InstantBotVisualState.HOLD_PREVIOUS,
      orderRandomizedForSession = { currentOrderRandomized && it.game.players.size > 1 },
    ) { current ->
      if (current.game.players.isEmpty()) {
        null
      } else if (currentOrderRandomized && current.game.players.size > 1) {
        val roster =
          resolveBotProfileIds(
            current.game.players.map(PlayerScorecard::toSetupPlayer),
            current.allProfiles,
          )
        YahtzeeRules.startNewGame(roster.shuffled(orderRandom))
      } else {
        YahtzeeRules.playAgain(current.game)
      }
    }
  }

  private fun startSession(
    instantStartVisualState: InstantBotVisualState,
    orderRandomizedForSession: (YahtzeeUiState) -> Boolean,
    createGame: (YahtzeeUiState) -> YahtzeeGameState?,
  ) {
    val shouldPersist =
      synchronized(stateLock) {
        val current = _uiState.value
        if (pendingInstantBatch != null || current.isSimulatingInstantBots) {
          return@synchronized false
        }
        val newGame = createGame(current) ?: return@synchronized false
        val newGameId = gameIdProvider()
        val randomized = orderRandomizedForSession(current)
        val sanitizedPlayers = newGame.players.map(PlayerScorecard::toSetupPlayer)
        val dealtProfiles = BotStrategies.assignProfiles(newGame.players, random = botRandom)
        val isInstantBotStart =
          !current.settings.bots.animateTurns &&
            isBotExecutionActive &&
            newGame.phase == GamePhase.PLAYING &&
            newGame.isCurrentPlayerBot

        if (isInstantBotStart && instantStartVisualState == InstantBotVisualState.HOLD_PREVIOUS) {
          pendingInstantBatch =
            PendingInstantBatch(
              gameId = newGameId,
              orderRandomized = randomized,
              startGame = newGame,
              startLastScoredCells = emptyList(),
              botProfiles = dealtProfiles,
              flushStartGameOnPause = false,
              isNewSession = true,
            )
          _uiState.value = current.copy(instantBotVisualState = InstantBotVisualState.HOLD_PREVIOUS)
          botTurnRunner.restart()
          return@synchronized false
        }

        pendingInstantBatch = null
        currentGameId = newGameId
        currentOrderRandomized = randomized
        botProfiles = dealtProfiles
        lastAddedBotIndex = null
        hasAddedBotInSetup = false
        _settledRollSequence.value = newGame.rollSequence
        botCommentary.clear()
        botLogCommentary.clear()
        pendingBotRolls.clear()
        val nextTurnStartSeq =
          if (newGame.phase == GamePhase.PLAYING) {
            current.turnStartSequence + 1
          } else {
            current.turnStartSequence
          }
        val nextVisualState =
          if (isInstantBotStart) {
            instantStartVisualState
          } else {
            InstantBotVisualState.NONE
          }
        _uiState.value =
          current.copy(
            game = newGame,
            setupPlayers = sanitizedPlayers,
            defaultBotIntelligence = null,
            canCancelSetup = false,
            lastScoredCells = emptyList(),
            turnStartSequence = nextTurnStartSeq,
            botStatusText = null,
            botPlayByPlay = emptyList(),
            instantBotVisualState = nextVisualState,
          )
        latestSession =
          GameSession(
            gameId = newGameId,
            orderRandomized = randomized,
            state = newGame,
            lastScoredCells = emptyList(),
            lastPlayers = sanitizedPlayers,
            botProfiles = dealtProfiles,
          )
        botTurnRunner.restart()
        true
      }
    if (shouldPersist) {
      persistSession()
    }
  }

  fun roll() {
    performRoll(allowBot = false)
  }

  fun toggleHold(index: Int) {
    performToggleHold(index, allowBot = false, persist = true)
  }

  fun scoreCategory(category: YahtzeeCategory) {
    performScoreCategory(category, allowBot = false)
  }

  fun undoLastScore() {
    updateGame(nextLastScoredCells = { _, _, _ -> emptyList() }) { YahtzeeRules.undoLastScore(it) }
  }

  private fun performRoll(allowBot: Boolean): YahtzeeGameState? =
    updateGame(
      allowBot = allowBot,
      nextLastScoredCells = { prev, _, currentCells ->
        if (prev.isCurrentPlayerBot) currentCells else emptyList()
      },
    ) {
      YahtzeeRules.roll(it, nextDie = nextDie)
    }

  private fun performToggleHold(
    index: Int,
    allowBot: Boolean,
    persist: Boolean = !allowBot,
  ): YahtzeeGameState? =
    updateGame(allowBot = allowBot, persist = persist) { YahtzeeRules.toggleHold(it, index) }

  private fun performScoreCategory(
    category: YahtzeeCategory,
    allowBot: Boolean,
  ): YahtzeeGameState? {
    if (!allowBot) {
      val atomicStarted = startAtomicHumanScoreToBots(category)
      if (atomicStarted != null) {
        return atomicStarted
      }
    }
    return updateGame(
      allowBot = allowBot,
      incrementScoreEvent = true,
      scoredCategoryForLog = if (allowBot) category else null,
      nextLastScoredCells = { prev, next, currentCells ->
        nextLastScoredCellsAfterScore(prev, next, currentCells, category)
      },
    ) {
      YahtzeeRules.scoreCategory(it, category)
    }
  }

  private fun startAtomicHumanScoreToBots(category: YahtzeeCategory): YahtzeeGameState? {
    val humanScored =
      synchronized(stateLock) {
        val current = _uiState.value
        if (
          current.game.isCurrentPlayerBot ||
            current.isSimulatingInstantBots ||
            pendingInstantBatch != null ||
            current.settings.bots.animateTurns ||
            !isBotExecutionActive
        ) {
          return@synchronized null
        }
        val scored = YahtzeeRules.scoreCategory(current.game, category)
        if (
          scored == current.game || scored.phase != GamePhase.PLAYING || !scored.isCurrentPlayerBot
        ) {
          return@synchronized null
        }
        val nextCells =
          nextLastScoredCellsAfterScore(current.game, scored, current.lastScoredCells, category)
        val players =
          scored.players.map(PlayerScorecard::toSetupPlayer).ifEmpty { current.setupPlayers }
        pendingInstantBatch =
          PendingInstantBatch(
            gameId = currentGameId,
            orderRandomized = currentOrderRandomized,
            startGame = scored,
            startLastScoredCells = nextCells,
            botProfiles = botProfiles.toMap(),
            flushStartGameOnPause = true,
            isNewSession = false,
          )
        _uiState.value = current.copy(instantBotVisualState = InstantBotVisualState.HOLD_PREVIOUS)
        latestSession =
          GameSession(
            gameId = currentGameId,
            orderRandomized = currentOrderRandomized,
            state = scored,
            lastScoredCells = nextCells,
            lastPlayers = players,
            botProfiles = botProfiles,
            botPlayByPlay = current.botPlayByPlay,
          )
        botTurnRunner.restart()
        scored
      }
    if (humanScored != null) {
      persistSession()
    }
    return humanScored
  }

  private fun updateGame(
    allowBot: Boolean = false,
    incrementScoreEvent: Boolean = false,
    scoredCategoryForLog: YahtzeeCategory? = null,
    persist: Boolean = true,
    nextLastScoredCells:
      ((YahtzeeGameState, YahtzeeGameState, List<LastScoredCell>) -> List<LastScoredCell>)? =
      null,
    transform: (YahtzeeGameState) -> YahtzeeGameState,
  ): YahtzeeGameState? {
    var recordGame: CompletedGameRecord? = null
    var deleteGameId: String? = null
    val updatedState =
      synchronized(stateLock) {
        val current = _uiState.value
        if (
          !allowBot &&
            (current.game.isCurrentPlayerBot ||
              current.isSimulatingInstantBots ||
              pendingInstantBatch != null)
        ) {
          return@synchronized null
        }
        val previous = current.game
        val next = transform(previous)
        if (next == previous) {
          null
        } else {
          val nextCells =
            nextLastScoredCells?.invoke(previous, next, current.lastScoredCells)
              ?: current.lastScoredCells
          val nextScoreEventSeq =
            if (incrementScoreEvent && next.phase != GamePhase.GAME_OVER) {
              current.scoreEventSequence + 1
            } else {
              current.scoreEventSequence
            }
          val nextTurnStartSeq =
            if (incrementScoreEvent && next.phase == GamePhase.PLAYING) {
              current.turnStartSequence + 1
            } else {
              current.turnStartSequence
            }
          val nextBotHandoffSeq =
            if (
              current.settings.bots.animateTurns &&
                shouldTriggerBotHandoff(previous, next, incrementScoreEvent)
            ) {
              current.botHandoffFeedbackSequence + 1
            } else {
              current.botHandoffFeedbackSequence
            }
          val clearStatus = shouldClearBotStatus(previous, next)
          if (clearStatus) {
            botCommentary.clear()
          }
          val nextPlayByPlay =
            if (scoredCategoryForLog != null && previous.isCurrentPlayerBot) {
              val playerIndex = previous.currentPlayerIndex
              val prevPlayer = previous.currentPlayer
              val tier = prevPlayer?.botIntelligence
              val scoredPoints =
                next.players.getOrNull(playerIndex)?.scores?.get(scoredCategoryForLog) ?: 0
              val entry =
                if (prevPlayer != null && tier != null) {
                  BotPlayByPlayEntry(
                    playerIndex = playerIndex,
                    playerName = prevPlayer.name,
                    botIntelligence = tier,
                    roundNumber = prevPlayer.scores.size + 1,
                    rolls = pendingBotRolls.toList(),
                    scoredCategory = scoredCategoryForLog,
                    scoredPoints = scoredPoints,
                  )
                } else {
                  null
                }
              pendingBotRolls.clear()
              botLogCommentary.clear()
              if (entry != null) current.botPlayByPlay + entry else current.botPlayByPlay
            } else {
              current.botPlayByPlay
            }
          _uiState.value =
            current.copy(
              game = next,
              lastScoredCells = nextCells,
              scoreEventSequence = nextScoreEventSeq,
              turnStartSequence = nextTurnStartSeq,
              botHandoffFeedbackSequence = nextBotHandoffSeq,
              botStatusText = if (clearStatus) null else current.botStatusText,
              botPlayByPlay = nextPlayByPlay,
            )
          if (persist) {
            val players =
              next.players.map(PlayerScorecard::toSetupPlayer).ifEmpty { current.setupPlayers }
            latestSession =
              GameSession(
                gameId = currentGameId,
                orderRandomized = currentOrderRandomized,
                state = next,
                lastScoredCells = nextCells,
                lastPlayers = players,
                botProfiles = botProfiles,
                botPlayByPlay = nextPlayByPlay,
              )
          }
          if (previous.phase != GamePhase.GAME_OVER && next.phase == GamePhase.GAME_OVER) {
            recordGame =
              buildCompletedGameRecord(
                gameId = currentGameId,
                orderRandomized = currentOrderRandomized,
                state = next,
                botProfiles = botProfiles,
                completedAt = nowProvider(),
              )
          } else if (previous.phase == GamePhase.GAME_OVER && next.phase != GamePhase.GAME_OVER) {
            deleteGameId = currentGameId
          }
          botTurnRunner.sync()
          next
        }
      }
    if (persist && updatedState != null) {
      persistSession()
    }
    recordGame?.let(::persistCompletedGame)
    deleteGameId?.let(::deleteCompletedGame)
    return updatedState
  }

  private fun commitInstantBotBatch(
    expectedStartGame: YahtzeeGameState,
    result: InstantBotBatchResult,
    isCurrentJobLocked: () -> Boolean,
  ): Boolean {
    var recordGame: CompletedGameRecord? = null
    val committed =
      synchronized(stateLock) {
        val current = _uiState.value
        val pending = pendingInstantBatch
        val matchesExpected =
          if (pending != null) {
            pending.startGame == expectedStartGame
          } else {
            current.game == expectedStartGame
          }
        if (
          !isCurrentJobLocked() ||
            !shouldRunBotsLocked(current) ||
            current.settings.bots.animateTurns ||
            !matchesExpected
        ) {
          return@synchronized false
        }
        val next = result.game
        if (pending == null && next == current.game) {
          if (current.instantBotVisualState != InstantBotVisualState.NONE) {
            _uiState.value = current.copy(instantBotVisualState = InstantBotVisualState.NONE)
          }
          return@synchronized false
        }
        pendingInstantBatch = null
        if (pending != null && pending.isNewSession) {
          currentGameId = pending.gameId
          currentOrderRandomized = pending.orderRandomized
          botProfiles = pending.botProfiles
          lastAddedBotIndex = null
          hasAddedBotInSetup = false
        }
        val hasScoreEvent =
          next.phase != GamePhase.GAME_OVER &&
            (result.botScoredCount > 0 || (pending != null && !pending.isNewSession))
        val nextScoreEventSeq =
          if (hasScoreEvent) {
            current.scoreEventSequence + 1
          } else {
            current.scoreEventSequence
          }
        val hasTurnStart =
          next.phase == GamePhase.PLAYING && (result.botScoredCount > 0 || pending != null)
        val nextTurnStartSeq =
          if (hasTurnStart) {
            current.turnStartSequence + 1
          } else {
            current.turnStartSequence
          }
        botCommentary.clear()
        if (pending != null && pending.isNewSession) {
          _settledRollSequence.value = next.rollSequence
        } else if (next.rollSequence > _settledRollSequence.value) {
          _settledRollSequence.value = next.rollSequence
        }
        val sanitizedPlayers =
          next.players.map(PlayerScorecard::toSetupPlayer).ifEmpty { current.setupPlayers }
        val wasGameOver =
          pending?.startGame?.phase == GamePhase.GAME_OVER ||
            current.game.phase == GamePhase.GAME_OVER
        val isNewGameOver =
          next.phase == GamePhase.GAME_OVER && (pending?.isNewSession == true || !wasGameOver)
        pendingBotRolls.clear()
        botLogCommentary.clear()
        _uiState.value =
          current.copy(
            game = next,
            setupPlayers =
              if (pending != null && pending.isNewSession) {
                sanitizedPlayers
              } else {
                current.setupPlayers
              },
            defaultBotIntelligence =
              if (pending != null && pending.isNewSession) {
                null
              } else {
                current.defaultBotIntelligence
              },
            canCancelSetup =
              if (pending != null && pending.isNewSession) {
                false
              } else {
                current.canCancelSetup
              },
            lastScoredCells = result.lastScoredCells,
            scoreEventSequence = nextScoreEventSeq,
            turnStartSequence = nextTurnStartSeq,
            botStatusText = null,
            botPlayByPlay =
              if (pending != null && pending.isNewSession) {
                result.newPlayByPlay
              } else {
                current.botPlayByPlay + result.newPlayByPlay
              },
            instantBotVisualState = InstantBotVisualState.NONE,
          )
        latestSession =
          GameSession(
            gameId = currentGameId,
            orderRandomized = currentOrderRandomized,
            state = next,
            lastScoredCells = result.lastScoredCells,
            lastPlayers = sanitizedPlayers,
            botProfiles = botProfiles,
            botPlayByPlay = _uiState.value.botPlayByPlay,
          )
        if (isNewGameOver) {
          recordGame =
            buildCompletedGameRecord(
              gameId = currentGameId,
              orderRandomized = currentOrderRandomized,
              state = next,
              botProfiles = botProfiles,
              completedAt = nowProvider(),
            )
        }
        true
      }
    if (committed) {
      persistSession()
    }
    recordGame?.let(::persistCompletedGame)
    return committed
  }

  private fun abortPendingInstantBatchLocked(clearBlankBoard: Boolean): Boolean {
    val current = _uiState.value
    val pending = pendingInstantBatch
    pendingInstantBatch = null
    if (pending != null && pending.flushStartGameOnPause) {
      val next = pending.startGame
      val nextScoreEventSeq =
        if (next.phase != GamePhase.GAME_OVER) {
          current.scoreEventSequence + 1
        } else {
          current.scoreEventSequence
        }
      val nextTurnStartSeq =
        if (next.phase == GamePhase.PLAYING) {
          current.turnStartSequence + 1
        } else {
          current.turnStartSequence
        }
      val sanitizedPlayers =
        next.players.map(PlayerScorecard::toSetupPlayer).ifEmpty { current.setupPlayers }
      _uiState.value =
        current.copy(
          game = next,
          lastScoredCells = pending.startLastScoredCells,
          scoreEventSequence = nextScoreEventSeq,
          turnStartSequence = nextTurnStartSeq,
          botStatusText = null,
          instantBotVisualState = InstantBotVisualState.NONE,
        )
      latestSession =
        GameSession(
          gameId = currentGameId,
          orderRandomized = currentOrderRandomized,
          state = next,
          lastScoredCells = pending.startLastScoredCells,
          lastPlayers = sanitizedPlayers,
          botProfiles = botProfiles,
          botPlayByPlay = current.botPlayByPlay,
        )
      return true
    }
    val shouldClearVisual =
      pending != null ||
        (clearBlankBoard && current.instantBotVisualState == InstantBotVisualState.BLANK_BOARD)
    if (shouldClearVisual && current.instantBotVisualState != InstantBotVisualState.NONE) {
      _uiState.value = current.copy(instantBotVisualState = InstantBotVisualState.NONE)
    }
    return false
  }

  private fun shouldRunBotsLocked(state: YahtzeeUiState): Boolean =
    isBotExecutionActive &&
      state.isLoaded &&
      (pendingInstantBatch != null ||
        (state.game.phase == GamePhase.PLAYING && state.game.isCurrentPlayerBot))

  private fun publishBotIntent(intent: BotIntent?, heldForLog: List<Boolean>? = null) {
    synchronized(stateLock) {
      val current = _uiState.value
      if (!shouldRunBotsLocked(current) || !current.settings.bots.animateTurns) return
      val nextText =
        botCommentary.publish(
          intent = intent,
          commentaryEnabled = current.settings.bots.commentaryEnabled,
          currentStatusText = current.botStatusText,
        )
      val logMessage =
        if (intent != null && current.game.rollCount > 0) {
          if (nextText != null) {
            nextText
          } else {
            botLogCommentary.publish(
              intent = intent,
              commentaryEnabled = true,
              currentStatusText = null,
            )
          }
        } else {
          null
        }
      if (logMessage != null) {
        val rollNumber = current.game.rollCount
        val held = heldForLog ?: current.game.held
        val existingIdx = pendingBotRolls.indexOfLast { it.rollNumber == rollNumber }
        val entry =
          BotPlayByPlayRoll(
            rollNumber = rollNumber,
            dice = current.game.dice,
            held = held,
            message = logMessage,
          )
        if (existingIdx >= 0) {
          pendingBotRolls[existingIdx] = entry
        } else {
          pendingBotRolls.add(entry)
        }
      }
      if (nextText != current.botStatusText) {
        _uiState.value = current.copy(botStatusText = nextText)
      }
    }
  }

  private fun persistCompletedGame(record: CompletedGameRecord) {
    val repo = repository ?: return
    viewModelScope.launch {
      statsWriteMutex.withLock {
        runCatching {
          val resolvedPlayers =
            record.players.map { seat ->
              if (seat.playerKind == PlayerKind.BOT && seat.botIntelligence != null) {
                val botProfile = repo.getBotProfile(seat.botIntelligence!!)
                seat.copy(profileId = botProfile.id)
              } else {
                seat
              }
            }
          repo.upsertCompletedGame(record.copy(players = resolvedPlayers))
        }
      }
    }
  }

  private fun deleteCompletedGame(gameId: String) {
    val repo = repository ?: return
    viewModelScope.launch { statsWriteMutex.withLock { runCatching { repo.deleteGame(gameId) } } }
  }

  private fun persistSettings() {
    viewModelScope.launch {
      persistenceMutex.withLock {
        val snapshot = synchronized(stateLock) { latestSettings } ?: return@withLock
        if (snapshot == lastPersistedSettings) return@withLock
        persistence.saveSettings(snapshot)
        lastPersistedSettings = snapshot
      }
    }
  }

  private fun persistSession() {
    viewModelScope.launch {
      persistenceMutex.withLock {
        val snapshot = synchronized(stateLock) { latestSession } ?: return@withLock
        if (snapshot == lastPersistedSession) return@withLock
        persistence.saveSession(snapshot)
        lastPersistedSession = snapshot
      }
    }
  }

  companion object {
    fun factory(context: Context): ViewModelProvider.Factory {
      val appContext = context.applicationContext
      return viewModelFactory {
        initializer {
          val database =
            YahtzeeDatabase.configureAndBuild(
              Room.databaseBuilder(
                appContext,
                YahtzeeDatabase::class.java,
                YahtzeeDatabase.DEFAULT_DB_NAME,
              ),
            )
          val repository = RoomYahtzeeRepository(database)
          YahtzeeViewModel(
            persistence = GameStateStore.fromContext(appContext),
            repository = repository,
          )
        }
      }
    }
  }
}

private fun syncSetupProfileNames(
  players: List<SetupPlayer>,
  allProfiles: List<PlayerProfileRecord>,
): List<SetupPlayer> {
  if (allProfiles.isEmpty() || players.none { !it.isBot && it.profileId != null }) {
    return players
  }
  val profilesById = allProfiles.filter { it.playerKind == PlayerKind.HUMAN }.associateBy { it.id }
  var changed = false
  val updated = players.map { player ->
    val profileId = player.profileId
    val profile = if (!player.isBot && profileId != null) profilesById[profileId] else null
    if (profile != null) {
      val syncedName = profile.displayName.take(SetupPlayers.MAX_PLAYER_NAME_LENGTH)
      if (syncedName != player.name) {
        changed = true
        player.copy(name = syncedName)
      } else {
        player
      }
    } else {
      player
    }
  }
  return if (changed) updated else players
}

private fun nextUnusedColorSlot(players: List<SetupPlayer>): Int {
  val used = players.map { Math.floorMod(it.colorIndex, SetupPlayers.COLOR_SLOT_COUNT) }.toSet()
  return (0 until SetupPlayers.COLOR_SLOT_COUNT).firstOrNull { it !in used }
    ?: (players.size % SetupPlayers.COLOR_SLOT_COUNT)
}

private fun resolveBotProfileIds(
  players: List<SetupPlayer>,
  allProfiles: List<PlayerProfileRecord>,
): List<SetupPlayer> = players.map { player ->
  val tier = player.botIntelligence
  if (tier != null) {
    val botId =
      allProfiles.firstOrNull { it.playerKind == PlayerKind.BOT && it.botIntelligence == tier }?.id
    player.copy(profileId = botId)
  } else {
    player
  }
}

internal fun buildSetupPlayersFromProfiles(
  profiles: List<PlayerProfileRecord>,
): List<SetupPlayer> {
  val usedColors = mutableSetOf<Int>()
  var botNumber = 0
  return profiles.map { profile ->
    val preferred = profile.colorIndex?.let { Math.floorMod(it, SetupPlayers.COLOR_SLOT_COUNT) }
    val color =
      if (preferred != null && preferred !in usedColors) {
        preferred
      } else {
        (0 until SetupPlayers.COLOR_SLOT_COUNT).firstOrNull { it !in usedColors }
          ?: (usedColors.size % SetupPlayers.COLOR_SLOT_COUNT)
      }
    usedColors += color
    val type =
      if (profile.playerKind == PlayerKind.BOT && profile.botIntelligence != null) {
        botNumber++
        PlayerType.Bot(profile.botIntelligence!!)
      } else {
        PlayerType.Human
      }
    val name =
      if (type is PlayerType.Bot) {
        "${type.intelligence.displayName} $botNumber"
      } else {
        profile.displayName.take(SetupPlayers.MAX_PLAYER_NAME_LENGTH)
      }
    SetupPlayer(
      name = name,
      type = type,
      colorIndex = color,
      profileId = profile.id,
    )
  }
}

private fun buildCompletedGameRecord(
  gameId: String,
  orderRandomized: Boolean,
  state: YahtzeeGameState,
  botProfiles: Map<Int, BotProfile>,
  completedAt: String,
): CompletedGameRecord =
  CompletedGameRecord(
    gameId = gameId,
    orderRandomized = orderRandomized,
    completedAt = completedAt,
    players =
      state.players.mapIndexed { seatIndex, scorecard ->
        val tier = scorecard.botIntelligence
        CompletedGamePlayerRecord(
          seatIndex = seatIndex,
          profileId = scorecard.profileId,
          displayNameSnapshot = scorecard.name,
          playerKind = if (scorecard.isBot) PlayerKind.BOT else PlayerKind.HUMAN,
          botIntelligence = tier,
          botProfileToken = botProfiles[seatIndex]?.let(BotStrategies::encodeProfile),
          colorIndex = Math.floorMod(scorecard.colorIndex, SetupPlayers.COLOR_SLOT_COUNT),
          scores = scorecard.scores,
        )
      },
  )

internal fun nextLastScoredCellsAfterScore(
  previous: YahtzeeGameState,
  next: YahtzeeGameState,
  currentCells: List<LastScoredCell>,
  category: YahtzeeCategory,
): List<LastScoredCell> {
  if (next.phase == GamePhase.GAME_OVER) return emptyList()
  val clearIncomingHuman = !next.isCurrentPlayerBot
  val newCell = LastScoredCell(playerIndex = previous.currentPlayerIndex, category = category)
  return currentCells.filterNot {
    it.playerIndex == previous.currentPlayerIndex ||
      (clearIncomingHuman && it.playerIndex == next.currentPlayerIndex)
  } + newCell
}

private fun shouldTriggerBotHandoff(
  previous: YahtzeeGameState,
  next: YahtzeeGameState,
  incrementScoreEvent: Boolean,
): Boolean =
  incrementScoreEvent &&
    previous.isCurrentPlayerBot &&
    ((next.phase == GamePhase.PLAYING && !next.isCurrentPlayerBot) ||
      (next.phase == GamePhase.GAME_OVER && next.players.any { !it.isBot }))

private fun shouldClearBotStatus(
  previous: YahtzeeGameState,
  next: YahtzeeGameState,
): Boolean =
  next.phase != GamePhase.PLAYING ||
    !next.isCurrentPlayerBot ||
    next.currentPlayerIndex != previous.currentPlayerIndex ||
    next.rollCount == 0 ||
    (previous.rollCount == 0 && next.rollCount == 1)
