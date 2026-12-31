package com.yahtzeedice.app.ui.bot

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotDecisionPacing
import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.bot.BotStrategyResolver
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.BotTurnTiming
import com.yahtzeedice.app.ui.YahtzeeUiState
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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

/**
 * Orchestrates automated bot turns with animated timing, sequential unhold-first hold toggles,
 * commentary publishing, and off-Main strategy evaluation.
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
  private val host: Host,
) {
  internal interface Host {
    fun shouldRunBotsLocked(): Boolean

    fun captureDecisionSnapshotLocked(): BotDecisionSnapshot?

    fun publishBotIntent(intent: BotIntent?)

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
        val game =
          synchronized(stateLock) {
            if (botRunnerJob !== currentJob || !host.shouldRunBotsLocked()) return
            uiState.value.game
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

        val strategy = strategyResolver.resolve(snapshot.intelligence, snapshot.profile)
        val decision =
          withContext(decisionDispatcher) { strategy.decide(snapshot.game, decisionRandom) }
        val stillActive =
          synchronized(stateLock) { botRunnerJob === currentJob && host.shouldRunBotsLocked() }
        if (!stillActive) return

        when (decision) {
          is BotDecision.Score -> {
            val suspenseDelayMs = currentSuspenseDelayMs(decision.pacing)
            if (decision.intent != null) {
              host.publishBotIntent(decision.intent)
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
            host.publishBotIntent(decision.intent)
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
