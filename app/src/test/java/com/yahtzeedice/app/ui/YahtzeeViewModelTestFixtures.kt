package com.yahtzeedice.app.ui

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotDecisionPacing
import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.bot.BotStrategies
import com.yahtzeedice.app.bot.BotStrategy
import com.yahtzeedice.app.bot.BotStrategyResolver
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.data.GamePersistence
import com.yahtzeedice.app.data.GameSession
import com.yahtzeedice.app.data.PersistedData
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.ui.bot.BotIntentFormatter
import com.yahtzeedice.app.ui.bot.CuratedBotIntentFormatter
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** JUnit rule that binds [Dispatchers.Main] to a controllable [TestDispatcher]. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
  val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
  override fun starting(description: Description) {
    Dispatchers.setMain(dispatcher)
  }

  override fun finished(description: Description) {
    Dispatchers.resetMain()
  }
}

/** In-memory [GamePersistence] recording all writes and concurrency metrics for ViewModel tests. */
internal class FakeGamePersistence(
  private val initialData: PersistedData = PersistedData(),
) : GamePersistence {
  val savedSettings = mutableListOf<AppSettings>()
  val savedSessions = mutableListOf<GameSession>()

  var activeWriteCount = 0
  var maxConcurrentWrites = 0
  var onBeforeSaveSession: (suspend (GameSession) -> Unit)? = null
  var onBeforeSaveSettings: (suspend (AppSettings) -> Unit)? = null

  override suspend fun load(): PersistedData = initialData

  override suspend fun saveSession(session: GameSession) {
    activeWriteCount++
    maxConcurrentWrites = maxOf(maxConcurrentWrites, activeWriteCount)
    try {
      onBeforeSaveSession?.invoke(session)
      savedSessions.add(session)
    } finally {
      activeWriteCount--
    }
  }

  override suspend fun saveSettings(settings: AppSettings) {
    activeWriteCount++
    maxConcurrentWrites = maxOf(maxConcurrentWrites, activeWriteCount)
    try {
      onBeforeSaveSettings?.invoke(settings)
      savedSettings.add(settings)
    } finally {
      activeWriteCount--
    }
  }
}

/** Deterministic [Random] feeding queued `nextInt(bound)` outcomes. */
internal class ScriptedRandom(
  private val ints: ArrayDeque<Int> = ArrayDeque(),
) : Random() {
  constructor(vararg values: Int) : this(ArrayDeque(values.toList()))

  override fun nextBits(bitCount: Int): Int = 0

  override fun nextInt(until: Int): Int =
    if (ints.isNotEmpty()) ints.removeFirst().coerceIn(0, until - 1) else 0
}

/**
 * Delegating [CoroutineDispatcher] that counts dispatches and exposes whether the current block is
 * executing inside this dispatcher.
 */
internal class RecordingCoroutineDispatcher(
  private val delegate: CoroutineDispatcher,
) : CoroutineDispatcher() {
  var dispatchCount = 0
    private set

  private val active = ThreadLocal.withInitial { false }

  val isCurrentThreadDispatchedHere: Boolean
    get() = active.get() == true

  override fun dispatch(context: CoroutineContext, block: Runnable) {
    dispatchCount++
    delegate.dispatch(context) {
      val previous = active.get()
      active.set(true)
      try {
        block.run()
      } finally {
        active.set(previous)
      }
    }
  }
}

/** [BotStrategy] replaying a scripted queue of [BotDecision]s in order. */
internal class ScriptedBotStrategy(
  decisions: List<BotDecision>,
) : BotStrategy {
  constructor(vararg decisions: BotDecision) : this(decisions.toList())

  private val queue = ArrayDeque(decisions)

  override fun decide(state: YahtzeeGameState, random: Random): BotDecision =
    queue.removeFirstOrNull()
      ?: error("ScriptedBotStrategy exhausted at rollCount=${state.rollCount}, dice=${state.dice}")
}

internal fun scriptedResolver(strategy: BotStrategy): BotStrategyResolver =
  BotStrategyResolver { _, _ ->
    strategy
  }

internal fun scriptedResolver(vararg decisions: BotDecision): BotStrategyResolver =
  scriptedResolver(ScriptedBotStrategy(*decisions))

/** [BotStrategy] that immediately scores the active player's first open category. */
internal fun scoreFirstOpenStrategy(
  pacing: BotDecisionPacing = BotDecisionPacing.ROUTINE,
  intent: BotIntent? = null,
): BotStrategy = BotStrategy { state, _ ->
  val category = checkNotNull(state.currentPlayer).openCategories.first()
  BotDecision.Score(category = category, pacing = pacing, intent = intent)
}

internal val FAST_BOT_TURN_TIMING =
  BotTurnTiming(
    turnStartDelayMs = 1L,
    postSettleDelayMs = 1L,
    postSnappedRollDelayMs = 1L,
    betweenHoldTogglesDelayMs = 1L,
    afterHoldsBeforeRollDelayMs = 1L,
    moderateSuspenseDelayMs = 1L,
    highSuspenseDelayMs = 1L,
    peakSuspenseDelayMs = 1L,
    botToBotTurnStartDelayMs = 1L,
  )

internal fun createBotViewModel(
  game: YahtzeeGameState,
  decisionDispatcher: CoroutineDispatcher,
  settings: AppSettings = AppSettings(rollAnimationEnabled = false),
  botProfiles: Map<Int, BotProfile> = emptyMap(),
  botTurnTiming: BotTurnTiming = BotTurnTiming(),
  botRandom: Random = Random.Default,
  botDecisionRandom: Random = Random.Default,
  botIntentFormatter: BotIntentFormatter = CuratedBotIntentFormatter,
  nextDie: () -> Int = { 4 },
  strategyResolver: BotStrategyResolver = BotStrategies,
  persistence: FakeGamePersistence =
    FakeGamePersistence(
      PersistedData(
        session = GameSession(state = game, botProfiles = botProfiles),
        settings = settings,
      ),
    ),
): YahtzeeViewModel =
  YahtzeeViewModel(
    persistence = persistence,
    botTurnTiming = botTurnTiming,
    botRandom = botRandom,
    botIntentFormatter = botIntentFormatter,
    nextDie = nextDie,
    strategyResolver = strategyResolver,
    decisionDispatcher = decisionDispatcher,
    botDecisionRandom = botDecisionRandom,
  )
