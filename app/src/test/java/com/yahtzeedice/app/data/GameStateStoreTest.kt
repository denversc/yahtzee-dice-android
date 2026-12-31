package com.yahtzeedice.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.bot.IntermediateTemperament
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import io.kotest.matchers.shouldBe
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameStateStoreTest {

  @get:Rule val tempFolder = TemporaryFolder()

  @Test
  fun saveAndLoadSettingsAndSessionAtomically() = runTest {
    val file = File(tempFolder.newFolder(), "test_yahtzee.preferences_pb")
    val dataStore =
      PreferenceDataStoreFactory.create(
        scope = backgroundScope,
        produceFile = { file },
      )
    val store = GameStateStore(dataStore)

    // Empty store loads clean defaults.
    val initial = store.load()
    initial.copy(session = initial.session.copy(gameId = "default")) shouldBe
      PersistedData(session = GameSession(gameId = "default"))
    initial.session.gameId.isNotBlank() shouldBe true

    val settings =
      AppSettings(
        themeMode = ThemeMode.DARK,
        hideStatusBar = false,
        rollAnimationEnabled = false,
        turnTransitionAnimationEnabled = false,
        botThinkingAnimationEnabled = false,
        bots =
          BotSettings(
            animateTurns = false,
            commentaryEnabled = false,
          ),
        vibration =
          VibrationSettings(
            actions = ActionFeedbackSettings(rollDice = false, undoScore = false),
            afterBotTurn = false,
          ),
        sound = ActionFeedbackSettings(holdDie = false),
      )
    val gameState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(name = "Alice", scores = mapOf(YahtzeeCategory.CHANCE to 21)),
            PlayerScorecard(name = "Bot 1", type = PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
          ),
        currentPlayerIndex = 1,
        dice = listOf(1, 2, 3, 4, 5),
        held = listOf(false, false, false, false, false),
        rollCount = 0,
        rollSequence = 3,
      )
    val lastScoredCells = listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.CHANCE))
    val lastPlayers =
      listOf(
        SetupPlayer("Alice", PlayerType.Human),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
      )
    val session =
      GameSession(
        state = gameState,
        lastScoredCells = lastScoredCells,
        lastPlayers = lastPlayers,
        botProfiles = mapOf(1 to BotProfile.Intermediate(IntermediateTemperament.BONUS_MINDED)),
      )

    store.saveSettings(settings)
    store.saveSession(session)

    store.load() shouldBe
      PersistedData(
        session = session,
        settings = settings,
      )
  }

  @Test
  fun saveAndLoadSessionRoundTripsIntermediateProfilesAndAdvancedTier() = runTest {
    val file = File(tempFolder.newFolder(), "test_yahtzee_intermediate.preferences_pb")
    val dataStore =
      PreferenceDataStoreFactory.create(
        scope = backgroundScope,
        produceFile = { file },
      )
    val store = GameStateStore(dataStore)

    val players =
      listOf(
        PlayerScorecard(
          name = "Bot 1",
          scores = mapOf(YahtzeeCategory.CHANCE to 19),
          type = PlayerType.Bot(BotIntelligence.BEGINNER),
          colorIndex = 0,
        ),
        PlayerScorecard(
          name = "Bot 2",
          scores = mapOf(YahtzeeCategory.SIXES to 18),
          type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
          colorIndex = 1,
        ),
        PlayerScorecard(
          name = "Bot 3",
          type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
          colorIndex = 2,
        ),
        PlayerScorecard(
          name = "Bot 4",
          type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
          colorIndex = 3,
        ),
        PlayerScorecard(
          name = "Bot 5",
          type = PlayerType.Bot(BotIntelligence.INTERMEDIATE),
          colorIndex = 4,
        ),
        PlayerScorecard(
          name = "Bot 6",
          scores = mapOf(YahtzeeCategory.FOURS to 12),
          type = PlayerType.Bot(BotIntelligence.ADVANCED),
          colorIndex = 5,
        ),
      )
    val botProfiles =
      mapOf(
        1 to BotProfile.Intermediate(IntermediateTemperament.BALANCED),
        2 to BotProfile.Intermediate(IntermediateTemperament.AGGRESSIVE),
        3 to BotProfile.Intermediate(IntermediateTemperament.CONSERVATIVE),
        4 to BotProfile.Intermediate(IntermediateTemperament.BONUS_MINDED),
      )
    val session =
      GameSession(
        state =
          YahtzeeGameState(
            phase = GamePhase.PLAYING,
            players = players,
            currentPlayerIndex = 5,
            dice = listOf(6, 6, 4, 4, 2),
            held = listOf(true, true, false, false, false),
            rollCount = 1,
            rollSequence = 7,
          ),
        lastScoredCells =
          listOf(
            LastScoredCell(playerIndex = 1, category = YahtzeeCategory.SIXES),
            LastScoredCell(playerIndex = 5, category = YahtzeeCategory.FOURS),
          ),
        lastPlayers = players.map(PlayerScorecard::toSetupPlayer),
        botProfiles = botProfiles,
        isSetupOpen = true,
        draftSetupPlayers =
          listOf(
            SetupPlayer("Alice", PlayerType.Human, colorIndex = 0),
            SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.INTERMEDIATE), colorIndex = 1),
            SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.ADVANCED), colorIndex = 2),
          ),
      )

    store.saveSession(session)

    val loaded = store.load()
    loaded shouldBe
      PersistedData(
        session = session,
        settings = AppSettings(),
      )
    loaded.session.botProfiles[0] shouldBe null
    loaded.session.botProfiles[5] shouldBe null
    loaded.session.state.players[5].botIntelligence shouldBe BotIntelligence.ADVANCED
  }

  @Test
  fun loadFallsBackToDefaultsWhenDataStoreThrowsIOException() = runTest {
    val failingDataStore =
      object : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow { throw IOException("simulated disk error") }

        override suspend fun updateData(
          transform: suspend (t: Preferences) -> Preferences,
        ): Preferences = throw IOException("simulated disk error")
      }
    val store = GameStateStore(failingDataStore)

    val loaded = store.load()
    loaded.copy(session = loaded.session.copy(gameId = "default")) shouldBe
      PersistedData(session = GameSession(gameId = "default"))
    loaded.session.gameId.isNotBlank() shouldBe true
  }
}
