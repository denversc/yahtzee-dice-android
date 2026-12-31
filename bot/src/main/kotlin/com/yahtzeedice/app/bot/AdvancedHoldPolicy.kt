package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/**
 * Type-safe outcome produced by [AdvancedHoldPolicy.chooseHold]: either hold a subset of dice and
 * roll again, or commit a specific open category immediately (e.g., an unimprovable 4-of-a-kind +
 * `6` kicker or high `Three of a Kind` with two high kickers).
 */
internal sealed interface AdvancedHoldOutcome {
  data class Hold(val choice: BotHoldChoice) : AdvancedHoldOutcome

  data class ScoreImmediate(val choice: BotScoreChoice) : AdvancedHoldOutcome
}

private sealed interface HoldStepResult {
  data class Hold(val choice: BotHoldChoice) : HoldStepResult

  data class ScoreImmediate(val choice: BotScoreChoice) : HoldStepResult

  data object NoMatch : HoldStepResult

  fun toOutcomeOrNull(): AdvancedHoldOutcome? =
    when (this) {
      is Hold -> AdvancedHoldOutcome.Hold(choice)
      is ScoreImmediate -> AdvancedHoldOutcome.ScoreImmediate(choice)
      NoMatch -> null
    }
}

/**
 * Die-holding policy for [AdvancedBotStrategy] on Rolls 1 and 2.
 *
 * Uses [BotHoldMasks] (`Sticky`) and upgrades over Intermediate with:
 * - `BreakFullHouse`: holds the 3 matching triple dice when [AdvancedScoringPolicy.earlyStop]
 *   intentionally refused a made `Full House (25)`.
 * - `ReclaimSharpHolds`: `GappedStraights`, `PreferHighSingles`, `UpperOverTwoPair`, low-quad `Full
 *   House` splits (`1`s/`2`s), `Three of a Kind` kicker holds, and `2-die` straight seeds.
 * - `RerollAllWeakPairs`: tosses all 5 dice on Roll 1 rather than clinging to dead low pairs
 *   (`1`s/`2`s, or closed `3`s) when `Full House` is closed and high-value boxes remain open.
 * - `PaceAware` upper holds and `LateGame` `COMEBACK_SWING` / `PROTECT_LEAD` risk overrides.
 */
internal class AdvancedHoldPolicy(
  private val profile: AdvancedTemperamentProfile,
) {
  /**
   * Returns an [AdvancedHoldOutcome]: either [AdvancedHoldOutcome.Hold] with at least one unheld
   * die, or [AdvancedHoldOutcome.ScoreImmediate] when holding every die (or locking an unimprovable
   * hand) dominates rerolling.
   */
  fun chooseHold(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    random: Random,
  ): AdvancedHoldOutcome {
    // Dedicated single-category hold logic on Round 13 (`isFinalTurn`).
    if (scoreboard.isFinalTurn) {
      return chooseFinalTurnHold(context, pace, scoreboard)
    }

    val bonusAlive = pace.isRealisticallyReachable && !pace.isClinched
    val behindBonusPace = bonusAlive && (pace.parDelta < 0 || profile.isBonusMinded)

    // 0a. BreakFullHouse: earlyStop intentionally refused a made open Full House -> keep the
    // triple.
    if (
      YahtzeeCategory.FULL_HOUSE in context.openCategories &&
        context.eligibleScores[YahtzeeCategory.FULL_HOUSE] == YahtzeeRules.FULL_HOUSE_POINTS
    ) {
      val tripleFace = context.faceCounts.entries.firstOrNull { it.value == 3 }?.key
      if (tripleFace != null) {
        return AdvancedHoldOutcome.Hold(
          BotHoldChoice(
            targetHeld = context.dice.map { it == tripleFace },
            reason = BotHoldReason.BREAK_FULL_HOUSE,
            breakFullHouseFace = tripleFace,
          ),
        )
      }
    }

    // 0b. Five of a kind (when Yahtzee is closed and early-stop did not commit).
    if (context.faceCounts.size == 1) {
      return chooseFiveOfAKindHold(context, pace, scoreboard)
    }

    // 1. 4-of-a-kind (including low-quad split to 3 dice for Full House and unimprovable commits).
    chooseFourOfAKindHold(context, bonusAlive, pace, scoreboard).toOutcomeOrNull()?.let {
      return it
    }

    // 2. Consecutive 4-straight (Large Straight open).
    chooseConsecutiveFourStraightHold(context, bonusAlive, scoreboard)?.let {
      return AdvancedHoldOutcome.Hold(it)
    }

    // 3. 3-of-a-kind (including Three of a Kind kicker holds and immediate high-kicker commits).
    chooseThreeOfAKindHold(context, bonusAlive, behindBonusPace, pace, scoreboard)
      .toOutcomeOrNull()
      ?.let {
        return it
      }

    // 4. Gapped 4-straight (4 distinct faces in a 5-face window 1..5 or 2..6).
    chooseGappedFourStraightHold(context, bonusAlive, scoreboard)?.let {
      return AdvancedHoldOutcome.Hold(it)
    }

    // 5. Two Pair (with UpperOverTwoPair on Roll 1 when Upper Bonus is alive, and ComebackSwing /
    //    ProtectLead adjustments).
    val pairFaces = context.faceCounts.entries.filter { it.value == 2 }.map { it.key }
    chooseTwoPairHold(context, pairFaces, bonusAlive, scoreboard)?.let {
      return AdvancedHoldOutcome.Hold(it)
    }

    // 6. Single Pair vs 3-in-a-row Straight vs PreferHighSingles vs RerollAllWeakPairs.
    choosePairOrThreeStraightHold(
        context = context,
        pairFaces = pairFaces,
        bonusAlive = bonusAlive,
        behindBonusPace = behindBonusPace,
        pace = pace,
        scoreboard = scoreboard,
        random = random,
      )
      ?.let {
        return AdvancedHoldOutcome.Hold(it)
      }

    // 7. Fallback: open high upper face, Chance high dice, 2-die straight seed, or reroll all.
    return chooseFallbackHold(context, bonusAlive, scoreboard)
  }

  private fun chooseFinalTurnHold(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
  ): AdvancedHoldOutcome {
    val lastCategory = context.openCategories.single()
    val bonusAlive = pace.isRealisticallyReachable && !pace.isClinched
    val modeReason =
      when (scoreboard.mode) {
        ScoreboardMode.COMEBACK_SWING -> BotHoldReason.COMEBACK_SWING
        ScoreboardMode.PROTECT_LEAD -> BotHoldReason.PROTECT_LEAD
        ScoreboardMode.NEUTRAL -> BotHoldReason.STANDARD
      }
    val scoreImmediate = {
      AdvancedHoldOutcome.ScoreImmediate(
        BotScoreChoice(
          category = lastCategory,
          reason = finalTurnScoreReason(context, lastCategory, scoreboard),
        ),
      )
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
          if (holdMask.all { it }) return scoreImmediate()
          val reason =
            when {
              scoreboard.mode == ScoreboardMode.COMEBACK_SWING -> BotHoldReason.COMEBACK_SWING
              bonusAlive && holdMask.any { it } -> BotHoldReason.CHASE_UPPER_BONUS
              else -> modeReason
            }
          return AdvancedHoldOutcome.Hold(
            BotHoldChoice(
              targetHeld = holdMask,
              reason = reason,
              upperBonusFace = if (reason == BotHoldReason.CHASE_UPPER_BONUS) targetFace else null,
            ),
          )
        }

        YahtzeeCategory.FOUR_OF_A_KIND -> finalTurnFourOfAKindMask(context, scoreboard)
        YahtzeeCategory.THREE_OF_A_KIND -> finalTurnThreeOfAKindMask(context, scoreboard)
        YahtzeeCategory.CHANCE ->
          finalTurnChanceMask(context, scoreboard) ?: return scoreImmediate()
      }

    if (mask.all { it }) return scoreImmediate()
    return AdvancedHoldOutcome.Hold(BotHoldChoice(targetHeld = mask, reason = modeReason))
  }

  private fun finalTurnScoreReason(
    context: BotTurnContext,
    category: YahtzeeCategory,
    scoreboard: ScoreboardAssessment,
  ): BotScoreReason =
    if (
      scoreboard.mode == ScoreboardMode.PROTECT_LEAD &&
        context.eligibleScores.getValue(category) > 0
    ) {
      BotScoreReason.PROTECT_LEAD
    } else {
      BotScoreReason.STANDARD
    }

  private fun finalTurnFourOfAKindMask(
    context: BotTurnContext,
    scoreboard: ScoreboardAssessment,
  ): List<Boolean> {
    val needed = effectiveFinalTurnTarget(scoreboard)
    val quadFace = context.faceCounts.entries.firstOrNull { it.value >= 4 }?.key
    if (quadFace != null && (needed == null || 4 * quadFace + 6 >= needed)) {
      val base = BotHoldMasks.stickyHoldFace(context.dice, context.held, quadFace, count = 4)
      val kickerIdx = base.indexOfFirst { !it }
      val kicker = context.dice[kickerIdx]
      val minKickerToKeep = if (context.rollCount == 2) 4 else 5
      if (kicker >= minKickerToKeep && (needed == null || context.dice.sum() >= needed)) {
        return List(context.dice.size) { true }
      }
      return base
    }

    val tripleFace = context.faceCounts.entries.firstOrNull { it.value == 3 }?.key
    if (tripleFace != null) {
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
        val minKicker =
          when {
            needed != null && 3 * face + 11 < needed -> 6
            needed == null && context.rollCount == 2 -> 4
            else -> 5
          }
        val boosted = base.toMutableList()
        for (i in context.dice.indices) {
          if (!boosted[i] && context.dice[i] >= minKicker) {
            boosted[i] = true
          }
        }
        if (boosted.all { it }) {
          if (needed != null && context.dice.sum() < needed) {
            return unholdMinimumLowKickers(
              context = context,
              baseMask = base,
              boostedMask = boosted,
              neededScore = needed,
            )
          }
          return boosted
        }
        return boosted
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

  private fun unholdMinimumLowKickers(
    context: BotTurnContext,
    baseMask: List<Boolean>,
    boostedMask: List<Boolean>,
    neededScore: Int,
  ): List<Boolean> {
    val adjusted = boostedMask.toMutableList()
    val candidateIndices =
      context.dice.indices
        .filter { !baseMask[it] && adjusted[it] && context.dice[it] < 6 }
        .sortedWith(
          compareBy<Int> { context.dice[it] }
            .thenBy { if (context.held[it]) 1 else 0 }
            .thenByDescending { it },
        )
    var sumHeld = context.dice.indices.sumOf { if (adjusted[it]) context.dice[it] else 0 }
    var unheldCount = adjusted.count { !it }
    for (idx in candidateIndices) {
      if (sumHeld + 6 * unheldCount >= neededScore) break
      adjusted[idx] = false
      sumHeld -= context.dice[idx]
      unheldCount += 1
    }
    return adjusted
  }

  private fun finalTurnChanceMask(
    context: BotTurnContext,
    scoreboard: ScoreboardAssessment,
  ): List<Boolean>? {
    val needed = effectiveFinalTurnTarget(scoreboard)
    if (needed != null && needed >= 26) {
      // To reach 26..30 in Chance, keep every 6 plus at most (30 - needed) 5s so the remaining
      // unheld dice can still sum to needed (e.g. needing 27 on 5-5-5-5-6 keeps three 5s + the 6).
      val maxFives = (30 - needed).coerceAtLeast(0)
      val keepFives = minOf(context.faceCounts[5] ?: 0, maxFives)
      val keepSixes = context.faceCounts[6] ?: 0
      val desired = buildMap {
        if (keepSixes > 0) put(6, keepSixes)
        if (keepFives > 0) put(5, keepFives)
      }
      val exactMask = BotHoldMasks.stickyHoldMask(context.dice, context.held, desired)
      return if (exactMask.all { it }) null else exactMask
    }
    val minKeep =
      when {
        context.rollCount == 1 -> 5
        needed != null && needed >= 24 -> 5
        else -> 4
      }
    val mask = context.dice.map { it >= minKeep }.toMutableList()
    if (mask.all { it }) {
      val minFace = context.dice.min()
      if (minFace == 6) return null
      val rerollIdx =
        context.dice.indices
          .filter { context.dice[it] == minFace }
          .sortedWith(compareBy<Int> { if (context.held[it]) 1 else 0 }.thenByDescending { it })
          .first()
      mask[rerollIdx] = false
    }
    if (needed != null) {
      var sumHeld = context.dice.indices.sumOf { if (mask[it]) context.dice[it] else 0 }
      var unheldCount = mask.count { !it }
      while (sumHeld + 6 * unheldCount < needed && mask.any { it }) {
        val dropIdx =
          context.dice.indices
            .filter { mask[it] }
            .sortedWith(
              compareBy<Int> { context.dice[it] }
                .thenBy { if (context.held[it]) 1 else 0 }
                .thenByDescending { it },
            )
            .first()
        mask[dropIdx] = false
        sumHeld -= context.dice[dropIdx]
        unheldCount += 1
      }
    }
    return mask
  }

  private fun effectiveFinalTurnTarget(
    scoreboard: ScoreboardAssessment,
    maxCategoryPoints: Int = 30,
  ): Int? {
    if (scoreboard.mode != ScoreboardMode.COMEBACK_SWING) return null
    val passTarget = scoreboard.pointsNeededToPassTarget
    return if (
      profile.finalTurnTieAttitude == FinalTurnTieAttitude.PUSH_FOR_WIN &&
        passTarget != null &&
        passTarget <= maxCategoryPoints
    ) {
      passTarget
    } else {
      scoreboard.pointsNeededToTieTarget
    }
  }

  private fun chooseFiveOfAKindHold(
    context: BotTurnContext,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
  ): AdvancedHoldOutcome {
    val face = context.faceCounts.keys.single()
    val open = context.openCategories

    // When Full House is closed and 4oK/3oK applies, keeping all five 5s (25 vs <= 24.25 EV) or
    // Roll 2 five 4s (20 vs <= 19.5 EV) is EV-dominant unless COMEBACK_SWING requires chasing a
    // higher total. On Roll 1 with face <= 4 in 3oK, rerolling two dice (12 + 2*4.25 = 20.50 EV
    // for 4s) beats rerolling one (20.25) and keeping all five (20.0), so count = 3 stays optimal.
    if (
      YahtzeeCategory.FULL_HOUSE !in open &&
        (YahtzeeCategory.FOUR_OF_A_KIND in open || YahtzeeCategory.THREE_OF_A_KIND in open)
    ) {
      val targetCat =
        if (YahtzeeCategory.FOUR_OF_A_KIND in open) {
          YahtzeeCategory.FOUR_OF_A_KIND
        } else {
          YahtzeeCategory.THREE_OF_A_KIND
        }
      val isEvDominant = face >= 5 || (face == 4 && context.rollCount == 2)
      val needed =
        if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
          scoreboard.pointsNeededToTieTarget
        } else {
          null
        }
      val canCommitInMode =
        needed == null ||
          YahtzeeRules.DICE_COUNT * face +
            maxRemainingGainExcluding(setOf(targetCat), open, pace) >= needed
      if (isEvDominant && canCommitInMode) {
        val scoreReason =
          if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
            BotScoreReason.PROTECT_LEAD
          } else {
            BotScoreReason.STANDARD
          }
        return AdvancedHoldOutcome.ScoreImmediate(BotScoreChoice(targetCat, scoreReason))
      }
    }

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
    return AdvancedHoldOutcome.Hold(
      BotHoldChoice(
        targetHeld = mask,
        reason =
          if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
            BotHoldReason.COMEBACK_SWING
          } else {
            BotHoldReason.STANDARD
          },
      ),
    )
  }

  private fun chooseFourOfAKindHold(
    context: BotTurnContext,
    bonusAlive: Boolean,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
  ): HoldStepResult {
    val face =
      context.faceCounts.entries.firstOrNull { it.value == 4 }?.key ?: return HoldStepResult.NoMatch
    val open = context.openCategories

    // Low 4-of-a-kind (1s or 2s) when Yahtzee and its upper box are closed but Full House is open:
    // keep 3 dice to roll a pair for 25 instead of weak 3oK/4oK points.
    if (
      face <= 2 &&
        YahtzeeCategory.YAHTZEE !in open &&
        YahtzeeCategory.forFace(face) !in open &&
        YahtzeeCategory.FULL_HOUSE in open
    ) {
      return HoldStepResult.Hold(
        BotHoldChoice(
          targetHeld = BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 3),
        ),
      )
    }

    if (hasUpperKindOrYahtzee(face, open)) {
      // In COMEBACK_SWING, never lock or hold an unwinnable low quad when even the maximum
      // achievable score from holding the quad leaves the target unreachable.
      val needed =
        if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
          scoreboard.pointsNeededToTieTarget
        } else {
          null
        }
      if (needed != null && !canQuadReachComebackTarget(face, open, pace, needed)) {
        if (
          YahtzeeCategory.FULL_HOUSE in open &&
            YahtzeeRules.FULL_HOUSE_POINTS +
              maxRemainingGainExcluding(setOf(YahtzeeCategory.FULL_HOUSE), open, pace) >= needed
        ) {
          return HoldStepResult.Hold(
            BotHoldChoice(
              targetHeld = BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 3),
              reason = BotHoldReason.COMEBACK_SWING,
            ),
          )
        }
        return HoldStepResult.NoMatch
      }

      // Unimprovable 4-of-a-kind + 6 kicker when Yahtzee, matching Upper, and Full House are all
      // closed: commit immediately instead of tossing away the 6 kicker or falling through.
      val kickerFace = context.dice.firstOrNull { it != face }
      if (
        kickerFace == 6 &&
          YahtzeeCategory.YAHTZEE !in open &&
          YahtzeeCategory.forFace(face) !in open &&
          YahtzeeCategory.FULL_HOUSE !in open
      ) {
        val scoreReason =
          if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
            BotScoreReason.PROTECT_LEAD
          } else {
            BotScoreReason.STANDARD
          }
        if (YahtzeeCategory.FOUR_OF_A_KIND in open) {
          return HoldStepResult.ScoreImmediate(
            BotScoreChoice(YahtzeeCategory.FOUR_OF_A_KIND, scoreReason),
          )
        }
        // Only THREE_OF_A_KIND applies: on Roll 1 with a weak 1s/2s quad (10/14) and high-value
        // boxes still open, fall through (e.g. holding the 6) rather than locking a weak 3oK.
        if (face <= 2 && context.rollCount == 1 && hasHighValueBoxOpen(open)) {
          return HoldStepResult.NoMatch
        }
        return HoldStepResult.ScoreImmediate(
          BotScoreChoice(YahtzeeCategory.THREE_OF_A_KIND, scoreReason),
        )
      }

      val mask = context.dice.map { it == face }
      val upperBonusHold = bonusAlive && face >= 4 && YahtzeeCategory.forFace(face) in open
      val reason =
        when {
          scoreboard.mode == ScoreboardMode.COMEBACK_SWING -> BotHoldReason.COMEBACK_SWING
          upperBonusHold -> BotHoldReason.CHASE_UPPER_BONUS
          else -> BotHoldReason.STANDARD
        }
      return HoldStepResult.Hold(
        BotHoldChoice(
          targetHeld = mask,
          reason = reason,
          upperBonusFace = if (reason == BotHoldReason.CHASE_UPPER_BONUS) face else null,
        ),
      )
    }

    if (YahtzeeCategory.FULL_HOUSE in open) {
      return HoldStepResult.Hold(
        BotHoldChoice(
          targetHeld = BotHoldMasks.stickyHoldFace(context.dice, context.held, face, count = 3),
        ),
      )
    }

    return HoldStepResult.NoMatch
  }

  private fun canQuadReachComebackTarget(
    face: Int,
    open: Set<YahtzeeCategory>,
    pace: UpperBonusPace,
    needed: Int,
  ): Boolean {
    if (YahtzeeCategory.YAHTZEE in open) {
      val other = maxRemainingGainExcluding(setOf(YahtzeeCategory.YAHTZEE), open, pace)
      if (YahtzeeRules.YAHTZEE_POINTS + other >= needed) return true
    }

    val matchingUpper = YahtzeeCategory.forFace(face)
    if (matchingUpper in open) {
      val maxUpper = YahtzeeRules.DICE_COUNT * face
      val clinch =
        if (pace.wouldClinch(matchingUpper, maxUpper)) YahtzeeRules.UPPER_BONUS_POINTS else 0
      val other =
        maxRemainingGainExcluding(
          excluded = setOf(matchingUpper),
          openCategories = open,
          currentUpperSubtotal = pace.currentUpperSubtotal + maxUpper,
          bonusAlreadyClinched = pace.isClinched || clinch > 0,
        )
      if (maxUpper + clinch + other >= needed) return true
    }

    val maxKindScore = if (face == 6) 30 else 4 * face + 6
    if (YahtzeeCategory.FOUR_OF_A_KIND in open) {
      val other = maxRemainingGainExcluding(setOf(YahtzeeCategory.FOUR_OF_A_KIND), open, pace)
      if (maxKindScore + other >= needed) return true
    }
    if (YahtzeeCategory.THREE_OF_A_KIND in open) {
      val other = maxRemainingGainExcluding(setOf(YahtzeeCategory.THREE_OF_A_KIND), open, pace)
      if (maxKindScore + other >= needed) return true
    }
    return false
  }

  private fun chooseConsecutiveFourStraightHold(
    context: BotTurnContext,
    bonusAlive: Boolean,
    scoreboard: ScoreboardAssessment,
  ): BotHoldChoice? {
    val open = context.openCategories
    if (YahtzeeCategory.LARGE_STRAIGHT !in open) return null
    val run = findFirstRun(context, FOUR_STRAIGHT_RUNS) ?: return null

    // When Small Straight is already closed, 1-2-3-4 and 3-4-5-6 are 1-out draws (only 16.7%/roll
    // for Large Straight with no 30-pt fallback); don't throw away an open high upper pair (5s/6s
    // while bonus is alive, or 4s+ on Roll 2) for a 1-out shot.
    if (YahtzeeCategory.SMALL_STRAIGHT !in open && run != 2..5) {
      val pairFace = context.faceCounts.entries.firstOrNull { it.value == 2 }?.key
      if (pairFace != null && YahtzeeCategory.forFace(pairFace) in open) {
        if (bonusAlive && pairFace >= 5) return null
        if (context.rollCount == 2 && pairFace >= 4) return null
      }
    }

    return BotHoldChoice(
      targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, run),
      reason =
        if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
          BotHoldReason.COMEBACK_SWING
        } else {
          BotHoldReason.STANDARD
        },
    )
  }

  private fun chooseThreeOfAKindHold(
    context: BotTurnContext,
    bonusAlive: Boolean,
    behindBonusPace: Boolean,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
  ): HoldStepResult {
    val face =
      context.faceCounts.entries.firstOrNull { it.value == 3 }?.key ?: return HoldStepResult.NoMatch
    val open = context.openCategories
    if (!hasAnyMultipleCategory(face, open)) return HoldStepResult.NoMatch

    // If ONLY Three of a Kind applies (or only 3oK+4oK for low 1s/2s triples), keep ALL high
    // kickers (6 on Roll 1, 5/6 on Roll 2) and commit immediately when both kickers qualify.
    val onlyThreeKindApplies =
      YahtzeeCategory.THREE_OF_A_KIND in open &&
        YahtzeeCategory.forFace(face) !in open &&
        YahtzeeCategory.FULL_HOUSE !in open &&
        YahtzeeCategory.YAHTZEE !in open &&
        (YahtzeeCategory.FOUR_OF_A_KIND !in open || face <= 2)
    if (onlyThreeKindApplies) {
      val minKicker = if (context.rollCount == 2) 5 else 6
      val mask = context.dice.map { it == face || it >= minKicker }
      val heldKickers = mask.count { it } - 3
      if (mask.all { it }) {
        // On Roll 1 with 1-1-1-6-6 or 2-2-2-6-6 and Sixes or 4oK open, hold the pair of 6s
        // instead of locking a weak 15/18 Three of a Kind.
        if (
          face <= 2 &&
            context.rollCount == 1 &&
            (YahtzeeCategory.SIXES in open || YahtzeeCategory.FOUR_OF_A_KIND in open)
        ) {
          val upperBonusHold = bonusAlive && YahtzeeCategory.SIXES in open
          val reason =
            when {
              scoreboard.mode == ScoreboardMode.COMEBACK_SWING -> BotHoldReason.COMEBACK_SWING
              upperBonusHold -> BotHoldReason.CHASE_UPPER_BONUS
              scoreboard.mode == ScoreboardMode.PROTECT_LEAD -> BotHoldReason.PROTECT_LEAD
              else -> BotHoldReason.STANDARD
            }
          return HoldStepResult.Hold(
            BotHoldChoice(
              targetHeld = context.dice.map { it == 6 },
              reason = reason,
              upperBonusFace = if (reason == BotHoldReason.CHASE_UPPER_BONUS) 6 else null,
            ),
          )
        }

        // In COMEBACK_SWING, avoid locking a 3oK total that leaves the target unreachable if
        // rerolling a 5 kicker for a 6 (or pivoting) can still reach it.
        val needed =
          if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
            scoreboard.pointsNeededToTieTarget
          } else {
            null
          }
        if (needed != null) {
          val otherMax =
            maxRemainingGainExcluding(setOf(YahtzeeCategory.THREE_OF_A_KIND), open, pace)
          if (context.dice.sum() + otherMax < needed) {
            if (3 * face + 12 + otherMax >= needed) {
              val adjusted =
                unholdMinimumLowKickers(
                  context = context,
                  baseMask = context.dice.map { it == face },
                  boostedMask = mask,
                  neededScore = needed - otherMax,
                )
              if (adjusted.any { !it }) {
                return HoldStepResult.Hold(
                  BotHoldChoice(
                    targetHeld = adjusted,
                    reason = BotHoldReason.COMEBACK_SWING,
                  ),
                )
              }
            }
            return HoldStepResult.NoMatch
          }
        }

        val scoreReason =
          if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
            BotScoreReason.PROTECT_LEAD
          } else {
            BotScoreReason.STANDARD
          }
        return HoldStepResult.ScoreImmediate(
          BotScoreChoice(YahtzeeCategory.THREE_OF_A_KIND, scoreReason),
        )
      }
      if (heldKickers > 0) {
        return HoldStepResult.Hold(
          BotHoldChoice(
            targetHeld = mask,
            reason =
              if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
                BotHoldReason.PROTECT_LEAD
              } else {
                BotHoldReason.STANDARD
              },
          ),
        )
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
            face >= 4) -> BotHoldReason.COMEBACK_SWING
        isUpperBonusTriple -> BotHoldReason.CHASE_UPPER_BONUS
        else -> BotHoldReason.STANDARD
      }
    return HoldStepResult.Hold(
      BotHoldChoice(
        targetHeld = mask,
        reason = reason,
        upperBonusFace = if (reason == BotHoldReason.CHASE_UPPER_BONUS) face else null,
      ),
    )
  }

  private fun chooseGappedFourStraightHold(
    context: BotTurnContext,
    bonusAlive: Boolean,
    scoreboard: ScoreboardAssessment,
  ): BotHoldChoice? {
    val open = context.openCategories
    val largeOpen = YahtzeeCategory.LARGE_STRAIGHT in open
    val smallOpen = YahtzeeCategory.SMALL_STRAIGHT in open
    if (!largeOpen && !smallOpen) return null

    // Consecutive 4-straights are exclusively handled by earlyStop and
    // chooseConsecutiveFourStraightHold so its 1-out pair guards are never overridden.
    if (findFirstRun(context, FOUR_STRAIGHT_RUNS) != null) return null

    val gappedFaces = findBestStraightWindow(context, minDistinct = 4, maxSpan = 4) ?: return null

    // Respect Sticky on Roll 2 if a high pair is already held.
    val pairFace = context.faceCounts.entries.firstOrNull { it.value == 2 }?.key
    if (pairFace != null && pairFace >= 4 && isPairFullyHeld(context, pairFace)) {
      return null
    }

    // When Small Straight is open, an embedded 3-straight (especially open-ended 2-3-4 / 3-4-5, or
    // 1-2-3 / 4-5-6 rolling 2 dice instead of 1) has strictly higher EV than holding a 4-die
    // gapped draw (e.g. 3-4-5 = 26.7 EV vs 1-3-4-5 = 19.7 EV; 4-5-6 = 16.9 EV vs 2-4-5-6 = 12.2
    // EV). Let the 3-straight / pair tier handle those while keeping true double-gap 4-straights
    // (1-2-4-5, 2-3-5-6) and all gapped 4-straights when only Large Straight is open.
    if (smallOpen && findFirstRun(context, THREE_STRAIGHT_RUNS) != null) {
      return null
    }

    // Any remaining gapped 4-straight is a 1-out draw; protect an open 5s/6s pair while the Upper
    // Bonus is alive, protect an open 4s+ pair on Roll 2 when Small Straight is closed, and
    // protect a 4s+ pair while defending a lead with Large Straight closed.
    if (
      bonusAlive && pairFace != null && pairFace >= 5 && YahtzeeCategory.forFace(pairFace) in open
    ) {
      return null
    }

    if (
      !smallOpen &&
        context.rollCount == 2 &&
        pairFace != null &&
        pairFace >= 4 &&
        YahtzeeCategory.forFace(pairFace) in open
    ) {
      return null
    }

    if (!largeOpen && pairFace != null) {
      if (
        scoreboard.mode == ScoreboardMode.PROTECT_LEAD &&
          pairFace >= 4 &&
          hasUpperKindOrYahtzee(pairFace, open)
      ) {
        return null
      }
    }

    return BotHoldChoice(
      targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, gappedFaces),
      reason =
        if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
          BotHoldReason.COMEBACK_SWING
        } else {
          BotHoldReason.STANDARD
        },
    )
  }

  private fun chooseTwoPairHold(
    context: BotTurnContext,
    pairFaces: List<Int>,
    bonusAlive: Boolean,
    scoreboard: ScoreboardAssessment,
  ): BotHoldChoice? {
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
      return BotHoldChoice(
        targetHeld = context.dice.map { it == highPair },
        reason = BotHoldReason.COMEBACK_SWING,
      )
    }

    // UpperOverTwoPair: on Roll 1 when Upper Bonus is alive (and not defending a lead), prefer
    // holding just the high open upper pair (6s or 5s; also 4s for BONUS_MINDED) over Two Pair
    // Full House.
    val minUpperPairFace = if (profile.isBonusMinded) 4 else 5
    val bestOpenHighUpperPair =
      pairFaces.filter { it >= minUpperPairFace && YahtzeeCategory.forFace(it) in open }.maxOrNull()
    if (
      context.rollCount == 1 &&
        bonusAlive &&
        scoreboard.mode != ScoreboardMode.PROTECT_LEAD &&
        bestOpenHighUpperPair != null
    ) {
      return BotHoldChoice(
        targetHeld = context.dice.map { it == bestOpenHighUpperPair },
        reason = BotHoldReason.CHASE_UPPER_BONUS,
        upperBonusFace = bestOpenHighUpperPair,
      )
    }

    // Otherwise hold both pairs for Full House (25).
    val pairSet = pairFaces.toSet()
    return BotHoldChoice(
      targetHeld = context.dice.map { it in pairSet },
      reason =
        if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
          BotHoldReason.PROTECT_LEAD
        } else {
          BotHoldReason.STANDARD
        },
    )
  }

  private fun choosePairOrThreeStraightHold(
    context: BotTurnContext,
    pairFaces: List<Int>,
    bonusAlive: Boolean,
    behindBonusPace: Boolean,
    pace: UpperBonusPace,
    scoreboard: ScoreboardAssessment,
    random: Random,
  ): BotHoldChoice? {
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
      val pairCat = YahtzeeCategory.forFace(bestPairFace)
      val pairClinchesBonus = pairCat in open && pace.wouldClinch(pairCat, bestPairFace * 2)
      val keepLastOpenOnesForBonus =
        bestPairFace == 1 && bonusAlive && pace.openUpperCategories == setOf(YahtzeeCategory.ONES)
      val protectPairForBonus = pairClinchesBonus || keepLastOpenOnesForBonus

      // ComebackSwing aggressive override: drop a weak pair (<= 3) for a Large Straight draw or
      // open high upper face when trailing significantly, unless the pair already clinches +35.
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
          !pairHeld &&
          !pairClinchesBonus
      ) {
        if (threeStraightRun != null && YahtzeeCategory.LARGE_STRAIGHT in open) {
          return BotHoldChoice(
            targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, threeStraightRun),
            reason = BotHoldReason.COMEBACK_SWING,
          )
        }
        if (6 in context.dice && YahtzeeCategory.SIXES in open && context.rollCount == 1) {
          return BotHoldChoice(
            targetHeld = BotHoldMasks.stickyHoldFace(context.dice, context.held, 6, count = 1),
            reason = BotHoldReason.COMEBACK_SWING,
          )
        }
      }

      // Open-ended 3-straight (2-3-4 or 3-4-5) when Small Straight is open has ~80% hit rate
      // (24+ EV, ~26 with Large Straight open): beat unheld 3s pairs (unless behind bonus pace with
      // Threes open or clinching +35), closed-upper 4s/5s pairs, and Roll 1 closed-upper 6s when
      // both straights are open.
      if (
        !pairHeld &&
          !pairClinchesBonus &&
          isOpenEndedThreeStraight &&
          threeStraightRun != null &&
          YahtzeeCategory.SMALL_STRAIGHT in open &&
          ((bestPairFace == 3 && (YahtzeeCategory.THREES !in open || !behindBonusPace)) ||
            (bestPairFace in 4..5 && YahtzeeCategory.forFace(bestPairFace) !in open) ||
            (bestPairFace == 6 &&
              context.rollCount == 1 &&
              YahtzeeCategory.SIXES !in open &&
              YahtzeeCategory.LARGE_STRAIGHT in open))
      ) {
        return BotHoldChoice(
          targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, threeStraightRun),
          reason =
            if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
              BotHoldReason.COMEBACK_SWING
            } else {
              BotHoldReason.STANDARD
            },
        )
      }

      // PreferHighSingles: avoid clinging to weak unheld 1s/2s pairs (or closed 3s pairs) when an
      // open-ended 3-straight (2-3-4 / 3-4-5), a 3-straight draw off 1s/2s with Small Straight
      // open, or an open high single (6, or 5 off 1s while bonus is alive) offers stronger upside,
      // while preserving bonus-clinching pairs and last-open Ones needed for the Upper Bonus.
      val isWeakUnheldPair =
        !pairHeld &&
          !protectPairForBonus &&
          (bestPairFace <= 2 || (bestPairFace == 3 && YahtzeeCategory.THREES !in open))
      if (isWeakUnheldPair) {
        if (
          threeStraightRun != null &&
            (isOpenEndedThreeStraight ||
              (bestPairFace <= 2 && YahtzeeCategory.SMALL_STRAIGHT in open))
        ) {
          return BotHoldChoice(
            targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, threeStraightRun),
            reason =
              if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
                BotHoldReason.COMEBACK_SWING
              } else {
                BotHoldReason.STANDARD
              },
          )
        }

        val canPivotToOpenSix =
          6 in context.dice &&
            YahtzeeCategory.SIXES in open &&
            scoreboard.mode != ScoreboardMode.PROTECT_LEAD &&
            (bestPairFace <= 2 || bonusAlive) &&
            (context.rollCount == 1 || (bonusAlive && YahtzeeCategory.FULL_HOUSE !in open))
        if (canPivotToOpenSix) {
          val reason =
            if (bonusAlive) {
              BotHoldReason.CHASE_UPPER_BONUS
            } else {
              BotHoldReason.STANDARD
            }
          return BotHoldChoice(
            targetHeld = BotHoldMasks.stickyHoldFace(context.dice, context.held, 6, count = 1),
            reason = reason,
            upperBonusFace = if (bonusAlive) 6 else null,
          )
        }

        // Roll 1 pivot off 1s (or behind-pace 2s) to open 5 while Upper Bonus is alive.
        if (
          context.rollCount == 1 &&
            bonusAlive &&
            (bestPairFace == 1 || (bestPairFace == 2 && behindBonusPace)) &&
            scoreboard.mode != ScoreboardMode.PROTECT_LEAD &&
            5 in context.dice &&
            YahtzeeCategory.FIVES in open
        ) {
          return BotHoldChoice(
            targetHeld = BotHoldMasks.stickyHoldFace(context.dice, context.held, 5, count = 1),
            reason = BotHoldReason.CHASE_UPPER_BONUS,
            upperBonusFace = 5,
          )
        }
      }

      // RerollAllWeakPairs: on Roll 1 (outside PROTECT_LEAD, unheld pair) when Full House is
      // closed, drop a dead low pair (1s/2s, or 3s when Threes is closed) for any straight draw,
      // open 6/5 single, or a clean 5-die reset while high-value boxes remain open (preserving
      // bonus-clinching pairs, last-open Ones needed for the Upper Bonus, and open Twos once
      // Fours/Fives/Sixes are already filled while Upper Bonus is still alive).
      val keepOpenTwosForBonus =
        bestPairFace == 2 &&
          bonusAlive &&
          YahtzeeCategory.TWOS in open &&
          YahtzeeCategory.FOURS !in open &&
          YahtzeeCategory.FIVES !in open &&
          YahtzeeCategory.SIXES !in open
      val isDeadLowPair =
        !protectPairForBonus &&
          (bestPairFace == 1 ||
            (bestPairFace == 2 && !keepOpenTwosForBonus) ||
            (bestPairFace == 3 && YahtzeeCategory.THREES !in open))
      if (
        context.rollCount == 1 &&
          scoreboard.mode != ScoreboardMode.PROTECT_LEAD &&
          !pairHeld &&
          YahtzeeCategory.FULL_HOUSE !in open &&
          isDeadLowPair
      ) {
        if (threeStraightRun != null) {
          return BotHoldChoice(
            targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, threeStraightRun),
            reason =
              if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
                BotHoldReason.COMEBACK_SWING
              } else {
                BotHoldReason.STANDARD
              },
          )
        }
        val openHighSingle =
          listOf(6, 5).firstOrNull { face ->
            face in context.dice && YahtzeeCategory.forFace(face) in open
          }
        if (openHighSingle != null) {
          val reason =
            if (bonusAlive) {
              BotHoldReason.CHASE_UPPER_BONUS
            } else {
              BotHoldReason.STANDARD
            }
          return BotHoldChoice(
            targetHeld =
              BotHoldMasks.stickyHoldFace(context.dice, context.held, openHighSingle, count = 1),
            reason = reason,
            upperBonusFace = if (bonusAlive) openHighSingle else null,
          )
        }
        if (hasHighValueBoxOpen(open)) {
          return BotHoldChoice(targetHeld = YahtzeeRules.INITIAL_HELD)
        }
      }

      // Keep the pair.
      val isUpperBonusPair =
        protectPairForBonus ||
          (bonusAlive &&
            YahtzeeCategory.forFace(bestPairFace) in open &&
            (bestPairFace >= 5 || (bestPairFace == 4 && behindBonusPace)))
      val reason =
        when {
          scoreboard.mode == ScoreboardMode.COMEBACK_SWING &&
            bestPairFace >= 5 &&
            hasUpperKindOrYahtzee(bestPairFace, open) -> BotHoldReason.COMEBACK_SWING
          isUpperBonusPair -> BotHoldReason.CHASE_UPPER_BONUS
          scoreboard.mode == ScoreboardMode.PROTECT_LEAD && bestPairFace >= 4 ->
            BotHoldReason.PROTECT_LEAD
          else -> BotHoldReason.STANDARD
        }
      return BotHoldChoice(
        targetHeld = context.dice.map { it == bestPairFace },
        reason = reason,
        upperBonusFace = if (reason == BotHoldReason.CHASE_UPPER_BONUS) bestPairFace else null,
      )
    }

    return threeStraightRun?.let { run ->
      BotHoldChoice(
        targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, run),
        reason =
          if (scoreboard.mode == ScoreboardMode.COMEBACK_SWING) {
            BotHoldReason.COMEBACK_SWING
          } else {
            BotHoldReason.STANDARD
          },
      )
    }
  }

  private fun chooseFallbackHold(
    context: BotTurnContext,
    bonusAlive: Boolean,
    scoreboard: ScoreboardAssessment,
  ): AdvancedHoldOutcome {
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
              BotHoldReason.COMEBACK_SWING
            isUpperBonus -> BotHoldReason.CHASE_UPPER_BONUS
            else -> BotHoldReason.STANDARD
          }
        return AdvancedHoldOutcome.Hold(
          BotHoldChoice(
            targetHeld = mask,
            reason = reason,
            upperBonusFace =
              if (reason == BotHoldReason.CHASE_UPPER_BONUS) highestOpenUpperFace else null,
          ),
        )
      }
    }

    // 2. Chance fallback: on Roll 1 when major multiple categories are still open, prefer holding
    //    only 6s rather than locking mixed 5+6 into Chance; on Roll 2 (or PROTECT_LEAD) keep >= 4.
    if (YahtzeeCategory.CHANCE in open) {
      val keepSixOnlyForMultiples =
        context.rollCount == 1 &&
          scoreboard.mode != ScoreboardMode.PROTECT_LEAD &&
          6 in context.dice &&
          (YahtzeeCategory.FOUR_OF_A_KIND in open ||
            YahtzeeCategory.FULL_HOUSE in open ||
            YahtzeeCategory.YAHTZEE in open)
      val minKeep =
        when {
          keepSixOnlyForMultiples -> 6
          context.rollCount == 2 || scoreboard.mode == ScoreboardMode.PROTECT_LEAD -> 4
          else -> 5
        }
      val highMask = context.dice.map { it >= minKeep }
      if (highMask.all { it }) {
        val scoreReason =
          if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
            BotScoreReason.PROTECT_LEAD
          } else {
            BotScoreReason.STANDARD
          }
        return AdvancedHoldOutcome.ScoreImmediate(
          BotScoreChoice(YahtzeeCategory.CHANCE, scoreReason),
        )
      }
      if (highMask.any { it }) {
        return AdvancedHoldOutcome.Hold(
          BotHoldChoice(
            targetHeld = highMask,
            reason =
              if (scoreboard.mode == ScoreboardMode.PROTECT_LEAD) {
                BotHoldReason.PROTECT_LEAD
              } else {
                BotHoldReason.STANDARD
              },
          ),
        )
      }
    }

    // 3. Straight-only fallback: keep a tight 2-die middle straight seed (3-4, 2-3, 4-5).
    if (YahtzeeCategory.SMALL_STRAIGHT in open || YahtzeeCategory.LARGE_STRAIGHT in open) {
      findBestStraightWindow(context, minDistinct = 2, maxSpan = 2)?.let { faces ->
        return AdvancedHoldOutcome.Hold(
          BotHoldChoice(
            targetHeld = BotHoldMasks.stickyHoldFaces(context.dice, context.held, faces),
          ),
        )
      }
    }

    // 4. Reroll all 5 dice.
    return AdvancedHoldOutcome.Hold(BotHoldChoice(targetHeld = YahtzeeRules.INITIAL_HELD))
  }

  private fun hasHighValueBoxOpen(open: Set<YahtzeeCategory>): Boolean =
    HIGH_VALUE_REROLL_BOXES.any {
      it in open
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
      val isInteriorPair = chosen.size == 2 && chosen.min() >= 2 && chosen.max() <= 5
      val isInteriorAdjacentPair = isInteriorPair && chosen.max() - chosen.min() == 1
      val pairSeedBonus =
        when {
          isInteriorAdjacentPair -> 50
          isInteriorPair -> 35
          else -> 0
        }
      val windowScore =
        chosen.size * 1000 +
          (if (containsThreeRun) 100 else 0) +
          pairSeedBonus +
          heldMatches * 25 +
          chosen.sum()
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

    private val HIGH_VALUE_REROLL_BOXES: Set<YahtzeeCategory> =
      setOf(
        YahtzeeCategory.FOURS,
        YahtzeeCategory.FIVES,
        YahtzeeCategory.SIXES,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.FOUR_OF_A_KIND,
      )

    private val FOUR_STRAIGHT_RUNS: List<IntRange> = listOf(3..6, 2..5, 1..4)
    private val THREE_STRAIGHT_RUNS: List<IntRange> = listOf(3..5, 2..4, 4..6, 1..3)
    private val OPEN_ENDED_THREE_STRAIGHT_RUNS: Set<IntRange> = setOf(3..5, 2..4)

    private val FIVE_FACE_WINDOWS: List<IntRange> = listOf(2..6, 1..5)
    private val FOUR_FACE_WINDOWS: List<IntRange> = listOf(2..5, 3..6, 1..4)
    private val THREE_FACE_WINDOWS: List<IntRange> = listOf(3..5, 2..4, 4..6, 1..3)
  }
}
