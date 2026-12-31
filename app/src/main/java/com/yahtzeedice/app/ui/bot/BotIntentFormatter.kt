package com.yahtzeedice.app.ui.bot

import com.yahtzeedice.app.bot.BotIntent
import kotlin.random.Random

/** Formats a typed [BotIntent] into a short user-facing status phrase for the bot status card. */
interface BotIntentFormatter {
  fun format(
    intent: BotIntent,
    previousText: String? = null,
    random: Random = Random.Default,
  ): String
}

/**
 * Curated 20-phrase-per-situation formatter mixing concise and playful tabletop lines without
 * immediate back-to-back repeats.
 */
object CuratedBotIntentFormatter : BotIntentFormatter {
  internal val CHASE_YAHTZEE: List<String> =
    listOf(
      "Chasing Yahtzee",
      "Going for Yahtzee!",
      "One die from Yahtzee",
      "Eyes on Yahtzee",
      "Going for 50!",
      "One more to match!",
      "Hunting that Yahtzee",
      "Come on, Yahtzee!",
      "Reaching for Yahtzee",
      "All in for Yahtzee",
      "So close to Yahtzee…",
      "Five of a kind?",
      "Aiming for 50",
      "Just one more!",
      "Yahtzee watch…",
      "Shooting for Yahtzee",
      "Pushing for Yahtzee",
      "Fingers crossed for 50",
      "On Yahtzee alert",
      "Going for the big 50!",
    )

  internal val CHASE_LARGE_STRAIGHT: List<String> =
    listOf(
      "Chasing Large Straight",
      "Going for Large Straight",
      "One off Large Straight",
      "Eyes on 40",
      "Hunting Large Straight",
      "Trying for the big run",
      "Pushing for 40!",
      "One die from 40",
      "Going for the full run",
      "Aiming for Large Straight",
      "So close to 40…",
      "Looking for that last link",
      "Stretching for 40",
      "Shooting for Large Straight",
      "Come on, Large Straight!",
      "Going all the way",
      "Trying to complete the run",
      "Almost a Large Straight",
      "Reaching for 40",
      "Going for five in a row",
    )

  internal val CHASE_FULL_HOUSE: List<String> =
    listOf(
      "Chasing Full House",
      "Going for Full House",
      "Hoping for Full House…",
      "Eyes on Full House",
      "Building a Full House",
      "Hunting Full House",
      "Aiming for 25",
      "Trying for Full House",
      "Reaching for Full House",
      "Going for the house",
      "Pushing for Full House",
      "Looking for a Full House",
      "Come on, Full House!",
      "Shooting for Full House",
      "Almost a Full House…",
      "Fishing for Full House",
      "Setting up Full House",
      "Wanting that Full House",
      "Going for 25!",
      "Full House watch…",
    )

  internal val CHASE_STRAIGHT: List<String> =
    listOf(
      "Chasing a Straight",
      "Going for a Straight",
      "Building a run",
      "Looking for a Straight",
      "Working on a run",
      "Hoping for a Straight…",
      "Starting a Straight",
      "Hunting a Straight",
      "Chasing the run",
      "Aiming for a Straight",
      "Trying for a run",
      "Fishing for a Straight",
      "Straight in progress",
      "Keeping the run alive",
      "Going for consecutive dice",
      "Feeling a Straight",
      "Trying to line them up",
      "Building a Straight",
      "Pushing for a Straight",
      "Going on a run",
    )

  internal val KEEP_FACE_TEMPLATES: List<String> =
    listOf(
      "Keeping {face}",
      "Sticking with {face}",
      "Going with {face}",
      "Rolling with {face}",
      "Hoping for more {face}",
      "Looking for {face}",
      "Building on {face}",
      "Stacking {face}",
      "Hunting more {face}",
      "Betting on {face}",
      "Chasing more {face}",
      "Hanging onto {face}",
      "Leaning into {face}",
      "Banking on {face}",
      "Wanting more {face}",
      "Staying with {face}",
      "Riding the {face}",
      "Fishing for {face}",
      "Collecting {face}",
      "Focusing on {face}",
    )

  internal val KEEP_HIGH_DICE: List<String> =
    listOf(
      "Keeping high dice",
      "Saving the high ones",
      "Keeping the big numbers",
      "Holding the high dice",
      "Stacking high dice",
      "Holding the heavy hitters",
      "Aiming for a high total",
      "Keeping the top dice",
      "Saving the 5s and 6s",
      "Pushing the total up",
      "Keeping the high rollers",
      "Banking on high dice",
      "Chasing a big total",
      "Hanging onto high dice",
      "Looking for bigger dice",
      "Going for raw points",
      "Keeping the top numbers",
      "Sticking with high dice",
      "Going heavy on the dice",
      "Holding onto the big dice",
    )

  internal val CHASE_CHANCE: List<String> =
    listOf(
      "Going for Chance",
      "Maximizing Chance",
      "Playing it safe for Chance",
      "Building a big Chance",
      "Loading up Chance",
      "Padding the Chance score",
      "Stacking points for Chance",
      "Chasing a big Chance",
      "Aiming high for Chance",
      "Saving high dice for Chance",
      "Banking points in Chance",
      "Pushing Chance higher",
      "Filling up Chance",
      "Going big on Chance",
      "Setting up Chance",
      "Boosting the Chance total",
      "Hunting a strong Chance",
      "Hoping for a big Chance",
      "Squeezing more into Chance",
      "Rolling for a high Chance",
    )

  internal val BOOST_KICKERS: List<String> =
    listOf(
      "Rolling for higher kickers",
      "Trying for a bigger total",
      "Upgrading the kickers",
      "Looking for higher dice",
      "Pushing the score higher",
      "Fishing for 5s and 6s",
      "Going for extra points",
      "Trying to boost the sum",
      "Hunting bigger kickers",
      "Seeking a higher total",
      "Chasing a few more points",
      "Reaching for bigger dice",
      "Trying to sweeten the pot",
      "Rolling for bonus points",
      "Aiming for a bigger sum",
      "Squeezing out more points",
      "Going for stronger kickers",
      "Looking to pad the total",
      "Hoping for high kickers",
      "Trying to top it off",
    )

  internal val REROLL_ALL: List<String> =
    listOf(
      "Rerolling all dice",
      "Fresh roll!",
      "Starting over",
      "Clean slate",
      "Trying again",
      "Tossing them all back",
      "Back to the cup!",
      "Full reroll",
      "Rolling all five",
      "Let's try that again",
      "Shaking it up",
      "Resetting the tray",
      "None of those—rerolling",
      "Taking a fresh shot",
      "Starting from scratch",
      "Mulligan time",
      "Giving it another go",
      "Throwing them all in",
      "Wiping the slate clean",
      "Hoping for better luck",
    )

  internal val SCORE_YAHTZEE: List<String> =
    listOf(
      "Scoring Yahtzee!",
      "Yahtzee!",
      "Nailed the Yahtzee!",
      "Locking in Yahtzee!",
      "Boom—Yahtzee!",
      "Taking the 50!",
      "Five of a kind!",
      "Yahtzee in the bag!",
      "Jackpot—Yahtzee!",
      "Claiming Yahtzee!",
      "What a roll—Yahtzee!",
      "That's a Yahtzee!",
      "Banking 50 points!",
      "Got the Yahtzee!",
      "Ring the bell—Yahtzee!",
      "Putting 50 on the board!",
      "Hit the Yahtzee!",
      "Sealing the Yahtzee!",
      "Five matching—Yahtzee!",
      "Scoring the big 50!",
    )

  internal val SCORE_LARGE_STRAIGHT: List<String> =
    listOf(
      "Scoring Large Straight",
      "Large Straight!",
      "Locking in Large Straight",
      "Nailed Large Straight!",
      "Taking the 40!",
      "Five in a row!",
      "Banking Large Straight",
      "Claiming 40 points!",
      "Large Straight in the bag",
      "Got the Large Straight!",
      "Sweet—Large Straight!",
      "Putting 40 on the board",
      "Hit the Large Straight!",
      "Sealing Large Straight",
      "Clean run—40 points!",
      "All five in a row!",
      "Big run—Large Straight!",
      "Scoring 40!",
      "Completed Large Straight!",
      "That's a Large Straight!",
    )

  internal val SCORE_FULL_HOUSE: List<String> =
    listOf(
      "Scoring Full House",
      "Full House!",
      "Locking in Full House",
      "Taking the Full House",
      "Banking 25 points",
      "Full House in the bag",
      "Got a Full House!",
      "Claiming Full House",
      "Nice—Full House!",
      "Putting 25 on the board",
      "Sealing the Full House",
      "Hit the Full House!",
      "Keeping that Full House",
      "That's a Full House!",
      "Scoring 25!",
      "Packing the house!",
      "Solid Full House",
      "Grabbing Full House",
      "Built a Full House!",
      "Checking off Full House",
    )

  internal val SCRATCH_ZERO_TEMPLATES: List<String> =
    listOf(
      "Scratching {category}",
      "Taking a 0 on {category}",
      "Zeroing {category}",
      "Crossing off {category}",
      "Sacrificing {category}",
      "Ouch—scratching {category}",
      "Letting {category} go",
      "Taking the hit on {category}",
      "Tough luck—zeroing {category}",
      "Giving up {category}",
      "Writing off {category}",
      "No luck—scratching {category}",
      "Dumping {category}",
      "Biting the bullet on {category}",
      "Passing on {category}",
      "Eating a 0 on {category}",
      "Kissing {category} goodbye",
      "Taking the zero on {category}",
      "Chalking a 0 in {category}",
      "Oh well—scratching {category}",
    )

  override fun format(
    intent: BotIntent,
    previousText: String?,
    random: Random,
  ): String {
    val candidates = phrasesFor(intent)
    val nonRepeating =
      if (previousText != null && candidates.size > 1) {
        candidates.filter { it != previousText }
      } else {
        candidates
      }
    return nonRepeating[random.nextInt(nonRepeating.size)]
  }

  internal fun phrasesFor(intent: BotIntent): List<String> =
    when (intent) {
      BotIntent.ChaseYahtzee -> CHASE_YAHTZEE
      BotIntent.ChaseLargeStraight -> CHASE_LARGE_STRAIGHT
      BotIntent.ChaseFullHouse -> CHASE_FULL_HOUSE
      BotIntent.ChaseStraight -> CHASE_STRAIGHT
      is BotIntent.KeepFace -> {
        val faceName = faceDisplayName(intent.face)
        KEEP_FACE_TEMPLATES.map { it.replace("{face}", faceName) }
      }
      BotIntent.KeepHighDice -> KEEP_HIGH_DICE
      BotIntent.ChaseChance -> CHASE_CHANCE
      BotIntent.BoostKickers -> BOOST_KICKERS
      BotIntent.RerollAll -> REROLL_ALL
      BotIntent.ScoreYahtzee -> SCORE_YAHTZEE
      BotIntent.ScoreLargeStraight -> SCORE_LARGE_STRAIGHT
      BotIntent.ScoreFullHouse -> SCORE_FULL_HOUSE
      is BotIntent.ScratchZero -> {
        val categoryName = intent.category.displayName
        SCRATCH_ZERO_TEMPLATES.map { it.replace("{category}", categoryName) }
      }
    }

  private fun faceDisplayName(face: Int): String =
    when (face) {
      1 -> "Ones"
      2 -> "Twos"
      3 -> "Threes"
      4 -> "Fours"
      5 -> "Fives"
      6 -> "Sixes"
      else -> throw IllegalArgumentException("Die face must be in 1..6, got $face")
    }
}
