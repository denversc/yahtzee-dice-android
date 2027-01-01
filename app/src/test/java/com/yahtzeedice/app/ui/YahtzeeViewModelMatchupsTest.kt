package com.yahtzeedice.app.ui

import com.yahtzeedice.app.data.GameSession
import com.yahtzeedice.app.data.PersistedData
import com.yahtzeedice.app.data.db.CompletedGameRecord
import com.yahtzeedice.app.data.db.DeleteProfileResult
import com.yahtzeedice.app.data.db.MatchupSummary
import com.yahtzeedice.app.data.db.PlayerKind
import com.yahtzeedice.app.data.db.PlayerProfileRecord
import com.yahtzeedice.app.data.db.YahtzeeRepository
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class YahtzeeViewModelMatchupsTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun finishingGameUpsertsAndUndoingFromGameOverDeletes() = runTest {
    val repo = FakeYahtzeeRepository()
    val alice = repo.createHumanProfile("Alice", colorIndex = 0)
    val scoresMissingChance =
      YahtzeeCategory.entries.filterNot { it == YahtzeeCategory.CHANCE }.associateWith { 5 }
    val almostDone =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Alice",
              scores = scoresMissingChance,
              type = PlayerType.Human,
              colorIndex = 0,
              profileId = alice.id,
            ),
          ),
        currentPlayerIndex = 0,
        dice = listOf(1, 2, 3, 4, 5),
        rollCount = 1,
      )
    val viewModel =
      YahtzeeViewModel(
        persistence =
          FakeGamePersistence(
            PersistedData(
              session =
                GameSession(
                  gameId = "fixed-game-1",
                  orderRandomized = true,
                  state = almostDone,
                ),
            ),
          ),
        repository = repo,
        nowProvider = { "2026-12-31T18:00:00.000Z" },
      )
    advanceUntilIdle()

    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    advanceUntilIdle()

    viewModel.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
    repo.upsertedGames.size shouldBe 1
    val saved = repo.upsertedGames.single()
    saved.gameId shouldBe "fixed-game-1"
    saved.orderRandomized shouldBe true
    saved.players.size shouldBe 1
    saved.players.single().profileId shouldBe alice.id
    saved.players.single().scores.size shouldBe YahtzeeCategory.entries.size

    viewModel.undoLastScore()
    advanceUntilIdle()

    viewModel.uiState.value.game.phase shouldBe GamePhase.PLAYING
    repo.deletedGameIds.shouldContainExactly("fixed-game-1")
  }

  @Test
  fun startMatchupAssignsDistinctColorsForDuplicateBotsAndRespectsOrderRandomized() = runTest {
    val repo = FakeYahtzeeRepository()
    val alice = repo.createHumanProfile("Alice", colorIndex = 0)
    val expert = repo.getBotProfile(BotIntelligence.EXPERT)
    val viewModel =
      YahtzeeViewModel(
        persistence = FakeGamePersistence(),
        repository = repo,
        orderRandom = Random(42),
      )
    advanceUntilIdle()

    val matchup =
      MatchupSummary(
        matchupId = 1L,
        rosterKey = "${alice.id}|${expert.id}|${expert.id}",
        customName = "Double Expert",
        isPinned = true,
        players = listOf(alice, expert, expert),
        gamesPlayed = 0,
        lastPlayedAt = "2026-12-31T12:00:00.000Z",
        playerStats = emptyList(),
      )

    viewModel.setOrderRandomized(false)
    viewModel.startMatchup(matchup)
    advanceUntilIdle()

    val fixedPlayers = viewModel.uiState.value.game.players
    fixedPlayers.size shouldBe 3
    fixedPlayers.map { it.colorIndex }.toSet().size shouldBe 3
    fixedPlayers[0].profileId shouldBe alice.id
    fixedPlayers[1].profileId shouldBe expert.id
    fixedPlayers[2].profileId shouldBe expert.id
    fixedPlayers[1].name shouldNotBe fixedPlayers[2].name
  }

  @Test
  fun setupAddGuestProfileAndOrderRandomizedDefaultOn() = runTest {
    val repo = FakeYahtzeeRepository()
    val alice = repo.createHumanProfile("Alice", colorIndex = 2)
    val viewModel = YahtzeeViewModel(persistence = FakeGamePersistence(), repository = repo)
    advanceUntilIdle()

    viewModel.uiState.value.orderRandomized shouldBe true
    viewModel.removeSetupPlayer(0)
    viewModel.addSetupProfile(alice) shouldBe true
    // Duplicate human profile is blocked in V1 UI helper.
    viewModel.addSetupProfile(alice) shouldBe false
    viewModel.addSetupGuest("Sam") shouldBe true
    viewModel.addSetupBot(BotIntelligence.EXPERT)

    val setup = viewModel.uiState.value.setupPlayers
    setup.size shouldBe 3
    setup[0].profileId shouldBe alice.id
    setup[0].colorIndex shouldBe 2
    setup[1].name shouldBe "Sam"
    setup[1].profileId shouldBe null
    setup[2].isBot shouldBe true
    setup[2].profileId shouldBe repo.getBotProfile(BotIntelligence.EXPERT).id
    setup.map { it.colorIndex % SetupPlayers.COLOR_SLOT_COUNT }.toSet().size shouldBe 3
  }

  @Test
  fun changingBotIntelligenceInSetupResolvesNewBotProfileIdOnGameOver() = runTest {
    val repo = FakeYahtzeeRepository()
    val viewModel =
      YahtzeeViewModel(
        persistence = FakeGamePersistence(),
        repository = repo,
        decisionDispatcher = mainDispatcherRule.dispatcher,
        nowProvider = { "2026-12-31T18:05:00.000Z" },
      )
    advanceUntilIdle()

    viewModel.removeSetupPlayer(0)
    viewModel.addSetupBot(BotIntelligence.BEGINNER)
    viewModel.uiState.value.setupPlayers.single().profileId shouldBe
      repo.getBotProfile(BotIntelligence.BEGINNER).id

    viewModel.updateSetupBotIntelligence(0, BotIntelligence.EXPERT)
    viewModel.uiState.value.setupPlayers.single().profileId shouldBe null

    viewModel.startGameFromSetup()
    advanceUntilIdle()

    val startedBot = viewModel.uiState.value.game.players.single()
    startedBot.botIntelligence shouldBe BotIntelligence.EXPERT
    startedBot.profileId shouldBe repo.getBotProfile(BotIntelligence.EXPERT).id
  }

  @Test
  fun soloGameRecordsOrderRandomizedFalseEvenWhenToggleIsOn() = runTest {
    val repo = FakeYahtzeeRepository()
    val persistence = FakeGamePersistence()
    val alice = repo.createHumanProfile("Alice", colorIndex = 0)
    val viewModel =
      YahtzeeViewModel(
        persistence = persistence,
        repository = repo,
        nowProvider = { "2026-12-31T18:10:00.000Z" },
      )
    advanceUntilIdle()

    viewModel.uiState.value.orderRandomized shouldBe true
    viewModel.removeSetupPlayer(0)
    viewModel.addSetupProfile(alice)
    viewModel.startGameFromSetup()
    advanceUntilIdle()

    persistence.savedSessions.last().orderRandomized shouldBe false

    YahtzeeCategory.entries.forEach { category ->
      viewModel.roll()
      viewModel.scoreCategory(category)
    }
    advanceUntilIdle()

    viewModel.uiState.value.game.phase shouldBe GamePhase.GAME_OVER
    repo.upsertedGames.single().orderRandomized shouldBe false
  }

  @Test
  fun profileRenameWhilePlayingSyncsWhenOpeningNewGameSetup() = runTest {
    val repo = FakeYahtzeeRepository()
    val persistence = FakeGamePersistence()
    val alice = repo.createHumanProfile("Alice", colorIndex = 2)
    val viewModel = YahtzeeViewModel(persistence = persistence, repository = repo)
    advanceUntilIdle()

    viewModel.replaceSetupPlayerWithProfile(0, alice) shouldBe true
    viewModel.startGameFromSetup()
    advanceUntilIdle()
    viewModel.uiState.value.game.phase shouldBe GamePhase.PLAYING

    // StatsScreen is only reachable while PLAYING or GAME_OVER.
    repo.updateProfile(alice.id, "Alicia", colorIndex = 2)
    advanceUntilIdle()

    viewModel.openNewGameSetup()
    advanceUntilIdle()

    viewModel.uiState.value.setupPlayers.single().name shouldBe "Alicia"
    viewModel.uiState.value.setupPlayers.single().profileId shouldBe alice.id
    persistence.savedSessions.last().draftSetupPlayers?.single()?.name shouldBe "Alicia"
  }

  @Test
  fun profileRenameLiveSyncsIntoSetupPlayers() = runTest {
    val repo = FakeYahtzeeRepository()
    val persistence = FakeGamePersistence()
    val alice = repo.createHumanProfile("Alice", colorIndex = 2)
    val viewModel = YahtzeeViewModel(persistence = persistence, repository = repo)
    advanceUntilIdle()

    viewModel.replaceSetupPlayerWithProfile(0, alice) shouldBe true
    viewModel.uiState.value.setupPlayers.single().name shouldBe "Alice"

    repo.updateProfile(alice.id, "Alicia", colorIndex = 2)
    advanceUntilIdle()

    viewModel.uiState.value.setupPlayers.single().name shouldBe "Alicia"
    viewModel.uiState.value.setupPlayers.single().profileId shouldBe alice.id
    persistence.savedSessions.last().draftSetupPlayers?.single()?.name shouldBe "Alicia"
  }

  @Test
  fun replaceSetupPlayerWithProfileConvertsInPlaceAndRejectsDuplicates() = runTest {
    val repo = FakeYahtzeeRepository()
    val alice = repo.createHumanProfile("Alice", colorIndex = 2)
    val bob = repo.createHumanProfile("Bob", colorIndex = 3)
    val viewModel = YahtzeeViewModel(persistence = FakeGamePersistence(), repository = repo)
    advanceUntilIdle()

    viewModel.addSetupBot(BotIntelligence.EXPERT)
    viewModel.addSetupHuman()
    // Roster: [Player 1, Bot 1, Player 2]
    viewModel.replaceSetupPlayerWithProfile(0, alice) shouldBe true
    viewModel.replaceSetupPlayerWithProfile(2, alice) shouldBe false
    viewModel.replaceSetupPlayerWithProfile(1, bob) shouldBe false

    var createdIndex: Int? = null
    var createdProfileId: Long? = null
    viewModel.createAndReplaceSetupPlayerWithProfile(2, "Cara", colorIndex = 4) { result, idx ->
      result.isSuccess shouldBe true
      createdProfileId = result.getOrNull()?.id
      createdIndex = idx
    }
    advanceUntilIdle()

    val setup = viewModel.uiState.value.setupPlayers
    createdIndex shouldBe 2
    setup[0].name shouldBe "Alice"
    setup[0].profileId shouldBe alice.id
    setup[1].isBot shouldBe true
    setup[2].name shouldBe "Cara"
    setup[2].profileId shouldBe createdProfileId
    setup[2].colorIndex shouldBe 4

    // Rejects replacement once a game is no longer in SETUP.
    viewModel.startGameFromSetup()
    advanceUntilIdle()
    viewModel.uiState.value.game.phase shouldBe GamePhase.PLAYING
    viewModel.replaceSetupPlayerWithProfile(0, bob) shouldBe false
  }

  @Test
  fun finishThenImmediateUndoLeavesNoZombieGame() = runTest {
    val repo = FakeYahtzeeRepository()
    val alice = repo.createHumanProfile("Alice", colorIndex = 0)
    val scoresMissingChance =
      YahtzeeCategory.entries.filterNot { it == YahtzeeCategory.CHANCE }.associateWith { 5 }
    val almostDone =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(
              name = "Alice",
              scores = scoresMissingChance,
              type = PlayerType.Human,
              colorIndex = 0,
              profileId = alice.id,
            ),
          ),
        currentPlayerIndex = 0,
        dice = listOf(1, 2, 3, 4, 5),
        rollCount = 1,
      )
    val viewModel =
      YahtzeeViewModel(
        persistence =
          FakeGamePersistence(
            PersistedData(
              session =
                GameSession(
                  gameId = "zombie-check-1",
                  orderRandomized = false,
                  state = almostDone,
                ),
            ),
          ),
        repository = repo,
        nowProvider = { "2026-12-31T18:15:00.000Z" },
      )
    advanceUntilIdle()

    viewModel.scoreCategory(YahtzeeCategory.CHANCE)
    viewModel.undoLastScore()
    advanceUntilIdle()

    repo.liveGames.containsKey("zombie-check-1") shouldBe false
    repo.deletedGameIds.shouldContainExactly("zombie-check-1")
  }
}

private class FakeYahtzeeRepository : YahtzeeRepository {
  private var nextId = 1L
  private val profilesFlow =
    MutableStateFlow(
      BotIntelligence.entries.map { tier ->
        PlayerProfileRecord(
          id = nextId++,
          displayName = "${tier.displayName} Bot",
          playerKind = PlayerKind.BOT,
          botIntelligence = tier,
          colorIndex = null,
          isArchived = false,
          createdAt = "2026-12-31T00:00:00.000Z",
        )
      },
    )

  val upsertedGames = mutableListOf<CompletedGameRecord>()
  val deletedGameIds = mutableListOf<String>()
  val liveGames = linkedMapOf<String, CompletedGameRecord>()

  override fun observeActiveProfiles(): Flow<List<PlayerProfileRecord>> = profilesFlow.map { list ->
    list.filterNot { it.isArchived }
  }

  override fun observeAllProfiles(includeArchived: Boolean): Flow<List<PlayerProfileRecord>> =
    profilesFlow.map { list ->
      if (includeArchived) list else list.filterNot { it.isArchived }
    }

  override suspend fun getBotProfile(intelligence: BotIntelligence): PlayerProfileRecord =
    profilesFlow.value.first {
      it.playerKind == PlayerKind.BOT && it.botIntelligence == intelligence
    }

  override suspend fun createHumanProfile(name: String, colorIndex: Int?): PlayerProfileRecord {
    val created =
      PlayerProfileRecord(
        id = nextId++,
        displayName = name.trim(),
        playerKind = PlayerKind.HUMAN,
        botIntelligence = null,
        colorIndex = colorIndex,
        isArchived = false,
        createdAt = "2026-12-31T00:00:00.000Z",
      )
    profilesFlow.value += created
    return created
  }

  override suspend fun updateProfile(id: Long, name: String, colorIndex: Int?) {
    profilesFlow.value =
      profilesFlow.value.map { profile ->
        if (profile.id == id) {
          profile.copy(displayName = name.trim(), colorIndex = colorIndex)
        } else {
          profile
        }
      }
  }

  override suspend fun deleteOrArchiveProfile(id: Long): DeleteProfileResult =
    DeleteProfileResult.Deleted

  override suspend fun unarchiveProfile(id: Long) = Unit

  override fun observeMatchupSummaries(): Flow<List<MatchupSummary>> = flowOf(emptyList())

  override suspend fun setMatchupPinned(matchupId: Long, pinned: Boolean) = Unit

  override suspend fun renameMatchup(matchupId: Long, customName: String?) = Unit

  override suspend fun upsertCompletedGame(record: CompletedGameRecord) {
    upsertedGames += record
    liveGames[record.gameId] = record
  }

  override suspend fun deleteGame(gameId: String) {
    deletedGameIds += gameId
    liveGames.remove(gameId)
  }

  override fun observeMatchupDetail(matchupId: Long): Flow<MatchupSummary?> = flowOf(null)

  override fun observePlayerLifetimeStats(profileId: Long) = flowOf(null)

  override fun observePlayerMatchupBreakdown(profileId: Long): Flow<List<MatchupSummary>> =
    flowOf(emptyList())

  override fun observeRecentGames(matchupId: Long?, profileId: Long?, limit: Int) =
    flowOf(emptyList<CompletedGameRecord>())

  override fun observeGameDetail(gameId: String): Flow<CompletedGameRecord?> = flowOf(null)
}
