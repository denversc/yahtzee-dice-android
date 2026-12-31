package com.yahtzeedice.app.engine

/** All 13 standard Yahtzee scoring categories in official scorecard order. */
enum class YahtzeeCategory(
  val displayName: String,
  val faceValue: Int? = null,
) {
  ONES("Ones", faceValue = 1),
  TWOS("Twos", faceValue = 2),
  THREES("Threes", faceValue = 3),
  FOURS("Fours", faceValue = 4),
  FIVES("Fives", faceValue = 5),
  SIXES("Sixes", faceValue = 6),
  THREE_OF_A_KIND("Three of a Kind"),
  FOUR_OF_A_KIND("Four of a Kind"),
  FULL_HOUSE("Full House"),
  SMALL_STRAIGHT("Small Straight"),
  LARGE_STRAIGHT("Large Straight"),
  YAHTZEE("Yahtzee"),
  CHANCE("Chance");

  val isUpper: Boolean
    get() = faceValue != null

  companion object {
    val upperCategories: List<YahtzeeCategory> = entries.filter { it.isUpper }
    val lowerCategories: List<YahtzeeCategory> = entries.filter { !it.isUpper }

    /** Returns the upper-section category corresponding to die [face] (`1..6`). */
    fun forFace(face: Int): YahtzeeCategory {
      require(face in 1..6) { "Die face must be in 1..6, got $face" }
      return upperCategories[face - 1]
    }
  }
}
