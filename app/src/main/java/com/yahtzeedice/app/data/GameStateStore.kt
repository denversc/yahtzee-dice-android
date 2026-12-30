package com.yahtzeedice.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.TurnSnapshot
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.ui.theme.ThemeMode
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

private val Context.yahtzeeDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "yahtzee_dice_prefs")

class GameStateStore(private val context: Context) {
  private val stateKey = stringPreferencesKey("game_state_json")
  private val lastPlayerNamesKey = stringPreferencesKey("last_player_names_json")
  private val themeModeKey = stringPreferencesKey("theme_mode")
  private val fullScreenEnabledKey = booleanPreferencesKey("full_screen_enabled")
  private val vibrateRollKey = booleanPreferencesKey("vibrate_roll_dice")
  private val vibrateHoldKey = booleanPreferencesKey("vibrate_hold_die")
  private val vibrateScoreKey = booleanPreferencesKey("vibrate_score_category")
  private val vibrateUndoKey = booleanPreferencesKey("vibrate_undo_score")

  suspend fun load(): PersistedData {
    val prefs = context.yahtzeeDataStore.data.first()
    val namesJson = prefs[lastPlayerNamesKey]
    val lastNames = runCatching {
      decodeStringList(namesJson)
    }
      .getOrDefault(emptyList())
      .ifEmpty {
        listOf("Player 1")
      }
    val themeMode =
      prefs[themeModeKey]?.let { raw -> runCatching { ThemeMode.valueOf(raw) }.getOrNull() }
        ?: ThemeMode.SYSTEM
    val fullScreenEnabled = prefs[fullScreenEnabledKey] ?: true
    val vibrationSettings =
      VibrationSettings(
        rollDice = prefs[vibrateRollKey] ?: true,
        holdDie = prefs[vibrateHoldKey] ?: true,
        scoreCategory = prefs[vibrateScoreKey] ?: true,
        undoScore = prefs[vibrateUndoKey] ?: true,
      )
    val stateJson =
      prefs[stateKey]
        ?: return PersistedData(
          state = YahtzeeGameState(),
          lastPlayerNames = lastNames,
          themeMode = themeMode,
          fullScreenEnabled = fullScreenEnabled,
          vibrationSettings = vibrationSettings,
        )
    val state = runCatching { decodeState(stateJson) }.getOrDefault(YahtzeeGameState())
    return PersistedData(
      state = state,
      lastPlayerNames = lastNames,
      themeMode = themeMode,
      fullScreenEnabled = fullScreenEnabled,
      vibrationSettings = vibrationSettings,
    )
  }

  suspend fun saveState(state: YahtzeeGameState) {
    val encoded = encodeState(state)
    context.yahtzeeDataStore.edit { prefs -> prefs[stateKey] = encoded }
  }

  suspend fun saveLastPlayerNames(names: List<String>) {
    val encoded = encodeStringList(names)
    context.yahtzeeDataStore.edit { prefs -> prefs[lastPlayerNamesKey] = encoded }
  }

  suspend fun saveThemeMode(mode: ThemeMode) {
    context.yahtzeeDataStore.edit { prefs -> prefs[themeModeKey] = mode.name }
  }

  suspend fun saveFullScreenEnabled(enabled: Boolean) {
    context.yahtzeeDataStore.edit { prefs -> prefs[fullScreenEnabledKey] = enabled }
  }

  suspend fun saveVibrationSettings(settings: VibrationSettings) {
    context.yahtzeeDataStore.edit { prefs ->
      prefs[vibrateRollKey] = settings.rollDice
      prefs[vibrateHoldKey] = settings.holdDie
      prefs[vibrateScoreKey] = settings.scoreCategory
      prefs[vibrateUndoKey] = settings.undoScore
    }
  }

  data class VibrationSettings(
    val rollDice: Boolean = true,
    val holdDie: Boolean = true,
    val scoreCategory: Boolean = true,
    val undoScore: Boolean = true,
  )

  data class PersistedData(
    val state: YahtzeeGameState,
    val lastPlayerNames: List<String>,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val fullScreenEnabled: Boolean = true,
    val vibrationSettings: VibrationSettings = VibrationSettings(),
  )

  private fun encodeStringList(items: List<String>): String =
    JSONArray().apply { items.forEach(::put) }.toString()

  private fun decodeStringList(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    val array = JSONArray(raw)
    return List(array.length()) { array.getString(it) }
  }

  private fun encodeState(state: YahtzeeGameState): String =
    JSONObject()
      .apply {
        put("phase", state.phase.name)
        put("currentPlayerIndex", state.currentPlayerIndex)
        put("dice", JSONArray().apply { state.dice.forEach(::put) })
        put("held", JSONArray().apply { state.held.forEach(::put) })
        put("rollCount", state.rollCount)
        put("rollSequence", state.rollSequence)
        put("players", encodePlayers(state.players))
        state.lastScoreSnapshot?.let { snap -> put("lastScoreSnapshot", encodeSnapshot(snap)) }
      }
      .toString()

  private fun decodeState(raw: String): YahtzeeGameState {
    val obj = JSONObject(raw)
    val phase = runCatching {
      GamePhase.valueOf(obj.getString("phase"))
    }
      .getOrDefault(GamePhase.SETUP)
    val players = decodePlayers(obj.optJSONArray("players") ?: JSONArray())
    if (phase != GamePhase.SETUP && players.isEmpty()) {
      return YahtzeeGameState(phase = GamePhase.SETUP)
    }
    val diceArray = obj.optJSONArray("dice")
    val dice =
      if (diceArray != null && diceArray.length() == YahtzeeRules.DICE_COUNT) {
        List(YahtzeeRules.DICE_COUNT) { diceArray.getInt(it).coerceIn(1, 6) }
      } else {
        List(YahtzeeRules.DICE_COUNT) { 1 }
      }
    val heldArray = obj.optJSONArray("held")
    val held =
      if (heldArray != null && heldArray.length() == YahtzeeRules.DICE_COUNT) {
        List(YahtzeeRules.DICE_COUNT) { heldArray.getBoolean(it) }
      } else {
        List(YahtzeeRules.DICE_COUNT) { false }
      }
    val lastScoreSnapshot =
      obj.optJSONObject("lastScoreSnapshot")?.let { snapObj -> decodeSnapshot(snapObj) }
    val currentIndex =
      if (players.isEmpty()) 0
      else obj.optInt("currentPlayerIndex", 0).coerceIn(0, players.lastIndex)
    return YahtzeeGameState(
      phase = phase,
      players = players,
      currentPlayerIndex = currentIndex,
      dice = dice,
      held = held,
      rollCount = obj.optInt("rollCount", 0).coerceIn(0, YahtzeeRules.MAX_ROLLS_PER_TURN),
      rollSequence = obj.optInt("rollSequence", 0),
      lastScoreSnapshot = lastScoreSnapshot,
    )
  }

  private fun encodeSnapshot(snapshot: TurnSnapshot): JSONObject =
    JSONObject().apply {
      put("players", encodePlayers(snapshot.players))
      put("currentPlayerIndex", snapshot.currentPlayerIndex)
      put("dice", JSONArray().apply { snapshot.dice.forEach(::put) })
      put("held", JSONArray().apply { snapshot.held.forEach(::put) })
      put("rollCount", snapshot.rollCount)
    }

  private fun decodeSnapshot(obj: JSONObject): TurnSnapshot {
    val players = decodePlayers(obj.getJSONArray("players"))
    val diceArray = obj.getJSONArray("dice")
    val heldArray = obj.getJSONArray("held")
    return TurnSnapshot(
      players = players,
      currentPlayerIndex = obj.getInt("currentPlayerIndex").coerceIn(0, players.lastIndex),
      dice = List(YahtzeeRules.DICE_COUNT) { diceArray.getInt(it).coerceIn(1, 6) },
      held = List(YahtzeeRules.DICE_COUNT) { heldArray.getBoolean(it) },
      rollCount = obj.getInt("rollCount").coerceIn(0, YahtzeeRules.MAX_ROLLS_PER_TURN),
    )
  }

  private fun encodePlayers(players: List<PlayerScorecard>): JSONArray =
    JSONArray().apply {
      players.forEach { card ->
        put(
          JSONObject().apply {
            put("name", card.name)
            put(
              "scores",
              JSONObject().apply {
                card.scores.forEach { (category, points) -> put(category.name, points) }
              },
            )
          },
        )
      }
    }

  private fun decodePlayers(array: JSONArray): List<PlayerScorecard> =
    List(array.length()) { idx ->
      val obj = array.getJSONObject(idx)
      val scoresObj = obj.optJSONObject("scores") ?: JSONObject()
      val scores = buildMap {
        val keys = scoresObj.keys()
        while (keys.hasNext()) {
          val key = keys.next()
          val category = YahtzeeCategory.entries.firstOrNull { it.name == key }
          if (category != null) {
            put(category, scoresObj.getInt(key))
          }
        }
      }
      PlayerScorecard(
        name = obj.getString("name"),
        scores = scores,
      )
    }
}
