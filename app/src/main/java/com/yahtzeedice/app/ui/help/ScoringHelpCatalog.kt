package com.yahtzeedice.app.ui.help

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules

private const val SAVED_UPPER_BONUS_KEY = "UPPER_BONUS"
private const val SAVED_CATEGORY_PREFIX = "CAT:"

sealed interface ScoringHelpTarget {
  data class Category(val category: YahtzeeCategory) : ScoringHelpTarget

  data object UpperBonus : ScoringHelpTarget
}

data class RuleSegment(
  val text: String,
  val emphasized: Boolean = false,
)

data class ScoringExample(
  val dice: List<Int>,
  val highlightIndices: Set<Int>,
  val score: Int,
)

data class ScoringHelpSpec(
  val target: ScoringHelpTarget,
  val title: String,
  val ruleSegments: List<RuleSegment>,
  val example: ScoringExample? = null,
)

internal fun encodeScoringHelpTarget(target: ScoringHelpTarget?): String? =
  when (target) {
    null -> null
    ScoringHelpTarget.UpperBonus -> SAVED_UPPER_BONUS_KEY
    is ScoringHelpTarget.Category -> "$SAVED_CATEGORY_PREFIX${target.category.name}"
  }

internal fun decodeScoringHelpTarget(raw: String?): ScoringHelpTarget? {
  if (raw == null) return null
  if (raw == SAVED_UPPER_BONUS_KEY) return ScoringHelpTarget.UpperBonus
  if (!raw.startsWith(SAVED_CATEGORY_PREFIX)) return null
  val categoryName = raw.removePrefix(SAVED_CATEGORY_PREFIX)
  val category = YahtzeeCategory.entries.firstOrNull { it.name == categoryName } ?: return null
  return ScoringHelpTarget.Category(category)
}

/** Pure-JVM catalog of Yahtzee scoring rules, overview copy, and worked dice examples. */
object ScoringHelpCatalog {
  val overviewSegments: List<RuleSegment> =
    listOf(
      RuleSegment("Roll up to "),
      RuleSegment("${YahtzeeRules.MAX_ROLLS_PER_TURN} times", emphasized = true),
      RuleSegment(" per turn. Tap any die to "),
      RuleSegment("hold", emphasized = true),
      RuleSegment(
        " it between rolls, then tap any open row to record your score. Each row can only be used once—if a row scores ",
      ),
      RuleSegment("0", emphasized = true),
      RuleSegment(", you can still pick it."),
    )

  val upperSpecs: List<ScoringHelpSpec> =
    listOf(
      upperCategorySpec(
        category = YahtzeeCategory.ONES,
        exampleDice = listOf(1, 1, 1, 4, 6),
        highlightIndices = setOf(0, 1, 2),
      ),
      upperCategorySpec(
        category = YahtzeeCategory.TWOS,
        exampleDice = listOf(1, 2, 2, 5, 2),
        highlightIndices = setOf(1, 2, 4),
      ),
      upperCategorySpec(
        category = YahtzeeCategory.THREES,
        exampleDice = listOf(1, 3, 4, 3, 6),
        highlightIndices = setOf(1, 3),
      ),
      upperCategorySpec(
        category = YahtzeeCategory.FOURS,
        exampleDice = listOf(2, 4, 4, 4, 5),
        highlightIndices = setOf(1, 2, 3),
      ),
      upperCategorySpec(
        category = YahtzeeCategory.FIVES,
        exampleDice = listOf(1, 5, 3, 5, 6),
        highlightIndices = setOf(1, 3),
      ),
      upperCategorySpec(
        category = YahtzeeCategory.SIXES,
        exampleDice = listOf(2, 6, 6, 6, 6),
        highlightIndices = setOf(1, 2, 3, 4),
      ),
      ScoringHelpSpec(
        target = ScoringHelpTarget.UpperBonus,
        title = "Upper Bonus (+${YahtzeeRules.UPPER_BONUS_POINTS})",
        ruleSegments =
          listOf(
            RuleSegment("Score "),
            RuleSegment("${YahtzeeRules.UPPER_BONUS_THRESHOLD} or more", emphasized = true),
            RuleSegment(" across Ones–Sixes to earn "),
            RuleSegment("${YahtzeeRules.UPPER_BONUS_POINTS} bonus points", emphasized = true),
            RuleSegment(" (three of each number hits ${YahtzeeRules.UPPER_BONUS_THRESHOLD})."),
          ),
      ),
    )

  val lowerSpecs: List<ScoringHelpSpec> =
    listOf(
      categorySpec(
        category = YahtzeeCategory.THREE_OF_A_KIND,
        ruleSegments =
          listOf(
            RuleSegment("At least 3 matching dice. Scores the total of "),
            RuleSegment("all ${YahtzeeRules.DICE_COUNT} dice", emphasized = true),
            RuleSegment("."),
          ),
        exampleDice = listOf(4, 4, 4, 2, 5),
        highlightIndices = setOf(0, 1, 2),
      ),
      categorySpec(
        category = YahtzeeCategory.FOUR_OF_A_KIND,
        ruleSegments =
          listOf(
            RuleSegment("At least 4 matching dice. Scores the total of "),
            RuleSegment("all ${YahtzeeRules.DICE_COUNT} dice", emphasized = true),
            RuleSegment("."),
          ),
        exampleDice = listOf(5, 5, 5, 5, 2),
        highlightIndices = setOf(0, 1, 2, 3),
      ),
      categorySpec(
        category = YahtzeeCategory.FULL_HOUSE,
        ruleSegments =
          listOf(
            RuleSegment("3 of one number and 2 of another (exact 3 + 2). Worth a fixed "),
            RuleSegment("${YahtzeeRules.FULL_HOUSE_POINTS} points", emphasized = true),
            RuleSegment("."),
          ),
        exampleDice = listOf(2, 2, 2, 5, 5),
        highlightIndices = setOf(0, 1, 2, 3, 4),
      ),
      categorySpec(
        category = YahtzeeCategory.SMALL_STRAIGHT,
        ruleSegments =
          listOf(
            RuleSegment(
              "Any 4 consecutive numbers (1-2-3-4, 2-3-4-5, or 3-4-5-6). Worth a fixed ",
            ),
            RuleSegment("${YahtzeeRules.SMALL_STRAIGHT_POINTS} points", emphasized = true),
            RuleSegment("."),
          ),
        exampleDice = listOf(1, 2, 3, 4, 6),
        highlightIndices = setOf(0, 1, 2, 3),
      ),
      categorySpec(
        category = YahtzeeCategory.LARGE_STRAIGHT,
        ruleSegments =
          listOf(
            RuleSegment("5 consecutive numbers (1-2-3-4-5 or 2-3-4-5-6). Worth a fixed "),
            RuleSegment("${YahtzeeRules.LARGE_STRAIGHT_POINTS} points", emphasized = true),
            RuleSegment("."),
          ),
        exampleDice = listOf(2, 3, 4, 5, 6),
        highlightIndices = setOf(0, 1, 2, 3, 4),
      ),
      categorySpec(
        category = YahtzeeCategory.YAHTZEE,
        ruleSegments =
          listOf(
            RuleSegment(
              "All ${YahtzeeRules.DICE_COUNT} dice match the same number. Worth a fixed ",
            ),
            RuleSegment("${YahtzeeRules.YAHTZEE_POINTS} points", emphasized = true),
            RuleSegment("."),
          ),
        exampleDice = listOf(6, 6, 6, 6, 6),
        highlightIndices = setOf(0, 1, 2, 3, 4),
      ),
      categorySpec(
        category = YahtzeeCategory.CHANCE,
        ruleSegments =
          listOf(
            RuleSegment("Any combination of dice—no requirements. Scores the total of "),
            RuleSegment("all ${YahtzeeRules.DICE_COUNT} dice", emphasized = true),
            RuleSegment("."),
          ),
        exampleDice = listOf(1, 3, 4, 5, 6),
        highlightIndices = setOf(0, 1, 2, 3, 4),
      ),
    )

  private val byTarget: Map<ScoringHelpTarget, ScoringHelpSpec> =
    (upperSpecs + lowerSpecs).associateBy { it.target }

  fun specFor(target: ScoringHelpTarget): ScoringHelpSpec = byTarget.getValue(target)

  private fun upperCategorySpec(
    category: YahtzeeCategory,
    exampleDice: List<Int>,
    highlightIndices: Set<Int>,
  ): ScoringHelpSpec {
    val face = requireNotNull(category.faceValue)
    return categorySpec(
      category = category,
      ruleSegments = listOf(RuleSegment("Add up all your ${face}s.")),
      exampleDice = exampleDice,
      highlightIndices = highlightIndices,
    )
  }

  private fun categorySpec(
    category: YahtzeeCategory,
    ruleSegments: List<RuleSegment>,
    exampleDice: List<Int>,
    highlightIndices: Set<Int>,
  ): ScoringHelpSpec =
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(category),
      title = category.displayName,
      ruleSegments = ruleSegments,
      example =
        ScoringExample(
          dice = exampleDice,
          highlightIndices = highlightIndices,
          score = YahtzeeRules.standardScore(exampleDice, category),
        ),
    )
}
