package com.yahtzeedice.app.bot

/**
 * Sticky hold-mask construction helpers shared by `:bot` strategies.
 *
 * When multiple dice share a desired face, already-held indices are preserved left-to-right before
 * selecting unheld indices left-to-right, avoiding pointless hold/unhold churn across rolls.
 */
internal object BotHoldMasks {
  /**
   * Returns a hold mask selecting up to `desiredFaceCounts[face]` dice of each requested face,
   * preferring indices already held in [held] left-to-right, then unheld indices left-to-right.
   */
  fun stickyHoldMask(
    dice: List<Int>,
    held: List<Boolean>,
    desiredFaceCounts: Map<Int, Int>,
  ): List<Boolean> {
    require(dice.size == held.size) {
      "Expected held size (${held.size}) to match dice size (${dice.size})"
    }
    if (desiredFaceCounts.isEmpty()) return List(dice.size) { false }

    val remaining = IntArray(7)
    for ((face, count) in desiredFaceCounts) {
      require(face in 1..6) { "Die face must be in 1..6, got $face" }
      require(count >= 0) { "Desired count must be non-negative, got $count for face $face" }
      remaining[face] = count
    }

    val mask = MutableList(dice.size) { false }
    for (index in dice.indices) {
      val face = dice[index]
      if (held[index] && remaining[face] > 0) {
        mask[index] = true
        remaining[face] -= 1
      }
    }
    for (index in dice.indices) {
      val face = dice[index]
      if (!mask[index] && remaining[face] > 0) {
        mask[index] = true
        remaining[face] -= 1
      }
    }
    return mask
  }

  /** Selects one die per distinct face in [faces], preferring already-held dice left-to-right. */
  fun stickyHoldFaces(
    dice: List<Int>,
    held: List<Boolean>,
    faces: Iterable<Int>,
  ): List<Boolean> = stickyHoldMask(dice, held, faces.associateWith { 1 })

  /** Selects up to [count] dice matching [face], preferring already-held dice left-to-right. */
  fun stickyHoldFace(
    dice: List<Int>,
    held: List<Boolean>,
    face: Int,
    count: Int = dice.size,
  ): List<Boolean> = stickyHoldMask(dice, held, mapOf(face to count))
}
