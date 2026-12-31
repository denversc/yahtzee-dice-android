package com.yahtzeedice.app.ui.help

import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Test

class ScoringHelpCatalogTest {

  @Test
  fun catalogCoversEveryCategoryAndUpperBonusExactlyOnce() {
    val allSpecs = ScoringHelpCatalog.upperSpecs + ScoringHelpCatalog.lowerSpecs
    allSpecs.size shouldBe YahtzeeCategory.entries.size + 1

    val targets = allSpecs.map { it.target }
    targets.toSet().size shouldBe targets.size

    ScoringHelpCatalog.upperSpecs.map { it.target } shouldBe
      YahtzeeCategory.upperCategories.map { ScoringHelpTarget.Category(it) } +
        ScoringHelpTarget.UpperBonus

    ScoringHelpCatalog.lowerSpecs.map { it.target } shouldBe
      YahtzeeCategory.lowerCategories.map { ScoringHelpTarget.Category(it) }
  }

  @Test
  fun everyCategoryExampleIsValidAndMatchesStandardScore() {
    val allSpecs = ScoringHelpCatalog.upperSpecs + ScoringHelpCatalog.lowerSpecs
    for (spec in allSpecs) {
      spec.ruleSegments.isNotEmpty() shouldBe true
      spec.ruleSegments.joinToString("") { it.text }.isNotBlank() shouldBe true

      when (val target = spec.target) {
        is ScoringHelpTarget.Category -> {
          spec.title shouldBe target.category.displayName
          val example = spec.example
          example shouldNotBe null
          val validExample = requireNotNull(example)
          validExample.dice.size shouldBe YahtzeeRules.DICE_COUNT
          validExample.dice.all { it in 1..6 } shouldBe true
          validExample.highlightIndices.isNotEmpty() shouldBe true
          validExample.highlightIndices.all { it in 0 until YahtzeeRules.DICE_COUNT } shouldBe true
          validExample.score shouldBe YahtzeeRules.standardScore(validExample.dice, target.category)
          (validExample.score > 0) shouldBe true
        }
        ScoringHelpTarget.UpperBonus -> {
          spec.title shouldBe "Upper Bonus (+${YahtzeeRules.UPPER_BONUS_POINTS})"
          spec.example shouldBe null
        }
      }
    }
  }

  @Test
  fun specForResolvesEveryCategoryAndUpperBonus() {
    for (category in YahtzeeCategory.entries) {
      val target = ScoringHelpTarget.Category(category)
      ScoringHelpCatalog.specFor(target).target shouldBe target
    }

    ScoringHelpCatalog.specFor(ScoringHelpTarget.UpperBonus).target shouldBe
      ScoringHelpTarget.UpperBonus
  }

  @Test
  fun overviewSegmentsDescribeMaxRollsPerTurn() {
    ScoringHelpCatalog.overviewSegments.isNotEmpty() shouldBe true
    val overviewText = ScoringHelpCatalog.overviewSegments.joinToString("") { it.text }
    overviewText.contains("${YahtzeeRules.MAX_ROLLS_PER_TURN} times") shouldBe true
  }

  @Test
  fun scoringHelpTargetCodecRoundTripsUpperBonusAndAllCategories() {
    val encodedBonus = encodeScoringHelpTarget(ScoringHelpTarget.UpperBonus)
    encodedBonus shouldBe "UPPER_BONUS"
    decodeScoringHelpTarget(encodedBonus) shouldBe ScoringHelpTarget.UpperBonus

    for (category in YahtzeeCategory.entries) {
      val target = ScoringHelpTarget.Category(category)
      val encoded = encodeScoringHelpTarget(target)
      encoded shouldBe "CAT:${category.name}"
      decodeScoringHelpTarget(encoded) shouldBe target
    }
  }

  @Test
  fun scoringHelpTargetCodecReturnsNullForInvalidInputs() {
    encodeScoringHelpTarget(null).shouldBeNull()
    decodeScoringHelpTarget(null).shouldBeNull()
    decodeScoringHelpTarget("UNKNOWN").shouldBeNull()
    decodeScoringHelpTarget("CAT:NO_SUCH_CATEGORY").shouldBeNull()
  }
}
