package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/** Semantic strategic reason driving a Roll 1–2 hold decision before `HandPriority` annotation. */
internal enum class IntermediateHoldReason {
  STANDARD,
  CHASE_UPPER_BONUS,
  COMEBACK_SWING,
  PROTECT_LEAD,
}

/** Hold mask and strategic reason produced by [IntermediateHoldPolicy]. */
internal data class IntermediateHoldChoice(
  val targetHeld: List<Boolean>,
  val reason: IntermediateHoldReason = IntermediateHoldReason.STANDARD,
  val upperBonusFace: Int? = null,
)

/**
 * Die-holding policy for [IntermediateBotStrategy] on Rolls 1 and 2.
 *
 * Builds on Beginner's core patterns using [BotHoldMasks] (`Sticky`) and adds:
 * - `GappedStraights`: inside 4-die straight draws in `1..5` or `2..6`.
 * - `PreferHighSingles`: drops weak unheld `1`s/`2`s pairs for open-ended 3-straights or open `6`s.
 * - `UpperOverTwoPair`: keeps high open upper pairs (`5`s/`6`s) over Two Pair on Roll 1 while the
 *   Upper Bonus is alive.
 * - `PaceAware` upper holds and `LateGame` `COMEBACK_SWING` / `PROTECT_LEAD` risk overrides.
 */
internal class IntermediateHoldPolicy(
  private val profile: IntermediateTemperamentProfile,
) {
  /**
   * Returns an [IntermediateHoldChoice] with at least one unheld die, or `null` if every die would
   * be held (signaling the caller to score immediately instead).
   */
  fun chooseHold(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    random: Random,
  ): IntermediateHoldChoice? {
    // Dedicated single-category hold logic on Round 13 (`isFinalTurn`).
    if (scoreboard.isFinalTurn) {
      return chooseFinalTurnHold(context, pace, scoreboard)
    }

    val bonusAlive = pace.isRealisticallyReachable && !pace.isClinched
    val behindBonusPace = bonusAlive && (pace.parDelta < 0 || profile.upperBonusWeight > 1.0f)

    // 0. Five of a kind (when Yahtzee is closed and early-stop did not commit).
    if (context.faceCounts.size == 1) {
      return chooseFiveOfAKindHold(context, pace, scoreboard)
    }

    // 1. 4-of-a-kind.
    chooseFourOfAKindHold(context, bonusAlive, scoreboard)?.let {
      return it
    }

    // 2. Consecutive 4-straight (Large Straight open).
    chooseConsecutiveFourStraightHold(context, scoreboard)?.let {
      return it
    }

    // 3. 3-of-a-kind (beats gapped 4-straight; can't coexist anyway).
    chooseThreeOfAKindHold(context, bonusAlive, behindBonusPace, scoreboard)?.let {
      return it
    }

    // 4. Gapped 4-straight (4 distinct faces in a 5-face window 1..5 or 2..6).
    chooseGappedFourStraightHold(context, bonusAlive, scoreboard)?.let {
      return it
    }

    // 5. Two Pair (with UpperOverTwoPair on Roll 1 when Upper Bonus is alive, and ComebackSwing /
    //    ProtectLead adjustments).
    val pairFaces = context.faceCounts.entries.filter { it.value == 2 }.map { it.key }
    chooseTwoPairHold(context, pairFaces, bonusAlive, scoreboard)?.let {
      return it
    }

    // 6. Single Pair vs 3-in-a-row Straight vs PreferHighSingles (plus ComebackSwing upside
    //    override).
    choosePairOrThreeStraightHold(
        context = context,
        pairFaces = pairFaces,
        bonusAlive = bonusAlive,
        behindBonusPace = behindBonusPace,
        scoreboard = scoreboard,
        random = random,
      )
      ?.let {
        return it
      }

    // 7. Fallback: open high upper face, Chance high dice, 2-die straight start, or reroll all.
    return chooseFallbackHold(context, bonusAlive, scoreboard)
  }

  private fun chooseFinalTurnHold(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
  ): IntermediateHoldChoice? {
    val lastCategory = context.openCategories.single()
    val bonusAlive = pace.isRealisticallyReachable && !pace.isClinched
    val modeReason =
      when (scoreboard.mode) {
        ScoreboardMode.COMEBACK_SWING -> IntermediateHoldReason.COMEBACK_SWING
        ScoreboardMode.PROTECT_LEAD -> IntermediateHoldReason.PROTECT_LEAD
        ScoreboardMode.NEUTRAL -> IntermediateHoldReason.STANDARD
      }

    val mask: List<Boolean> =
      when (lastCategory) {
        YahtzeeCategory.YAHTZEE -> {
          val bestFace =
            context.faceCounts.entries
              .sortedWith(
                compareByDescending<Map.Entry<Int, Int>> { it.value }
                  .thenByDescending { (face, _) -> heldCountOfFace(context, face) }
                  .thenByDescending { it.key },
              )
              .first()
              .key
          context.dice.map { it == bestFace }
        }

        YahtzeeCategory.LARGE_STRAIGHT -> {
          findBestStraightWindow(context, minDistinct = 4, maxSpan = 4)?.let { faces ->
            BotHoldMasks.stickyHoldFaces(context.dice, context.held, faces)
          }
            ?: findFirstRun(context, THREE_STRAIGHT_RUNS)?.let { run ->
              BotHoldMasks.stickyHoldFaces(context.dice, context.held, run)
            }
            ?: findBestStraightWindow(context, minDistinct = 3, maxSpan = 4)?.let { faces ->
              BotHoldMasks.stickyHoldFaces(context.dice, context.held, faces)
            }
            ?: findBestStraightWindow(context, minDistinct = 2, maxSpan = 2)?.let { faces ->
              BotHoldMasks.stickyHoldFaces(context.dice, context.held, faces)
            }
            ?: YahtzeeRules.INITIAL_HELD
        }

        YahtzeeCategory.SMALL_STRAIGHT -> {
          findFirstRun(context, THREE_STRAIGHT_RUNS)?.let { run ->
            BotHoldMasks.stickyHoldFaces(context.dice, context.held, run)
          }
            ?: findBestStraightWindow(context, minDistinct = 3, maxSpan = 3)?.let { faces ->
              BotHoldMasks.stickyHoldFaces(context.dice, context.held, faces)
            }
            ?: findBestStraightWindow(context, minDistinct = 2, maxSpan = 2)?.let { faces ->
              BotHoldMasks.stickyHoldFaces(context.dice, context.held, faces)
            }
            ?: YahtzeeRules.INITIAL_HELD
        }

        YahtzeeCategory.FULL_HOUSE -> {
          val tripleFace = context.faceCounts.entries.firstOrNull { it.value >= 3 }?.key
          val pairFaces = context.faceCounts.entries.filter { it.value == 2 }.map { it.key }
          when {
            tripleFace != null ->
              BotHoldMasks.stickyHoldFace(context.dice, context.held, tripleFace, count = 3)
            pairFaces.size == 2 -> {
              val set = pairFaces.toSet()
              context.dice.map { it in set }
            }
            pairFaces.size == 1 -> context.dice.map { it == pairFaces.single() }
            else -> YahtzeeRules.INITIAL_HELD
          }
        }

        YahtzeeCategory.ONES,
        YahtzeeCategory.TWOS,
        YahtzeeCategory.THREES,
        YahtzeeCategory.FOURS,
        YahtzeeCategory.FIVES,
        YahtzeeCategory.SIXES -> {
          val targetFace = requireNotNull(lastCategory.faceValue)
          val holdMask = context.dice.map { it == targetFace }
          if (holdMask.all { it }) return null
          val reason =
            when {
              scoreboard.mode == ScoreboardMode.COMEBACK_SWING ->
                IntermediateHoldReason.COMEBACK_SWING
              bonusAlive && holdMask.any { it } -> IntermediateHoldReason.CHASE_UPPER_BONUS
              else -> modeReason
            }
          return IntermediateHoldChoice(
            targetHeld = holdMask,
            reason = reason,
            upperBonusFace =
              if (reason == IntermediateHoldReason.CHASE_UPPER_BONUS) targetFace else null,
          )
        }

        YahtzeeCategory.FOUR_OF_A_KIND -> finalTurnFourOfAKindMask(context, scoreboard)
        YahtzeeCategory.THREE_OF_A_KIND -> finalTurnThreeOfAKindMask(context, scoreboard)
        YahtzeeCategory.CHANCE -> finalTurnChanceMask(context, scoreboard) ?: return null
      }

    if (mask.all { it }) return null
    return IntermediateHoldChoice(targetHeld = mask, reason = modeReason)
  }

  private fun finalTurnFourOfAKindMask(
    context: BotTurnContext,
    scoreboard: ScoreboardAssessment,
  ): List<Boolean> {
    val needed = effectiveFinalTurnTarget(scoreboard)
    val quadFace = context.faceCounts.entries.firstOrNull { it.value >= 4 }?.key
    if (quadFace != null) {
      return BotHoldMasks.stickyHoldFace(context.dice, context.held, quadFace, count = 4)
    }

    val tripleFace = context.faceCounts.entries.firstOrNull { it.value == 3 }?.key
    if (tripleFace != null) {
      // If even 4 of this triple + a 6 cannot reach the comeback target, drop it for high faces.
      if (needed == null || 4 * tripleFace + 6 >= needed) {
        return context.dice.map { it == tripleFace }
      }
    }

    val pairFaces =
      context.faceCounts.entries
        .filter { it.value == 2 }
        .map { it.key }
        .filter { face -> needed == null || 4 * face + 6 >= needed }
    if (pairFaces.isNotEmpty()) {
      val bestPair = pairFaces.max()
      return context.dice.map { it == bestPair }
    }

    val highSingle =
      context.dice.filter { face -> needed == null || 4 * face + 6 >= needed }.maxOrNull()
    return if (highSingle != null && highSingle >= 5) {
      BotHoldMasks.stickyHoldFace(context.dice, context.held, highSingle, count = 1)
    } else {
      YahtzeeRules.INITIAL_HELD
    }
  }

  private fun finalTurnThreeOfAKindMask(
    context: BotTurnContext,
    scoreboard: ScoreboardAssessment,
  ): List<Boolean> {
    val needed = effectiveFinalTurnTarget(scoreboard)
    val tripleEntry = context.faceCounts.entries.firstOrNull { it.value >= 3 }
    if (tripleEntry != null) {
      val face = tripleEntry.key
      if (needed == null || 3 * face + 12 >= needed) {
        val base = BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 3)
        // Keep high kickers (>= 5, or == 6 if needing a huge sum) as long as >= 1 die stays unheld.
        val minKicker = if (needed != null && 3 * face + 11 < needed) 6 else 5
        val boosted = base.toMutableList()
        for (i in context.dice.indices) {
          if (!boosted[i] && context.dice[i] >= minKicker) {
            boosted[i] = true
          }
        }
        return if (boosted.any { !it }) boosted else base
      }
    }

    val pairFaces =
      context.faceCounts.entries
        .filter { it.value == 2 }
        .map { it.key }
        .filter { face -> needed == null || 3 * face + 12 >= needed }
    if (pairFaces.isNotEmpty()) {
      val bestPair = pairFaces.max()
      return context.dice.map { it == bestPair }
    }

    val highSingle = context.dice.max()
    return if (highSingle >= 5 && (needed == null || 3 * highSingle + 12 >= needed)) {
      BotHoldMasks.stickyHoldFace(context.dice, context.held, highSingle, count = 1)
    } else {
      YahtzeeRules.INITIAL_HELD
    }
  }

  private fun finalTurnChanceMask(
    context: BotTurnContext,
    scoreboard: ScoreboardAssessment,
  ): List<Boolean>? {
    val needed = effectiveFinalTurnTarget(scoreboard)
    val minKeep =
      when {
        needed != null && needed >= 27 -> 6
        context.rollCount == 1 -> 5
        needed != null && needed >= 24 -> 5
        else -> 4
      }
    val mask = context.dice.map { it >= minKeep }
    if (mask.all { it }) {
      // Every die meets minKeep: if all 6s, score immediately; otherwise reroll the single lowest
      // die when pushing for a higher score.
      val minFace = context.dice.min()
      if (minFace == 6) return null
      val rerollIdx =
        context.dice.indices
          .filter { context.dice[it] == minFace }
          .sortedWith(compareBy<Int> { if (context.held[it]) 1 else 0 }.thenByDescending { it })
          .first()
      return context.dice.indices.map { it != rerollIdx }
    }
    return mask
  }

  private fun effectiveFinalTurnTarget(scoreboard: ScoreboardAssessment): Int? {
    if (scoreboard.mode != ScoreboardMode.COMEBACK_SWING) return null
    return if (profile.finalTurnTieAttitude == FinalTurnTieAttitude.PUSH_FOR_WIN) {
      scoreboard.pointsNeededToPassTarget
    } else {
      scoreboard.pointsNeededToTieTarget
    }
  }

  private fun chooseFiveOfAKindHold(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
  ): IntermediateHoldChoice? {
    val face = context.faceCounts.keys.single()
    val open = context.openCategories
    val mask =
      when {
        YahtzeeCategory.FULL_HOUSE in open ->
          BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 3)
        YahtzeeCategory.FOUR_OF_A_KIND in open ->
          BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 4)
        YahtzeeCategory.THREE_OF_A_KIND in open ->
          BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 3)
        else ->
          return chooseFallbackHold(
            context,
            pace.isRealisticallyReachable && !pace.isClinched,
            scoreboard,
          )
      }
    return IntermediateHoldChoice(
      targetHeld = mask,
      reason =
        if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
          IntermediateHoldReason.COMEBACK_SWING
        } else {
          IntermediateHoldReason.STANDARD
        },
    )
  }

  private fun chooseFourOfAKindHold(
    context: BotTurnContext,
    bonusAlive: Boolean,
    scoreboard: ScoreboardAssessment,
  ): IntermediateHoldChoice? {
    val face = context.faceCounts.entries.firstOrNull { it.value == 4 }?.key ?: return null
    val open = context.openCategories

    // Low 4-of-a-kind (1s or 2s) when Yahtzee and its upper box are closed but Full House is open:
    // keep 3 dice to roll a pair for 25 instead of weak 3oK/4oK points.
    if (
      face <= 2 &&
        YahtzeeCategory.YAHTZEE !in open &&
        YahtzeeCategory.forFace(face) !in open &&
        YahtzeeCategory.FULL_HOUSE in open
    ) {
      return IntermediateHoldChoice(
        targetHeld = BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 3),
      )
    }

    if (hasUpperKindOrYahtzee(face, open)) {
      val mask = context.dice.map { it == face }
      val upperBonusHold = bonusAlive && face >= 4 && YahtzeeCategory.forFace(face) in open
      val reason =
        when {
          scoreboard.mode == ScoreboardMode.COMEBACK_SWING -> IntermediateHoldReason.COMEBACK_SWING
          upperBonusHold -> IntermediateHoldReason.CHASE_UPPER_BONUS
          else -> IntermediateHoldReason.STANDARD
        }
      return IntermediateHoldChoice(
        targetHeld = mask,
        reason = reason,
        upperBonusFace = if (reason == IntermediateHoldReason.CHASE_UPPER_BONUS) face else null,
      )
    }

    if (YahtzeeCategory.FULL_HOUSE in open) {
      return IntermediateHoldChoice(
        targetHeld = BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 3),
      )
    }

    return null
  }

  private fun chooseConsecutiveFourStraightHold(
    context: BotTurnContext,
    scoreboard: ScoreboardAssessment,
  ): IntermediateHoldChoice? {
    if (YahtzeeCategory.LARGE_STRAIGHT !in context.openCategories) return null
    val run = findFirstRun(context, FOUR_STRAIGHT_RUNS) ?: return null
    return IntermediateHoldChoice(
      targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, run),
      reason =
        if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
          IntermediateHoldReason.COMEBACK_SWING
        } else {
          IntermediateHoldReason.STANDARD
        },
    )
  }

  private fun chooseThreeOfAKindHold(
    context: BotTurnContext,
    bonusAlive: Boolean,
    behindBonusPace: Boolean,
    scoreboard: ScoreboardAssessment,
  ): IntermediateHoldChoice? {
    val face = context.faceCounts.entries.firstOrNull { it.value == 3 }?.key ?: return null
    val open = context.openCategories
    if (!hasAnyMultipleCategory(face, open)) return null

    // If ONLY Three of a Kind applies to this triple, keep a 6 kicker (or 5 on Roll 2) too.
    val onlyThreeKindApplies =
      YahtzeeCategory.THREE_OF_A_KIND in open &&
        YahtzeeCategory.forFace(face) !in open &&
        YahtzeeCategory.FOUR_OF_A_KIND !in open &&
        YahtzeeCategory.FULL_HOUSE !in open &&
        YahtzeeCategory.YAHTZEE !in open
    if (onlyThreeKindApplies) {
      val minKicker = if (context.rollCount == 2) 5 else 6
      val kickerIndex =
        context.dice.indices
          .filter { context.dice[it] != face && context.dice[it] >= minKicker }
          .sortedWith(
            compareByDescending<Int> { context.dice[it] }
              .thenByDescending { if (context.held[it]) 1 else 0 },
          )
          .firstOrNull()
      if (kickerIndex != null) {
        val mask = context.dice.indices.map { context.dice[it] == face || it == kickerIndex }
        if (mask.any { !it }) {
          return IntermediateHoldChoice(
            targetHeld = mask,
            reason =
              if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
                IntermediateHoldReason.PROTECT_LEAD
              } else {
                IntermediateHoldReason.STANDARD
              },
          )
        }
      }
    }

    val mask = context.dice.map { it == face }
    val isUpperBonusTriple =
      bonusAlive &&
        YahtzeeCategory.forFace(face) in open &&
        (face >= 4 || (face == 3 && behindBonusPace))
    val reason =
      when {
        scoreboard.mode == ScoreboardMode.COMEBACK_SWING &&
          (YahtzeeCategory.YAHTZEE in open ||
            YahtzeeCategory.FOUR_OF_A_KIND in open ||
            face >= 4) -> IntermediateHoldReason.COMEBACK_SWING
        isUpperBonusTriple -> IntermediateHoldReason.CHASE_UPPER_BONUS
        else -> IntermediateHoldReason.STANDARD
      }
    return IntermediateHoldChoice(
      targetHeld = mask,
      reason = reason,
      upperBonusFace = if (reason == IntermediateHoldReason.CHASE_UPPER_BONUS) face else null,
    )
  }

  private fun chooseGappedFourStraightHold(
    context: BotTurnContext,
    bonusAlive: Boolean,
    scoreboard: ScoreboardAssessment,
  ): IntermediateHoldChoice? {
    val open = context.openCategories
    val largeOpen = YahtzeeCategory.LARGE_STRAIGHT in open
    val smallOpen = YahtzeeCategory.SMALL_STRAIGHT in open
    if (!largeOpen && !smallOpen) return null

    val gappedFaces = findBestStraightWindow(context, minDistinct = 4, maxSpan = 4) ?: return null

    // Respect Sticky on Roll 2 if a high pair is already held.
    val pairFace = context.faceCounts.entries.firstOrNull { it.value == 2 }?.key
    if (pairFace != null && pairFace >= 4 && isPairFullyHeld(context, pairFace)) {
      return null
    }

    // BONUS_MINDED keeps an open 5s/6s pair while the Upper Bonus is alive rather than chasing a
    // 1-out gapped straight.
    if (
      profile.upperBonusWeight > 1.0f &&
        bonusAlive &&
        pairFace != null &&
        pairFace >= 5 &&
        YahtzeeCategory.forFace(pairFace) in open
    ) {
      return null
    }

    // If Large Straight is already closed (only Small Straight open):
    // - An open-ended 3-straight (2-3-4 or 3-4-5) gives 2 rolled dice × 2 outs (55.6%) instead of
    //   1 rolled die × 2 outs (33.3%), so let the 3-straight tier handle it.
    // - Don't abandon an open 5s/6s pair while the Upper Bonus is alive (or while protecting a
    //   lead with a solid 4s+ pair).
    if (!largeOpen) {
      val openEndedRun = findFirstRun(context, THREE_STRAIGHT_RUNS)
      if (openEndedRun in OPEN_ENDED_THREE_STRAIGHT_RUNS) {
        return null
      }
      if (pairFace != null) {
        if (bonusAlive && pairFace >= 5 && YahtzeeCategory.forFace(pairFace) in open) {
          return null
        }
        if (
          scoreboard.mode == ScoreboardMode.PROTECT_LEAD &&
            pairFace >= 4 &&
            hasUpperKindOrYahtzee(pairFace, open)
        ) {
          return null
        }
      }
    }

    return IntermediateHoldChoice(
      targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, gappedFaces),
      reason =
        if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
          IntermediateHoldReason.COMEBACK_SWING
        } else {
          IntermediateHoldReason.STANDARD
        },
    )
  }

  private fun chooseTwoPairHold(
    context: BotTurnContext,
    pairFaces: List<Int>,
    bonusAlive: Boolean,
    scoreboard: ScoreboardAssessment,
  ): IntermediateHoldChoice? {
    if (pairFaces.size != 2 || YahtzeeCategory.FULL_HOUSE !in context.openCategories) return null
    val open = context.openCategories
    val highPair = pairFaces.max()
    val lowPair = pairFaces.min()

    // In COMEBACK_SWING with a meaningful deficit, prefer swinging on a high pair (5s/6s) when
    // Yahtzee, Four of a Kind, or its Upper box is open rather than settling for Full House (25).
    val comebackDeficit =
      if (
        scoreboard.mode == ScoreboardMode.COMEBACK_SWING && scoreboard.targetProjectedScore != null
      ) {
        scoreboard.targetProjectedScore - scoreboard.myProjectedFinish
      } else {
        0
      }
    if (
      scoreboard.mode == ScoreboardMode.COMEBACK_SWING &&
        comebackDeficit >= COMEBACK_SPLIT_TWO_PAIR_DEFICIT &&
        highPair >= 5 &&
        !isPairFullyHeld(context, lowPair) &&
        hasUpperKindOrYahtzee(highPair, open)
    ) {
      return IntermediateHoldChoice(
        targetHeld = context.dice.map { it == highPair },
        reason = IntermediateHoldReason.COMEBACK_SWING,
      )
    }

    // UpperOverTwoPair: on Roll 1 when Upper Bonus is alive (and not defending a lead), prefer
    // holding just the high open upper pair (6s or 5s; also 4s for BONUS_MINDED) over Two Pair
    // Full House.
    val minUpperPairFace = if (profile.upperBonusWeight > 1.0f) 4 else 5
    if (
      context.rollCount == 1 &&
        bonusAlive &&
        scoreboard.mode != ScoreboardMode.PROTECT_LEAD &&
        highPair >= minUpperPairFace &&
        YahtzeeCategory.forFace(highPair) in open
    ) {
      return IntermediateHoldChoice(
        targetHeld = context.dice.map { it == highPair },
        reason = IntermediateHoldReason.CHASE_UPPER_BONUS,
        upperBonusFace = highPair,
      )
    }

    // Otherwise hold both pairs for Full House (25).
    val pairSet = pairFaces.toSet()
    return IntermediateHoldChoice(
      targetHeld = context.dice.map { it in pairSet },
      reason =
        if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
          IntermediateHoldReason.PROTECT_LEAD
        } else {
          IntermediateHoldReason.STANDARD
        },
    )
  }

  private fun choosePairOrThreeStraightHold(
    context: BotTurnContext,
    pairFaces: List<Int>,
    bonusAlive: Boolean,
    behindBonusPace: Boolean,
    scoreboard: ScoreboardAssessment,
    random: Random,
  ): IntermediateHoldChoice? {
    val open = context.openCategories
    val bestPairFace = selectBestPairFace(context, pairFaces, bonusAlive, random)
    val threeStraightRun =
      if (YahtzeeCategory.SMALL_STRAIGHT in open || YahtzeeCategory.LARGE_STRAIGHT in open) {
        findFirstRun(context, THREE_STRAIGHT_RUNS)
      } else {
        null
      }
    val isOpenEndedThreeStraight = threeStraightRun in OPEN_ENDED_THREE_STRAIGHT_RUNS

    if (bestPairFace != null) {
      val pairHeld = isPairFullyHeld(context, bestPairFace)

      // ComebackSwing aggressive override: drop a weak pair (<= 3) for a Large Straight draw or
      // open high upper face when trailing significantly.
      val comebackDeficit =
        if (
          scoreboard.mode == ScoreboardMode.COMEBACK_SWING &&
            scoreboard.targetProjectedScore != null
        ) {
          scoreboard.targetProjectedScore - scoreboard.myProjectedFinish
        } else {
          0
        }
      if (
        scoreboard.mode == ScoreboardMode.COMEBACK_SWING &&
          comebackDeficit >= COMEBACK_DROP_WEAK_PAIR_DEFICIT &&
          bestPairFace <= 3 &&
          !pairHeld
      ) {
        if (threeStraightRun != null && YahtzeeCategory.LARGE_STRAIGHT in open) {
          return IntermediateHoldChoice(
            targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, threeStraightRun),
            reason = IntermediateHoldReason.COMEBACK_SWING,
          )
        }
        if (6 in context.dice && YahtzeeCategory.SIXES in open && context.rollCount == 1) {
          return IntermediateHoldChoice(
            targetHeld = BotHoldMasks.stickyHoldFace(context.dice, context.held, 6, count = 1),
            reason = IntermediateHoldReason.COMEBACK_SWING,
          )
        }
      }

      // PreferHighSingles: avoid clinging to weak unheld 1s/2s pairs when an open-ended 3-straight
      // (2-3-4 / 3-4-5) or an open 6 (especially while chasing Upper Bonus) offers stronger upside.
      if (bestPairFace <= 2 && !pairHeld) {
        if (isOpenEndedThreeStraight && threeStraightRun != null) {
          return IntermediateHoldChoice(
            targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, threeStraightRun),
            reason =
              if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
                IntermediateHoldReason.COMEBACK_SWING
              } else {
                IntermediateHoldReason.STANDARD
              },
          )
        }

        val canPivotToOpenSix =
          6 in context.dice &&
            YahtzeeCategory.SIXES in open &&
            scoreboard.mode != ScoreboardMode.PROTECT_LEAD &&
            (context.rollCount == 1 || (bonusAlive && YahtzeeCategory.FULL_HOUSE !in open))
        if (canPivotToOpenSix) {
          val reason =
            if (bonusAlive) {
              IntermediateHoldReason.CHASE_UPPER_BONUS
            } else {
              IntermediateHoldReason.STANDARD
            }
          return IntermediateHoldChoice(
            targetHeld = BotHoldMasks.stickyHoldFace(context.dice, context.held, 6, count = 1),
            reason = reason,
            upperBonusFace = if (bonusAlive) 6 else null,
          )
        }

        // BONUS_MINDED / behind-pace Roll 1 pivot off 1s to open 5 when 6 is not present.
        if (
          bestPairFace == 1 &&
            context.rollCount == 1 &&
            behindBonusPace &&
            scoreboard.mode != ScoreboardMode.PROTECT_LEAD &&
            5 in context.dice &&
            YahtzeeCategory.FIVES in open
        ) {
          return IntermediateHoldChoice(
            targetHeld = BotHoldMasks.stickyHoldFace(context.dice, context.held, 5, count = 1),
            reason = IntermediateHoldReason.CHASE_UPPER_BONUS,
            upperBonusFace = 5,
          )
        }
      }

      // Keep the pair.
      val isUpperBonusPair =
        bonusAlive &&
          YahtzeeCategory.forFace(bestPairFace) in open &&
          (bestPairFace >= 5 || (bestPairFace == 4 && behindBonusPace))
      val reason =
        when {
          scoreboard.mode == ScoreboardMode.COMEBACK_SWING &&
            bestPairFace >= 5 &&
            hasUpperKindOrYahtzee(bestPairFace, open) -> IntermediateHoldReason.COMEBACK_SWING
          isUpperBonusPair -> IntermediateHoldReason.CHASE_UPPER_BONUS
          scoreboard.mode == ScoreboardMode.PROTECT_LEAD && bestPairFace >= 4 ->
            IntermediateHoldReason.PROTECT_LEAD
          else -> IntermediateHoldReason.STANDARD
        }
      return IntermediateHoldChoice(
        targetHeld = context.dice.map { it == bestPairFace },
        reason = reason,
        upperBonusFace =
          if (reason == IntermediateHoldReason.CHASE_UPPER_BONUS) bestPairFace else null,
      )
    }

    return threeStraightRun?.let { run ->
      IntermediateHoldChoice(
        targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, run),
        reason =
          if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
            IntermediateHoldReason.COMEBACK_SWING
          } else {
            IntermediateHoldReason.STANDARD
          },
      )
    }
  }

  private fun chooseFallbackHold(
    context: BotTurnContext,
    bonusAlive: Boolean,
    scoreboard: ScoreboardAssessment,
  ): IntermediateHoldChoice? {
    val open = context.openCategories

    // 1. Highest open upper face (4..6, or 3 while bonus is alive, or any open upper when Chance
    //    is closed).
    val highestOpenUpperFace =
      (6 downTo 1).firstOrNull { face ->
        face in context.dice &&
          YahtzeeCategory.forFace(face) in open &&
          (face >= 4 || (face == 3 && bonusAlive) || YahtzeeCategory.CHANCE !in open)
      }
    if (highestOpenUpperFace != null) {
      val mask = context.dice.map { it == highestOpenUpperFace }
      if (mask.any { !it }) {
        val isUpperBonus = bonusAlive && highestOpenUpperFace >= 4
        val reason =
          when {
            scoreboard.mode == ScoreboardMode.COMEBACK_SWING && highestOpenUpperFace >= 5 ->
              IntermediateHoldReason.COMEBACK_SWING
            isUpperBonus -> IntermediateHoldReason.CHASE_UPPER_BONUS
            else -> IntermediateHoldReason.STANDARD
          }
        return IntermediateHoldChoice(
          targetHeld = mask,
          reason = reason,
          upperBonusFace =
            if (reason == IntermediateHoldReason.CHASE_UPPER_BONUS) highestOpenUpperFace else null,
        )
      }
    }

    // 2. Chance fallback: keep 5s & 6s on Roll 1, and >= 4 on Roll 2 (or PROTECT_LEAD) for higher
    //    EV.
    if (YahtzeeCategory.CHANCE in open) {
      val minKeep =
        if (context.rollCount == 2 || scoreboard.mode == ScoreboardMode.PROTECT_LEAD) 4 else 5
      val highMask = context.dice.map { it >= minKeep }
      if (highMask.all { it }) return null
      if (highMask.any { it }) {
        return IntermediateHoldChoice(
          targetHeld = highMask,
          reason =
            if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
              IntermediateHoldReason.PROTECT_LEAD
            } else {
              IntermediateHoldReason.STANDARD
            },
        )
      }
    }

    // 3. Straight-only fallback: keep a tight 2-die middle straight seed (3-4, 2-3, 4-5).
    if (YahtzeeCategory.SMALL_STRAIGHT in open || YahtzeeCategory.LARGE_STRAIGHT in open) {
      findBestStraightWindow(context, minDistinct = 2, maxSpan = 2)?.let { faces ->
        return IntermediateHoldChoice(
          targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, faces),
        )
      }
    }

    // 4. Reroll all 5 dice.
    return IntermediateHoldChoice(targetHeld = YahtzeeRules.INITIAL_HELD)
  }

  private fun selectBestPairFace(
    context: BotTurnContext,
    pairFaces: List<Int>,
    bonusAlive: Boolean,
    random: Random,
  ): Int? {
    val open = context.openCategories
    val eligible = pairFaces.filter { hasAnyMultipleCategory(it, open) }
    if (eligible.size <= 1) return eligible.firstOrNull()

    val faceValueMatters =
      YahtzeeCategory.THREE_OF_A_KIND in open || YahtzeeCategory.FOUR_OF_A_KIND in open
    val anyOpenUpper = eligible.any { YahtzeeCategory.forFace(it) in open }
    if (anyOpenUpper || faceValueMatters) {
      return eligible
        .sortedWith(
          compareByDescending<Int> { face ->
              pairPriorityScore(face, open, bonusAlive)
            }
            .thenByDescending { face -> heldCountOfFace(context, face) }
            .thenByDescending { it },
        )
        .first()
    }

    // Equivalent Yahtzee/Full House pairs: prefer already-held (Sticky), break exact ties randomly.
    val heldCounts = eligible.associateWith { face -> heldCountOfFace(context, face) }
    val maxHeld = heldCounts.values.max()
    val tied = eligible.filter { heldCounts.getValue(it) == maxHeld }
    return if (tied.size == 1) tied.single() else tied[random.nextInt(tied.size)]
  }

  private fun pairPriorityScore(
    face: Int,
    open: Set<YahtzeeCategory>,
    bonusAlive: Boolean,
  ): Int {
    val upperOpen = YahtzeeCategory.forFace(face) in open
    return when {
      upperOpen && bonusAlive && face >= 4 -> 30 + face * 3
      upperOpen -> 15 + face * 2
      else -> face
    }
  }

  private fun findBestStraightWindow(
    context: BotTurnContext,
    minDistinct: Int,
    maxSpan: Int,
  ): Set<Int>? {
    val present = context.dice.toSet()
    val candidateWindows =
      when (maxSpan) {
        4 -> FIVE_FACE_WINDOWS
        3 -> FOUR_FACE_WINDOWS
        2 -> THREE_FACE_WINDOWS
        else -> emptyList()
      }

    var bestFaces: Set<Int>? = null
    var bestScore = Int.MIN_VALUE
    for (window in candidateWindows) {
      val overlap = window.filter { it in present }
      if (overlap.size < minDistinct) continue
      val chosen =
        if (overlap.size > minDistinct) {
          overlap
            .sortedWith(
              compareByDescending<Int> { face -> if (heldCountOfFace(context, face) > 0) 1 else 0 }
                .thenByDescending { it },
            )
            .take(minDistinct)
            .toSet()
        } else {
          overlap.toSet()
        }
      val heldMatches = chosen.count { face -> heldCountOfFace(context, face) > 0 }
      val containsThreeRun = THREE_STRAIGHT_RUNS.any { run -> run.all { it in chosen } }
      val windowScore =
        chosen.size * 1000 + (if (containsThreeRun) 100 else 0) + heldMatches * 25 + chosen.sum()
      if (windowScore > bestScore) {
        bestScore = windowScore
        bestFaces = chosen
      }
    }
    return bestFaces
  }

  private fun findFirstRun(
    context: BotTurnContext,
    candidateRuns: List<IntRange>,
  ): IntRange? {
    val present = context.dice.toSet()
    val matches = candidateRuns.filter { run -> run.all { it in present } }
    if (matches.size <= 1) return matches.firstOrNull()
    // Prefer whichever run already has more held dice (Sticky), preserving priority order on ties.
    return matches.maxByOrNull { run -> run.count { face -> heldCountOfFace(context, face) > 0 } }
  }

  private fun heldCountOfFace(
    context: BotTurnContext,
    face: Int,
  ): Int = context.dice.indices.count { context.dice[it] == face && context.held[it] }

  private fun isPairFullyHeld(
    context: BotTurnContext,
    face: Int,
  ): Boolean = heldCountOfFace(context, face) >= 2

  companion object {
    private const val COMEBACK_SPLIT_TWO_PAIR_DEFICIT = 10
    private const val COMEBACK_DROP_WEAK_PAIR_DEFICIT = 12

    private val FOUR_STRAIGHT_RUNS: List<IntRange> = listOf(3..6, 2..5, 1..4)
    private val THREE_STRAIGHT_RUNS: List<IntRange> = listOf(3..5, 2..4, 4..6, 1..3)
    private val OPEN_ENDED_THREE_STRAIGHT_RUNS: Set<IntRange> = setOf(3..5, 2..4)

    private val FIVE_FACE_WINDOWS: List<IntRange> = listOf(2..6, 1..5)
    private val FOUR_FACE_WINDOWS: List<IntRange> = listOf(2..5, 3..6, 1..4)
    private val THREE_FACE_WINDOWS: List<IntRange> = listOf(3..5, 2..4, 4..6, 1..3)
  }
}
