package com.yahtzeedice.app.ui.bot

import com.yahtzeedice.app.bot.BotIntent
import com.yahtzeedice.app.engine.YahtzeeCategory

/** Curated 20-phrase-per-situation banks backing [CuratedBotIntentFormatter]. */
internal object BotIntentPhrases {
  private val CHASE_YAHTZEE: List<String> =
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

  private val CHASE_LARGE_STRAIGHT: List<String> =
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

  private val CHASE_FULL_HOUSE: List<String> =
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

  private val CHASE_STRAIGHT: List<String> =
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

  private val KEEP_FACE_TEMPLATES: List<String> =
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

  private val KEEP_HIGH_DICE: List<String> =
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

  private val CHASE_CHANCE: List<String> =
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

  private val BOOST_KICKERS: List<String> =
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

  private val REROLL_ALL: List<String> =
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

  private val SCORE_YAHTZEE: List<String> =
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

  private val SCORE_LARGE_STRAIGHT: List<String> =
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

  private val SCORE_FULL_HOUSE: List<String> =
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

  private val SCRATCH_ZERO_TEMPLATES: List<String> =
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

  private val CHASE_UPPER_BONUS_TEMPLATES: List<String> =
    listOf(
      "Chasing the Upper Bonus",
      "Hunting {face} for +35",
      "Eyes on the +35 bonus",
      "Building toward 63",
      "Pushing for the bonus",
      "Stacking {face} for +35",
      "Going for the +35!",
      "Working the Upper Bonus",
      "Need {face} for the bonus",
      "Bonus hunt with {face}",
      "Aiming for that +35",
      "Chasing +35 with {face}",
      "Reaching for 63…",
      "Leaning into {face} (+35)",
      "Keeping the bonus alive",
      "Gunning for the +35!",
      "Feeding the Upper Bonus",
      "Going after 63!",
      "Looking for bonus {face}",
      "Staying on bonus pace",
    )

  private val CLINCH_UPPER_BONUS: List<String> =
    listOf(
      "Upper Bonus locked in!",
      "Clinching the +35!",
      "Boom—Upper Bonus!",
      "Locking in +35 bonus!",
      "That's the Upper Bonus!",
      "Bonus secured—+35!",
      "Hit 63—+35 bonus!",
      "Claiming the Upper Bonus!",
      "Banking the +35!",
      "Nailed the Upper Bonus!",
      "Crossing 63—+35!",
      "Upper Bonus in the bag!",
      "Sealing the +35 bonus!",
      "Got the Upper Bonus!",
      "Sweet—+35 Upper Bonus!",
      "Bonus unlocked—+35!",
      "Putting +35 on the board!",
      "Scoring the Upper Bonus!",
      "Made the 63 mark!",
      "Hello, +35 bonus!",
    )

  private val SMART_DUMP_TEMPLATES: List<String> =
    listOf(
      "Smart dump: {category}",
      "Playing the long game",
      "Saving the good boxes",
      "Parking it in {category}",
      "Smart damage control",
      "Taking the cheap hit",
      "Protecting prime boxes",
      "Tactical play: {category}",
      "Keeping key boxes open",
      "Clean dump in {category}",
      "Cutting losses smartly",
      "Tucking into {category}",
      "Strategic sacrifice",
      "Saving better options",
      "Using {category} as cover",
      "Dodging a worse hit",
      "Protecting the scorecard",
      "Quietly taking {category}",
      "Stashing in {category}",
      "Smart pass on {category}",
    )

  private val COMEBACK_SWING: List<String> =
    listOf(
      "Going for the comeback!",
      "Swinging for the fences!",
      "Time for a bold move",
      "Need a big roll here!",
      "Going all out!",
      "Playing to catch up",
      "No holding back now!",
      "Swinging big!",
      "Reaching for the rally",
      "Time to roll big!",
      "Chasing the next spot",
      "Going for broke!",
      "Making a late push!",
      "Risking it to climb!",
      "Hunting a big score!",
      "Rally time!",
      "Pushing for a comeback",
      "Shooting for the moon!",
      "Gotta swing big here",
      "Trying to close the gap",
    )

  private val PROTECT_LEAD: List<String> =
    listOf(
      "Protecting the lead",
      "Playing it safe here",
      "Locking in sure points",
      "No need to gamble",
      "Keeping the cushion",
      "Banking the safe play",
      "Holding the edge",
      "Smart, safe play",
      "Defending the spot",
      "Taking the sure thing",
      "Staying out of trouble",
      "Playing defense here",
      "Securing the score",
      "No risky moves now",
      "Keeping it steady",
      "Closing it out safely",
      "Guarding the cushion",
      "Taking guaranteed points",
      "Playing it smart",
      "Locking down the spot",
    )

  private val BREAK_FULL_HOUSE_TEMPLATES: List<String> =
    listOf(
      "Breaking Full House!",
      "Passing on 25 for {face}",
      "Bold play—skipping Full House",
      "Risking Full House for more!",
      "Breaking up 25 for {face}!",
      "Turning down Full House",
      "Full House? Aiming higher!",
      "Holding {face} over Full House",
      "Passing up 25 points!",
      "Going bigger than Full House",
      "Pushing {face} past 25!",
      "Ditching the Full House!",
      "Skipping 25 for bigger odds",
      "Keeping {face}—aiming higher",
      "Breaking 25 for upside!",
      "Betting on {face} over 25",
      "Too much upside in {face}!",
      "Walking away from Full House",
      "Chasing more than 25!",
      "Trading Full House for {face}",
    )

  private val SEAL_WIN: List<String> =
    listOf(
      "Sealing the win!",
      "Locking in 1st place!",
      "Game, set, match!",
      "Victory in the bag!",
      "Closing out the win!",
      "That's the game!",
      "Taking 1st place!",
      "Win locked in!",
      "Clinching the win!",
      "Claiming the crown!",
      "Wrapping up the win!",
      "Boom—that's the win!",
      "Putting this one away!",
      "Locking up victory!",
      "Sealing 1st place!",
      "That seals the match!",
      "Taking home the win!",
      "Calling game!",
      "Victory secured!",
      "That's a wrap—victory!",
    )

  private val BREAK_SMALL_STRAIGHT: List<String> =
    listOf(
      "Breaking Small Straight!",
      "Passing on Small Straight!",
      "Skipping 30 for more!",
      "Turning down 30!",
      "Small Straight? Aiming higher!",
      "Bold play—skipping 30",
      "Risking Small Straight!",
      "Ditching Small Straight!",
      "Passing up 30 points!",
      "Going bigger than 30!",
      "Breaking up the 30!",
      "Walking away from 30",
      "Skipping Small Straight!",
      "Breaking 30 for upside!",
      "Chasing more than 30!",
      "Turning down Small Straight",
      "Leaving 30 on the table!",
      "Too much upside to take 30",
      "Looking past 30 points!",
      "No settling for 30!",
    )

  fun forIntent(intent: BotIntent): List<String> =
    when (intent) {
      BotIntent.ChaseYahtzee -> CHASE_YAHTZEE
      BotIntent.ChaseLargeStraight -> CHASE_LARGE_STRAIGHT
      BotIntent.ChaseFullHouse -> CHASE_FULL_HOUSE
      BotIntent.ChaseStraight -> CHASE_STRAIGHT
      is BotIntent.KeepFace -> {
        val faceName = YahtzeeCategory.forFace(intent.face).displayName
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
      is BotIntent.ChaseUpperBonus -> {
        val faceName = YahtzeeCategory.forFace(intent.face).displayName
        CHASE_UPPER_BONUS_TEMPLATES.map { it.replace("{face}", faceName) }
      }
      BotIntent.ClinchUpperBonus -> CLINCH_UPPER_BONUS
      is BotIntent.SmartDump -> {
        val categoryName = intent.category.displayName
        SMART_DUMP_TEMPLATES.map { it.replace("{category}", categoryName) }
      }
      BotIntent.ComebackSwing -> COMEBACK_SWING
      BotIntent.ProtectLead -> PROTECT_LEAD
      is BotIntent.BreakFullHouse -> {
        val faceName = YahtzeeCategory.forFace(intent.face).displayName
        BREAK_FULL_HOUSE_TEMPLATES.map { it.replace("{face}", faceName) }
      }
      BotIntent.SealWin -> SEAL_WIN
      BotIntent.BreakSmallStraight -> BREAK_SMALL_STRAIGHT
    }
}
