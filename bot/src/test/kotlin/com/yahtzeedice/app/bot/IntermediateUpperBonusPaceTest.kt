package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.YahtzeeCategory
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import org.junit.Test

class IntermediateUpperBonusPaceTest {

  @Test
  fun freshScorecardStartsAtZeroParWithFullReachability() {
    val pace = UpperBonusPace.analyze(PlayerScorecard("Bot 1"))

    pace.currentUpperSubtotal shouldBe 0
    pace.pointsNeeded shouldBe 63
    pace.isClinched.shouldBeFalse()
    pace.openUpperCategories shouldBe YahtzeeCategory.upperCategories.toSet()
    pace.maxRemainingUpperPoints shouldBe 105
    // 3x par across 1..6 (63) + 1 extra die on top two open faces (6 + 5) = 74.
    pace.realisticRemainingUpperPoints shouldBe 74
    pace.isMathematicallyReachable.shouldBeTrue()
    pace.isRealisticallyReachable.shouldBeTrue()
    pace.parDelta shouldBe 0
  }

  @Test
  fun tracksPositiveAndNegativeParDeltaAndIgnoresLowerSectionScores() {
    val aheadCard =
      PlayerScorecard(
        name = "Bot 1",
        scores =
          mapOf(
            YahtzeeCategory.SIXES to 24, // +6 vs par 18
            YahtzeeCategory.FIVES to 10, // -5 vs par 15
            YahtzeeCategory.ONES to 4, // +1 vs par 3
            YahtzeeCategory.YAHTZEE to 50, // lower section: ignored
            YahtzeeCategory.CHANCE to 25, // lower section: ignored
          ),
      )

    val aheadPace = UpperBonusPace.analyze(aheadCard)
    aheadPace.currentUpperSubtotal shouldBe 38
    aheadPace.pointsNeeded shouldBe 25
    aheadPace.parDelta shouldBe 2
    aheadPace.openUpperCategories shouldBe
      setOf(YahtzeeCategory.TWOS, YahtzeeCategory.THREES, YahtzeeCategory.FOURS)
    aheadPace.maxRemainingUpperPoints shouldBe 45
    // 3x(2+3+4) = 27 + top 2 open faces (4 + 3) = 34.
    aheadPace.realisticRemainingUpperPoints shouldBe 34
    aheadPace.isMathematicallyReachable.shouldBeTrue()
    aheadPace.isRealisticallyReachable.shouldBeTrue()

    val behindCard =
      PlayerScorecard(
        name = "Bot 1",
        scores =
          mapOf(
            YahtzeeCategory.SIXES to 12, // -6 vs par 18
            YahtzeeCategory.ONES to 0, // -3 vs par 3
          ),
      )
    val behindPace = UpperBonusPace.analyze(behindCard)
    behindPace.currentUpperSubtotal shouldBe 12
    behindPace.pointsNeeded shouldBe 51
    behindPace.parDelta shouldBe -9
  }

  @Test
  fun distinguishesMathematicallyReachableFromRealisticallyReachable() {
    // Only Sixes left, need 30 (five sixes = Yahtzee): mathematically possible, not realistic.
    val needsFiveSixes =
      PlayerScorecard(
        name = "Bot 1",
        scores =
          mapOf(
            YahtzeeCategory.ONES to 2,
            YahtzeeCategory.TWOS to 4,
            YahtzeeCategory.THREES to 6,
            YahtzeeCategory.FOURS to 8,
            YahtzeeCategory.FIVES to 13,
          ),
      )
    val fiveSixesPace = UpperBonusPace.analyze(needsFiveSixes)
    fiveSixesPace.currentUpperSubtotal shouldBe 33
    fiveSixesPace.pointsNeeded shouldBe 30
    fiveSixesPace.maxRemainingUpperPoints shouldBe 30
    fiveSixesPace.realisticRemainingUpperPoints shouldBe 24
    fiveSixesPace.isMathematicallyReachable.shouldBeTrue()
    fiveSixesPace.isRealisticallyReachable.shouldBeFalse()

    // Only Sixes left, need 24 (four sixes): both mathematically and realistically reachable.
    val needsFourSixes =
      needsFiveSixes.copy(scores = needsFiveSixes.scores + (YahtzeeCategory.FIVES to 19))
    val fourSixesPace = UpperBonusPace.analyze(needsFourSixes)
    fourSixesPace.pointsNeeded shouldBe 24
    fourSixesPace.isMathematicallyReachable.shouldBeTrue()
    fourSixesPace.isRealisticallyReachable.shouldBeTrue()

    // Scratched Sixes = 0 early with Ones..Fives open: max 75 >= 63, realistic 54 < 63.
    val scratchedSixes = PlayerScorecard(name = "Bot 1", scores = mapOf(YahtzeeCategory.SIXES to 0))
    val scratchedSixesPace = UpperBonusPace.analyze(scratchedSixes)
    scratchedSixesPace.maxRemainingUpperPoints shouldBe 75
    scratchedSixesPace.realisticRemainingUpperPoints shouldBe 54
    scratchedSixesPace.isMathematicallyReachable.shouldBeTrue()
    scratchedSixesPace.isRealisticallyReachable.shouldBeFalse()

    // Scratched Ones = 0 and Twos = 0 with Threes..Sixes open: realistic 54 + 6 + 5 = 65 >= 63.
    val scratchedLowBoxes =
      PlayerScorecard(
        name = "Bot 1",
        scores = mapOf(YahtzeeCategory.ONES to 0, YahtzeeCategory.TWOS to 0),
      )
    val scratchedLowPace = UpperBonusPace.analyze(scratchedLowBoxes)
    scratchedLowPace.realisticRemainingUpperPoints shouldBe 65
    scratchedLowPace.isRealisticallyReachable.shouldBeTrue()
  }

  @Test
  fun unreachableBonusHasBothReachabilityFlagsFalse() {
    // Only Sixes left, need 31 (> 30 max).
    val impossibleWithSixesOpen =
      PlayerScorecard(
        name = "Bot 1",
        scores =
          mapOf(
            YahtzeeCategory.ONES to 1,
            YahtzeeCategory.TWOS to 4,
            YahtzeeCategory.THREES to 6,
            YahtzeeCategory.FOURS to 8,
            YahtzeeCategory.FIVES to 13,
          ),
      )
    val impossiblePace = UpperBonusPace.analyze(impossibleWithSixesOpen)
    impossiblePace.pointsNeeded shouldBe 31
    impossiblePace.isClinched.shouldBeFalse()
    impossiblePace.isMathematicallyReachable.shouldBeFalse()
    impossiblePace.isRealisticallyReachable.shouldBeFalse()

    // All 6 upper boxes filled totaling 62.
    val upperFullMissed =
      PlayerScorecard(
        name = "Bot 1",
        scores =
          mapOf(
            YahtzeeCategory.ONES to 2,
            YahtzeeCategory.TWOS to 6,
            YahtzeeCategory.THREES to 9,
            YahtzeeCategory.FOURS to 12,
            YahtzeeCategory.FIVES to 15,
            YahtzeeCategory.SIXES to 18,
          ),
      )
    val missedPace = UpperBonusPace.analyze(upperFullMissed)
    missedPace.currentUpperSubtotal shouldBe 62
    missedPace.pointsNeeded shouldBe 1
    missedPace.openUpperCategories shouldBe emptySet()
    missedPace.maxRemainingUpperPoints shouldBe 0
    missedPace.realisticRemainingUpperPoints shouldBe 0
    missedPace.isClinched.shouldBeFalse()
    missedPace.isMathematicallyReachable.shouldBeFalse()
    missedPace.isRealisticallyReachable.shouldBeFalse()
    missedPace.parDelta shouldBe -1
  }

  @Test
  fun clinchedBonusSetsReachabilityFlagsFalseAndWouldClinchFalse() {
    val exactClinch =
      PlayerScorecard(
        name = "Bot 1",
        scores =
          mapOf(
            YahtzeeCategory.FOURS to 16,
            YahtzeeCategory.FIVES to 20,
            YahtzeeCategory.SIXES to 24,
            YahtzeeCategory.THREES to 3,
          ),
      )
    val pace = UpperBonusPace.analyze(exactClinch)

    pace.currentUpperSubtotal shouldBe 63
    pace.pointsNeeded shouldBe 0
    pace.isClinched.shouldBeTrue()
    pace.isMathematicallyReachable.shouldBeFalse()
    pace.isRealisticallyReachable.shouldBeFalse()
    pace.parDelta shouldBe 9 // (16-12)+(20-15)+(24-18)+(3-9) = 4+5+6-6 = +9
    pace.wouldClinch(YahtzeeCategory.TWOS, 6).shouldBeFalse()
    pace.wouldClinch(YahtzeeCategory.ONES, 5).shouldBeFalse()
  }

  @Test
  fun wouldClinchChecksOpenUpperCategoriesAndExactThreshold() {
    val card =
      PlayerScorecard(
        name = "Bot 1",
        scores =
          mapOf(
            YahtzeeCategory.ONES to 3,
            YahtzeeCategory.TWOS to 6,
            YahtzeeCategory.THREES to 9,
            YahtzeeCategory.FOURS to 12,
            YahtzeeCategory.FIVES to 15,
          ),
      )
    val pace = UpperBonusPace.analyze(card)

    pace.currentUpperSubtotal shouldBe 45
    pace.wouldClinch(YahtzeeCategory.SIXES, 18).shouldBeTrue() // 45 + 18 == 63
    pace.wouldClinch(YahtzeeCategory.SIXES, 24).shouldBeTrue() // 45 + 24 == 69
    pace.wouldClinch(YahtzeeCategory.SIXES, 12).shouldBeFalse() // 45 + 12 == 57
    pace.wouldClinch(YahtzeeCategory.CHANCE, 25).shouldBeFalse() // Lower category
    pace.wouldClinch(YahtzeeCategory.FIVES, 20).shouldBeFalse() // Already closed
  }
}
