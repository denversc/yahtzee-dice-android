package com.yahtzeedice.app.engine

import io.kotest.matchers.shouldBe
import org.junit.Assert.assertSame
import org.junit.Test

class SetupPlayersTest {

  @Test
  fun defaultNameFormatsHumanAndBotNames() {
    SetupPlayers.defaultName(PlayerType.Human, 1) shouldBe "Player 1"
    SetupPlayers.defaultName(PlayerType.Human, 4) shouldBe "Player 4"
    SetupPlayers.defaultName(PlayerType.Bot(BotIntelligence.MONKEY), 1) shouldBe "Bot 1"
    SetupPlayers.defaultName(PlayerType.Bot(BotIntelligence.EXPERT), 3) shouldBe "Bot 3"
    SetupPlayers.DEFAULT_PLAYERS shouldBe listOf(SetupPlayer("Player 1", PlayerType.Human))
  }

  @Test
  fun canAddAndCanRemoveRespectEmptyAndMaxPlayerBounds() {
    val empty = emptyList<SetupPlayer>()
    SetupPlayers.canAdd(empty) shouldBe true
    SetupPlayers.canRemove(empty) shouldBe false

    val single = SetupPlayers.DEFAULT_PLAYERS
    SetupPlayers.canAdd(single) shouldBe true
    SetupPlayers.canRemove(single) shouldBe true

    val mid =
      listOf(
        SetupPlayer("Player 1"),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
        SetupPlayer("Player 2"),
      )
    SetupPlayers.canAdd(mid) shouldBe true
    SetupPlayers.canRemove(mid) shouldBe true

    val max = List(YahtzeeRules.MAX_PLAYERS) { SetupPlayer("Player ${it + 1}") }
    SetupPlayers.canAdd(max) shouldBe false
    SetupPlayers.canRemove(max) shouldBe true
  }

  @Test
  fun updateNameUpdatesHumansIgnoresBotsAndClampsToMaxLength() {
    val players =
      listOf(
        SetupPlayer("Player 1", PlayerType.Human),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.EXPERT)),
        SetupPlayer("Player 2", PlayerType.Human),
      )
    assertSame(players, SetupPlayers.updateName(players, 1, "Robo "))

    SetupPlayers.updateName(players, 2, "Alice ") shouldBe
      listOf(
        SetupPlayer("Player 1", PlayerType.Human),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.EXPERT)),
        SetupPlayer("Alice ", PlayerType.Human),
      )

    val oversized = "a".repeat(SetupPlayers.MAX_PLAYER_NAME_LENGTH + 25)
    val clamped = SetupPlayers.updateName(players, 0, oversized)
    clamped[0].name.length shouldBe SetupPlayers.MAX_PLAYER_NAME_LENGTH
    clamped[0].name shouldBe "a".repeat(SetupPlayers.MAX_PLAYER_NAME_LENGTH)
    clamped[1] shouldBe players[1]
  }

  @Test
  fun updateNameWithOutOfBoundsOrUnchangedValueReturnsSameInstance() {
    val players = listOf(SetupPlayer("Player 1"), SetupPlayer("Player 2"))
    assertSame(players, SetupPlayers.updateName(players, -1, "Alice"))
    assertSame(players, SetupPlayers.updateName(players, 2, "Alice"))
    assertSame(players, SetupPlayers.updateName(players, 0, "Player 1"))
  }

  @Test
  fun addHumanPicksSmallestUnusedDefaultNameAndAvoidsDuplicates() {
    val three = listOf(SetupPlayer("Player 1"), SetupPlayer("Player 2"), SetupPlayer("Player 3"))
    val afterRemovingMiddle = SetupPlayers.removePlayer(three, 1)
    afterRemovingMiddle.map { it.name } shouldBe listOf("Player 1", "Player 3")

    val afterAddingBack = SetupPlayers.addHuman(afterRemovingMiddle)
    afterAddingBack shouldBe
      listOf(
        SetupPlayer("Player 1", PlayerType.Human, colorIndex = 0),
        SetupPlayer("Player 3", PlayerType.Human, colorIndex = 0),
        SetupPlayer("Player 2", PlayerType.Human, colorIndex = 1),
      )

    val afterAddingFourth = SetupPlayers.addHuman(afterAddingBack)
    afterAddingFourth.map { it.name } shouldBe
      listOf("Player 1", "Player 3", "Player 2", "Player 4")

    val withWhitespace = listOf(SetupPlayer("  Player 1  "), SetupPlayer("Player 2"))
    SetupPlayers.addHuman(withWhitespace).map { it.name } shouldBe
      listOf("  Player 1  ", "Player 2", "Player 3")

    val customNames = listOf(SetupPlayer("Alice"), SetupPlayer("Bob"))
    SetupPlayers.addHuman(customNames).map { it.name } shouldBe listOf("Alice", "Bob", "Player 1")
  }

  @Test
  fun addBotPicksSmallestUnusedBotNameAndDefaultsToMonkey() {
    val start = SetupPlayers.DEFAULT_PLAYERS
    val withBot1 = SetupPlayers.addBot(start)
    withBot1 shouldBe
      listOf(
        SetupPlayer("Player 1", PlayerType.Human, colorIndex = 0),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY), colorIndex = 1),
      )

    val withBot2 = SetupPlayers.addBot(withBot1, BotIntelligence.INTERMEDIATE)
    withBot2 shouldBe
      listOf(
        SetupPlayer("Player 1", PlayerType.Human, colorIndex = 0),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY), colorIndex = 1),
        SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.INTERMEDIATE), colorIndex = 2),
      )

    val afterRemovingBot1 = SetupPlayers.removePlayer(withBot2, 1)
    val readded = SetupPlayers.addBot(afterRemovingBot1)
    readded.last() shouldBe
      SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY), colorIndex = 1)
  }

  @Test
  fun updateColorNormalizesWrapsAndAllowsDuplicates() {
    val players =
      listOf(
        SetupPlayer("Alice", PlayerType.Human, colorIndex = 0),
        SetupPlayer("Bob", PlayerType.Human, colorIndex = 1),
      )
    SetupPlayers.updateColor(players, 1, 0).map { it.colorIndex } shouldBe listOf(0, 0)
    SetupPlayers.updateColor(players, 0, 7).map { it.colorIndex } shouldBe listOf(1, 1)
    SetupPlayers.updateColor(players, 0, -1).map { it.colorIndex } shouldBe listOf(5, 1)
    assertSame(players, SetupPlayers.updateColor(players, 0, 0))
    assertSame(players, SetupPlayers.updateColor(players, 9, 2))
  }

  @Test
  fun movePlayerReordersAndIgnoresInvalidOrNoOpIndices() {
    val players =
      listOf(
        SetupPlayer("Alice", PlayerType.Human, colorIndex = 0),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY), colorIndex = 1),
        SetupPlayer("Bob", PlayerType.Human, colorIndex = 2),
      )

    SetupPlayers.movePlayer(players, 0, 2).map { it.name } shouldBe listOf("Bot 1", "Bob", "Alice")
    SetupPlayers.movePlayer(players, 2, 0).map { it.name } shouldBe listOf("Bob", "Alice", "Bot 1")
    assertSame(players, SetupPlayers.movePlayer(players, 1, 1))
    assertSame(players, SetupPlayers.movePlayer(players, -1, 1))
    assertSame(players, SetupPlayers.movePlayer(players, 0, 3))
  }

  @Test
  fun unanimousBotIntelligenceReturnsSharedTierOrNull() {
    SetupPlayers.unanimousBotIntelligence(emptyList()) shouldBe null
    SetupPlayers.unanimousBotIntelligence(listOf(SetupPlayer("Alice"))) shouldBe null
    SetupPlayers.unanimousBotIntelligence(
      listOf(
        SetupPlayer("Alice"),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.EXPERT)),
      ),
    ) shouldBe BotIntelligence.EXPERT
    SetupPlayers.unanimousBotIntelligence(
      listOf(
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
        SetupPlayer("Alice"),
        SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.BEGINNER)),
      ),
    ) shouldBe BotIntelligence.BEGINNER
    SetupPlayers.unanimousBotIntelligence(
      listOf(
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
        SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.EXPERT)),
      ),
    ) shouldBe null
  }

  @Test
  fun addHumanAndAddBotAtMaxPlayersReturnSameInstance() {
    val max = List(YahtzeeRules.MAX_PLAYERS) { SetupPlayer("Player ${it + 1}") }
    assertSame(max, SetupPlayers.addHuman(max))
    assertSame(max, SetupPlayers.addBot(max))
  }

  @Test
  fun updateTypeAutoSwapsDefaultNamesPreservesCustomNamesAndKeepsNameAcrossTiers() {
    val players =
      listOf(
        SetupPlayer("Player 1", PlayerType.Human),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
        SetupPlayer("Alice", PlayerType.Human),
        SetupPlayer("Hal", PlayerType.Bot(BotIntelligence.BEGINNER)),
        SetupPlayer("   ", PlayerType.Human),
      )

    // Untouched default "Player 1" -> Bot auto-swaps to smallest unused "Bot 2".
    val p0AsBot = SetupPlayers.updateType(players, 0, PlayerType.Bot(BotIntelligence.MONKEY))
    p0AsBot[0] shouldBe SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.MONKEY))

    // Untouched default "Bot 1" -> Human auto-swaps to smallest unused "Player 2".
    val p1AsHuman = SetupPlayers.updateType(players, 1, PlayerType.Human)
    p1AsHuman[1] shouldBe SetupPlayer("Player 2", PlayerType.Human)

    // Custom human name "Alice" -> Bot preserves "Alice".
    val p2AsBot = SetupPlayers.updateType(players, 2, PlayerType.Bot(BotIntelligence.EXPERT))
    p2AsBot[2] shouldBe SetupPlayer("Alice", PlayerType.Bot(BotIntelligence.EXPERT))

    // Custom bot name "Hal" -> Human preserves "Hal".
    val p3AsHuman = SetupPlayers.updateType(players, 3, PlayerType.Human)
    p3AsHuman[3] shouldBe SetupPlayer("Hal", PlayerType.Human)

    // Changing bot tier preserves both default ("Bot 1") and custom ("Hal") names.
    val tierChangedDefault =
      SetupPlayers.updateType(players, 1, PlayerType.Bot(BotIntelligence.EXPERT))
    tierChangedDefault[1] shouldBe SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.EXPERT))

    val tierChangedCustom =
      SetupPlayers.updateType(players, 3, PlayerType.Bot(BotIntelligence.INTERMEDIATE))
    tierChangedCustom[3] shouldBe SetupPlayer("Hal", PlayerType.Bot(BotIntelligence.INTERMEDIATE))

    // Blank name switched Human -> Bot auto-fills smallest unused "Bot 2".
    val blankAsBot = SetupPlayers.updateType(players, 4, PlayerType.Bot(BotIntelligence.MONKEY))
    blankAsBot[4] shouldBe SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.MONKEY))

    // No-op & out-of-bounds return exact instance.
    assertSame(players, SetupPlayers.updateType(players, -1, PlayerType.Human))
    assertSame(players, SetupPlayers.updateType(players, 99, PlayerType.Human))
    assertSame(players, SetupPlayers.updateType(players, 0, PlayerType.Human))
    assertSame(players, SetupPlayers.updateType(players, 1, PlayerType.Bot(BotIntelligence.MONKEY)))
  }

  @Test
  fun removePlayerAllowsDeletingLastPlayerAndRespectsIndexBounds() {
    val empty = emptyList<SetupPlayer>()
    assertSame(empty, SetupPlayers.removePlayer(empty, 0))

    val single = listOf(SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)))
    SetupPlayers.removePlayer(single, 0) shouldBe emptyList()
    assertSame(single, SetupPlayers.removePlayer(single, -1))
    assertSame(single, SetupPlayers.removePlayer(single, 1))

    val pair =
      listOf(SetupPlayer("Alice"), SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)))
    assertSame(pair, SetupPlayers.removePlayer(pair, -1))
    assertSame(pair, SetupPlayers.removePlayer(pair, 2))
    SetupPlayers.removePlayer(pair, 0) shouldBe
      listOf(SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)))
    SetupPlayers.removePlayer(pair, 1) shouldBe listOf(SetupPlayer("Alice"))
  }
}
