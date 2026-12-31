package com.yahtzeedice.app.data

import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.engine.BotIntelligence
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
enum class DefaultBotIntelligenceSetting {
  @SerialName("LAST_USED") LAST_USED,
  @SerialName("MONKEY") MONKEY,
  @SerialName("BEGINNER") BEGINNER,
  @SerialName("INTERMEDIATE") INTERMEDIATE,
  @SerialName("EXPERT") EXPERT,
}

@Serializable
data class BotSettings(
  @SerialName("commentary_enabled") val commentaryEnabled: Boolean = true,
  @SerialName("turn_animation_enabled") val turnAnimationEnabled: Boolean = true,
  @SerialName("default_intelligence")
  val defaultIntelligence: DefaultBotIntelligenceSetting = DefaultBotIntelligenceSetting.LAST_USED,
  @SerialName("last_used_intelligence") val lastUsedIntelligence: BotIntelligence? = null,
) {
  fun resolvedDefaultIntelligence(): BotIntelligence =
    when (defaultIntelligence) {
      DefaultBotIntelligenceSetting.LAST_USED -> lastUsedIntelligence ?: BotIntelligence.BEGINNER
      DefaultBotIntelligenceSetting.MONKEY -> BotIntelligence.MONKEY
      DefaultBotIntelligenceSetting.BEGINNER -> BotIntelligence.BEGINNER
      DefaultBotIntelligenceSetting.INTERMEDIATE -> BotIntelligence.INTERMEDIATE
      DefaultBotIntelligenceSetting.EXPERT -> BotIntelligence.EXPERT
    }
}

@Serializable
data class ActionFeedbackSettings(
  @SerialName("roll_dice") val rollDice: Boolean = true,
  @SerialName("hold_die") val holdDie: Boolean = true,
  @SerialName("score_category") val scoreCategory: Boolean = true,
  @SerialName("undo_score") val undoScore: Boolean = true,
)

@Serializable
data class VibrationSettings(
  @SerialName("actions") val actions: ActionFeedbackSettings = ActionFeedbackSettings(),
  @SerialName("after_bot_turn") val afterBotTurn: Boolean = true,
)

@Serializable
data class AppSettings(
  @SerialName("theme_mode") val themeMode: ThemeMode = ThemeMode.SYSTEM,
  @SerialName("hide_status_bar") val hideStatusBar: Boolean = true,
  @SerialName("roll_animation_enabled") val rollAnimationEnabled: Boolean = true,
  @SerialName("bots") val bots: BotSettings = BotSettings(),
  @SerialName("vibration") val vibration: VibrationSettings = VibrationSettings(),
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
  val isSetupOpen: Boolean = false,
  val draftSetupPlayers: List<SetupPlayer>? = null,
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
