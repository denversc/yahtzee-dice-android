package com.yahtzeedice.app.ui.dice

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.shouldBe
import org.junit.Test

class DiceTrayLabelsTest {

  @Test
  fun diceTrayHeaderModelShowsRollToStartForSoloHumanBeforeFirstRoll() {
    val solo = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))

    diceTrayHeaderModel(solo.copy(rollCount = 0)) shouldBe DiceTrayHeaderModel.RollToStart
  }

  @Test
  fun diceTrayHeaderModelShowsHumanTurnForMultiplayerHumanBeforeFirstRoll() {
    val multi = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice"), SetupPlayer("Bob")))

    diceTrayHeaderModel(multi.copy(rollCount = 0)) shouldBe DiceTrayHeaderModel.HumanTurn("Alice")
  }

  @Test
  fun diceTrayHeaderModelShowsBotTurnBeforeFirstRollInSoloAndMultiplayer() {
    val soloBot =
      YahtzeeRules.startNewGame(
        listOf(SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY))),
      )
    val mixedMulti =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Alice", PlayerType.Human),
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.EXPERT)),
        ),
      )

    diceTrayHeaderModel(soloBot.copy(rollCount = 0)) shouldBe
      DiceTrayHeaderModel.BotTurn("Monkey 1")
    diceTrayHeaderModel(mixedMulti.copy(currentPlayerIndex = 1, rollCount = 0)) shouldBe
      DiceTrayHeaderModel.BotTurn("Expert 1")
  }

  @Test
  fun diceTrayHeaderModelShowsClampedRollProgressAfterFirstRoll() {
    val solo = YahtzeeRules.startNewGame(listOf(SetupPlayer("Alice")))

    diceTrayHeaderModel(solo.copy(rollCount = 1)) shouldBe DiceTrayHeaderModel.RollProgress(1, 3)
    diceTrayHeaderModel(solo.copy(rollCount = 2)) shouldBe DiceTrayHeaderModel.RollProgress(2, 3)
    diceTrayHeaderModel(solo.copy(rollCount = 3)) shouldBe DiceTrayHeaderModel.RollProgress(3, 3)
    diceTrayHeaderModel(solo.copy(rollCount = 5)) shouldBe DiceTrayHeaderModel.RollProgress(3, 3)
  }

  @Test
  fun dieAccessibilityModelDistinguishesUnrolledShowingAndHeldDice() {
    dieAccessibilityModel(index = 0, face = 1, isHeld = false, isRolled = false) shouldBe
      DieAccessibilityModel.Unrolled(dieNumber = 1)
    dieAccessibilityModel(index = 2, face = 5, isHeld = false) shouldBe
      DieAccessibilityModel.Showing(dieNumber = 3, face = 5, isHeld = false)
    dieAccessibilityModel(index = 4, face = 6, isHeld = true) shouldBe
      DieAccessibilityModel.Showing(dieNumber = 5, face = 6, isHeld = true)
  }
}
