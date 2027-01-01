package com.yahtzeedice.trainer

import com.yahtzeedice.app.bot.BotDecision
import com.yahtzeedice.app.bot.BotStrategies
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlin.random.Random
import org.junit.Test

class MainTest {

  @Test
  fun parseCommandRecognizesTrainAndEval() {
    parseCommand(arrayOf("train")) shouldBe COMMAND_TRAIN
    parseCommand(arrayOf("TRAIN", "--seed", "42")) shouldBe COMMAND_TRAIN
    parseCommand(arrayOf("  train  ")) shouldBe COMMAND_TRAIN

    parseCommand(arrayOf("eval")) shouldBe COMMAND_EVAL
    parseCommand(arrayOf("Eval", "--games", "1000")) shouldBe COMMAND_EVAL
  }

  @Test
  fun parseCommandFallsBackToUsage() {
    parseCommand(emptyArray()) shouldBe COMMAND_USAGE
    parseCommand(arrayOf("--help")) shouldBe COMMAND_USAGE
    parseCommand(arrayOf("-h")) shouldBe COMMAND_USAGE
    parseCommand(arrayOf("unknown")) shouldBe COMMAND_USAGE

    val usage = usageText()
    usage shouldContain COMMAND_TRAIN
    usage shouldContain COMMAND_EVAL
  }

  @Test
  fun engineAndBotClassesAreReachableFromTrainer() {
    val start =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer(
            name = "Advanced",
            type = PlayerType.Bot(BotIntelligence.ADVANCED),
          ),
        ),
      )
    val rolled = YahtzeeRules.roll(start) { 6 }

    YahtzeeRules.standardScore(rolled.dice, YahtzeeCategory.YAHTZEE) shouldBe
      YahtzeeRules.YAHTZEE_POINTS

    val strategy = BotStrategies.resolve(BotIntelligence.ADVANCED)
    val decision = strategy.decide(rolled, Random(2026))
    (decision is BotDecision.Score && decision.category == YahtzeeCategory.YAHTZEE).shouldBeTrue()
  }
}
