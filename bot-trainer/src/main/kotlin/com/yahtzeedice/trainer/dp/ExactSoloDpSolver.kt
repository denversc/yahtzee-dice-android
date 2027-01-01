package com.yahtzeedice.trainer.dp

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.expert.ExpertTurnEvaluator
import com.yahtzeedice.app.bot.expert.ExpertTurnScratch
import com.yahtzeedice.app.bot.expert.YahtzeeDiceMath
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeRules
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * Exact optimal value table and reachability mask for 13-category solo Yahtzee under [YahtzeeRules]
 * (+35 upper bonus at 63+, no +100 Yahtzee bonus or Joker rules).
 *
 * Arrays are indexed by [ExactSoloDpSolver.stateIndex] (`(openMask shl 6) or cappedUpper`).
 *
 * @property values Optimal expected remaining score from each reachable `(openMask, cappedUpper)`
 *   state (`0f` for terminal `openMask == 0` and unreachable states).
 * @property reachable `true` iff `(openMask, cappedUpper)` is mathematically reachable from
 *   `(ALL_OPEN_MASK, 0)` by scoring closed upper categories `1..6` with counts `0..5`.
 * @property reachableCount Total number of `true` entries in [reachable].
 * @property optimalStartValue Optimal expected score of a fresh 13-round solo game from
 *   `(ALL_OPEN_MASK, 0)`.
 */
data class SoloDpTable(
  val values: FloatArray,
  val reachable: BooleanArray,
  val reachableCount: Int,
  val optimalStartValue: Float,
) {
  init {
    require(values.size == ExactSoloDpSolver.STATE_COUNT) {
      "values size must be ${ExactSoloDpSolver.STATE_COUNT}, got ${values.size}"
    }
    require(reachable.size == ExactSoloDpSolver.STATE_COUNT) {
      "reachable size must be ${ExactSoloDpSolver.STATE_COUNT}, got ${reachable.size}"
    }
    require(reachableCount in 0..ExactSoloDpSolver.STATE_COUNT) {
      "reachableCount must be in 0..${ExactSoloDpSolver.STATE_COUNT}, got $reachableCount"
    }
    require(optimalStartValue.isFinite()) {
      "optimalStartValue must be finite, got $optimalStartValue"
    }
  }

  /** Returns the exact optimal expected remaining score for ([openMask], [cappedUpper]). */
  fun valueAt(openMask: Int, cappedUpper: Int): Float =
    values[ExactSoloDpSolver.stateIndex(openMask, cappedUpper)]

  /** Returns whether ([openMask], [cappedUpper]) is mathematically reachable. */
  fun isReachable(openMask: Int, cappedUpper: Int): Boolean =
    reachable[ExactSoloDpSolver.stateIndex(openMask, cappedUpper)]

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is SoloDpTable) return false
    return reachableCount == other.reachableCount &&
      optimalStartValue.toBits() == other.optimalStartValue.toBits() &&
      values.contentEquals(other.values) &&
      reachable.contentEquals(other.reachable)
  }

  override fun hashCode(): Int {
    var result = values.contentHashCode()
    result = 31 * result + reachable.contentHashCode()
    result = 31 * result + reachableCount
    result = 31 * result + optimalStartValue.toBits()
    return result
  }
}

/**
 * Exact bottom-up Dynamic Programming solver, deterministic state-visit collector, and
 * `:engine`-verified Monte Carlo evaluator for 13-category solo Yahtzee.
 */
object ExactSoloDpSolver {
  const val STATE_COUNT: Int = YahtzeeDiceMath.MASK_COUNT * (YahtzeeDiceMath.UPPER_BONUS_CAP + 1)

  private const val UPPER_MASK_COUNT: Int = 1 shl YahtzeeDiceMath.FACE_COUNT // 64
  private const val LOWER_MASK_COUNT: Int =
    1 shl (YahtzeeDiceMath.CATEGORY_COUNT - YahtzeeDiceMath.FACE_COUNT) // 128
  private const val UPPER_CAP_STATES: Int = YahtzeeDiceMath.UPPER_BONUS_CAP + 1 // 64
  private const val ALL_UPPER_OPEN_MASK: Int = UPPER_MASK_COUNT - 1 // 0x3F

  private val SOLO_SETUP_PLAYERS: List<SetupPlayer> =
    listOf(SetupPlayer(name = "ExactDP", type = PlayerType.Bot(BotIntelligence.EXPERT)))

  /** Packed state index `(openMask shl 6) or cappedUpper` in `0 until STATE_COUNT`. */
  fun stateIndex(openMask: Int, cappedUpper: Int): Int {
    require(openMask in 0..YahtzeeDiceMath.ALL_OPEN_MASK) {
      "openMask must be in 0..${YahtzeeDiceMath.ALL_OPEN_MASK}, got $openMask"
    }
    require(cappedUpper in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
      "cappedUpper must be in 0..${YahtzeeDiceMath.UPPER_BONUS_CAP}, got $cappedUpper"
    }
    return (openMask shl 6) or cappedUpper
  }

  /**
   * Computes exact reachability for every `(openMask, cappedUpper)` state from `(ALL_OPEN_MASK, 0)`
   * by dynamic programming over the 6 upper categories (`face in 1..6`, counts `0..5`), then
   * broadcasting across all 128 lower-category bitmasks.
   */
  fun computeReachable(): BooleanArray {
    val upperReachable = BooleanArray(UPPER_MASK_COUNT * UPPER_CAP_STATES)
    upperReachable[(ALL_UPPER_OPEN_MASK shl 6) or 0] = true

    // Removing a bit strictly decreases upperOpenMask, so iterating descending visits all parents
    // before their children.
    for (upperOpenMask in ALL_UPPER_OPEN_MASK downTo 1) {
      val rowBase = upperOpenMask shl 6
      for (cat in 0 until YahtzeeDiceMath.FACE_COUNT) {
        val bit = 1 shl cat
        if ((upperOpenMask and bit) == 0) continue
        val nextUpperMask = upperOpenMask xor bit
        val nextRowBase = nextUpperMask shl 6
        val face = cat + 1
        for (u in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
          if (!upperReachable[rowBase or u]) continue
          for (count in 0..YahtzeeDiceMath.DICE_COUNT) {
            val nextU = (u + count * face).coerceAtMost(YahtzeeDiceMath.UPPER_BONUS_CAP)
            upperReachable[nextRowBase or nextU] = true
          }
        }
      }
    }

    val reachable = BooleanArray(STATE_COUNT)
    for (lowerMask in 0 until LOWER_MASK_COUNT) {
      val lowerShift = lowerMask shl 12
      System.arraycopy(upperReachable, 0, reachable, lowerShift, upperReachable.size)
    }
    return reachable
  }

  /**
   * Solves the exact 13-category solo Yahtzee Bellman equations bottom-up by `popcount(openMask)`
   * from `0` to `13`.
   *
   * Results are bit-for-bit deterministic regardless of [workerCount] or thread scheduling.
   */
  fun solve(workerCount: Int = defaultWorkerCount()): SoloDpTable {
    require(workerCount >= 1) { "workerCount must be >= 1, got $workerCount" }

    val reachable = computeReachable()
    var reachableCount = 0
    for (i in reachable.indices) {
      if (reachable[i]) reachableCount += 1
    }

    // Base case popcount == 0 (indices 0..63) is already initialized to 0f.
    val values = FloatArray(STATE_COUNT)
    val masksByPopcount = buildMasksByPopcount()

    if (workerCount == 1) {
      val scratch = ExpertTurnScratch()
      for (popcount in 1..YahtzeeDiceMath.CATEGORY_COUNT) {
        val masks = masksByPopcount[popcount]
        for (i in masks.indices) {
          solveMask(masks[i], reachable, values, scratch)
        }
      }
    } else {
      val executor = newWorkerPool(workerCount, "solo-dp-solver")
      val futures = ArrayList<Future<*>>(workerCount)
      try {
        val scratches = Array(workerCount) { ExpertTurnScratch() }
        for (popcount in 1..YahtzeeDiceMath.CATEGORY_COUNT) {
          val masks = masksByPopcount[popcount]
          val levelWorkers = workerCount.coerceAtMost(masks.size)
          if (levelWorkers == 1) {
            for (i in masks.indices) {
              solveMask(masks[i], reachable, values, scratches[0])
            }
            continue
          }

          val cursor = AtomicInteger(0)
          futures.clear()
          for (w in 0 until levelWorkers) {
            val workerScratch = scratches[w]
            futures.add(
              executor.submit {
                while (!Thread.currentThread().isInterrupted) {
                  val idx = cursor.getAndIncrement()
                  if (idx >= masks.size) break
                  solveMask(masks[idx], reachable, values, workerScratch)
                }
              },
            )
          }
          awaitAll(futures)
        }
      } catch (t: Throwable) {
        cancelAndDrain(futures)
        throw t
      } finally {
        shutdownAndAwaitTermination(executor)
      }
    }

    val optimalStartValue = values[stateIndex(YahtzeeDiceMath.ALL_OPEN_MASK, 0)]
    return SoloDpTable(
      values = values,
      reachable = reachable,
      reachableCount = reachableCount,
      optimalStartValue = optimalStartValue,
    )
  }

  /**
   * Simulates [games] deterministic solo games under the exact DP policy (with optional
   * [epsilonExplore] random non-full-hold / open-category exploration) and counts visits to every
   * `(openMask, cappedUpper)` state (recording both initial start-of-turn and every post-turn
   * state, for 14 state visits per game).
   *
   * Each game `g` is independently seeded from `(seed, g)`, so the returned counts are identical
   * regardless of [workerCount].
   */
  fun collectVisitCounts(
    dp: SoloDpTable,
    games: Int,
    seed: Long,
    epsilonExplore: Float = 0.0f,
    workerCount: Int = defaultWorkerCount(),
  ): IntArray {
    require(games >= 0) { "games must be non-negative, got $games" }
    require(epsilonExplore.isFinite() && epsilonExplore in 0.0f..1.0f) {
      "epsilonExplore must be finite and in 0.0..1.0, got $epsilonExplore"
    }
    require(workerCount >= 1) { "workerCount must be >= 1, got $workerCount" }

    val totalCounts = IntArray(STATE_COUNT)
    if (games == 0) return totalCounts

    val effectiveWorkers = workerCount.coerceAtMost(games)
    if (effectiveWorkers == 1) {
      simulateVisitRange(
        dpValues = dp.values,
        startGame = 0,
        endGameExclusive = games,
        baseSeed = seed,
        epsilonExplore = epsilonExplore,
        counts = totalCounts,
      )
      return totalCounts
    }

    val executor = newWorkerPool(effectiveWorkers, "solo-dp-visits")
    val futures = ArrayList<Future<IntArray>>(effectiveWorkers)
    try {
      val baseChunk = games / effectiveWorkers
      val remainder = games % effectiveWorkers
      var start = 0
      for (w in 0 until effectiveWorkers) {
        val count = baseChunk + if (w < remainder) 1 else 0
        val sliceStart = start
        val sliceEnd = start + count
        start = sliceEnd
        futures.add(
          executor.submit<IntArray> {
            val localCounts = IntArray(STATE_COUNT)
            simulateVisitRange(
              dpValues = dp.values,
              startGame = sliceStart,
              endGameExclusive = sliceEnd,
              baseSeed = seed,
              epsilonExplore = epsilonExplore,
              counts = localCounts,
            )
            localCounts
          },
        )
      }

      for (w in 0 until effectiveWorkers) {
        val localCounts = awaitResult(futures[w])
        for (i in 0 until STATE_COUNT) {
          totalCounts[i] += localCounts[i]
        }
      }
    } catch (t: Throwable) {
      cancelAndDrain(futures)
      throw t
    } finally {
      shutdownAndAwaitTermination(executor)
    }
    return totalCounts
  }

  /**
   * Plays [games] complete 13-round solo games through `:engine`'s [YahtzeeRules] using
   * [ExpertTurnEvaluator.decideFromOutcomeTable] backed by [dp], returning the measured average
   * grand total.
   */
  fun evaluateExactPolicyMonteCarlo(dp: SoloDpTable, games: Int, seed: Long): Double {
    require(games > 0) { "games must be positive, got $games" }

    val scratch = ExpertTurnScratch()
    var grandTotalSum = 0L

    for (g in 0 until games) {
      val rng = Random(gameSeed(seed, g))
      var state = YahtzeeRules.startNewGame(SOLO_SETUP_PLAYERS)

      while (state.phase != GamePhase.GAME_OVER) {
        val scorecard = checkNotNull(state.currentPlayer) { "Missing active player during game" }
        val openMask = YahtzeeDiceMath.openMaskOf(scorecard)
        val cappedUpper = YahtzeeDiceMath.cappedUpperOf(scorecard)
        populateSoloOutcomeValues(openMask, cappedUpper, dp.values, scratch.outcomeValues)

        val rolled1 = YahtzeeRules.roll(state) { rng.nextInt(1, YahtzeeDiceMath.FACE_COUNT + 1) }
        check(rolled1.rollCount == 1) { "Expected rollCount == 1 after initial roll" }
        state = rolled1

        while (true) {
          val decision =
            ExpertTurnEvaluator.decideFromOutcomeTable(
              dice = state.dice,
              held = state.held,
              rollCount = state.rollCount,
              openMask = openMask,
              outcomeValues = scratch.outcomeValues,
              scratch = scratch,
              random = rng,
            )
          when (decision) {
            is BotDecision.Score -> {
              val scored = YahtzeeRules.scoreCategory(state, decision.category)
              check(scored !== state) {
                "scoreCategory failed for category=${decision.category}, openMask=$openMask"
              }
              state = scored
              break
            }
            is BotDecision.HoldAndRoll -> {
              val prevRollCount = state.rollCount
              val heldState = YahtzeeRules.setHeld(state, decision.targetHeld)
              val rerolled =
                YahtzeeRules.roll(heldState) { rng.nextInt(1, YahtzeeDiceMath.FACE_COUNT + 1) }
              check(rerolled.rollCount == prevRollCount + 1) {
                "Expected rollCount ${prevRollCount + 1}, got ${rerolled.rollCount}"
              }
              state = rerolled
            }
          }
        }
      }

      val finalScorecard = state.players.single()
      check(finalScorecard.isComplete) { "Solo game terminated before all 13 categories scored" }
      grandTotalSum += finalScorecard.grandTotal
    }

    return grandTotalSum.toDouble() / games.toDouble()
  }

  private fun defaultWorkerCount(): Int =
    Runtime.getRuntime().availableProcessors().coerceAtMost(16)

  private fun buildMasksByPopcount(): Array<IntArray> {
    val buckets = Array(YahtzeeDiceMath.CATEGORY_COUNT + 1) { ArrayList<Int>() }
    for (mask in 1..YahtzeeDiceMath.ALL_OPEN_MASK) {
      buckets[YahtzeeDiceMath.openCountTable[mask]].add(mask)
    }
    return Array(YahtzeeDiceMath.CATEGORY_COUNT + 1) { popcount -> buckets[popcount].toIntArray() }
  }

  private fun solveMask(
    openMask: Int,
    reachable: BooleanArray,
    values: FloatArray,
    scratch: ExpertTurnScratch,
  ) {
    val rowBase = openMask shl 6
    val maxRemUpper = YahtzeeDiceMath.maxRemainingUpperTable[openMask]
    val outcomeValues = scratch.outcomeValues

    // Exact bonus-dead symmetry: whenever cappedUpper == 63 (bonus already clinched) or
    // cappedUpper + maxRemainingUpper < 63 (bonus impossible to clinch), no future +35 upper bonus
    // can ever be earned, so every such state for this openMask has a bit-for-bit identical
    // optimal expected remaining value.
    var hasBonusDeadValue = false
    var bonusDeadValue = 0f

    for (u in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
      val stateIdx = rowBase or u
      if (!reachable[stateIdx]) continue

      val isBonusDead =
        u == YahtzeeDiceMath.UPPER_BONUS_CAP || u + maxRemUpper < YahtzeeDiceMath.UPPER_BONUS_CAP
      if (isBonusDead && hasBonusDeadValue) {
        values[stateIdx] = bonusDeadValue
        continue
      }

      populateSoloOutcomeValues(openMask, u, values, outcomeValues)
      val ev = ExpertTurnEvaluator.expectedTurnValueFromRoll0(openMask, outcomeValues, scratch)
      values[stateIdx] = ev
      if (isBonusDead) {
        bonusDeadValue = ev
        hasBonusDeadValue = true
      }
    }
  }

  private fun populateSoloOutcomeValues(
    openMask: Int,
    cappedUpper: Int,
    values: FloatArray,
    outcomeValues: FloatArray,
  ) {
    for (cat in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl cat)) == 0) continue
      val nextMask = openMask xor (1 shl cat)
      val nextRowBase = nextMask shl 6
      val scores = YahtzeeDiceMath.categoryAchievableScores(cat)
      val base = cat * YahtzeeDiceMath.MAX_SCORE_SLOTS

      if (YahtzeeDiceMath.isUpperCategory(cat) && cappedUpper < YahtzeeDiceMath.UPPER_BONUS_CAP) {
        for (slot in scores.indices) {
          val points = scores[slot]
          val bonus = YahtzeeDiceMath.upperBonusDelta(cappedUpper, cat, points)
          val nextUpper = YahtzeeDiceMath.nextUpper(cappedUpper, cat, points)
          outcomeValues[base + slot] = points + bonus + values[nextRowBase or nextUpper]
        }
      } else {
        val futureValue = values[nextRowBase or cappedUpper]
        for (slot in scores.indices) {
          outcomeValues[base + slot] = scores[slot] + futureValue
        }
      }
    }
  }

  private fun simulateVisitRange(
    dpValues: FloatArray,
    startGame: Int,
    endGameExclusive: Int,
    baseSeed: Long,
    epsilonExplore: Float,
    counts: IntArray,
  ) {
    val scratch = ExpertTurnScratch()
    val dice =
      ArrayList<Int>(YahtzeeDiceMath.DICE_COUNT).apply {
        repeat(YahtzeeDiceMath.DICE_COUNT) { add(1) }
      }
    val held =
      ArrayList<Boolean>(YahtzeeDiceMath.DICE_COUNT).apply {
        repeat(YahtzeeDiceMath.DICE_COUNT) { add(false) }
      }

    for (g in startGame until endGameExclusive) {
      val rng = Random(gameSeed(baseSeed, g))
      var openMask = YahtzeeDiceMath.ALL_OPEN_MASK
      var cappedUpper = 0

      // Initial start-of-turn state (popcount == 13).
      counts[(openMask shl 6) or cappedUpper] += 1

      repeat(YahtzeeDiceMath.CATEGORY_COUNT) {
        populateSoloOutcomeValues(openMask, cappedUpper, dpValues, scratch.outcomeValues)

        for (i in 0 until YahtzeeDiceMath.DICE_COUNT) {
          dice[i] = rng.nextInt(1, YahtzeeDiceMath.FACE_COUNT + 1)
          held[i] = false
        }

        var rollCount = 1
        var chosenCategoryOrdinal: Int

        while (true) {
          if (rollCount == YahtzeeRules.MAX_ROLLS_PER_TURN) {
            chosenCategoryOrdinal =
              if (epsilonExplore > 0f && rng.nextFloat() < epsilonExplore) {
                pickRandomOpenCategory(openMask, rng)
              } else {
                val decision =
                  ExpertTurnEvaluator.decideFromOutcomeTable(
                    dice = dice,
                    held = held,
                    rollCount = rollCount,
                    openMask = openMask,
                    outcomeValues = scratch.outcomeValues,
                    scratch = scratch,
                    random = rng,
                  )
                (decision as BotDecision.Score).category.ordinal
              }
            break
          }

          if (epsilonExplore > 0f && rng.nextFloat() < epsilonExplore) {
            val diceIdx = YahtzeeDiceMath.diceToIndex(dice)
            val holds = YahtzeeDiceMath.nonFullHoldsForDice(diceIdx)
            val chosenHold = holds[rng.nextInt(holds.size)]
            val nextHeld = YahtzeeDiceMath.resolveStickyHoldMask(dice, held, chosenHold)
            applyHoldAndReroll(dice, held, nextHeld, rng)
            rollCount += 1
            continue
          }

          val decision =
            ExpertTurnEvaluator.decideFromOutcomeTable(
              dice = dice,
              held = held,
              rollCount = rollCount,
              openMask = openMask,
              outcomeValues = scratch.outcomeValues,
              scratch = scratch,
              random = rng,
            )
          when (decision) {
            is BotDecision.Score -> {
              chosenCategoryOrdinal =
                if (epsilonExplore > 0f && rng.nextFloat() < epsilonExplore) {
                  pickRandomOpenCategory(openMask, rng)
                } else {
                  decision.category.ordinal
                }
              break
            }
            is BotDecision.HoldAndRoll -> {
              applyHoldAndReroll(dice, held, decision.targetHeld, rng)
              rollCount += 1
            }
          }
        }

        val diceIdx = YahtzeeDiceMath.diceToIndex(dice)
        val points = YahtzeeDiceMath.score(diceIdx, chosenCategoryOrdinal)
        openMask = openMask xor (1 shl chosenCategoryOrdinal)
        cappedUpper = YahtzeeDiceMath.nextUpper(cappedUpper, chosenCategoryOrdinal, points)

        // Post-turn state (also serves as the next turn's start-of-turn state, or terminal state).
        counts[(openMask shl 6) or cappedUpper] += 1
      }
    }
  }

  private fun applyHoldAndReroll(
    dice: MutableList<Int>,
    held: MutableList<Boolean>,
    nextHeld: List<Boolean>,
    rng: Random,
  ) {
    for (i in 0 until YahtzeeDiceMath.DICE_COUNT) {
      val keep = nextHeld[i]
      held[i] = keep
      if (!keep) {
        dice[i] = rng.nextInt(1, YahtzeeDiceMath.FACE_COUNT + 1)
      }
    }
  }

  private fun pickRandomOpenCategory(openMask: Int, rng: Random): Int {
    val openCount = YahtzeeDiceMath.openCountTable[openMask]
    check(openCount > 0) { "No open category in openMask=$openMask" }
    var remaining = rng.nextInt(openCount)
    for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl c)) != 0) {
        if (remaining == 0) return c
        remaining -= 1
      }
    }
    error("Failed to select open category from openMask=$openMask")
  }

  private fun gameSeed(baseSeed: Long, gameIndex: Int): Long {
    // SplitMix64 mixing ensures independent, order-invariant seeds per game index.
    var z = baseSeed + (gameIndex.toLong() + 1L) * -7046029254386353131L
    z = (z xor (z ushr 30)) * -4658895280553007687L
    z = (z xor (z ushr 27)) * -7723592293110705685L
    return z xor (z ushr 31)
  }

  private fun newWorkerPool(workerCount: Int, threadPrefix: String) =
    Executors.newFixedThreadPool(
      workerCount,
      object : ThreadFactory {
        private val nextId = AtomicInteger(1)

        override fun newThread(r: Runnable): Thread =
          Thread(r, "$threadPrefix-${nextId.getAndIncrement()}").apply { isDaemon = true }
      },
    )

  private fun awaitAll(futures: List<Future<*>>) {
    try {
      for (i in futures.indices) {
        awaitResult(futures[i])
      }
    } catch (t: Throwable) {
      cancelAndDrain(futures)
      throw t
    }
  }

  private fun cancelAndDrain(futures: List<Future<*>>) {
    for (i in futures.indices) {
      futures[i].cancel(true)
    }
    var wasInterrupted = false
    for (i in futures.indices) {
      val future = futures[i]
      while (true) {
        try {
          future.get()
          break
        } catch (_: CancellationException) {
          break
        } catch (_: ExecutionException) {
          break
        } catch (_: InterruptedException) {
          wasInterrupted = true
        }
      }
    }
    if (wasInterrupted) {
      Thread.currentThread().interrupt()
    }
  }

  private fun shutdownAndAwaitTermination(executor: ExecutorService) {
    executor.shutdownNow()
    var wasInterrupted = false
    while (!executor.isTerminated) {
      try {
        executor.awaitTermination(1L, TimeUnit.SECONDS)
      } catch (_: InterruptedException) {
        wasInterrupted = true
      }
    }
    if (wasInterrupted) {
      Thread.currentThread().interrupt()
    }
  }

  private fun <T> awaitResult(future: Future<T>): T =
    try {
      future.get()
    } catch (e: InterruptedException) {
      Thread.currentThread().interrupt()
      throw e
    } catch (e: ExecutionException) {
      throw e.cause ?: e
    }
}
