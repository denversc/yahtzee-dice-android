package com.yahtzeedice.app.engine

/** All 13 standard Yahtzee scoring categories in official scorecard order. */
enum class YahtzeeCategory(
  val displayName: String,
  val shortLabel: String,
  val faceValue: Int? = null,
) {
  ONES("Aces", "1s", faceValue = 1),
  TWOS("Twos", "2s", faceValue = 2),
  THREES("Threes", "3s", faceValue = 3),
  FOURS("Fours", "4s", faceValue = 4),
  FIVES("Fives", "5s", faceValue = 5),
  SIXES("Sixes", "6s", faceValue = 6),
  THREE_OF_A_KIND("3 of a Kind", "3x"),
  FOUR_OF_A_KIND("4 of a Kind", "4x"),
  FULL_HOUSE("Full House", "FH"),
  SMALL_STRAIGHT("Sm. Straight", "SS"),
  LARGE_STRAIGHT("Lg. Straight", "LS"),
  YAHTZEE("Yahtzee", "YZ"),
  CHANCE("Chance", "CH");

  val isUpper: Boolean
    get() = faceValue != null

  val isLower: Boolean
    get() = !isUpper

  companion object {
    val upperCategories: List<YahtzeeCategory> = entries.filter { it.isUpper }
    val lowerCategories: List<YahtzeeCategory> = entries.filter { it.isLower }

    fun upperForFace(face: Int): YahtzeeCategory =
      upperCategories.firstOrNull { it.faceValue == face }
        ?: throw IllegalArgumentException("Die face must be in 1..6, got $face")
  }
}
