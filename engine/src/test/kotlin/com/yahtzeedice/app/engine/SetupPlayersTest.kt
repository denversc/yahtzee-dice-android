package com.yahtzeedice.app.engine

import io.kotest.matchers.shouldBe
import org.junit.Assert.assertSame
import org.junit.Test

class SetupPlayersTest {

  @Test
  fun canAddAndCanRemoveRespectMinAndMaxPlayerBounds() {
    val single = listOf("Player 1")
    SetupPlayers.canAdd(single) shouldBe true
    SetupPlayers.canRemove(single) shouldBe false

    val mid = listOf("Player 1", "Player 2", "Player 3")
    SetupPlayers.canAdd(mid) shouldBe true
    SetupPlayers.canRemove(mid) shouldBe true

    val max = List(YahtzeeRules.MAX_PLAYERS) { "Player ${it + 1}" }
    SetupPlayers.canAdd(max) shouldBe false
    SetupPlayers.canRemove(max) shouldBe true
  }

  @Test
  fun updateNameUpdatesTargetIndexAndClampsToMaxLength() {
    val names = listOf("Player 1", "Player 2")
    SetupPlayers.updateName(names, 1, "Alice ") shouldBe listOf("Player 1", "Alice ")

    val oversized = "a".repeat(SetupPlayers.MAX_PLAYER_NAME_LENGTH + 25)
    val clamped = SetupPlayers.updateName(names, 0, oversized)
    clamped[0].length shouldBe SetupPlayers.MAX_PLAYER_NAME_LENGTH
    clamped[0] shouldBe "a".repeat(SetupPlayers.MAX_PLAYER_NAME_LENGTH)
    clamped[1] shouldBe "Player 2"
  }

  @Test
  fun updateNameWithOutOfBoundsOrUnchangedValueReturnsSameInstance() {
    val names = listOf("Player 1", "Player 2")
    assertSame(names, SetupPlayers.updateName(names, -1, "Alice"))
    assertSame(names, SetupPlayers.updateName(names, 2, "Alice"))
    assertSame(names, SetupPlayers.updateName(names, 0, "Player 1"))
  }

  @Test
  fun addPlayerPicksSmallestUnusedDefaultNameAndAvoidsDuplicates() {
    val threePlayers = listOf("Player 1", "Player 2", "Player 3")
    val afterRemovingMiddle = SetupPlayers.removePlayer(threePlayers, 1)
    afterRemovingMiddle shouldBe listOf("Player 1", "Player 3")

    val afterAddingBack = SetupPlayers.addPlayer(afterRemovingMiddle)
    afterAddingBack shouldBe listOf("Player 1", "Player 3", "Player 2")

    val afterAddingFourth = SetupPlayers.addPlayer(afterAddingBack)
    afterAddingFourth shouldBe listOf("Player 1", "Player 3", "Player 2", "Player 4")

    val withWhitespace = listOf("  Player 1  ", "Player 2")
    SetupPlayers.addPlayer(withWhitespace) shouldBe listOf("  Player 1  ", "Player 2", "Player 3")

    val customNames = listOf("Alice", "Bob")
    SetupPlayers.addPlayer(customNames) shouldBe listOf("Alice", "Bob", "Player 1")
  }

  @Test
  fun addPlayerAtMaxPlayersReturnsSameInstance() {
    val max = List(YahtzeeRules.MAX_PLAYERS) { "Player ${it + 1}" }
    assertSame(max, SetupPlayers.addPlayer(max))
  }

  @Test
  fun removePlayerRespectsMinPlayersAndIndexBounds() {
    val single = listOf("Player 1")
    assertSame(single, SetupPlayers.removePlayer(single, 0))

    val pair = listOf("Alice", "Bob")
    assertSame(pair, SetupPlayers.removePlayer(pair, -1))
    assertSame(pair, SetupPlayers.removePlayer(pair, 2))
    SetupPlayers.removePlayer(pair, 0) shouldBe listOf("Bob")
    SetupPlayers.removePlayer(pair, 1) shouldBe listOf("Alice")
  }
}
