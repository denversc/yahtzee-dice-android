package com.yahtzeedice.app.data

import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ThemeMode {
  @SerialName("LIGHT") LIGHT,
  @SerialName("DARK") DARK,
  @SerialName("SYSTEM") SYSTEM,
}

@Serializable
data class ActionFeedbackSettings(
  @SerialName("roll_dice") val rollDice: Boolean = true,
  @SerialName("hold_die") val holdDie: Boolean = true,
  @SerialName("score_category") val scoreCategory: Boolean = true,
  @SerialName("undo_score") val undoScore: Boolean = true,
)

@Serializable
data class AppSettings(
  @SerialName("theme_mode") val themeMode: ThemeMode = ThemeMode.SYSTEM,
  @SerialName("full_screen_enabled") val fullScreenEnabled: Boolean = true,
  @SerialName("roll_animation_enabled") val rollAnimationEnabled: Boolean = true,
  @SerialName("bot_commentary_enabled") val botCommentaryEnabled: Boolean = true,
  @SerialName("bot_turn_animation_enabled") val botTurnAnimationEnabled: Boolean = true,
  @SerialName("vibration") val vibration: ActionFeedbackSettings = ActionFeedbackSettings(),
  @SerialName("vibrate_after_bot_turn") val vibrateAfterBotTurn: Boolean = true,
  @SerialName("sound") val sound: ActionFeedbackSettings = ActionFeedbackSettings(),
)

data class LastScoredCell(
  val playerIndex: Int,
  val category: YahtzeeCategory,
)

data class GameSession(
  val state: YahtzeeGameState = YahtzeeGameState(),
  val lastScoredCells: List<LastScoredCell> = emptyList(),
  val lastPlayers: List<SetupPlayer> = SetupPlayers.DEFAULT_PLAYERS,
  val botProfiles: Map<Int, BotProfile> = emptyMap(),
)

data class PersistedData(
  val session: GameSession = GameSession(),
  val settings: AppSettings = AppSettings(),
)

interface GamePersistence {
  suspend fun load(): PersistedData

  suspend fun saveSession(session: GameSession)

  suspend fun saveSettings(settings: AppSettings)
}
