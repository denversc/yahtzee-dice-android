package com.yahtzeedice.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.yahtzeedice.app.bot.BeginnerPersonality
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeGameState
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

private val Context.yahtzeeDataStore: DataStore<Preferences> by
  preferencesDataStore(
    name = "yahtzee_dice_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
  )

class GameStateStore(
  private val dataStore: DataStore<Preferences>,
) : GamePersistence {
  override suspend fun load(): PersistedData {
    val prefs =
      dataStore.data
        .catch { cause ->
          if (cause is IOException) {
            emit(emptyPreferences())
          } else {
            throw cause
          }
        }
        .first()
    val settings = GameStateCodec.decodeSettings(prefs[APP_SETTINGS_KEY])
    val session = GameStateCodec.decodeSession(prefs[GAME_SESSION_KEY])
    return PersistedData(
      state = session.state,
      lastPlayers = session.lastPlayers,
      settings = settings,
      lastScoredCells = session.lastScoredCells,
      botPersonalities = session.botPersonalities,
    )
  }

  override suspend fun saveSession(
    state: YahtzeeGameState,
    lastScoredCells: List<LastScoredCell>,
    lastPlayers: List<SetupPlayer>,
    botPersonalities: Map<Int, BeginnerPersonality>,
  ) {
    val encoded =
      GameStateCodec.encodeSession(state, lastScoredCells, lastPlayers, botPersonalities)
    dataStore.edit { prefs -> prefs[GAME_SESSION_KEY] = encoded }
  }

  override suspend fun saveSettings(settings: AppSettings) {
    val encoded = GameStateCodec.encodeSettings(settings)
    dataStore.edit { prefs -> prefs[APP_SETTINGS_KEY] = encoded }
  }

  companion object {
    private val APP_SETTINGS_KEY = stringPreferencesKey("app_settings_json")
    private val GAME_SESSION_KEY = stringPreferencesKey("game_session_json")

    fun fromContext(context: Context): GameStateStore = GameStateStore(context.yahtzeeDataStore)
  }
}
