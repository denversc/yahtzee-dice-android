package com.yahtzeedice.app.data.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.YahtzeeCategory
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test

class RoomYahtzeeRepositoryTest {
  private lateinit var database: YahtzeeDatabase
  private lateinit var repository: RoomYahtzeeRepository
  private var clockTick = 0

  @Before
  fun setUp() {
    clockTick = 0
    val nowProvider = { timestampForSecond(++clockTick) }
    database =
      Room.inMemoryDatabaseBuilder<YahtzeeDatabase>()
        .setDriver(BundledSQLiteDriver())
        .addCallback(YahtzeeDatabase.seedBotsCallback(nowProvider))
        .build()
    repository = RoomYahtzeeRepository(database, nowProvider)
  }

  @After
  fun tearDown() {
    database.close()
  }

  @Test
  fun seedsAllBotTiersAndEnforcesDeleteArchiveRules() = runTest {
    val active = repository.observeActiveProfiles().first()
    active.size shouldBe BotIntelligence.entries.size
    active
      .mapNotNull(PlayerProfileRecord::botIntelligence)
      .shouldContainExactlyInAnyOrder(
        BotIntelligence.entries,
      )

    // Reject deleting built-in bot.
    val expertBot = active.first { it.botIntelligence == BotIntelligence.EXPERT }
    repository.deleteOrArchiveProfile(expertBot.id) shouldBe DeleteProfileResult.RejectedBuiltInBot

    // Unknown ID returns NotFound.
    repository.deleteOrArchiveProfile(9999L) shouldBe DeleteProfileResult.NotFound

    // Human with 0 games is hard-deleted.
    val tempHuman = repository.createHumanProfile("Temp", colorIndex = 0)
    repository.deleteOrArchiveProfile(tempHuman.id) shouldBe DeleteProfileResult.Deleted
    repository.observeAllProfiles(includeArchived = true).first().any {
      it.id == tempHuman.id
    } shouldBe false

    // Human with 1+ games is archived and can be unarchived.
    val alice = repository.createHumanProfile("Alice", colorIndex = 1)
    repository.upsertCompletedGame(
      CompletedGameRecord(
        gameId = "g-archive",
        orderRandomized = false,
        completedAt = "2026-12-31T12:00:00.000Z",
        players = listOf(humanSeat(0, alice, upperBonus = false, yahtzee = false)),
      ),
    )
    repository.deleteOrArchiveProfile(alice.id) shouldBe DeleteProfileResult.Archived
    repository.observeActiveProfiles().first().any { it.id == alice.id } shouldBe false
    repository
      .observeAllProfiles(includeArchived = true)
      .first()
      .first { it.id == alice.id }
      .isArchived shouldBe true

    repository.unarchiveProfile(alice.id)
    repository.observeActiveProfiles().first().any { it.id == alice.id } shouldBe true
  }

  @Test
  fun upsertIsIdempotentAndRecomputesOrPrunesOldAndNewMatchups() = runTest {
    val alice = repository.createHumanProfile("Alice", colorIndex = 0)
    val bob = repository.createHumanProfile("Bob", colorIndex = 1)
    val expert = botProfile(BotIntelligence.EXPERT)

    val t1 = "2026-12-31T10:00:00.000Z"
    val t2 = "2026-12-31T11:00:00.000Z"
    val t3 = "2026-12-31T12:00:00.000Z"

    // Insert g1 (Alice vs Bob) at t1, and g2 (Alice vs Bob) at t3.
    repository.upsertCompletedGame(
      game(
        gameId = "g1",
        completedAt = t1,
        players =
          listOf(
            humanSeat(0, alice, chance = 20),
            humanSeat(1, bob, chance = 10),
          ),
      ),
    )
    repository.upsertCompletedGame(
      game(
        gameId = "g2",
        completedAt = t3,
        players =
          listOf(
            humanSeat(0, bob, chance = 25),
            humanSeat(1, alice, chance = 15),
          ),
      ),
    )

    val initialMatchup = repository.observeMatchupSummaries().first().single()
    initialMatchup.rosterKey shouldBe MatchupKeys.rosterKeyOrNull(listOf(alice.id, bob.id))
    initialMatchup.gamesPlayed shouldBe 2
    initialMatchup.lastPlayedAt shouldBe t3

    // Replacing g2 with an earlier timestamp t2 recomputes last_played_at down to t2 while keeping
    // created_at.
    repository.upsertCompletedGame(
      game(
        gameId = "g2",
        completedAt = t2,
        players =
          listOf(
            humanSeat(0, bob, chance = 30),
            humanSeat(1, alice, chance = 15),
          ),
      ),
    )
    val updatedMatchup = repository.observeMatchupSummaries().first().single()
    updatedMatchup.gamesPlayed shouldBe 2
    updatedMatchup.lastPlayedAt shouldBe t2
    database.matchupDao().getById(updatedMatchup.matchupId)!!.createdAt shouldBe t1

    // Reassigning g1 to Alice vs Expert leaves Alice vs Bob with 1 game (t2) and creates Alice vs
    // Expert (t1).
    repository.upsertCompletedGame(
      game(
        gameId = "g1",
        completedAt = t1,
        players =
          listOf(
            humanSeat(0, alice, chance = 20),
            botSeat(1, expert, chance = 10),
          ),
      ),
    )
    val afterReassign = repository.observeMatchupSummaries().first()
    afterReassign.size shouldBe 2
    afterReassign.first { it.rosterKey == initialMatchup.rosterKey }.gamesPlayed shouldBe 1
    afterReassign.first { it.rosterKey == initialMatchup.rosterKey }.lastPlayedAt shouldBe t2

    // Deleting g2 prunes the now-empty Alice vs Bob matchup completely.
    repository.deleteGame("g2")
    val afterDelete = repository.observeMatchupSummaries().first()
    afterDelete.size shouldBe 1
    afterDelete.single().rosterKey shouldBe MatchupKeys.rosterKeyOrNull(listOf(alice.id, expert.id))
    database.matchupDao().getById(initialMatchup.matchupId).shouldBeNull()
  }

  @Test
  fun upsertValidatesDomainAndCrossTableInvariants() = runTest {
    val alice = repository.createHumanProfile("Alice", colorIndex = 0)
    val expert = botProfile(BotIntelligence.EXPERT)

    // Non-contiguous seat indices
    shouldThrow<IllegalArgumentException> {
      repository.upsertCompletedGame(
        game(
          gameId = "bad-seats",
          completedAt = "2026-12-31T10:00:00.000Z",
          players = listOf(humanSeat(1, alice)),
        ),
      )
    }

    // Out-of-range color index
    shouldThrow<IllegalArgumentException> {
      repository.upsertCompletedGame(
        game(
          gameId = "bad-color",
          completedAt = "2026-12-31T10:00:00.000Z",
          players = listOf(humanSeat(0, alice, colorIndex = 6)),
        ),
      )
    }

    // Missing profile_id
    shouldThrow<IllegalArgumentException> {
      repository.upsertCompletedGame(
        game(
          gameId = "missing-profile",
          completedAt = "2026-12-31T10:00:00.000Z",
          players =
            listOf(
              CompletedGamePlayerRecord(
                seatIndex = 0,
                profileId = 9999L,
                displayNameSnapshot = "Ghost",
                playerKind = PlayerKind.HUMAN,
                botIntelligence = null,
                colorIndex = 0,
                scores = fullScores(),
              ),
            ),
        ),
      )
    }

    // Mismatched player_kind vs profile_id
    shouldThrow<IllegalArgumentException> {
      repository.upsertCompletedGame(
        game(
          gameId = "kind-mismatch",
          completedAt = "2026-12-31T10:00:00.000Z",
          players =
            listOf(
              CompletedGamePlayerRecord(
                seatIndex = 0,
                profileId = expert.id,
                displayNameSnapshot = "Expert",
                playerKind = PlayerKind.HUMAN,
                botIntelligence = null,
                colorIndex = 0,
                scores = fullScores(),
              ),
            ),
        ),
      )
    }

    // Mismatched bot_intelligence vs profile_id
    shouldThrow<IllegalArgumentException> {
      repository.upsertCompletedGame(
        game(
          gameId = "tier-mismatch",
          completedAt = "2026-12-31T10:00:00.000Z",
          players =
            listOf(
              CompletedGamePlayerRecord(
                seatIndex = 0,
                profileId = expert.id,
                displayNameSnapshot = "Monkey",
                playerKind = PlayerKind.BOT,
                botIntelligence = BotIntelligence.MONKEY,
                colorIndex = 0,
                scores = fullScores(),
              ),
            ),
        ),
      )
    }
  }

  @Test
  fun soloAndSelfPlayExcludedFromMultiplayerStatsWhileGuestRemainsMultiplayer() = runTest {
    val alice = repository.createHumanProfile("Alice", colorIndex = 0)

    // 1. 1-player solo game (SOLO)
    repository.upsertCompletedGame(
      game(
        gameId = "solo-1p",
        completedAt = "2026-12-31T10:00:00.000Z",
        players = listOf(humanSeat(0, alice, chance = 10)),
      ),
    )

    // 2. Self-play "1|1" game (also SOLO)
    repository.upsertCompletedGame(
      game(
        gameId = "solo-self",
        completedAt = "2026-12-31T11:00:00.000Z",
        players =
          listOf(
            humanSeat(0, alice, chance = 12),
            humanSeat(1, alice, colorIndex = 1, chance = 20),
          ),
      ),
    )

    // 3. Alice vs Guest (multiplayer WIN; no matchup created)
    repository.upsertCompletedGame(
      game(
        gameId = "mp-guest-win",
        completedAt = "2026-12-31T12:00:00.000Z",
        players =
          listOf(
            humanSeat(0, alice, chance = 30),
            guestSeat(1, "Guest Bob", chance = 10),
          ),
      ),
    )

    val stats = repository.observePlayerLifetimeStats(alice.id).first().shouldNotBeNull()
    stats.gamesPlayed shouldBe 3
    stats.multiplayerGamesPlayed shouldBe 1
    stats.wins shouldBe 1
    stats.losses shouldBe 0
    stats.ties shouldBe 0
    stats.winPercentage shouldBe 100.0
    stats.currentStreak shouldBe 1
    stats.recentOutcomes shouldContainExactly listOf(GameOutcome.WIN)

    // Only the two SOLO matchups exist; guest game created no matchup.
    repository
      .observeMatchupSummaries()
      .first()
      .map(MatchupSummary::rosterKey)
      .shouldContainExactlyInAnyOrder(
        "${alice.id}",
        "${alice.id}|${alice.id}",
      )
  }

  @Test
  fun bestSeatCollapsesDuplicateSeatsWithDeterministicTieBreaking() = runTest {
    val rows =
      listOf(
        // Game 1: tie on grandTotal (200), upperBonus wins (35 vs 0)
        BestSeatProjectionRow(
          gameRowId = 1,
          matchupId = 1,
          seatIndex = 0,
          profileId = 1,
          grandTotal = 200,
          upperBonus = 0,
          yahtzee = 50,
          outcome = "WIN",
          completedAt = "2026-12-31T12:00:00.000Z",
        ),
        BestSeatProjectionRow(
          gameRowId = 1,
          matchupId = 1,
          seatIndex = 1,
          profileId = 1,
          grandTotal = 200,
          upperBonus = 35,
          yahtzee = 0,
          outcome = "WIN",
          completedAt = "2026-12-31T12:00:00.000Z",
        ),
        // Game 2: tie on grandTotal and upperBonus, yahtzee wins (50 vs 0)
        BestSeatProjectionRow(
          gameRowId = 2,
          matchupId = 1,
          seatIndex = 0,
          profileId = 1,
          grandTotal = 180,
          upperBonus = 0,
          yahtzee = 0,
          outcome = "LOSS",
          completedAt = "2026-12-31T11:00:00.000Z",
        ),
        BestSeatProjectionRow(
          gameRowId = 2,
          matchupId = 1,
          seatIndex = 1,
          profileId = 1,
          grandTotal = 180,
          upperBonus = 0,
          yahtzee = 50,
          outcome = "LOSS",
          completedAt = "2026-12-31T11:00:00.000Z",
        ),
        // Game 3: full tie, lower seat_index wins
        BestSeatProjectionRow(
          gameRowId = 3,
          matchupId = 1,
          seatIndex = 2,
          profileId = 1,
          grandTotal = 150,
          upperBonus = 35,
          yahtzee = 50,
          outcome = "TIE",
          completedAt = "2026-12-31T10:00:00.000Z",
        ),
        BestSeatProjectionRow(
          gameRowId = 3,
          matchupId = 1,
          seatIndex = 0,
          profileId = 1,
          grandTotal = 150,
          upperBonus = 35,
          yahtzee = 50,
          outcome = "TIE",
          completedAt = "2026-12-31T10:00:00.000Z",
        ),
      )

    val summary =
      RoomYahtzeeRepository.computePlayerStats(profileId = 1, displayName = "Test", rows = rows)
    summary.gamesPlayed shouldBe 3
    summary.wins shouldBe 1
    summary.losses shouldBe 1
    summary.ties shouldBe 1
    summary.upperBonusCount shouldBe 2 // Game 1 (35) + Game 3 (35)
    summary.yahtzeeCount shouldBe 2 // Game 2 (50) + Game 3 (50)
    summary.medianScore shouldBe 180.0
    summary.highScore shouldBe 200
    summary.lowScore shouldBe 150
    summary.currentStreak shouldBe 1
    summary.recentOutcomes shouldContainExactly
      listOf(GameOutcome.WIN, GameOutcome.LOSS, GameOutcome.TIE)
  }

  @Test
  fun playerMatchupBreakdownUsesJoinTableWithoutSubstringCollision() = runTest {
    // Ensure we have profiles with IDs where one is a substring of another (e.g., 2 vs 12).
    val created = (1..8).map { repository.createHumanProfile("P$it", colorIndex = 0) }
    val pSmall = created[0] // id likely 6
    val pOther = created[6] // id likely 12
    val bot2 = botProfile(BotIntelligence.BEGINNER) // id likely 2

    repository.upsertCompletedGame(
      game(
        gameId = "g-12-only",
        completedAt = "2026-12-31T12:00:00.000Z",
        players =
          listOf(
            humanSeat(0, pSmall, chance = 10),
            humanSeat(1, pOther, chance = 20),
          ),
      ),
    )

    // bot2 (id=2) must NOT match rosterKey containing id=12!
    repository.observePlayerMatchupBreakdown(bot2.id).first() shouldBe emptyList()
    repository.observePlayerMatchupBreakdown(pOther.id).first().size shouldBe 1
  }

  @Test
  fun matchupsOrderByPinnedThenLastPlayedAtThenIdDescAndSupportRename() = runTest {
    val alice = repository.createHumanProfile("Alice", colorIndex = 0)
    val bob = repository.createHumanProfile("Bob", colorIndex = 1)
    val carol = repository.createHumanProfile("Carol", colorIndex = 2)

    repository.upsertCompletedGame(
      game(
        gameId = "m1",
        completedAt = "2026-12-31T10:00:00.000Z",
        players = listOf(humanSeat(0, alice), humanSeat(1, bob)),
      ),
    )
    repository.upsertCompletedGame(
      game(
        gameId = "m2",
        completedAt = "2026-12-31T11:00:00.000Z",
        players = listOf(humanSeat(0, alice), humanSeat(1, carol)),
      ),
    )

    val initial = repository.observeMatchupSummaries().first()
    val mOlder = initial.last()
    val mNewer = initial.first()
    mNewer.lastPlayedAt shouldBe "2026-12-31T11:00:00.000Z"

    repository.setMatchupPinned(mOlder.matchupId, pinned = true)
    repository.renameMatchup(mOlder.matchupId, "  Friday Regulars  ")

    val updated = repository.observeMatchupSummaries().first()
    updated.first().matchupId shouldBe mOlder.matchupId
    updated.first().isPinned shouldBe true
    updated.first().customName shouldBe "Friday Regulars"
  }

  private suspend fun botProfile(intelligence: BotIntelligence): PlayerProfileRecord =
    repository.observeActiveProfiles().first().first { it.botIntelligence == intelligence }

  private fun game(
    gameId: String,
    completedAt: String,
    players: List<CompletedGamePlayerRecord>,
  ): CompletedGameRecord =
    CompletedGameRecord(
      gameId = gameId,
      orderRandomized = true,
      completedAt = completedAt,
      players = players,
    )

  private fun humanSeat(
    seatIndex: Int,
    profile: PlayerProfileRecord,
    colorIndex: Int = seatIndex % 6,
    upperBonus: Boolean = false,
    yahtzee: Boolean = false,
    chance: Int = 15,
  ): CompletedGamePlayerRecord =
    CompletedGamePlayerRecord(
      seatIndex = seatIndex,
      profileId = profile.id,
      displayNameSnapshot = profile.displayName,
      playerKind = PlayerKind.HUMAN,
      botIntelligence = null,
      colorIndex = colorIndex,
      scores = fullScores(upperBonus = upperBonus, yahtzee = yahtzee, chance = chance),
    )

  private fun botSeat(
    seatIndex: Int,
    profile: PlayerProfileRecord,
    colorIndex: Int = seatIndex % 6,
    chance: Int = 15,
  ): CompletedGamePlayerRecord =
    CompletedGamePlayerRecord(
      seatIndex = seatIndex,
      profileId = profile.id,
      displayNameSnapshot = profile.displayName,
      playerKind = PlayerKind.BOT,
      botIntelligence = profile.botIntelligence,
      colorIndex = colorIndex,
      scores = fullScores(chance = chance),
    )

  private fun guestSeat(
    seatIndex: Int,
    name: String,
    colorIndex: Int = seatIndex % 6,
    chance: Int = 15,
  ): CompletedGamePlayerRecord =
    CompletedGamePlayerRecord(
      seatIndex = seatIndex,
      profileId = null,
      displayNameSnapshot = name,
      playerKind = PlayerKind.HUMAN,
      botIntelligence = null,
      colorIndex = colorIndex,
      scores = fullScores(chance = chance),
    )

  private fun fullScores(
    upperBonus: Boolean = false,
    yahtzee: Boolean = false,
    chance: Int = 15,
  ): Map<YahtzeeCategory, Int> =
    mapOf(
      YahtzeeCategory.ONES to if (upperBonus) 3 else 1,
      YahtzeeCategory.TWOS to if (upperBonus) 6 else 2,
      YahtzeeCategory.THREES to if (upperBonus) 9 else 3,
      YahtzeeCategory.FOURS to if (upperBonus) 12 else 4,
      YahtzeeCategory.FIVES to if (upperBonus) 15 else 5,
      YahtzeeCategory.SIXES to if (upperBonus) 18 else 6,
      YahtzeeCategory.THREE_OF_A_KIND to 0,
      YahtzeeCategory.FOUR_OF_A_KIND to 0,
      YahtzeeCategory.FULL_HOUSE to 0,
      YahtzeeCategory.SMALL_STRAIGHT to 0,
      YahtzeeCategory.LARGE_STRAIGHT to 0,
      YahtzeeCategory.YAHTZEE to if (yahtzee) 50 else 0,
      YahtzeeCategory.CHANCE to chance,
    )

  @Test
  fun getBotProfileAndObserveGameDetailWork() = runTest {
    for (tier in BotIntelligence.entries) {
      val bot = repository.getBotProfile(tier)
      bot.playerKind shouldBe PlayerKind.BOT
      bot.botIntelligence shouldBe tier
    }

    repository.observeGameDetail("missing-game").first().shouldBeNull()

    val alice = repository.createHumanProfile("Alice", colorIndex = 0)
    val expert = repository.getBotProfile(BotIntelligence.EXPERT)
    repository.upsertCompletedGame(
      game(
        gameId = "g-detail-1",
        completedAt = "2026-12-31T15:00:00.000Z",
        players =
          listOf(
            humanSeat(0, alice, upperBonus = true, yahtzee = true, chance = 22),
            botSeat(1, expert, chance = 18),
          ),
      ),
    )

    val detail = repository.observeGameDetail("g-detail-1").first().shouldNotBeNull()
    detail.gameId shouldBe "g-detail-1"
    detail.orderRandomized shouldBe true
    detail.players.size shouldBe 2
    detail.players[0].profileId shouldBe alice.id
    detail.players[0].outcome shouldBe GameOutcome.WIN
    detail.players[1].profileId shouldBe expert.id
    detail.players[1].outcome shouldBe GameOutcome.LOSS

    repository.deleteGame("g-detail-1")
    repository.observeGameDetail("g-detail-1").first().shouldBeNull()
  }

  private fun timestampForSecond(second: Int): String = "2026-12-31T00:00:%02d.000Z".format(second)
}
