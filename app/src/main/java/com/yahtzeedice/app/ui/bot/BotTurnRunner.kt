package com.yahtzeedice.app.ui.bot

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotDecisionPacing
import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.bot.BotStrategyResolver
import com.yahtzeedice.app.data.BotPlayByPlayEntry
import com.yahtzeedice.app.data.BotPlayByPlayRoll
import com.yahtzeedice.app.data.LastScoredCell
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.BotTurnTiming
import com.yahtzeedice.app.ui.YahtzeeUiState
import com.yahtzeedice.app.ui.nextLastScoredCellsAfterScore
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Atomic snapshot of the active bot seat and game state used to compute a decision off-Main. */
internal data class BotDecisionSnapshot(
  val game: YahtzeeGameState,
  val intelligence: BotIntelligence,
  val profile: BotProfile?,
)

/** Atomic snapshot for simulating consecutive instant bot turns off-Main. */
internal data class InstantBotBatchSnapshot(
  val game: YahtzeeGameState,
  val lastScoredCells: List<LastScoredCell>,
  val botProfiles: Map<Int, BotProfile>,
)

/** Output of an off-Main instant bot turn batch ready to commit atomically on Main. */
internal data class InstantBotBatchResult(
  val game: YahtzeeGameState,
  val lastScoredCells: List<LastScoredCell>,
  val botScoredCount: Int,
  val newPlayByPlay: List<BotPlayByPlayEntry> = emptyList(),
)

/**
 * Orchestrates automated bot turns with either animated step-by-step pacing or atomic off-Main
 * instant execution.
 */
internal class BotTurnRunner(
  private val scope: CoroutineScope,
  private val stateLock: Any,
  private val uiState: StateFlow<YahtzeeUiState>,
  private val settledRollSequence: StateFlow<Int>,
  private val timing: BotTurnTiming,
  private val strategyResolver: BotStrategyResolver,
  private val decisionDispatcher: CoroutineDispatcher,
  private val decisionRandom: Random,
  private val nextDie: () -> Int,
  private val host: Host,
  private val intentFormatter: BotIntentFormatter = CuratedBotIntentFormatter,
  private val commentaryRandom: Random = Random.Default,
) {
  internal interface Host {
    fun shouldRunBotsLocked(): Boolean

    fun captureDecisionSnapshotLocked(): BotDecisionSnapshot?

    fun captureInstantBatchSnapshotLocked(): InstantBotBatchSnapshot?

    fun commitInstantBatch(
      expectedStartGame: YahtzeeGameState,
      result: InstantBotBatchResult,
      isCurrentJobLocked: () -> Boolean,
    ): Boolean

    fun publishBotIntent(intent: BotIntent?, heldForLog: List<Boolean>? = null)

    fun roll(): YahtzeeGameState?

    fun toggleHold(index: Int): YahtzeeGameState?

    fun scoreCategory(category: YahtzeeCategory): YahtzeeGameState?
  }

  private var botRunnerJob: Job? = null

  /** Cancels any active runner loop and relaunches immediately if a bot turn should be running. */
  fun restart() {
    synchronized(stateLock) {
      botRunnerJob?.cancel()
      botRunnerJob = null
      syncLocked()
    }
  }

  /** Starts or cancels the runner loop to match whether a bot turn should currently execute. */
  fun sync() {
    synchronized(stateLock) { syncLocked() }
  }

  private fun syncLocked() {
    if (!host.shouldRunBotsLocked()) {
      botRunnerJob?.cancel()
      botRunnerJob = null
    } else if (botRunnerJob?.isActive != true) {
      // Assign botRunnerJob before starting so eager dispatchers (Android's
      // Dispatchers.Main.immediate) observe botRunnerJob === currentJob on entry.
      val job = scope.launch(start = CoroutineStart.LAZY) { runBotTurnsLoop() }
      botRunnerJob = job
      job.start()
    }
  }

  private suspend fun runBotTurnsLoop() {
    val currentJob = currentCoroutineContext()[Job]
    var completedBotTurnInLoop = false
    try {
      while (true) {
        val (game, animateTurns) =
          synchronized(stateLock) {
            if (botRunnerJob !== currentJob || !host.shouldRunBotsLocked()) return
            val ui = uiState.value
            ui.game to ui.settings.bots.animateTurns
          }

        if (!animateTurns) {
          runInstantBotTurns(currentJob)
          return
        }

        if (game.rollCount == 0) {
          val startDelayMs =
            if (completedBotTurnInLoop) {
              timing.botToBotTurnStartDelayMs
            } else {
              timing.turnStartDelayMs
            }
          delay(startDelayMs)
          host.roll() ?: return
          continue
        }

        waitForRollVisualReadability(game.rollSequence)

        val snapshot =
          synchronized(stateLock) {
            if (botRunnerJob !== currentJob || !host.shouldRunBotsLocked()) return
            host.captureDecisionSnapshotLocked() ?: return
          }
        if (snapshot.game.rollCount <= 0) continue

        val decision =
          withContext(decisionDispatcher) {
            val strategy = strategyResolver.resolve(snapshot.intelligence, snapshot.profile)
            strategy.decide(snapshot.game, decisionRandom)
          }
        val stillActive =
          synchronized(stateLock) { botRunnerJob === currentJob && host.shouldRunBotsLocked() }
        if (!stillActive) return

        when (decision) {
          is BotDecision.Score -> {
            val suspenseDelayMs = currentSuspenseDelayMs(decision.pacing)
            if (decision.intent != null) {
              host.publishBotIntent(
                decision.intent,
                heldForLog = List(YahtzeeRules.DICE_COUNT) { false },
              )
            } else if (suspenseDelayMs > 0L) {
              host.publishBotIntent(null)
            }
            if (suspenseDelayMs > 0L) {
              delay(suspenseDelayMs)
            }
            host.scoreCategory(decision.category) ?: return
            completedBotTurnInLoop = true
          }
          is BotDecision.HoldAndRoll -> {
            host.publishBotIntent(decision.intent, heldForLog = decision.targetHeld)
            val unholdIndices =
              (0 until YahtzeeRules.DICE_COUNT).filter {
                snapshot.game.held[it] && !decision.targetHeld[it]
              }
            val holdIndices =
              (0 until YahtzeeRules.DICE_COUNT).filter {
                !snapshot.game.held[it] && decision.targetHeld[it]
              }
            val changedIndices = unholdIndices + holdIndices
            if (changedIndices.isNotEmpty()) {
              changedIndices.forEachIndexed { stepIdx, dieIdx ->
                if (stepIdx > 0) {
                  delay(timing.betweenHoldTogglesDelayMs)
                }
                host.toggleHold(dieIdx) ?: return
              }
              delay(timing.afterHoldsBeforeRollDelayMs)
            }
            val suspenseDelayMs = currentSuspenseDelayMs(decision.pacing)
            if (suspenseDelayMs > 0L) {
              delay(suspenseDelayMs)
            }
            host.roll() ?: return
          }
        }
      }
    } finally {
      synchronized(stateLock) {
        if (botRunnerJob === currentJob) {
          botRunnerJob = null
        }
      }
    }
  }

  private suspend fun runInstantBotTurns(currentJob: Job?) {
    val pair =
      synchronized(stateLock) {
        if (
          botRunnerJob !== currentJob ||
            !host.shouldRunBotsLocked() ||
            uiState.value.settings.bots.animateTurns
        ) {
          return
        }
        val snapshot = host.captureInstantBatchSnapshotLocked() ?: return
        snapshot to Random(commentaryRandom.nextLong())
      }
    val (snapshot, instantCommentaryRandom) = pair

    val result =
      withContext(decisionDispatcher) {
        simulateInstantBotTurns(snapshot, instantCommentaryRandom)
      }
    host.commitInstantBatch(
      expectedStartGame = snapshot.game,
      result = result,
      isCurrentJobLocked = { botRunnerJob === currentJob },
    )
  }

  private suspend fun simulateInstantBotTurns(
    snapshot: InstantBotBatchSnapshot,
    instantCommentaryRandom: Random,
  ): InstantBotBatchResult {
    var game = snapshot.game
    var lastScoredCells = snapshot.lastScoredCells
    var botScoredCount = 0
    val playByPlay = mutableListOf<BotPlayByPlayEntry>()
    val currentTurnRolls = mutableListOf<BotPlayByPlayRoll>()
    val commentaryState =
      BotCommentaryState(formatter = intentFormatter, random = instantCommentaryRandom)

    while (game.phase == GamePhase.PLAYING && game.isCurrentPlayerBot) {
      currentCoroutineContext().ensureActive()
      if (game.rollCount == 0) {
        val rolled = YahtzeeRules.roll(game, nextDie = nextDie)
        if (rolled == game) break
        game = rolled
        continue
      }

      val playerIndex = game.currentPlayerIndex
      val player = game.currentPlayer ?: break
      val tier = player.botIntelligence ?: break
      val strategy = strategyResolver.resolve(tier, snapshot.botProfiles[playerIndex])
      when (val decision = strategy.decide(game, decisionRandom)) {
        is BotDecision.Score -> {
          val scoreMessage =
            commentaryState.publish(
              intent = decision.intent,
              commentaryEnabled = true,
              currentStatusText = null,
            )
          if (scoreMessage != null) {
            currentTurnRolls.add(
              BotPlayByPlayRoll(
                rollNumber = game.rollCount,
                dice = game.dice,
                held = List(YahtzeeRules.DICE_COUNT) { false },
                message = scoreMessage,
              ),
            )
          }
          val scored = YahtzeeRules.scoreCategory(game, decision.category)
          if (scored == game) break
          val scoredPoints = scored.players.getOrNull(playerIndex)?.scores?.get(decision.category) ?: 0
          playByPlay.add(
            BotPlayByPlayEntry(
              playerIndex = playerIndex,
              playerName = player.name,
              botIntelligence = tier,
              roundNumber = player.scores.size + 1,
              rolls = currentTurnRolls.toList(),
              scoredCategory = decision.category,
              scoredPoints = scoredPoints,
            ),
          )
          currentTurnRolls.clear()
          commentaryState.clear()
          lastScoredCells =
            nextLastScoredCellsAfterScore(game, scored, lastScoredCells, decision.category)
          botScoredCount++
          game = scored
        }
        is BotDecision.HoldAndRoll -> {
          val holdMessage =
            commentaryState.publish(
              intent = decision.intent,
              commentaryEnabled = true,
              currentStatusText = null,
            )
          if (holdMessage != null) {
            currentTurnRolls.add(
              BotPlayByPlayRoll(
                rollNumber = game.rollCount,
                dice = game.dice,
                held = decision.targetHeld,
                message = holdMessage,
              ),
            )
          }
          val heldGame = applyTargetHeld(game, decision.targetHeld)
          val rolled = YahtzeeRules.roll(heldGame, nextDie = nextDie)
          if (rolled == heldGame) break
          game = rolled
        }
      }
    }

    return InstantBotBatchResult(
      game = game,
      lastScoredCells = lastScoredCells,
      botScoredCount = botScoredCount,
      newPlayByPlay = playByPlay,
    )
  }

  private fun applyTargetHeld(
    state: YahtzeeGameState,
    targetHeld: List<Boolean>,
  ): YahtzeeGameState {
    var next = state
    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      if (next.held[i] && !targetHeld[i]) {
        next = YahtzeeRules.toggleHold(next, i)
      }
    }
    for (i in 0 until YahtzeeRules.DICE_COUNT) {
      if (!next.held[i] && targetHeld[i]) {
        next = YahtzeeRules.toggleHold(next, i)
      }
    }
    return next
  }

  private fun currentSuspenseDelayMs(pacing: BotDecisionPacing): Long {
    val animEnabled = synchronized(stateLock) { uiState.value.settings.rollAnimationEnabled }
    return if (animEnabled) timing.suspenseDelayMs(pacing) else 0L
  }

  private suspend fun waitForRollVisualReadability(rollSequence: Int) {
    val animEnabled = synchronized(stateLock) { uiState.value.settings.rollAnimationEnabled }
    if (animEnabled) {
      combine(settledRollSequence, uiState) { settledSeq, ui ->
          settledSeq >= rollSequence || !ui.settings.rollAnimationEnabled
        }
        .first { it }
    }
    val postDelay =
      synchronized(stateLock) {
        if (uiState.value.settings.rollAnimationEnabled) {
          timing.postSettleDelayMs
        } else {
          timing.postSnappedRollDelayMs
        }
      }
    delay(postDelay)
  }
}
