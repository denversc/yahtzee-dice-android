package com.yahtzeedice.app.bot.expert

import com.yahtzeedice.app.bot.BotHoldMasks
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules

/**
 * Exact 5-dice Yahtzee combinatorics, sparse hold-to-roll transition tables, scoring tables, and
 * scorecard bitmask helpers matching [YahtzeeRules] (13 categories, no +100 Yahtzee bonus or Joker
 * rules).
 *
 * Precomputed array properties are shared read-only lookup tables; callers must not mutate them.
 */
object YahtzeeDiceMath {
  const val DICE_COUNT: Int = YahtzeeRules.DICE_COUNT
  const val FACE_COUNT: Int = 6
  const val DICE_OUTCOME_COUNT: Int = 252
  const val HOLD_MULTISET_COUNT: Int = 462
  const val HOLD_TRANSITION_COUNT: Int = 4368
  const val CATEGORY_COUNT: Int = 13
  const val ALL_OPEN_MASK: Int = (1 shl CATEGORY_COUNT) - 1
  const val MASK_COUNT: Int = 1 shl CATEGORY_COUNT
  const val UPPER_BONUS_CAP: Int = YahtzeeRules.UPPER_BONUS_THRESHOLD
  const val UPPER_BONUS_POINTS: Int = YahtzeeRules.UPPER_BONUS_POINTS
  const val MAX_SCORE_SLOTS: Int = 32

  private const val ORDERED_DICE_COUNT: Int = 7776 // 6^5
  private const val UPPER_MASK_BITS: Int = 0x3F
  private const val UPPER_BONUS_VARIANCE: Float = 280.0f
  private const val REMAINING_VARIANCE_SCALE: Float = 1.45f
  private val FACTORIALS: IntArray = intArrayOf(1, 1, 2, 6, 24, 120)
  private val POWERS_OF_SIX: IntArray = intArrayOf(1, 6, 36, 216, 1296, 7776)
  private val CATEGORY_BASE_VARIANCE: FloatArray =
    floatArrayOf(
      1.5f, // ONES
      5.0f, // TWOS
      11.0f, // THREES
      20.0f, // FOURS
      31.0f, // FIVES
      45.0f, // SIXES
      36.0f, // THREE_OF_A_KIND
      80.0f, // FOUR_OF_A_KIND
      75.0f, // FULL_HOUSE
      85.0f, // SMALL_STRAIGHT
      210.0f, // LARGE_STRAIGHT
      110.0f, // YAHTZEE
      12.0f, // CHANCE
    )

  /** All 252 sorted 5-dice multisets (`d0 <= d1 <= d2 <= d3 <= d4`, each in `1..6`). */
  val diceOutcomes: Array<IntArray>

  /**
   * All 462 sorted `k`-dice held multisets (`k in 0..5`), ordered by size then lexicographically.
   */
  val holdMultisets: Array<IntArray>

  /** CSR row offsets into [holdTransDice] and [holdTransProbs] (length `463`). */
  val holdTransOffsets: IntArray

  /** CSR column indices (reachable dice outcome index in `0 until 252`, length `4368`). */
  val holdTransDice: IntArray

  /** CSR transition probabilities matching [holdTransDice] (length `4368`). */
  val holdTransProbs: FloatArray

  /** Flattened score table (`252 * 13`): `scoreTable[diceIndex * 13 + categoryOrdinal]`. */
  val scoreTable: IntArray

  /**
   * Flattened slot table (`252 * 13`): `diceOutcomeScoreSlot[diceIndex * 13 + categoryOrdinal]`
   * maps to the index in [categoryAchievableScores] whose value equals [score].
   */
  val diceOutcomeScoreSlot: IntArray

  /** Precomputed number of open categories for each `openMask in 0..8191`. */
  val openCountTable: IntArray

  /** Precomputed number of open upper categories (`0..5`) for each `openMask in 0..8191`. */
  val openUpperCountTable: IntArray

  /** Precomputed `sum_{f open} 5 * f` for each `openMask in 0..8191`. */
  val maxRemainingUpperTable: IntArray

  /** Precomputed `sum_{f closed} 3 * f` for each `openMask in 0..8191`. */
  val closedUpperParTable: IntArray

  /**
   * Precomputed sum of maximum achievable category scores across all open categories in `openMask`
   * (excluding the +35 upper bonus). Use [maxRemainingTotal] to include +35 when reachable from a
   * given `cappedUpper`.
   */
  val maxRemainingTotalTable: IntArray

  /**
   * Precomputed sum of per-category base score variances across all open categories in `openMask`.
   * Use [remainingScoreVariance] to include upper-bonus variance and full-game scaling.
   */
  val openCategoryVarianceTable: FloatArray

  private val orderedDiceToIndex: IntArray
  private val holdMultisetKeys: IntArray
  private val nonFullHoldsTable: Array<IntArray>
  private val achievableScoresByCategory: Array<IntArray>

  init {
    // 1. Enumerate all 462 sorted k-dice multisets for k = 0..5.
    val holdsBySize = Array(DICE_COUNT + 1) { mutableListOf<IntArray>() }
    val buffer = IntArray(DICE_COUNT)
    for (k in 0..DICE_COUNT) {
      generateMultisets(k = k, pos = 0, minFace = 1, buffer = buffer, out = holdsBySize[k])
    }

    val allHolds = ArrayList<IntArray>(HOLD_MULTISET_COUNT)
    for (k in 0..DICE_COUNT) {
      allHolds.addAll(holdsBySize[k])
    }
    check(allHolds.size == HOLD_MULTISET_COUNT) {
      "Expected $HOLD_MULTISET_COUNT hold multisets, got ${allHolds.size}"
    }
    holdMultisets = allHolds.toTypedArray()

    val outcomes = holdsBySize[DICE_COUNT]
    check(outcomes.size == DICE_OUTCOME_COUNT) {
      "Expected $DICE_OUTCOME_COUNT dice outcomes, got ${outcomes.size}"
    }
    diceOutcomes = outcomes.toTypedArray()

    // 2. Build compact base-6 lookup table for all 7,776 ordered 5-dice tuples.
    val sortedKeyToDiceIndex = HashMap<Int, Int>(DICE_OUTCOME_COUNT * 2)
    for (d in 0 until DICE_OUTCOME_COUNT) {
      val o = diceOutcomes[d]
      sortedKeyToDiceIndex[orderedKey(o[0], o[1], o[2], o[3], o[4])] = d
    }

    orderedDiceToIndex = IntArray(ORDERED_DICE_COUNT)
    val sortScratch = IntArray(DICE_COUNT)
    for (d0 in 1..FACE_COUNT) {
      for (d1 in 1..FACE_COUNT) {
        for (d2 in 1..FACE_COUNT) {
          for (d3 in 1..FACE_COUNT) {
            for (d4 in 1..FACE_COUNT) {
              sortScratch[0] = d0
              sortScratch[1] = d1
              sortScratch[2] = d2
              sortScratch[3] = d3
              sortScratch[4] = d4
              sortScratch.sort()
              val sortedKey =
                orderedKey(
                  sortScratch[0],
                  sortScratch[1],
                  sortScratch[2],
                  sortScratch[3],
                  sortScratch[4],
                )
              orderedDiceToIndex[orderedKey(d0, d1, d2, d3, d4)] =
                sortedKeyToDiceIndex.getValue(sortedKey)
            }
          }
        }
      }
    }

    // 3. Build exact CSR transition table from every held multiset to reachable 5-dice outcomes.
    holdTransOffsets = IntArray(HOLD_MULTISET_COUNT + 1)
    holdTransDice = IntArray(HOLD_TRANSITION_COUNT)
    holdTransProbs = FloatArray(HOLD_TRANSITION_COUNT)

    val merged = IntArray(DICE_COUNT)
    val rolledCounts = IntArray(FACE_COUNT + 1)
    val rowEntries = ArrayList<Pair<Int, Float>>(DICE_OUTCOME_COUNT)
    var cursor = 0

    for (h in 0 until HOLD_MULTISET_COUNT) {
      holdTransOffsets[h] = cursor
      val held = holdMultisets[h]
      val k = held.size
      val rerollCount = DICE_COUNT - k
      val denom = POWERS_OF_SIX[rerollCount].toDouble()
      val rFact = FACTORIALS[rerollCount]
      val rolledMultisets = holdsBySize[rerollCount]

      rowEntries.clear()
      for (rIdx in rolledMultisets.indices) {
        val rolled = rolledMultisets[rIdx]
        rolledCounts.fill(0)
        for (i in 0 until k) {
          merged[i] = held[i]
        }
        for (i in 0 until rerollCount) {
          val face = rolled[i]
          merged[k + i] = face
          rolledCounts[face] += 1
        }
        var multinomialDenom = 1
        for (face in 1..FACE_COUNT) {
          multinomialDenom *= FACTORIALS[rolledCounts[face]]
        }
        val ways = rFact / multinomialDenom
        val prob = (ways.toDouble() / denom).toFloat()
        val outcomeIndex =
          orderedDiceToIndex[orderedKey(merged[0], merged[1], merged[2], merged[3], merged[4])]
        rowEntries.add(outcomeIndex to prob)
      }

      rowEntries.sortBy { it.first }
      for (i in rowEntries.indices) {
        holdTransDice[cursor] = rowEntries[i].first
        holdTransProbs[cursor] = rowEntries[i].second
        cursor += 1
      }
    }
    holdTransOffsets[HOLD_MULTISET_COUNT] = cursor
    check(cursor == HOLD_TRANSITION_COUNT) {
      "Expected $HOLD_TRANSITION_COUNT transitions, got $cursor"
    }

    // 4. Precompute sorted base-7 keys for holdToIndex and unique non-full held sub-multisets
    //    (size < 5) for every dice outcome.
    holdMultisetKeys = IntArray(HOLD_MULTISET_COUNT)
    for (h in 0 until HOLD_MULTISET_COUNT) {
      val key = multisetKey(holdMultisets[h])
      check(h == 0 || key > holdMultisetKeys[h - 1]) {
        "Expected strictly increasing hold multiset keys at index $h"
      }
      holdMultisetKeys[h] = key
    }

    nonFullHoldsTable =
      Array(DICE_OUTCOME_COUNT) { diceIndex ->
        val dice = diceOutcomes[diceIndex]
        val faceCounts = IntArray(FACE_COUNT + 1)
        for (i in 0 until DICE_COUNT) {
          faceCounts[dice[i]] += 1
        }
        val holds = ArrayList<Int>(31)
        collectNonFullSubMultisets(
          face = 1,
          faceCounts = faceCounts,
          chosen = IntArray(DICE_COUNT),
          chosenSize = 0,
          out = holds,
        )
        holds.sort()
        holds.toIntArray()
      }

    // 5. Precompute scoreTable, categoryAchievableScores, and diceOutcomeScoreSlot.
    scoreTable = IntArray(DICE_OUTCOME_COUNT * CATEGORY_COUNT)
    val categories = YahtzeeCategory.entries
    for (d in 0 until DICE_OUTCOME_COUNT) {
      val diceList = diceOutcomes[d].asList()
      val base = d * CATEGORY_COUNT
      for (c in 0 until CATEGORY_COUNT) {
        scoreTable[base + c] = YahtzeeRules.standardScore(diceList, categories[c])
      }
    }

    achievableScoresByCategory =
      Array(CATEGORY_COUNT) { c ->
        val distinct = sortedSetOf<Int>()
        for (d in 0 until DICE_OUTCOME_COUNT) {
          distinct.add(scoreTable[d * CATEGORY_COUNT + c])
        }
        val arr = distinct.toIntArray()
        check(arr.size <= MAX_SCORE_SLOTS) {
          "Category $c has ${arr.size} distinct scores, exceeding MAX_SCORE_SLOTS ($MAX_SCORE_SLOTS)"
        }
        arr
      }

    diceOutcomeScoreSlot = IntArray(DICE_OUTCOME_COUNT * CATEGORY_COUNT)
    for (c in 0 until CATEGORY_COUNT) {
      val scores = achievableScoresByCategory[c]
      for (d in 0 until DICE_OUTCOME_COUNT) {
        val pts = scoreTable[d * CATEGORY_COUNT + c]
        val slot = scores.binarySearch(pts)
        check(slot >= 0) { "Score $pts missing from achievable scores for category $c" }
        diceOutcomeScoreSlot[d * CATEGORY_COUNT + c] = slot
      }
    }

    // 6. Precompute 8,192-entry scorecard bitmask lookup tables.
    openCountTable = IntArray(MASK_COUNT)
    openUpperCountTable = IntArray(MASK_COUNT)
    maxRemainingUpperTable = IntArray(MASK_COUNT)
    closedUpperParTable = IntArray(MASK_COUNT)
    maxRemainingTotalTable = IntArray(MASK_COUNT)
    openCategoryVarianceTable = FloatArray(MASK_COUNT)

    val maxCategoryScore = IntArray(CATEGORY_COUNT) { c -> achievableScoresByCategory[c].last() }

    for (mask in 0 until MASK_COUNT) {
      openCountTable[mask] = Integer.bitCount(mask)
      openUpperCountTable[mask] = Integer.bitCount(mask and UPPER_MASK_BITS)

      var maxRemUpper = 0
      var closedPar = 0
      for (face in 1..FACE_COUNT) {
        val bit = 1 shl (face - 1)
        if ((mask and bit) != 0) {
          maxRemUpper += DICE_COUNT * face
        } else {
          closedPar += 3 * face
        }
      }
      maxRemainingUpperTable[mask] = maxRemUpper
      closedUpperParTable[mask] = closedPar

      var maxTotal = 0
      var openVariance = 0f
      for (c in 0 until CATEGORY_COUNT) {
        if ((mask and (1 shl c)) != 0) {
          maxTotal += maxCategoryScore[c]
          openVariance += CATEGORY_BASE_VARIANCE[c]
        }
      }
      maxRemainingTotalTable[mask] = maxTotal
      openCategoryVarianceTable[mask] = openVariance
    }
  }

  /** Standard score for sorted outcome [diceIndex] in category [categoryOrdinal]. */
  fun score(diceIndex: Int, categoryOrdinal: Int): Int =
    scoreTable[diceIndex * CATEGORY_COUNT + categoryOrdinal]

  /** Achievable score slot index for sorted outcome [diceIndex] in category [categoryOrdinal]. */
  fun scoreSlot(diceIndex: Int, categoryOrdinal: Int): Int =
    diceOutcomeScoreSlot[diceIndex * CATEGORY_COUNT + categoryOrdinal]

  /** All distinct achievable scores for [categoryOrdinal] across all 252 outcomes, ascending. */
  fun categoryAchievableScores(categoryOrdinal: Int): IntArray {
    require(categoryOrdinal in 0 until CATEGORY_COUNT) {
      "Category ordinal must be in 0 until $CATEGORY_COUNT, got $categoryOrdinal"
    }
    return achievableScoresByCategory[categoryOrdinal]
  }

  /**
   * O(1) lookup mapping any 5 dice (in any order, each in `1..6`) to its canonical index `0..251`.
   */
  fun diceToIndex(d0: Int, d1: Int, d2: Int, d3: Int, d4: Int): Int {
    require(
      d0 in 1..FACE_COUNT &&
        d1 in 1..FACE_COUNT &&
        d2 in 1..FACE_COUNT &&
        d3 in 1..FACE_COUNT &&
        d4 in 1..FACE_COUNT,
    ) {
      "All die faces must be in 1..$FACE_COUNT, got [$d0, $d1, $d2, $d3, $d4]"
    }
    return orderedDiceToIndex[orderedKey(d0, d1, d2, d3, d4)]
  }

  /** O(1) lookup mapping a 5-element dice list to its canonical outcome index in `0 until 252`. */
  fun diceToIndex(dice: List<Int>): Int {
    require(dice.size == DICE_COUNT) { "Expected $DICE_COUNT dice, got ${dice.size}" }
    return diceToIndex(dice[0], dice[1], dice[2], dice[3], dice[4])
  }

  /**
   * Maps any `0..5` held die faces (in any order, each in `1..6`) to its canonical index in
   * [holdMultisets] (`0 until 462`), with zero heap allocations.
   */
  fun holdToIndex(heldDice: List<Int>): Int {
    val size = heldDice.size
    require(size in 0..DICE_COUNT) {
      "Expected 0..$DICE_COUNT held dice, got $size"
    }
    var c1 = 0
    var c2 = 0
    var c3 = 0
    var c4 = 0
    var c5 = 0
    var c6 = 0
    for (i in 0 until size) {
      when (val face = heldDice[i]) {
        1 -> c1 += 1
        2 -> c2 += 1
        3 -> c3 += 1
        4 -> c4 += 1
        5 -> c5 += 1
        6 -> c6 += 1
        else -> throw IllegalArgumentException("Die face must be in 1..$FACE_COUNT, got $face")
      }
    }
    return holdCountsToIndex(size, c1, c2, c3, c4, c5, c6)
  }

  /**
   * Maps the held subset of [dice] selected by [held] to its canonical index in [holdMultisets] (`0
   * until 462`), with zero heap allocations.
   */
  fun holdToIndex(dice: List<Int>, held: List<Boolean>): Int {
    require(dice.size == DICE_COUNT) { "Expected $DICE_COUNT dice, got ${dice.size}" }
    require(held.size == DICE_COUNT) { "Expected $DICE_COUNT hold flags, got ${held.size}" }
    var size = 0
    var c1 = 0
    var c2 = 0
    var c3 = 0
    var c4 = 0
    var c5 = 0
    var c6 = 0
    for (i in 0 until DICE_COUNT) {
      val face = dice[i]
      require(face in 1..FACE_COUNT) { "Die face must be in 1..$FACE_COUNT, got $face" }
      if (!held[i]) continue
      size += 1
      when (face) {
        1 -> c1 += 1
        2 -> c2 += 1
        3 -> c3 += 1
        4 -> c4 += 1
        5 -> c5 += 1
        6 -> c6 += 1
      }
    }
    return holdCountsToIndex(size, c1, c2, c3, c4, c5, c6)
  }

  /**
   * Returns all unique held multiset indices `h` with `holdMultisets[h].size < 5` reachable as
   * sub-multisets of `diceOutcomes[diceIndex]`.
   */
  fun nonFullHoldsForDice(diceIndex: Int): IntArray {
    require(diceIndex in 0 until DICE_OUTCOME_COUNT) {
      "Dice index must be in 0 until $DICE_OUTCOME_COUNT, got $diceIndex"
    }
    return nonFullHoldsTable[diceIndex]
  }

  /**
   * Resolves canonical held multiset [holdIndex] against [dice] and [currentHeld] using
   * [BotHoldMasks.stickyHoldMask], guaranteeing sticky preservation of already-held dice and `any {
   * !it }` whenever `holdMultisets[holdIndex].size < 5`.
   */
  fun resolveStickyHoldMask(
    dice: List<Int>,
    currentHeld: List<Boolean>,
    holdIndex: Int,
  ): List<Boolean> {
    require(dice.size == DICE_COUNT) { "Expected $DICE_COUNT dice, got ${dice.size}" }
    require(currentHeld.size == DICE_COUNT) {
      "Expected $DICE_COUNT hold flags, got ${currentHeld.size}"
    }
    require(holdIndex in 0 until HOLD_MULTISET_COUNT) {
      "Hold index must be in 0 until $HOLD_MULTISET_COUNT, got $holdIndex"
    }

    val availableCounts = IntArray(FACE_COUNT + 1)
    for (i in 0 until DICE_COUNT) {
      val face = dice[i]
      require(face in 1..FACE_COUNT) { "Die face must be in 1..$FACE_COUNT, got $face" }
      availableCounts[face] += 1
    }

    val targetMultiset = holdMultisets[holdIndex]
    if (targetMultiset.isEmpty()) {
      return BotHoldMasks.stickyHoldMask(dice, currentHeld, emptyMap())
    }

    val desiredCounts = LinkedHashMap<Int, Int>(targetMultiset.size * 2)
    for (i in targetMultiset.indices) {
      val face = targetMultiset[i]
      val nextCount = (desiredCounts[face] ?: 0) + 1
      require(nextCount <= availableCounts[face]) {
        "Hold multiset $holdIndex requires $nextCount of face $face, but dice $dice only has ${availableCounts[face]}"
      }
      desiredCounts[face] = nextCount
    }
    return BotHoldMasks.stickyHoldMask(dice, currentHeld, desiredCounts)
  }

  /** Bitmask where bit `category.ordinal` is `1` iff [scorecard] still has that category open. */
  fun openMaskOf(scorecard: PlayerScorecard): Int {
    var mask = 0
    val categories = YahtzeeCategory.entries
    for (c in 0 until CATEGORY_COUNT) {
      if (scorecard.isOpen(categories[c])) {
        mask = mask or (1 shl c)
      }
    }
    return mask
  }

  /** Upper subtotal of [scorecard], capped at [UPPER_BONUS_CAP] (`63`). */
  fun cappedUpperOf(scorecard: PlayerScorecard): Int =
    scorecard.upperSubtotal.coerceAtMost(UPPER_BONUS_CAP)

  /** True iff [categoryOrdinal] corresponds to an upper-section category (`ONES`..`SIXES`). */
  fun isUpperCategory(categoryOrdinal: Int): Boolean = categoryOrdinal in 0 until FACE_COUNT

  /** Updated capped upper subtotal after scoring [points] in [categoryOrdinal]. */
  fun nextUpper(cappedUpper: Int, categoryOrdinal: Int, points: Int): Int {
    require(cappedUpper in 0..UPPER_BONUS_CAP) {
      "cappedUpper must be in 0..$UPPER_BONUS_CAP, got $cappedUpper"
    }
    require(categoryOrdinal in 0 until CATEGORY_COUNT) {
      "Category ordinal must be in 0 until $CATEGORY_COUNT, got $categoryOrdinal"
    }
    require(points >= 0) { "Points must be non-negative, got $points" }
    return if (isUpperCategory(categoryOrdinal)) {
      (cappedUpper + points).coerceAtMost(UPPER_BONUS_CAP)
    } else {
      cappedUpper
    }
  }

  /** Immediate +35 upper bonus earned by scoring [points] in [categoryOrdinal], or `0`. */
  fun upperBonusDelta(cappedUpper: Int, categoryOrdinal: Int, points: Int): Int =
    if (
      isUpperCategory(categoryOrdinal) &&
        cappedUpper < UPPER_BONUS_CAP &&
        cappedUpper + points >= UPPER_BONUS_CAP
    ) {
      UPPER_BONUS_POINTS
    } else {
      0
    }

  /**
   * Exact upper bound of additional points still possible from ([openMask], [cappedUpper]),
   * including the +35 upper bonus if it has not yet been clinched and remains reachable.
   */
  fun maxRemainingTotal(openMask: Int, cappedUpper: Int): Int {
    require(openMask in 0..ALL_OPEN_MASK) {
      "openMask must be in 0..$ALL_OPEN_MASK, got $openMask"
    }
    require(cappedUpper in 0..UPPER_BONUS_CAP) {
      "cappedUpper must be in 0..$UPPER_BONUS_CAP, got $cappedUpper"
    }
    val bonus =
      if (
        cappedUpper < UPPER_BONUS_CAP &&
          cappedUpper + maxRemainingUpperTable[openMask] >= UPPER_BONUS_CAP
      ) {
        UPPER_BONUS_POINTS
      } else {
        0
      }
    return maxRemainingTotalTable[openMask] + bonus
  }

  /**
   * Approximate remaining-score variance from ([openMask], [cappedUpper]), returning exact `0.0f`
   * when `openMask == 0`.
   *
   * Adds upper-bonus variance when the +35 upper bonus is still unclinched and reachable, scaled to
   * match full-game Yahtzee score spread (~38-pt start-of-game standard deviation) while decaying
   * smoothly to `0.0f` at game end.
   */
  fun remainingScoreVariance(openMask: Int, cappedUpper: Int): Float {
    require(openMask in 0..ALL_OPEN_MASK) {
      "openMask must be in 0..$ALL_OPEN_MASK, got $openMask"
    }
    require(cappedUpper in 0..UPPER_BONUS_CAP) {
      "cappedUpper must be in 0..$UPPER_BONUS_CAP, got $cappedUpper"
    }
    if (openMask == 0) return 0.0f
    val bonusVar =
      if (
        cappedUpper < UPPER_BONUS_CAP &&
          cappedUpper + maxRemainingUpperTable[openMask] >= UPPER_BONUS_CAP
      ) {
        UPPER_BONUS_VARIANCE
      } else {
        0.0f
      }
    return (openCategoryVarianceTable[openMask] + bonusVar) * REMAINING_VARIANCE_SCALE
  }

  private fun generateMultisets(
    k: Int,
    pos: Int,
    minFace: Int,
    buffer: IntArray,
    out: MutableList<IntArray>,
  ) {
    if (pos == k) {
      out.add(buffer.copyOf(k))
      return
    }
    for (face in minFace..FACE_COUNT) {
      buffer[pos] = face
      generateMultisets(k = k, pos = pos + 1, minFace = face, buffer = buffer, out = out)
    }
  }

  private fun collectNonFullSubMultisets(
    face: Int,
    faceCounts: IntArray,
    chosen: IntArray,
    chosenSize: Int,
    out: MutableList<Int>,
  ) {
    if (face > FACE_COUNT) {
      if (chosenSize < DICE_COUNT) {
        val idx = holdMultisetKeys.binarySearch(multisetKey(chosen, chosenSize))
        check(idx >= 0) { "Missing hold multiset index for size $chosenSize" }
        out.add(idx)
      }
      return
    }
    val maxCount = faceCounts[face]
    for (count in 0..maxCount) {
      for (i in 0 until count) {
        chosen[chosenSize + i] = face
      }
      collectNonFullSubMultisets(
        face = face + 1,
        faceCounts = faceCounts,
        chosen = chosen,
        chosenSize = chosenSize + count,
        out = out,
      )
    }
  }

  private fun holdCountsToIndex(
    size: Int,
    c1: Int,
    c2: Int,
    c3: Int,
    c4: Int,
    c5: Int,
    c6: Int,
  ): Int {
    var key = size
    repeat(c1) { key = key * 7 + 1 }
    repeat(c2) { key = key * 7 + 2 }
    repeat(c3) { key = key * 7 + 3 }
    repeat(c4) { key = key * 7 + 4 }
    repeat(c5) { key = key * 7 + 5 }
    repeat(c6) { key = key * 7 + 6 }
    val idx = holdMultisetKeys.binarySearch(key)
    check(idx >= 0) { "Missing hold multiset index for key=$key (size=$size)" }
    return idx
  }

  private fun orderedKey(d0: Int, d1: Int, d2: Int, d3: Int, d4: Int): Int =
    ((((d0 - 1) * FACE_COUNT + (d1 - 1)) * FACE_COUNT + (d2 - 1)) * FACE_COUNT + (d3 - 1)) *
      FACE_COUNT + (d4 - 1)

  private fun multisetKey(values: IntArray, size: Int = values.size): Int {
    // Base-7 encoding uniquely identifies every sorted multiset of length 0..5 with faces 1..6.
    var key = size
    for (i in 0 until size) {
      key = key * 7 + values[i]
    }
    return key
  }
}
