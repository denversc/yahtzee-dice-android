package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlin.random.Random

/**
 * Greedy, scorecard-aware beginner bot strategy ("Beginner").
 *
 * Behavior:
 * - **Early stopping (`MadeHands`)**: Stops early on Rolls 1 and 2 when holding an open Yahtzee,
 *   Large Straight, Full House, Small Straight (when Large Straight is already filled, or always
 *   for [BeginnerPersonality.SAFE_SCORER]), or a five-of-a-kind whose rewarding upper/high-face box
 *   cannot be improved.
 * - **Die holding (`Aware`, `Standard`, `PairsFirst`, `HighestOpen`, `Sticky`)**: Recognizes
 *   multiples, Two Pair toward Full House, and 3/4-die consecutive straights (only when a rewarding
 *   category is still open), falling back to holding the highest matching open upper face (or
 *   `5`s/`6`s for `Chance`), and preferring already-held dice when selecting among duplicate faces
 *   or equivalent Yahtzee-only pairs.
 * - **Personality (`TieBreaks` / `NearTies` + 6 hidden `Quirks`)**: Applies subtle, skill-neutral
 *   per-bot tendencies ([BeginnerPersonality]) and breaks strict ties, equivalent zero-scratch
 *   bands, and select Roll 1 near-equal hold forks using [random].
 * - **Scoring (`SpecificFirst`, `LowValue`, `Allow` Chance)**: Picks the highest immediate open
 *   score, breaking ties toward more specific categories (or open upper categories for
 *   [BeginnerPersonality.UPPER_HUNTER]), and scratches the lowest-value / hardest-to-hit open
 *   category tier first when all open categories score zero.
 * - **Pacing & Intent (`Tiered` suspense, `HoldsAndSuspense` telegraph)**: Annotates near-big-hand
 *   rerolls (1 die away from Yahtzee, Large Straight, or Full House), jackpot scores (Yahtzee,
 *   Large Straight, Full House), and forced zero scratches with [BotDecisionPacing] weights that
 *   escalate on the final roll, and emits a typed [BotIntent] on every hold/reroll and suspenseful
 *   score.
 */
class BeginnerBotStrategy(
  val personality: BeginnerPersonality = BeginnerPersonality.BALANCED,
) : BotStrategy {
  override fun decide(
    state: YahtzeeGameState,
    random: Random,
  ): BotDecision {
    require(state.phase == GamePhase.PLAYING) {
      "Cannot decide outside GamePhase.PLAYING (was ${state.phase})"
    }
    require(state.rollCount in 1..YahtzeeRules.MAX_ROLLS_PER_TURN) {
      "Expected rollCount in 1..${YahtzeeRules.MAX_ROLLS_PER_TURN}, got ${state.rollCount}"
    }
    val player =
      requireNotNull(state.currentPlayer) {
        "No active player at index ${state.currentPlayerIndex}"
      }
    val eligibleScores = YahtzeeRules.eligibleScores(state.dice, player)
    require(eligibleScores.isNotEmpty()) {
      "Active player '${player.name}' has no open categories to score"
    }

    if (state.rollCount >= YahtzeeRules.MAX_ROLLS_PER_TURN) {
      return scoreDecision(chooseCategory(eligibleScores, random), eligibleScores)
    }

    earlyStopCategory(state.dice, eligibleScores, random)?.let { category ->
      return scoreDecision(category, eligibleScores)
    }

    return chooseHoldDecision(state.dice, state.held, state.rollCount, eligibleScores, random)
  }

  private fun earlyStopCategory(
    dice: List<Int>,
    eligibleScores: Map<YahtzeeCategory, Int>,
    random: Random,
  ): YahtzeeCategory? {
    val open = eligibleScores.keys
    if (
      YahtzeeCategory.YAHTZEE in open &&
        eligibleScores[YahtzeeCategory.YAHTZEE] == YahtzeeRules.YAHTZEE_POINTS
    ) {
      return YahtzeeCategory.YAHTZEE
    }
    if (
      YahtzeeCategory.LARGE_STRAIGHT in open &&
        eligibleScores[YahtzeeCategory.LARGE_STRAIGHT] == YahtzeeRules.LARGE_STRAIGHT_POINTS
    ) {
      return YahtzeeCategory.LARGE_STRAIGHT
    }
    if (
      YahtzeeCategory.FULL_HOUSE in open &&
        eligibleScores[YahtzeeCategory.FULL_HOUSE] == YahtzeeRules.FULL_HOUSE_POINTS
    ) {
      return YahtzeeCategory.FULL_HOUSE
    }
    if (
      YahtzeeCategory.SMALL_STRAIGHT in open &&
        (YahtzeeCategory.LARGE_STRAIGHT !in open ||
          personality == BeginnerPersonality.SAFE_SCORER) &&
        eligibleScores[YahtzeeCategory.SMALL_STRAIGHT] == YahtzeeRules.SMALL_STRAIGHT_POINTS
    ) {
      return YahtzeeCategory.SMALL_STRAIGHT
    }

    val counts = dice.groupingBy { it }.eachCount()
    if (counts.size == 1) {
      val face = counts.keys.single()
      val matchingUpper = upperCategoryFor(face)
      val maximizedSixes =
        face == 6 &&
          (YahtzeeCategory.FOUR_OF_A_KIND in open ||
            YahtzeeCategory.THREE_OF_A_KIND in open ||
            YahtzeeCategory.CHANCE in open)
      if (matchingUpper in open || maximizedSixes) {
        return chooseCategory(eligibleScores, random)
      }
    }

    return null
  }

  private fun chooseHoldDecision(
    dice: List<Int>,
    held: List<Boolean>,
    rollCount: Int,
    eligibleScores: Map<YahtzeeCategory, Int>,
    random: Random,
  ): BotDecision {
    val open = eligibleScores.keys
    val counts = dice.groupingBy { it }.eachCount()
    val isFinalRollChase = rollCount == YahtzeeRules.MAX_ROLLS_PER_TURN - 1

    // 0. Five of a kind when Yahtzee & matching upper box are closed (and face < 6).
    if (counts.size == 1) {
      return when {
        YahtzeeCategory.FULL_HOUSE in open ->
          holdFirstN(dice, held, count = 3, intent = BotIntent.ChaseFullHouse)
        YahtzeeCategory.FOUR_OF_A_KIND in open ->
          holdFirstN(dice, held, count = 4, intent = BotIntent.BoostKickers)
        YahtzeeCategory.THREE_OF_A_KIND in open ->
          holdFirstN(dice, held, count = 3, intent = BotIntent.BoostKickers)
        else -> chooseFallbackHold(dice, open)
      }
    }

    // 1. 4-of-a-kind.
    val fourOfAKindFace = counts.entries.firstOrNull { it.value == 4 }?.key
    if (fourOfAKindFace != null) {
      if (hasUpperKindOrYahtzee(fourOfAKindFace, open)) {
        val chasingYahtzee = YahtzeeCategory.YAHTZEE in open
        val pacing =
          if (chasingYahtzee) {
            if (isFinalRollChase) BotDecisionPacing.PEAK else BotDecisionPacing.HIGH
          } else {
            BotDecisionPacing.ROUTINE
          }
        val intent =
          if (chasingYahtzee) BotIntent.ChaseYahtzee else BotIntent.KeepFace(fourOfAKindFace)
        return BotDecision.HoldAndRoll(
          targetHeld = dice.map { it == fourOfAKindFace },
          pacing = pacing,
          intent = intent,
        )
      }
      if (YahtzeeCategory.FULL_HOUSE in open) {
        return holdFirstNMatching(
          dice = dice,
          held = held,
          face = fourOfAKindFace,
          maxCount = 3,
          intent = BotIntent.ChaseFullHouse,
        )
      }
    }

    // 2. 4-in-a-row straight (Small Straight made with Large Straight open).
    if (YahtzeeCategory.LARGE_STRAIGHT in open || YahtzeeCategory.SMALL_STRAIGHT in open) {
      findFirstRun(dice, FOUR_STRAIGHT_RUNS)?.let { run ->
        val chasingLarge = YahtzeeCategory.LARGE_STRAIGHT in open
        val pacing =
          if (chasingLarge) {
            if (isFinalRollChase) BotDecisionPacing.PEAK else BotDecisionPacing.HIGH
          } else {
            BotDecisionPacing.ROUTINE
          }
        val intent = if (chasingLarge) BotIntent.ChaseLargeStraight else BotIntent.ChaseStraight
        return BotDecision.HoldAndRoll(
          targetHeld = holdOnePerFaceInRun(dice, held, run),
          pacing = pacing,
          intent = intent,
        )
      }
    }

    // 3. 3-of-a-kind.
    val threeOfAKindFace = counts.entries.firstOrNull { it.value == 3 }?.key
    if (threeOfAKindFace != null && hasAnyMultipleCategory(threeOfAKindFace, open)) {
      val intent =
        if (hasUpperKindOrYahtzee(threeOfAKindFace, open)) {
          BotIntent.KeepFace(threeOfAKindFace)
        } else {
          BotIntent.ChaseFullHouse
        }
      return BotDecision.HoldAndRoll(dice.map { it == threeOfAKindFace }, intent = intent)
    }

    // 4. Two Pair -> Full House (with personality and Roll 1 near-tie forks toward a high pair).
    val pairFaces = counts.entries.filter { it.value == 2 }.map { it.key }
    if (pairFaces.size == 2 && YahtzeeCategory.FULL_HOUSE in open) {
      val highPairFace = pairFaces.max()
      val highOpenUpperPair =
        pairFaces.filter { it >= 4 && upperCategoryFor(it) in open }.maxOrNull()
      val preferSingleHighPair =
        when {
          personality == BeginnerPersonality.YAHTZEE_DREAMER &&
            rollCount == 1 &&
            YahtzeeCategory.YAHTZEE in open &&
            highPairFace >= 5 -> highPairFace
          personality == BeginnerPersonality.UPPER_HUNTER &&
            highOpenUpperPair != null &&
            !isPairFullyHeld(dice, held, pairFaces.min()) -> highOpenUpperPair
          rollCount == 1 &&
            highPairFace >= 5 &&
            upperCategoryFor(highPairFace) in open &&
            random.nextFloat() < NEAR_TIE_WOBBLE_PROBABILITY -> highPairFace
          else -> null
        }
      if (preferSingleHighPair != null) {
        return BotDecision.HoldAndRoll(
          targetHeld = dice.map { it == preferSingleHighPair },
          intent = BotIntent.KeepFace(preferSingleHighPair),
        )
      }

      val pairSet = pairFaces.toSet()
      val pacing = if (isFinalRollChase) BotDecisionPacing.HIGH else BotDecisionPacing.MODERATE
      return BotDecision.HoldAndRoll(
        targetHeld = dice.map { it in pairSet },
        pacing = pacing,
        intent = BotIntent.ChaseFullHouse,
      )
    }

    // 5. Evaluate Single Pair and 3-in-a-row Straight candidates together so quirks and Roll 1
    //    near-ties can choose naturally between them without breaking Sticky on Roll 2.
    val bestPairFace = selectBestPairFace(dice, held, pairFaces, open, random)
    val threeStraightRun =
      if (YahtzeeCategory.SMALL_STRAIGHT in open || YahtzeeCategory.LARGE_STRAIGHT in open) {
        findFirstRun(dice, THREE_STRAIGHT_RUNS)
      } else {
        null
      }

    // StraightFan prefers 3-in-a-row straight draws over low single pairs (1s-3s), unless that pair
    // is already committed/held on Roll 2.
    if (
      personality == BeginnerPersonality.STRAIGHT_FAN &&
        threeStraightRun != null &&
        (bestPairFace == null || (bestPairFace <= 3 && !isPairFullyHeld(dice, held, bestPairFace)))
    ) {
      return BotDecision.HoldAndRoll(
        targetHeld = holdOnePerFaceInRun(dice, held, threeStraightRun),
        intent = BotIntent.ChaseStraight,
      )
    }

    // HighRoller snubs low single pairs (1s-2s) in favor of holding a 6 when Sixes or Three/Four of
    // a Kind is open (unless that low pair is already held on Roll 2).
    if (
      personality == BeginnerPersonality.HIGH_ROLLER &&
        bestPairFace != null &&
        bestPairFace <= 2 &&
        !isPairFullyHeld(dice, held, bestPairFace) &&
        6 in dice &&
        (YahtzeeCategory.SIXES in open ||
          YahtzeeCategory.THREE_OF_A_KIND in open ||
          YahtzeeCategory.FOUR_OF_A_KIND in open)
    ) {
      return BotDecision.HoldAndRoll(
        targetHeld = dice.map { it == 6 },
        intent = BotIntent.KeepFace(6),
      )
    }

    // Near-tie wobble on Roll 1: occasionally choose an open-ended 2-3-4 / 3-4-5 draw over a low
    // single pair (1s-3s).
    if (
      rollCount == 1 &&
        bestPairFace != null &&
        bestPairFace <= 3 &&
        threeStraightRun != null &&
        threeStraightRun in OPEN_ENDED_THREE_STRAIGHT_RUNS &&
        random.nextFloat() < NEAR_TIE_WOBBLE_PROBABILITY
    ) {
      return BotDecision.HoldAndRoll(
        targetHeld = holdOnePerFaceInRun(dice, held, threeStraightRun),
        intent = BotIntent.ChaseStraight,
      )
    }

    if (bestPairFace != null) {
      val intent =
        if (hasUpperKindOrYahtzee(bestPairFace, open)) {
          BotIntent.KeepFace(bestPairFace)
        } else {
          BotIntent.ChaseFullHouse
        }
      return BotDecision.HoldAndRoll(dice.map { it == bestPairFace }, intent = intent)
    }

    if (threeStraightRun != null) {
      return BotDecision.HoldAndRoll(
        targetHeld = holdOnePerFaceInRun(dice, held, threeStraightRun),
        intent = BotIntent.ChaseStraight,
      )
    }

    // 7. Fallback: HighestOpen upper face, or 5s/6s for Chance, or reroll all 5.
    return chooseFallbackHold(dice, open)
  }

  private fun selectBestPairFace(
    dice: List<Int>,
    held: List<Boolean>,
    pairFaces: List<Int>,
    open: Set<YahtzeeCategory>,
    random: Random,
  ): Int? {
    val eligible = pairFaces.filter { hasAnyMultipleCategory(it, open) }
    if (eligible.size <= 1) return eligible.firstOrNull()

    val faceValueMatters =
      YahtzeeCategory.THREE_OF_A_KIND in open || YahtzeeCategory.FOUR_OF_A_KIND in open
    val anyOpenUpper = eligible.any { upperCategoryFor(it) in open }
    if (anyOpenUpper || faceValueMatters) {
      return eligible
        .sortedWith(
          compareByDescending<Int> { upperCategoryFor(it) in open }.thenByDescending { it },
        )
        .first()
    }

    // Neither pair has an open upper box and neither 3oK nor 4oK is open (only Yahtzee/Full House
    // applies): prefer whichever pair already has more held dice (Sticky), and break exact ties
    // randomly via `random`.
    val heldCounts = eligible.associateWith { face ->
      dice.indices.count { dice[it] == face && held[it] }
    }
    val maxHeld = heldCounts.values.max()
    val tied = eligible.filter { heldCounts.getValue(it) == maxHeld }
    return if (tied.size == 1) tied.single() else tied[random.nextInt(tied.size)]
  }

  private fun isPairFullyHeld(
    dice: List<Int>,
    held: List<Boolean>,
    face: Int,
  ): Boolean = dice.indices.count { dice[it] == face && held[it] } >= 2

  private fun chooseFallbackHold(
    dice: List<Int>,
    open: Set<YahtzeeCategory>,
  ): BotDecision {
    val highestOpenUpperFace =
      (6 downTo 1).firstOrNull { face -> face in dice && upperCategoryFor(face) in open }
    if (highestOpenUpperFace != null) {
      return BotDecision.HoldAndRoll(
        targetHeld = dice.map { it == highestOpenUpperFace },
        intent = BotIntent.KeepFace(highestOpenUpperFace),
      )
    }

    if (YahtzeeCategory.CHANCE in open) {
      val highMask = dice.map { it >= 5 }
      return when {
        highMask.all { it } -> BotDecision.Score(YahtzeeCategory.CHANCE)
        highMask.none { it } -> BotDecision.HoldAndRoll(highMask, intent = BotIntent.RerollAll)
        else -> BotDecision.HoldAndRoll(highMask, intent = BotIntent.KeepHighDice)
      }
    }

    return BotDecision.HoldAndRoll(YahtzeeRules.INITIAL_HELD, intent = BotIntent.RerollAll)
  }

  private fun scoreDecision(
    category: YahtzeeCategory,
    eligibleScores: Map<YahtzeeCategory, Int>,
  ): BotDecision.Score {
    val points = eligibleScores.getValue(category)
    val (pacing, intent) =
      when {
        points == 0 -> {
          val zeroPacing =
            if (category == YahtzeeCategory.YAHTZEE || category == YahtzeeCategory.LARGE_STRAIGHT) {
              BotDecisionPacing.HIGH
            } else {
              BotDecisionPacing.MODERATE
            }
          zeroPacing to BotIntent.ScratchZero(category)
        }
        category == YahtzeeCategory.YAHTZEE -> BotDecisionPacing.PEAK to BotIntent.ScoreYahtzee
        category == YahtzeeCategory.LARGE_STRAIGHT ->
          BotDecisionPacing.HIGH to BotIntent.ScoreLargeStraight
        category == YahtzeeCategory.FULL_HOUSE ->
          BotDecisionPacing.MODERATE to BotIntent.ScoreFullHouse
        else -> BotDecisionPacing.ROUTINE to null
      }
    return BotDecision.Score(category, pacing = pacing, intent = intent)
  }

  private fun chooseCategory(
    eligibleScores: Map<YahtzeeCategory, Int>,
    random: Random,
  ): YahtzeeCategory {
    val maxScore = eligibleScores.values.max()
    if (maxScore > 0) {
      val tieBreakOrder =
        if (personality == BeginnerPersonality.UPPER_HUNTER) {
          UPPER_HUNTER_TIE_BREAK_ORDER
        } else {
          SPECIFICITY_TIE_BREAK_ORDER
        }
      return tieBreakOrder.first { eligibleScores[it] == maxScore }
    }

    val bands = zeroSacrificeBandsFor(personality)
    for (band in bands) {
      val openInBand = band.filter { it in eligibleScores }
      if (openInBand.isNotEmpty()) {
        return if (openInBand.size == 1) {
          openInBand.single()
        } else {
          openInBand[random.nextInt(openInBand.size)]
        }
      }
    }
    return ZERO_SACRIFICE_ORDER.first { it in eligibleScores }
  }

  private fun hasUpperKindOrYahtzee(
    face: Int,
    open: Set<YahtzeeCategory>,
  ): Boolean =
    upperCategoryFor(face) in open ||
      YahtzeeCategory.THREE_OF_A_KIND in open ||
      YahtzeeCategory.FOUR_OF_A_KIND in open ||
      YahtzeeCategory.YAHTZEE in open

  private fun hasAnyMultipleCategory(
    face: Int,
    open: Set<YahtzeeCategory>,
  ): Boolean = hasUpperKindOrYahtzee(face, open) || YahtzeeCategory.FULL_HOUSE in open

  private fun upperCategoryFor(face: Int): YahtzeeCategory =
    when (face) {
      1 -> YahtzeeCategory.ONES
      2 -> YahtzeeCategory.TWOS
      3 -> YahtzeeCategory.THREES
      4 -> YahtzeeCategory.FOURS
      5 -> YahtzeeCategory.FIVES
      6 -> YahtzeeCategory.SIXES
      else -> throw IllegalArgumentException("Die face must be in 1..6, got $face")
    }

  private fun findFirstRun(
    dice: List<Int>,
    candidateRuns: List<IntRange>,
  ): IntRange? {
    val present = dice.toSet()
    return candidateRuns.firstOrNull { run -> run.all { it in present } }
  }

  private fun holdOnePerFaceInRun(
    dice: List<Int>,
    held: List<Boolean>,
    run: IntRange,
  ): List<Boolean> {
    val selected =
      run
        .mapNotNull { face ->
          dice.indices.firstOrNull { dice[it] == face && held[it] }
            ?: dice.indices.firstOrNull { dice[it] == face }
        }
        .toSet()
    return List(dice.size) { index -> index in selected }
  }

  private fun holdFirstN(
    dice: List<Int>,
    held: List<Boolean>,
    count: Int,
    intent: BotIntent,
  ): BotDecision.HoldAndRoll {
    val selected =
      (dice.indices.filter { held[it] } + dice.indices.filterNot { held[it] }).take(count).toSet()
    return BotDecision.HoldAndRoll(
      targetHeld = List(dice.size) { index -> index in selected },
      intent = intent,
    )
  }

  private fun holdFirstNMatching(
    dice: List<Int>,
    held: List<Boolean>,
    face: Int,
    maxCount: Int,
    intent: BotIntent,
  ): BotDecision.HoldAndRoll {
    val matchingIndices = dice.indices.filter { dice[it] == face }
    val selected =
      (matchingIndices.filter { held[it] } + matchingIndices.filterNot { held[it] })
        .take(maxCount)
        .toSet()
    return BotDecision.HoldAndRoll(
      targetHeld = List(dice.size) { index -> index in selected },
      intent = intent,
    )
  }

  companion object : BotStrategy {
    private val DEFAULT_INSTANCE = BeginnerBotStrategy(BeginnerPersonality.BALANCED)

    internal const val NEAR_TIE_WOBBLE_PROBABILITY = 0.25f

    internal val SPECIFICITY_TIE_BREAK_ORDER: List<YahtzeeCategory> =
      listOf(
        YahtzeeCategory.YAHTZEE,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.SIXES,
        YahtzeeCategory.FIVES,
        YahtzeeCategory.FOURS,
        YahtzeeCategory.THREES,
        YahtzeeCategory.TWOS,
        YahtzeeCategory.ONES,
        YahtzeeCategory.CHANCE,
      )

    internal val UPPER_HUNTER_TIE_BREAK_ORDER: List<YahtzeeCategory> =
      listOf(
        YahtzeeCategory.YAHTZEE,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.SIXES,
        YahtzeeCategory.FIVES,
        YahtzeeCategory.FOURS,
        YahtzeeCategory.THREES,
        YahtzeeCategory.TWOS,
        YahtzeeCategory.ONES,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.CHANCE,
      )

    internal val ZERO_SACRIFICE_ORDER: List<YahtzeeCategory> =
      listOf(
        YahtzeeCategory.ONES,
        YahtzeeCategory.TWOS,
        YahtzeeCategory.YAHTZEE,
        YahtzeeCategory.THREES,
        YahtzeeCategory.LARGE_STRAIGHT,
        YahtzeeCategory.FOUR_OF_A_KIND,
        YahtzeeCategory.FOURS,
        YahtzeeCategory.SMALL_STRAIGHT,
        YahtzeeCategory.FULL_HOUSE,
        YahtzeeCategory.FIVES,
        YahtzeeCategory.THREE_OF_A_KIND,
        YahtzeeCategory.SIXES,
        YahtzeeCategory.CHANCE,
      )

    private val DEFAULT_ZERO_SACRIFICE_BANDS: List<List<YahtzeeCategory>> =
      listOf(
        listOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS),
        listOf(YahtzeeCategory.YAHTZEE),
        listOf(YahtzeeCategory.THREES),
        listOf(YahtzeeCategory.LARGE_STRAIGHT, YahtzeeCategory.FOUR_OF_A_KIND),
        listOf(YahtzeeCategory.FOURS),
        listOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.FULL_HOUSE),
        listOf(YahtzeeCategory.FIVES),
        listOf(YahtzeeCategory.THREE_OF_A_KIND),
        listOf(YahtzeeCategory.SIXES),
        listOf(YahtzeeCategory.CHANCE),
      )

    private val SAFE_SCORER_ZERO_SACRIFICE_BANDS: List<List<YahtzeeCategory>> =
      listOf(
        listOf(YahtzeeCategory.YAHTZEE, YahtzeeCategory.LARGE_STRAIGHT),
        listOf(YahtzeeCategory.FOUR_OF_A_KIND),
        listOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS),
        listOf(YahtzeeCategory.THREES),
        listOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.FULL_HOUSE),
        listOf(YahtzeeCategory.FOURS),
        listOf(YahtzeeCategory.FIVES),
        listOf(YahtzeeCategory.THREE_OF_A_KIND),
        listOf(YahtzeeCategory.SIXES),
        listOf(YahtzeeCategory.CHANCE),
      )

    private val YAHTZEE_DREAMER_ZERO_SACRIFICE_BANDS: List<List<YahtzeeCategory>> =
      listOf(
        listOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS),
        listOf(YahtzeeCategory.THREES),
        listOf(YahtzeeCategory.LARGE_STRAIGHT, YahtzeeCategory.FOUR_OF_A_KIND),
        listOf(YahtzeeCategory.FOURS),
        listOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.FULL_HOUSE),
        listOf(YahtzeeCategory.FIVES),
        listOf(YahtzeeCategory.THREE_OF_A_KIND),
        listOf(YahtzeeCategory.YAHTZEE),
        listOf(YahtzeeCategory.SIXES),
        listOf(YahtzeeCategory.CHANCE),
      )

    private val UPPER_HUNTER_ZERO_SACRIFICE_BANDS: List<List<YahtzeeCategory>> =
      listOf(
        listOf(YahtzeeCategory.ONES, YahtzeeCategory.TWOS),
        listOf(YahtzeeCategory.YAHTZEE),
        listOf(YahtzeeCategory.THREES),
        listOf(YahtzeeCategory.LARGE_STRAIGHT, YahtzeeCategory.FOUR_OF_A_KIND),
        listOf(YahtzeeCategory.SMALL_STRAIGHT, YahtzeeCategory.FULL_HOUSE),
        listOf(YahtzeeCategory.THREE_OF_A_KIND),
        listOf(YahtzeeCategory.FOURS),
        listOf(YahtzeeCategory.FIVES),
        listOf(YahtzeeCategory.SIXES),
        listOf(YahtzeeCategory.CHANCE),
      )

    internal fun zeroSacrificeBandsFor(
      personality: BeginnerPersonality,
    ): List<List<YahtzeeCategory>> =
      when (personality) {
        BeginnerPersonality.BALANCED,
        BeginnerPersonality.STRAIGHT_FAN,
        BeginnerPersonality.HIGH_ROLLER -> DEFAULT_ZERO_SACRIFICE_BANDS
        BeginnerPersonality.SAFE_SCORER -> SAFE_SCORER_ZERO_SACRIFICE_BANDS
        BeginnerPersonality.YAHTZEE_DREAMER -> YAHTZEE_DREAMER_ZERO_SACRIFICE_BANDS
        BeginnerPersonality.UPPER_HUNTER -> UPPER_HUNTER_ZERO_SACRIFICE_BANDS
      }

    private val FOUR_STRAIGHT_RUNS: List<IntRange> = listOf(3..6, 2..5, 1..4)
    private val THREE_STRAIGHT_RUNS: List<IntRange> = listOf(3..5, 2..4, 4..6, 1..3)
    private val OPEN_ENDED_THREE_STRAIGHT_RUNS: Set<IntRange> = setOf(3..5, 2..4)

    override fun decide(
      state: YahtzeeGameState,
      random: Random,
    ): BotDecision = DEFAULT_INSTANCE.decide(state, random)
  }
}
