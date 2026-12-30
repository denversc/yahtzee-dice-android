package com.yahtzeedice.app.engine

/** Pure-JVM helpers for editing the player roster during game setup. */
object SetupPlayers {
  const val MAX_PLAYER_NAME_LENGTH = 100
  val DEFAULT_BOT_INTELLIGENCE: BotIntelligence = BotIntelligence.MONKEY
  val DEFAULT_PLAYERS: List<SetupPlayer> =
    listOf(SetupPlayer(name = "Player 1", type = PlayerType.Human))

  private val DEFAULT_HUMAN_NAME_REGEX = Regex("^Player [1-9]\\d*$")
  private val DEFAULT_BOT_NAME_REGEX = Regex("^Bot [1-9]\\d*$")

  fun canAdd(players: List<SetupPlayer>): Boolean = players.size < YahtzeeRules.MAX_PLAYERS

  fun canRemove(players: List<SetupPlayer>): Boolean = players.size > YahtzeeRules.MIN_PLAYERS

  fun updateName(players: List<SetupPlayer>, index: Int, name: String): List<SetupPlayer> {
    if (index !in players.indices) return players
    val clamped = name.take(MAX_PLAYER_NAME_LENGTH)
    if (players[index].name == clamped) return players
    return players.toMutableList().apply { this[index] = this[index].copy(name = clamped) }
  }

  fun addHuman(players: List<SetupPlayer>): List<SetupPlayer> {
    if (!canAdd(players)) return players
    val nextName = nextDefaultName(players, prefix = "Player")
    return players + SetupPlayer(name = nextName, type = PlayerType.Human)
  }

  fun addBot(
    players: List<SetupPlayer>,
    intelligence: BotIntelligence = DEFAULT_BOT_INTELLIGENCE,
  ): List<SetupPlayer> {
    if (!canAdd(players)) return players
    val nextName = nextDefaultName(players, prefix = "Bot")
    return players + SetupPlayer(name = nextName, type = PlayerType.Bot(intelligence))
  }

  fun updateType(players: List<SetupPlayer>, index: Int, type: PlayerType): List<SetupPlayer> {
    if (index !in players.indices) return players
    val current = players[index]
    if (current.type == type) return players

    val trimmed = current.name.trim()
    val nextName =
      when {
        !current.isBot && type.isBot ->
          if (trimmed.isEmpty() || DEFAULT_HUMAN_NAME_REGEX.matches(trimmed)) {
            nextDefaultName(players, prefix = "Bot", excludeIndex = index)
          } else {
            current.name
          }
        current.isBot && !type.isBot ->
          if (trimmed.isEmpty() || DEFAULT_BOT_NAME_REGEX.matches(trimmed)) {
            nextDefaultName(players, prefix = "Player", excludeIndex = index)
          } else {
            current.name
          }
        else -> current.name
      }

    return players.toMutableList().apply {
      this[index] = current.copy(name = nextName, type = type)
    }
  }

  fun removePlayer(players: List<SetupPlayer>, index: Int): List<SetupPlayer> {
    if (!canRemove(players) || index !in players.indices) return players
    return players.toMutableList().apply { removeAt(index) }
  }

  private fun nextDefaultName(
    players: List<SetupPlayer>,
    prefix: String,
    excludeIndex: Int = -1,
  ): String {
    val existing =
      players
        .mapIndexedNotNull { idx, player -> if (idx == excludeIndex) null else player.name.trim() }
        .toSet()
    val nextNumber = generateSequence(1) { it + 1 }.first { "$prefix $it" !in existing }
    return "$prefix $nextNumber"
  }
}
