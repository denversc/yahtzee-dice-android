package com.yahtzeedice.app.engine

/** Intelligence tiers for bot players, ordered from weakest to strongest. */
enum class BotIntelligence(
  val displayName: String,
) {
  MONKEY("Monkey"),
  BEGINNER("Beginner"),
  INTERMEDIATE("Intermediate"),
  ADVANCED("Advanced"),
  EXPERT("Expert"),
}

/** Identifies whether a player slot is controlled by a human or a bot. */
sealed interface PlayerType {
  data object Human : PlayerType

  data class Bot(
    val intelligence: BotIntelligence,
  ) : PlayerType
}

val PlayerType.isBot: Boolean
  get() = this is PlayerType.Bot

val PlayerType.botIntelligenceOrNull: BotIntelligence?
  get() = (this as? PlayerType.Bot)?.intelligence

/** A player entry configured on the Setup screen prior to starting a game. */
data class SetupPlayer(
  val name: String,
  val type: PlayerType = PlayerType.Human,
  val colorIndex: Int = 0,
  val profileId: Long? = null,
) {
  val isBot: Boolean
    get() = type.isBot

  val botIntelligence: BotIntelligence?
    get() = type.botIntelligenceOrNull
}
