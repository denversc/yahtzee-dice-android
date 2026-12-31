package com.yahtzeedice.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.yahtzeedice.app.bot.BeginnerPersonality
import com.yahtzeedice.app.bot.BotProfile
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
    store.load() shouldBe PersistedData()

    val settings =
      AppSettings(
        themeMode = ThemeMode.DARK,
        hideStatusBar = false,
        rollAnimationEnabled = false,
        bots =
          BotSettings(
            commentaryEnabled = false,
            turnAnimationEnabled = false,
            defaultIntelligence = DefaultBotIntelligenceSetting.EXPERT,
            lastUsedIntelligence = BotIntelligence.INTERMEDIATE,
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
            PlayerScorecard(name = "Bot 1", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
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
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.BEGINNER)),
      )
    val session =
      GameSession(
        state = gameState,
        lastScoredCells = lastScoredCells,
        lastPlayers = lastPlayers,
        botProfiles = mapOf(1 to BotProfile.Beginner(BeginnerPersonality.UPPER_HUNTER)),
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
  fun loadFallsBackToDefaultsWhenDataStoreThrowsIOException() = runTest {
    val failingDataStore =
      object : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow { throw IOException("simulated disk error") }

        override suspend fun updateData(
          transform: suspend (t: Preferences) -> Preferences,
        ): Preferences = throw IOException("simulated disk error")
      }
    val store = GameStateStore(failingDataStore)

    store.load() shouldBe PersistedData()
  }
}
