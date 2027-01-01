package com.yahtzeedice.app.bot.expert

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotDecisionPacing
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.math.abs
import kotlin.random.Random

/** Reusable zero-allocation scratch arrays for intra-turn exact Bellman evaluation. */
class ExpertTurnScratch {
  val roll3Val: FloatArray = FloatArray(YahtzeeDiceMath.DICE_OUTCOME_COUNT)
  val roll2Val: FloatArray = FloatArray(YahtzeeDiceMath.DICE_OUTCOME_COUNT)
  val holdEv2: FloatArray = FloatArray(YahtzeeDiceMath.HOLD_MULTISET_COUNT)
  val holdEv1: FloatArray = FloatArray(YahtzeeDiceMath.HOLD_MULTISET_COUNT)
  val roll3BestCat: IntArray = IntArray(YahtzeeDiceMath.DICE_OUTCOME_COUNT)
  val outcomeValues: FloatArray =
    FloatArray(YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS)
}

/**
 * Deterministic counterfactual EV summary for a [BotDecision.Score] evaluated against an
 * alternative outcome table without consuming any [Random].
 *
 * On Roll 3 (`rollCount == 3`), no reroll is possible so [bestHoldEv] is [Float.NEGATIVE_INFINITY].
 */
data class ScoreCounterfactual(
  val chosenCatEv: Float,
  val bestCatOrdinal: Int,
  val bestCatEv: Float,
  val stopVal: Float,
  val bestHoldEv: Float,
)

/**
 * Deterministic counterfactual EV summary for a [BotDecision.HoldAndRoll] evaluated against an
 * alternative outcome table without consuming any [Random].
 */
data class HoldCounterfactual(
  val stopVal: Float,
  val bestHoldEv: Float,
  val chosenHoldEv: Float,
)

/** Reusable scratch buffers for zero-allocation Solo MLP turn evaluation. */
class SoloEvalScratch(soloModel: MlpModel) {
  init {
    validateSoloModelSchema(soloModel)
  }

  val turnScratch: ExpertTurnScratch = ExpertTurnScratch()
  val featureBuf: FloatArray = FloatArray(SoloFeatures.DIM)
  val mlpScratchA: FloatArray = FloatArray(soloModel.maxLayerWidth)
  val mlpScratchB: FloatArray = FloatArray(soloModel.maxLayerWidth)
}

/** Reusable scratch buffers for zero-allocation Multiplayer DeepSets turn evaluation. */
class MultiplayerEvalScratch(soloModel: MlpModel, multiModel: DeepSetsValueModel) {
  init {
    validateSoloModelSchema(soloModel)
    validateMultiplayerModelSchema(multiModel)
  }

  val turnScratch: ExpertTurnScratch = ExpertTurnScratch()
  val soloFeatureBuf: FloatArray = FloatArray(SoloFeatures.DIM)
  val soloScratchA: FloatArray = FloatArray(soloModel.maxLayerWidth)
  val soloScratchB: FloatArray = FloatArray(soloModel.maxLayerWidth)
  val selfFeatures: FloatArray = FloatArray(MultiplayerFeatures.SELF_DIM)
  val oppFeatures: Array<FloatArray> =
    Array(YahtzeeRules.MAX_PLAYERS - 1) { FloatArray(MultiplayerFeatures.OPP_DIM) }
  val globalFeatures: FloatArray = FloatArray(MultiplayerFeatures.GLOBAL_DIM)
  val deepSetsScratch: DeepSetsScratch = DeepSetsScratch(multiModel)
}

private fun validateSoloModelSchema(soloModel: MlpModel) {
  require(soloModel.inputDim == SoloFeatures.DIM && soloModel.outputDim == 1) {
    "soloModel schema must be (${SoloFeatures.DIM} -> 1), got (${soloModel.inputDim} -> ${soloModel.outputDim})"
  }
}

private fun validateMultiplayerModelSchema(multiModel: DeepSetsValueModel) {
  require(
    multiModel.selfDim == MultiplayerFeatures.SELF_DIM &&
      multiModel.oppDim == MultiplayerFeatures.OPP_DIM &&
      multiModel.globalDim == MultiplayerFeatures.GLOBAL_DIM,
  ) {
    "multiModel schema must be (selfDim=${MultiplayerFeatures.SELF_DIM}, oppDim=${MultiplayerFeatures.OPP_DIM}, globalDim=${MultiplayerFeatures.GLOBAL_DIM}), got (selfDim=${multiModel.selfDim}, oppDim=${multiModel.oppDim}, globalDim=${multiModel.globalDim})"
  }
}

/**
 * Unified exact intra-turn Bellman evaluator for both Solo and Multiplayer expert policies.
 *
 * Every turn reduces to filling a compact `(categoryOrdinal, scoreSlot) -> postTurnValue` table of
 * length `13 * 32` (`outcomeValues`) and running exact 0-, 1-, or 2-roll expectation over the
 * sparse transition tables in [YahtzeeDiceMath].
 */
object ExpertTurnEvaluator {
  const val TIE_EPSILON: Float = 1e-6f

  /**
   * Required length of a precomputed flat solo remaining-value lookup table indexed by `(openMask
   * shl 6) or cappedUpper` (`8192 * 64 = 524,288`).
   */
  const val SOLO_PRED_TABLE_SIZE: Int =
    YahtzeeDiceMath.MASK_COUNT * (YahtzeeDiceMath.UPPER_BONUS_CAP + 1)

  private const val OUTCOME_TABLE_SIZE: Int =
    YahtzeeDiceMath.CATEGORY_COUNT * YahtzeeDiceMath.MAX_SCORE_SLOTS

  /**
   * Evaluates [soloModel] for expected remaining points from ([openMask], [cappedUpper]), returning
   * exact `0f` when `openMask == 0`.
   */
  fun predictSoloRemaining(
    soloModel: MlpModel,
    openMask: Int,
    cappedUpper: Int,
    featureBuf: FloatArray,
    scratchA: FloatArray,
    scratchB: FloatArray,
  ): Float {
    validateSoloModelSchema(soloModel)
    if (openMask == 0) return 0f
    SoloFeatures.fill(openMask, cappedUpper, featureBuf)
    return soloModel.predictScalar(featureBuf, scratchA, scratchB) * SoloFeatures.VALUE_SCALE
  }

  /**
   * Populates [outcomeValues] for a Solo turn from ([openMask], [cappedUpper]) using
   * [afterstateValue] for non-terminal next states (`nextMask != 0`).
   *
   * Correctly adds the immediate `+35` upper bonus whenever scoring an upper category crosses
   * [YahtzeeDiceMath.UPPER_BONUS_CAP] (`63`), and forces terminal `nextMask == 0` remaining value
   * to exact `0f`.
   */
  fun soloOutcomeTable(
    openMask: Int,
    cappedUpper: Int,
    outcomeValues: FloatArray,
    afterstateValue: (nextMask: Int, nextUpper: Int) -> Float,
  ): FloatArray {
    validateOpenMask(openMask)
    require(cappedUpper in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
      "cappedUpper must be in 0..${YahtzeeDiceMath.UPPER_BONUS_CAP}, got $cappedUpper"
    }
    require(outcomeValues.size >= OUTCOME_TABLE_SIZE) {
      "outcomeValues length (${outcomeValues.size}) < $OUTCOME_TABLE_SIZE"
    }

    for (cat in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl cat)) == 0) continue
      val nextMask = openMask xor (1 shl cat)
      val scores = YahtzeeDiceMath.categoryAchievableScores(cat)
      val base = cat * YahtzeeDiceMath.MAX_SCORE_SLOTS

      if (YahtzeeDiceMath.isUpperCategory(cat) && cappedUpper < YahtzeeDiceMath.UPPER_BONUS_CAP) {
        var hasCachedCappedFuture = false
        var cachedCappedFuture = 0f
        for (slot in scores.indices) {
          val points = scores[slot]
          val bonusDelta = YahtzeeDiceMath.upperBonusDelta(cappedUpper, cat, points)
          val nextUpper = YahtzeeDiceMath.nextUpper(cappedUpper, cat, points)
          val futureValue =
            if (nextMask == 0) {
              0f
            } else if (nextUpper == YahtzeeDiceMath.UPPER_BONUS_CAP) {
              if (!hasCachedCappedFuture) {
                cachedCappedFuture = afterstateValue(nextMask, YahtzeeDiceMath.UPPER_BONUS_CAP)
                hasCachedCappedFuture = true
              }
              cachedCappedFuture
            } else {
              afterstateValue(nextMask, nextUpper)
            }
          outcomeValues[base + slot] = points + bonusDelta + futureValue
        }
      } else {
        // Lower category or upper bonus already clinched: nextUpper == cappedUpper for every slot.
        val futureValue = if (nextMask == 0) 0f else afterstateValue(nextMask, cappedUpper)
        for (slot in scores.indices) {
          outcomeValues[base + slot] = scores[slot] + futureValue
        }
      }
    }
    return outcomeValues
  }

  /** Populates `scratch.turnScratch.outcomeValues` for a Solo turn backed by [soloModel]. */
  fun soloOutcomeTable(
    openMask: Int,
    cappedUpper: Int,
    soloModel: MlpModel,
    scratch: SoloEvalScratch,
  ): FloatArray {
    validateSoloModelSchema(soloModel)
    return soloOutcomeTable(
      openMask = openMask,
      cappedUpper = cappedUpper,
      outcomeValues = scratch.turnScratch.outcomeValues,
    ) { nextMask, nextUpper ->
      predictSoloRemaining(
        soloModel = soloModel,
        openMask = nextMask,
        cappedUpper = nextUpper,
        featureBuf = scratch.featureBuf,
        scratchA = scratch.mlpScratchA,
        scratchB = scratch.mlpScratchB,
      )
    }
  }

  /**
   * Populates [outcomeValues] for a Solo turn from ([openMask], [cappedUpper]) using an O(1)
   * precomputed [soloPredTable] indexed by `(openMask shl 6) or cappedUpper` (length
   * [SOLO_PRED_TABLE_SIZE]).
   *
   * Forces terminal `nextMask == 0` remaining value to exact `0f` and is bit-for-bit identical to
   * the [MlpModel] overload when [soloPredTable] is populated with [predictSoloRemaining].
   */
  fun soloOutcomeTable(
    openMask: Int,
    cappedUpper: Int,
    soloPredTable: FloatArray,
    outcomeValues: FloatArray,
  ): FloatArray {
    validateSoloPredTable(soloPredTable)
    validateOpenMask(openMask)
    require(cappedUpper in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
      "cappedUpper must be in 0..${YahtzeeDiceMath.UPPER_BONUS_CAP}, got $cappedUpper"
    }
    require(outcomeValues.size >= OUTCOME_TABLE_SIZE) {
      "outcomeValues length (${outcomeValues.size}) < $OUTCOME_TABLE_SIZE"
    }

    for (cat in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl cat)) == 0) continue
      val nextMask = openMask xor (1 shl cat)
      val nextRowBase = nextMask shl 6
      val scores = YahtzeeDiceMath.categoryAchievableScores(cat)
      val base = cat * YahtzeeDiceMath.MAX_SCORE_SLOTS

      if (YahtzeeDiceMath.isUpperCategory(cat) && cappedUpper < YahtzeeDiceMath.UPPER_BONUS_CAP) {
        for (slot in scores.indices) {
          val points = scores[slot]
          val bonusDelta = YahtzeeDiceMath.upperBonusDelta(cappedUpper, cat, points)
          val nextUpper = YahtzeeDiceMath.nextUpper(cappedUpper, cat, points)
          val futureValue = if (nextMask == 0) 0f else soloPredTable[nextRowBase or nextUpper]
          outcomeValues[base + slot] = points + bonusDelta + futureValue
        }
      } else {
        val futureValue = if (nextMask == 0) 0f else soloPredTable[nextRowBase or cappedUpper]
        for (slot in scores.indices) {
          outcomeValues[base + slot] = scores[slot] + futureValue
        }
      }
    }
    return outcomeValues
  }

  /**
   * Populates [outcomeValues] for a Multiplayer turn using exact [TopHeavyRewards] when on the
   * final turn (`openCount == 1`) with all opponents already finished, or [multiAfterstateUtility]
   * otherwise.
   *
   * Correctly adds the immediate `+35` upper bonus to `nextTotal` whenever scoring an upper
   * category crosses [YahtzeeDiceMath.UPPER_BONUS_CAP] (`63`).
   */
  fun multiplayerOutcomeTable(
    openMask: Int,
    cappedUpper: Int,
    grandTotal: Int,
    opponents: Array<OpponentSnapshot>,
    oppCount: Int,
    outcomeValues: FloatArray,
    soloAfterstateValue: (nextMask: Int, nextUpper: Int) -> Float,
    multiAfterstateUtility:
      (
        nextMask: Int,
        nextUpper: Int,
        nextTotal: Int,
        nextSoloRemaining: Float,
      ) -> Float,
  ): FloatArray {
    validateMultiplayerOutcomeInputs(
      openMask = openMask,
      cappedUpper = cappedUpper,
      grandTotal = grandTotal,
      opponents = opponents,
      oppCount = oppCount,
      outcomeValues = outcomeValues,
    )

    val openCount = YahtzeeDiceMath.openCountTable[openMask]
    if (openCount == 1 && areAllOpponentsComplete(opponents, oppCount)) {
      fillTerminalMultiplayerOutcomes(
        openMask = openMask,
        cappedUpper = cappedUpper,
        grandTotal = grandTotal,
        opponents = opponents,
        oppCount = oppCount,
        outcomeValues = outcomeValues,
      )
      return outcomeValues
    }

    for (cat in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl cat)) == 0) continue
      val nextMask = openMask xor (1 shl cat)
      val scores = YahtzeeDiceMath.categoryAchievableScores(cat)
      val base = cat * YahtzeeDiceMath.MAX_SCORE_SLOTS

      if (YahtzeeDiceMath.isUpperCategory(cat) && cappedUpper < YahtzeeDiceMath.UPPER_BONUS_CAP) {
        var hasCachedCappedSolo = false
        var cachedCappedSolo = 0f
        for (slot in scores.indices) {
          val points = scores[slot]
          val bonusDelta = YahtzeeDiceMath.upperBonusDelta(cappedUpper, cat, points)
          val nextUpper = YahtzeeDiceMath.nextUpper(cappedUpper, cat, points)
          val nextTotal = grandTotal + points + bonusDelta
          val nextSoloRem =
            if (nextMask == 0) {
              0f
            } else if (nextUpper == YahtzeeDiceMath.UPPER_BONUS_CAP) {
              if (!hasCachedCappedSolo) {
                cachedCappedSolo = soloAfterstateValue(nextMask, YahtzeeDiceMath.UPPER_BONUS_CAP)
                hasCachedCappedSolo = true
              }
              cachedCappedSolo
            } else {
              soloAfterstateValue(nextMask, nextUpper)
            }
          outcomeValues[base + slot] =
            multiAfterstateUtility(nextMask, nextUpper, nextTotal, nextSoloRem)
        }
      } else {
        val nextSoloRem = if (nextMask == 0) 0f else soloAfterstateValue(nextMask, cappedUpper)
        for (slot in scores.indices) {
          val points = scores[slot]
          val nextTotal = grandTotal + points
          outcomeValues[base + slot] =
            multiAfterstateUtility(nextMask, cappedUpper, nextTotal, nextSoloRem)
        }
      }
    }
    return outcomeValues
  }

  /**
   * Populates `scratch.turnScratch.outcomeValues` for a Multiplayer turn backed by [soloModel] and
   * [multiModel] with zero heap allocations.
   */
  fun multiplayerOutcomeTable(
    openMask: Int,
    cappedUpper: Int,
    grandTotal: Int,
    opponents: Array<OpponentSnapshot>,
    oppCount: Int,
    soloModel: MlpModel,
    multiModel: DeepSetsValueModel,
    scratch: MultiplayerEvalScratch,
  ): FloatArray {
    validateSoloModelSchema(soloModel)
    validateMultiplayerModelSchema(multiModel)
    val outcomeValues = scratch.turnScratch.outcomeValues
    validateMultiplayerOutcomeInputs(
      openMask = openMask,
      cappedUpper = cappedUpper,
      grandTotal = grandTotal,
      opponents = opponents,
      oppCount = oppCount,
      outcomeValues = outcomeValues,
    )

    val openCount = YahtzeeDiceMath.openCountTable[openMask]
    if (openCount == 1 && areAllOpponentsComplete(opponents, oppCount)) {
      fillTerminalMultiplayerOutcomes(
        openMask = openMask,
        cappedUpper = cappedUpper,
        grandTotal = grandTotal,
        opponents = opponents,
        oppCount = oppCount,
        outcomeValues = outcomeValues,
      )
      return outcomeValues
    }

    val playerCount = oppCount + 1
    val myNextTurnsLeft = openCount - 1
    for (cat in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl cat)) == 0) continue
      val nextMask = openMask xor (1 shl cat)
      val scores = YahtzeeDiceMath.categoryAchievableScores(cat)
      val base = cat * YahtzeeDiceMath.MAX_SCORE_SLOTS

      if (YahtzeeDiceMath.isUpperCategory(cat) && cappedUpper < YahtzeeDiceMath.UPPER_BONUS_CAP) {
        var hasCachedCappedSolo = false
        var cachedCappedSolo = 0f
        for (slot in scores.indices) {
          val points = scores[slot]
          val bonusDelta = YahtzeeDiceMath.upperBonusDelta(cappedUpper, cat, points)
          val nextUpper = YahtzeeDiceMath.nextUpper(cappedUpper, cat, points)
          val nextTotal = grandTotal + points + bonusDelta
          val nextSoloRem =
            if (nextMask == 0) {
              0f
            } else if (nextUpper == YahtzeeDiceMath.UPPER_BONUS_CAP) {
              if (!hasCachedCappedSolo) {
                cachedCappedSolo =
                  predictSoloRemaining(
                    soloModel = soloModel,
                    openMask = nextMask,
                    cappedUpper = YahtzeeDiceMath.UPPER_BONUS_CAP,
                    featureBuf = scratch.soloFeatureBuf,
                    scratchA = scratch.soloScratchA,
                    scratchB = scratch.soloScratchB,
                  )
                hasCachedCappedSolo = true
              }
              cachedCappedSolo
            } else {
              predictSoloRemaining(
                soloModel = soloModel,
                openMask = nextMask,
                cappedUpper = nextUpper,
                featureBuf = scratch.soloFeatureBuf,
                scratchA = scratch.soloScratchA,
                scratchB = scratch.soloScratchB,
              )
            }
          outcomeValues[base + slot] =
            evaluateMultiAfterstateUtility(
              playerCount = playerCount,
              nextMask = nextMask,
              nextUpper = nextUpper,
              nextTotal = nextTotal,
              nextSoloRemaining = nextSoloRem,
              myNextTurnsLeft = myNextTurnsLeft,
              opponents = opponents,
              oppCount = oppCount,
              multiModel = multiModel,
              scratch = scratch,
            )
        }
      } else {
        val nextSoloRem =
          if (nextMask == 0) {
            0f
          } else {
            predictSoloRemaining(
              soloModel = soloModel,
              openMask = nextMask,
              cappedUpper = cappedUpper,
              featureBuf = scratch.soloFeatureBuf,
              scratchA = scratch.soloScratchA,
              scratchB = scratch.soloScratchB,
            )
          }
        for (slot in scores.indices) {
          val points = scores[slot]
          val nextTotal = grandTotal + points
          outcomeValues[base + slot] =
            evaluateMultiAfterstateUtility(
              playerCount = playerCount,
              nextMask = nextMask,
              nextUpper = cappedUpper,
              nextTotal = nextTotal,
              nextSoloRemaining = nextSoloRem,
              myNextTurnsLeft = myNextTurnsLeft,
              opponents = opponents,
              oppCount = oppCount,
              multiModel = multiModel,
              scratch = scratch,
            )
        }
      }
    }
    return outcomeValues
  }

  /**
   * Populates `scratch.turnScratch.outcomeValues` for a Multiplayer turn backed by an O(1)
   * precomputed [soloPredTable] (indexed by `(openMask shl 6) or cappedUpper`, length
   * [SOLO_PRED_TABLE_SIZE]) and [multiModel] with zero heap allocations.
   *
   * Bit-for-bit identical to the [MlpModel] overload when [soloPredTable] is populated with
   * [predictSoloRemaining].
   */
  fun multiplayerOutcomeTable(
    openMask: Int,
    cappedUpper: Int,
    grandTotal: Int,
    opponents: Array<OpponentSnapshot>,
    oppCount: Int,
    soloPredTable: FloatArray,
    multiModel: DeepSetsValueModel,
    scratch: MultiplayerEvalScratch,
  ): FloatArray {
    validateSoloPredTable(soloPredTable)
    validateMultiplayerModelSchema(multiModel)
    val outcomeValues = scratch.turnScratch.outcomeValues
    validateMultiplayerOutcomeInputs(
      openMask = openMask,
      cappedUpper = cappedUpper,
      grandTotal = grandTotal,
      opponents = opponents,
      oppCount = oppCount,
      outcomeValues = outcomeValues,
    )

    val openCount = YahtzeeDiceMath.openCountTable[openMask]
    if (openCount == 1 && areAllOpponentsComplete(opponents, oppCount)) {
      fillTerminalMultiplayerOutcomes(
        openMask = openMask,
        cappedUpper = cappedUpper,
        grandTotal = grandTotal,
        opponents = opponents,
        oppCount = oppCount,
        outcomeValues = outcomeValues,
      )
      return outcomeValues
    }

    val playerCount = oppCount + 1
    val myNextTurnsLeft = openCount - 1
    for (cat in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl cat)) == 0) continue
      val nextMask = openMask xor (1 shl cat)
      val nextRowBase = nextMask shl 6
      val scores = YahtzeeDiceMath.categoryAchievableScores(cat)
      val base = cat * YahtzeeDiceMath.MAX_SCORE_SLOTS

      if (YahtzeeDiceMath.isUpperCategory(cat) && cappedUpper < YahtzeeDiceMath.UPPER_BONUS_CAP) {
        for (slot in scores.indices) {
          val points = scores[slot]
          val bonusDelta = YahtzeeDiceMath.upperBonusDelta(cappedUpper, cat, points)
          val nextUpper = YahtzeeDiceMath.nextUpper(cappedUpper, cat, points)
          val nextTotal = grandTotal + points + bonusDelta
          val nextSoloRem = if (nextMask == 0) 0f else soloPredTable[nextRowBase or nextUpper]
          outcomeValues[base + slot] =
            evaluateMultiAfterstateUtility(
              playerCount = playerCount,
              nextMask = nextMask,
              nextUpper = nextUpper,
              nextTotal = nextTotal,
              nextSoloRemaining = nextSoloRem,
              myNextTurnsLeft = myNextTurnsLeft,
              opponents = opponents,
              oppCount = oppCount,
              multiModel = multiModel,
              scratch = scratch,
            )
        }
      } else {
        val nextSoloRem = if (nextMask == 0) 0f else soloPredTable[nextRowBase or cappedUpper]
        for (slot in scores.indices) {
          val points = scores[slot]
          val nextTotal = grandTotal + points
          outcomeValues[base + slot] =
            evaluateMultiAfterstateUtility(
              playerCount = playerCount,
              nextMask = nextMask,
              nextUpper = cappedUpper,
              nextTotal = nextTotal,
              nextSoloRemaining = nextSoloRem,
              myNextTurnsLeft = myNextTurnsLeft,
              opponents = opponents,
              oppCount = oppCount,
              multiModel = multiModel,
              scratch = scratch,
            )
        }
      }
    }
    return outcomeValues
  }

  /**
   * Computes `scratch.roll3Val[d]` and `scratch.roll3BestCat[d]` for all 252 dice outcomes given
   * [openMask] and [outcomeValues].
   */
  fun computeRoll3Values(openMask: Int, outcomeValues: FloatArray, scratch: ExpertTurnScratch) {
    validateOpenMask(openMask)
    require(outcomeValues.size >= OUTCOME_TABLE_SIZE) {
      "outcomeValues length (${outcomeValues.size}) < $OUTCOME_TABLE_SIZE"
    }
    val roll3Val = scratch.roll3Val
    val roll3BestCat = scratch.roll3BestCat
    val slots = YahtzeeDiceMath.diceOutcomeScoreSlot

    for (d in 0 until YahtzeeDiceMath.DICE_OUTCOME_COUNT) {
      var bestVal = Float.NEGATIVE_INFINITY
      var bestCat = -1
      val slotBase = d * YahtzeeDiceMath.CATEGORY_COUNT
      for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
        if ((openMask and (1 shl c)) == 0) continue
        val v = outcomeValues[c * YahtzeeDiceMath.MAX_SCORE_SLOTS + slots[slotBase + c]]
        if (v > bestVal) {
          bestVal = v
          bestCat = c
        }
      }
      roll3Val[d] = bestVal
      roll3BestCat[d] = bestCat
    }
  }

  /**
   * Computes the exact expected value of starting a fresh turn (before Roll 1) under optimal 3-roll
   * play for the given [openMask] and [outcomeValues].
   */
  fun expectedTurnValueFromRoll0(
    openMask: Int,
    outcomeValues: FloatArray,
    scratch: ExpertTurnScratch,
  ): Float {
    computeRoll3Values(openMask, outcomeValues, scratch)
    val roll3Val = scratch.roll3Val
    val holdEv2 = scratch.holdEv2
    val roll2Val = scratch.roll2Val
    val holdEv1 = scratch.holdEv1
    val offsets = YahtzeeDiceMath.holdTransOffsets
    val transDice = YahtzeeDiceMath.holdTransDice
    val transProbs = YahtzeeDiceMath.holdTransProbs

    for (h in 0 until YahtzeeDiceMath.HOLD_MULTISET_COUNT) {
      var ev = 0.0
      for (idx in offsets[h] until offsets[h + 1]) {
        ev += transProbs[idx].toDouble() * roll3Val[transDice[idx]].toDouble()
      }
      holdEv2[h] = ev.toFloat()
    }

    for (d in 0 until YahtzeeDiceMath.DICE_OUTCOME_COUNT) {
      var best = roll3Val[d]
      val holds = YahtzeeDiceMath.nonFullHoldsForDice(d)
      for (i in holds.indices) {
        val ev = holdEv2[holds[i]]
        if (ev > best) best = ev
      }
      roll2Val[d] = best
    }

    for (h in 0 until YahtzeeDiceMath.HOLD_MULTISET_COUNT) {
      var ev = 0.0
      for (idx in offsets[h] until offsets[h + 1]) {
        ev += transProbs[idx].toDouble() * roll2Val[transDice[idx]].toDouble()
      }
      holdEv1[h] = ev.toFloat()
    }

    // Hold index 0 is the empty hold (roll all 5 dice from Roll 0).
    var totalEv = 0.0
    for (idx in offsets[0] until offsets[1]) {
      val d = transDice[idx]
      var best = roll3Val[d]
      val holds = YahtzeeDiceMath.nonFullHoldsForDice(d)
      for (i in holds.indices) {
        val ev = holdEv1[holds[i]]
        if (ev > best) best = ev
      }
      totalEv += transProbs[idx].toDouble() * best.toDouble()
    }
    return totalEv.toFloat()
  }

  /**
   * Selects the optimal [BotDecision] for [dice], [held], and [rollCount] (`1..3`) using exact
   * intra-turn Bellman expectations over [outcomeValues].
   *
   * Ties within a scale-aware tolerance (`max(TIE_EPSILON, |best| * TIE_EPSILON)`) are broken
   * uniformly using [random], and stopping early is preferred whenever `stopVal >= bestHoldVal -
   * max(TIE_EPSILON, |bestHoldVal| * TIE_EPSILON)`.
   */
  fun decideFromOutcomeTable(
    dice: List<Int>,
    held: List<Boolean>,
    rollCount: Int,
    openMask: Int,
    outcomeValues: FloatArray,
    scratch: ExpertTurnScratch,
    random: Random = Random.Default,
  ): BotDecision {
    require(dice.size == YahtzeeDiceMath.DICE_COUNT) {
      "Expected ${YahtzeeDiceMath.DICE_COUNT} dice, got ${dice.size}"
    }
    require(held.size == YahtzeeDiceMath.DICE_COUNT) {
      "Expected ${YahtzeeDiceMath.DICE_COUNT} hold flags, got ${held.size}"
    }
    require(rollCount in 1..YahtzeeRules.MAX_ROLLS_PER_TURN) {
      "rollCount must be in 1..${YahtzeeRules.MAX_ROLLS_PER_TURN}, got $rollCount"
    }
    validateOpenMask(openMask)
    require(outcomeValues.size >= OUTCOME_TABLE_SIZE) {
      "outcomeValues length (${outcomeValues.size}) < $OUTCOME_TABLE_SIZE"
    }

    val currentDiceIndex = YahtzeeDiceMath.diceToIndex(dice)

    if (rollCount == YahtzeeRules.MAX_ROLLS_PER_TURN) {
      val chosenCat = chooseBestCategory(currentDiceIndex, openMask, outcomeValues, random)
      return BotDecision.Score(YahtzeeCategory.entries[chosenCat], BotDecisionPacing.ROUTINE, null)
    }

    computeRoll3Values(openMask, outcomeValues, scratch)
    val stopVal = scratch.roll3Val[currentDiceIndex]
    val currentHolds = YahtzeeDiceMath.nonFullHoldsForDice(currentDiceIndex)

    if (rollCount == 2) {
      val bestHoldVal = evaluateRoll2Holds(currentHolds, scratch)

      if (stopVal >= bestHoldVal - tieTolerance(bestHoldVal)) {
        val chosenCat = chooseBestCategory(currentDiceIndex, openMask, outcomeValues, random)
        return BotDecision.Score(
          YahtzeeCategory.entries[chosenCat],
          BotDecisionPacing.ROUTINE,
          null,
        )
      }

      val chosenHold = chooseBestHold(currentHolds, scratch.holdEv2, bestHoldVal, random)
      val stickyMask = YahtzeeDiceMath.resolveStickyHoldMask(dice, held, chosenHold)
      return BotDecision.HoldAndRoll(stickyMask, BotDecisionPacing.ROUTINE, null)
    }

    // rollCount == 1: exact 2-roll lookahead.
    val bestHoldVal = evaluateRoll1Holds(currentHolds, scratch)

    if (stopVal >= bestHoldVal - tieTolerance(bestHoldVal)) {
      val chosenCat = chooseBestCategory(currentDiceIndex, openMask, outcomeValues, random)
      return BotDecision.Score(YahtzeeCategory.entries[chosenCat], BotDecisionPacing.ROUTINE, null)
    }

    val chosenHold = chooseBestHold(currentHolds, scratch.holdEv1, bestHoldVal, random)
    val stickyMask = YahtzeeDiceMath.resolveStickyHoldMask(dice, held, chosenHold)
    return BotDecision.HoldAndRoll(stickyMask, BotDecisionPacing.ROUTINE, null)
  }

  /**
   * Evaluates deterministic counterfactual EVs for a committed category [chosenCategoryOrdinal]
   * from [outcomeValues] at ([diceIndex], [rollCount], [openMask]) using [scratch], without
   * consuming any [Random].
   */
  fun evaluateScoreCounterfactual(
    diceIndex: Int,
    rollCount: Int,
    openMask: Int,
    chosenCategoryOrdinal: Int,
    outcomeValues: FloatArray,
    scratch: ExpertTurnScratch,
  ): ScoreCounterfactual {
    require(diceIndex in 0 until YahtzeeDiceMath.DICE_OUTCOME_COUNT) {
      "diceIndex must be in 0 until ${YahtzeeDiceMath.DICE_OUTCOME_COUNT}, got $diceIndex"
    }
    require(rollCount in 1..YahtzeeRules.MAX_ROLLS_PER_TURN) {
      "rollCount must be in 1..${YahtzeeRules.MAX_ROLLS_PER_TURN}, got $rollCount"
    }
    validateOpenMask(openMask)
    require(chosenCategoryOrdinal in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      "chosenCategoryOrdinal must be in 0 until ${YahtzeeDiceMath.CATEGORY_COUNT}, got $chosenCategoryOrdinal"
    }
    require((openMask and (1 shl chosenCategoryOrdinal)) != 0) {
      "Category ordinal $chosenCategoryOrdinal is not open in openMask=$openMask"
    }
    require(outcomeValues.size >= OUTCOME_TABLE_SIZE) {
      "outcomeValues length (${outcomeValues.size}) < $OUTCOME_TABLE_SIZE"
    }

    val slots = YahtzeeDiceMath.diceOutcomeScoreSlot
    val slotBase = diceIndex * YahtzeeDiceMath.CATEGORY_COUNT
    val chosenCatEv =
      outcomeValues[
        chosenCategoryOrdinal * YahtzeeDiceMath.MAX_SCORE_SLOTS +
          slots[slotBase + chosenCategoryOrdinal],
      ]

    if (rollCount == YahtzeeRules.MAX_ROLLS_PER_TURN) {
      var bestVal = Float.NEGATIVE_INFINITY
      var bestCat = -1
      for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
        if ((openMask and (1 shl c)) == 0) continue
        val v = outcomeValues[c * YahtzeeDiceMath.MAX_SCORE_SLOTS + slots[slotBase + c]]
        if (v > bestVal) {
          bestVal = v
          bestCat = c
        }
      }
      return ScoreCounterfactual(
        chosenCatEv = chosenCatEv,
        bestCatOrdinal = bestCat,
        bestCatEv = bestVal,
        stopVal = bestVal,
        bestHoldEv = Float.NEGATIVE_INFINITY,
      )
    }

    computeRoll3Values(openMask, outcomeValues, scratch)
    val stopVal = scratch.roll3Val[diceIndex]
    val bestCat = scratch.roll3BestCat[diceIndex]
    val currentHolds = YahtzeeDiceMath.nonFullHoldsForDice(diceIndex)
    val bestHoldEv =
      if (rollCount == 2) {
        evaluateRoll2Holds(currentHolds, scratch)
      } else {
        evaluateRoll1Holds(currentHolds, scratch)
      }
    return ScoreCounterfactual(
      chosenCatEv = chosenCatEv,
      bestCatOrdinal = bestCat,
      bestCatEv = stopVal,
      stopVal = stopVal,
      bestHoldEv = bestHoldEv,
    )
  }

  /**
   * Evaluates deterministic counterfactual EVs for a held multiset [chosenHoldIndex] from
   * [outcomeValues] at ([diceIndex], [rollCount], [openMask]) using [scratch], without consuming
   * any [Random].
   */
  fun evaluateHoldCounterfactual(
    diceIndex: Int,
    rollCount: Int,
    openMask: Int,
    chosenHoldIndex: Int,
    outcomeValues: FloatArray,
    scratch: ExpertTurnScratch,
  ): HoldCounterfactual {
    require(diceIndex in 0 until YahtzeeDiceMath.DICE_OUTCOME_COUNT) {
      "diceIndex must be in 0 until ${YahtzeeDiceMath.DICE_OUTCOME_COUNT}, got $diceIndex"
    }
    require(rollCount in 1 until YahtzeeRules.MAX_ROLLS_PER_TURN) {
      "rollCount for HoldAndRoll counterfactual must be in 1..${YahtzeeRules.MAX_ROLLS_PER_TURN - 1}, got $rollCount"
    }
    validateOpenMask(openMask)
    require(chosenHoldIndex in 0 until YahtzeeDiceMath.HOLD_MULTISET_COUNT) {
      "chosenHoldIndex must be in 0 until ${YahtzeeDiceMath.HOLD_MULTISET_COUNT}, got $chosenHoldIndex"
    }
    require(outcomeValues.size >= OUTCOME_TABLE_SIZE) {
      "outcomeValues length (${outcomeValues.size}) < $OUTCOME_TABLE_SIZE"
    }

    val currentHolds = YahtzeeDiceMath.nonFullHoldsForDice(diceIndex)
    require(currentHolds.binarySearch(chosenHoldIndex) >= 0) {
      "Hold index $chosenHoldIndex is not a valid non-full hold for diceIndex=$diceIndex"
    }

    computeRoll3Values(openMask, outcomeValues, scratch)
    val stopVal = scratch.roll3Val[diceIndex]
    return if (rollCount == 2) {
      val bestHoldEv = evaluateRoll2Holds(currentHolds, scratch)
      HoldCounterfactual(
        stopVal = stopVal,
        bestHoldEv = bestHoldEv,
        chosenHoldEv = scratch.holdEv2[chosenHoldIndex],
      )
    } else {
      val bestHoldEv = evaluateRoll1Holds(currentHolds, scratch)
      HoldCounterfactual(
        stopVal = stopVal,
        bestHoldEv = bestHoldEv,
        chosenHoldEv = scratch.holdEv1[chosenHoldIndex],
      )
    }
  }

  /** Scale-aware tie tolerance matching [decideFromOutcomeTable]. */
  fun tieTolerance(reference: Float): Float = maxOf(TIE_EPSILON, abs(reference) * TIE_EPSILON)

  /** End-to-end zero-allocation Solo decision helper backed by [soloModel]. */
  fun decideSolo(
    dice: List<Int>,
    held: List<Boolean>,
    rollCount: Int,
    openMask: Int,
    cappedUpper: Int,
    soloModel: MlpModel,
    scratch: SoloEvalScratch,
    random: Random = Random.Default,
  ): BotDecision {
    validateSoloModelSchema(soloModel)
    val outcomeValues = soloOutcomeTable(openMask, cappedUpper, soloModel, scratch)
    return decideFromOutcomeTable(
      dice = dice,
      held = held,
      rollCount = rollCount,
      openMask = openMask,
      outcomeValues = outcomeValues,
      scratch = scratch.turnScratch,
      random = random,
    )
  }

  /**
   * End-to-end zero-allocation Multiplayer decision helper backed by [soloModel] & [multiModel].
   */
  fun decideMultiplayer(
    dice: List<Int>,
    held: List<Boolean>,
    rollCount: Int,
    openMask: Int,
    cappedUpper: Int,
    grandTotal: Int,
    opponents: Array<OpponentSnapshot>,
    oppCount: Int,
    soloModel: MlpModel,
    multiModel: DeepSetsValueModel,
    scratch: MultiplayerEvalScratch,
    random: Random = Random.Default,
  ): BotDecision {
    validateSoloModelSchema(soloModel)
    validateMultiplayerModelSchema(multiModel)
    val outcomeValues =
      multiplayerOutcomeTable(
        openMask = openMask,
        cappedUpper = cappedUpper,
        grandTotal = grandTotal,
        opponents = opponents,
        oppCount = oppCount,
        soloModel = soloModel,
        multiModel = multiModel,
        scratch = scratch,
      )
    return decideFromOutcomeTable(
      dice = dice,
      held = held,
      rollCount = rollCount,
      openMask = openMask,
      outcomeValues = outcomeValues,
      scratch = scratch.turnScratch,
      random = random,
    )
  }

  private fun evaluateRoll2Holds(currentHolds: IntArray, scratch: ExpertTurnScratch): Float {
    val roll3Val = scratch.roll3Val
    val holdEv2 = scratch.holdEv2
    val offsets = YahtzeeDiceMath.holdTransOffsets
    val transDice = YahtzeeDiceMath.holdTransDice
    val transProbs = YahtzeeDiceMath.holdTransProbs
    var bestHoldVal = Float.NEGATIVE_INFINITY
    for (i in currentHolds.indices) {
      val h = currentHolds[i]
      var ev = 0.0
      for (idx in offsets[h] until offsets[h + 1]) {
        ev += transProbs[idx].toDouble() * roll3Val[transDice[idx]].toDouble()
      }
      val evF = ev.toFloat()
      holdEv2[h] = evF
      if (evF > bestHoldVal) {
        bestHoldVal = evF
      }
    }
    return bestHoldVal
  }

  private fun evaluateRoll1Holds(currentHolds: IntArray, scratch: ExpertTurnScratch): Float {
    val roll3Val = scratch.roll3Val
    val holdEv2 = scratch.holdEv2
    val roll2Val = scratch.roll2Val
    val holdEv1 = scratch.holdEv1
    val offsets = YahtzeeDiceMath.holdTransOffsets
    val transDice = YahtzeeDiceMath.holdTransDice
    val transProbs = YahtzeeDiceMath.holdTransProbs

    for (h in 0 until YahtzeeDiceMath.HOLD_MULTISET_COUNT) {
      var ev = 0.0
      for (idx in offsets[h] until offsets[h + 1]) {
        ev += transProbs[idx].toDouble() * roll3Val[transDice[idx]].toDouble()
      }
      holdEv2[h] = ev.toFloat()
    }

    for (d in 0 until YahtzeeDiceMath.DICE_OUTCOME_COUNT) {
      var best = roll3Val[d]
      val holds = YahtzeeDiceMath.nonFullHoldsForDice(d)
      for (i in holds.indices) {
        val ev = holdEv2[holds[i]]
        if (ev > best) best = ev
      }
      roll2Val[d] = best
    }

    var bestHoldVal = Float.NEGATIVE_INFINITY
    for (i in currentHolds.indices) {
      val h = currentHolds[i]
      var ev = 0.0
      for (idx in offsets[h] until offsets[h + 1]) {
        ev += transProbs[idx].toDouble() * roll2Val[transDice[idx]].toDouble()
      }
      val evF = ev.toFloat()
      holdEv1[h] = evF
      if (evF > bestHoldVal) {
        bestHoldVal = evF
      }
    }
    return bestHoldVal
  }

  private fun chooseBestCategory(
    diceIndex: Int,
    openMask: Int,
    outcomeValues: FloatArray,
    random: Random,
  ): Int {
    val slots = YahtzeeDiceMath.diceOutcomeScoreSlot
    val slotBase = diceIndex * YahtzeeDiceMath.CATEGORY_COUNT
    var bestVal = Float.NEGATIVE_INFINITY
    for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl c)) == 0) continue
      val v = outcomeValues[c * YahtzeeDiceMath.MAX_SCORE_SLOTS + slots[slotBase + c]]
      if (v > bestVal) bestVal = v
    }
    val tol = tieTolerance(bestVal)
    var chosenCat = -1
    var tieCount = 0
    for (c in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl c)) == 0) continue
      val v = outcomeValues[c * YahtzeeDiceMath.MAX_SCORE_SLOTS + slots[slotBase + c]]
      if (v >= bestVal - tol) {
        tieCount += 1
        if (tieCount == 1 || random.nextInt(tieCount) == 0) {
          chosenCat = c
        }
      }
    }
    check(chosenCat >= 0) { "No open category found for openMask=$openMask" }
    return chosenCat
  }

  private fun chooseBestHold(
    candidateHolds: IntArray,
    holdEvs: FloatArray,
    bestHoldVal: Float,
    random: Random,
  ): Int {
    val tol = tieTolerance(bestHoldVal)
    var chosenHold = -1
    var tieCount = 0
    for (i in candidateHolds.indices) {
      val h = candidateHolds[i]
      if (holdEvs[h] >= bestHoldVal - tol) {
        tieCount += 1
        if (tieCount == 1 || random.nextInt(tieCount) == 0) {
          chosenHold = h
        }
      }
    }
    check(chosenHold >= 0) { "No candidate hold selected" }
    return chosenHold
  }

  private fun validateOpenMask(openMask: Int) {
    require(openMask in 1..YahtzeeDiceMath.ALL_OPEN_MASK) {
      "openMask must have at least one open category in 1..${YahtzeeDiceMath.ALL_OPEN_MASK}, got $openMask"
    }
  }

  private fun validateSoloPredTable(soloPredTable: FloatArray) {
    require(soloPredTable.size == SOLO_PRED_TABLE_SIZE) {
      "soloPredTable length (${soloPredTable.size}) != $SOLO_PRED_TABLE_SIZE"
    }
  }

  private fun validateMultiplayerOutcomeInputs(
    openMask: Int,
    cappedUpper: Int,
    grandTotal: Int,
    opponents: Array<OpponentSnapshot>,
    oppCount: Int,
    outcomeValues: FloatArray,
  ) {
    validateOpenMask(openMask)
    require(cappedUpper in 0..YahtzeeDiceMath.UPPER_BONUS_CAP) {
      "cappedUpper must be in 0..${YahtzeeDiceMath.UPPER_BONUS_CAP}, got $cappedUpper"
    }
    require(grandTotal >= 0) { "grandTotal must be non-negative, got $grandTotal" }
    require(oppCount in 1 until YahtzeeRules.MAX_PLAYERS) {
      "oppCount must be in 1..${YahtzeeRules.MAX_PLAYERS - 1}, got $oppCount"
    }
    require(opponents.size >= oppCount) {
      "opponents.size (${opponents.size}) < oppCount ($oppCount)"
    }
    require(outcomeValues.size >= OUTCOME_TABLE_SIZE) {
      "outcomeValues length (${outcomeValues.size}) < $OUTCOME_TABLE_SIZE"
    }
  }

  private fun areAllOpponentsComplete(opponents: Array<OpponentSnapshot>, oppCount: Int): Boolean {
    for (i in 0 until oppCount) {
      if (opponents[i].openMask != 0) return false
    }
    return true
  }

  private fun fillTerminalMultiplayerOutcomes(
    openMask: Int,
    cappedUpper: Int,
    grandTotal: Int,
    opponents: Array<OpponentSnapshot>,
    oppCount: Int,
    outcomeValues: FloatArray,
  ) {
    val playerCount = oppCount + 1
    for (cat in 0 until YahtzeeDiceMath.CATEGORY_COUNT) {
      if ((openMask and (1 shl cat)) == 0) continue
      val scores = YahtzeeDiceMath.categoryAchievableScores(cat)
      val base = cat * YahtzeeDiceMath.MAX_SCORE_SLOTS
      for (slot in scores.indices) {
        val points = scores[slot]
        val bonusDelta = YahtzeeDiceMath.upperBonusDelta(cappedUpper, cat, points)
        val nextTotal = grandTotal + points + bonusDelta
        var higherCount = 0
        var tieCount = 0
        for (i in 0 until oppCount) {
          val oppTotal = opponents[i].grandTotal
          if (oppTotal > nextTotal) {
            higherCount += 1
          } else if (oppTotal == nextTotal) {
            tieCount += 1
          }
        }
        outcomeValues[base + slot] =
          TopHeavyRewards.computePlayerTerminalRewardFromCounts(
            playerCount = playerCount,
            higherCount = higherCount,
            tieCount = tieCount,
          )
      }
    }
  }

  private fun evaluateMultiAfterstateUtility(
    playerCount: Int,
    nextMask: Int,
    nextUpper: Int,
    nextTotal: Int,
    nextSoloRemaining: Float,
    myNextTurnsLeft: Int,
    opponents: Array<OpponentSnapshot>,
    oppCount: Int,
    multiModel: DeepSetsValueModel,
    scratch: MultiplayerEvalScratch,
  ): Float {
    val myNextProj = nextTotal + nextSoloRemaining
    MultiplayerFeatures.fillSelf(
      openMask = nextMask,
      cappedUpper = nextUpper,
      grandTotal = nextTotal,
      soloExpectedRemaining = nextSoloRemaining,
      out = scratch.selfFeatures,
    )
    for (i in 0 until oppCount) {
      MultiplayerFeatures.fillOpponent(
        opp = opponents[i],
        myNextTotal = nextTotal,
        myNextProj = myNextProj,
        myNextTurnsLeft = myNextTurnsLeft,
        out = scratch.oppFeatures[i],
      )
    }
    MultiplayerFeatures.fillGlobal(
      playerCount = playerCount,
      myNextTotal = nextTotal,
      myNextProj = myNextProj,
      myNextTurnsLeft = myNextTurnsLeft,
      opponents = opponents,
      oppCount = oppCount,
      out = scratch.globalFeatures,
    )
    return multiModel.predictUtility(
      selfFeatures = scratch.selfFeatures,
      oppFeatures = scratch.oppFeatures,
      oppCount = oppCount,
      globalFeatures = scratch.globalFeatures,
      scratch = scratch.deepSetsScratch,
    )
  }
}
