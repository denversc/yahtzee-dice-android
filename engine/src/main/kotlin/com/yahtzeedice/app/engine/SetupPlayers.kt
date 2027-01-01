package com.yahtzeedice.app.engine

/** Pure-JVM helpers for editing the player roster during game setup. */
object SetupPlayers {
  const val MAX_PLAYER_NAME_LENGTH = 100
  const val COLOR_SLOT_COUNT = 6
  val DEFAULT_BOT_INTELLIGENCE: BotIntelligence = BotIntelligence.MONKEY
  val DEFAULT_PLAYERS: List<SetupPlayer> =
    listOf(
      SetupPlayer(
        name = defaultName(PlayerType.Human, 1),
        type = PlayerType.Human,
        colorIndex = 0,
      ),
    )

  private val DEFAULT_HUMAN_NAME_REGEX = Regex("^Player [1-9]\\d*$")

  fun defaultName(type: PlayerType, number: Int): String =
    "${if (type.isBot) "Bot" else "Player"} $number"

  fun isDefaultHumanName(name: String): Boolean = DEFAULT_HUMAN_NAME_REGEX.matches(name.trim())

  fun canAdd(players: List<SetupPlayer>): Boolean = players.size < YahtzeeRules.MAX_PLAYERS

  fun unanimousBotIntelligence(players: List<SetupPlayer>): BotIntelligence? {
    var common: BotIntelligence? = null
    for (player in players) {
      val tier = player.botIntelligence ?: continue
      if (common == null) {
        common = tier
      } else if (common != tier) {
        return null
      }
    }
    return common
  }

  fun updateName(players: List<SetupPlayer>, index: Int, name: String): List<SetupPlayer> {
    if (index !in players.indices) return players
    if (players[index].isBot || players[index].profileId != null) return players
    val clamped = name.take(MAX_PLAYER_NAME_LENGTH)
    if (players[index].name == clamped) return players
    return players.toMutableList().apply { this[index] = this[index].copy(name = clamped) }
  }

  fun replaceWithProfile(
    players: List<SetupPlayer>,
    index: Int,
    name: String,
    profileId: Long,
    colorIndex: Int,
  ): List<SetupPlayer> {
    if (index !in players.indices) return players
    val current = players[index]
    if (current.isBot) return players
    if (
      players.indices.any {
        it != index && !players[it].isBot && players[it].profileId == profileId
      }
    ) {
      return players
    }
    val next =
      current.copy(
        name = name.take(MAX_PLAYER_NAME_LENGTH),
        colorIndex = Math.floorMod(colorIndex, COLOR_SLOT_COUNT),
        profileId = profileId,
      )
    if (current == next) return players
    return players.toMutableList().apply { this[index] = next }
  }

  fun addHuman(players: List<SetupPlayer>): List<SetupPlayer> = addPlayer(players, PlayerType.Human)

  fun addBot(
    players: List<SetupPlayer>,
    intelligence: BotIntelligence = DEFAULT_BOT_INTELLIGENCE,
  ): List<SetupPlayer> = addPlayer(players, PlayerType.Bot(intelligence))

  fun updateBotIntelligence(
    players: List<SetupPlayer>,
    index: Int,
    intelligence: BotIntelligence,
  ): List<SetupPlayer> {
    if (index !in players.indices) return players
    val current = players[index]
    if (!current.isBot) return players
    val nextType = PlayerType.Bot(intelligence)
    if (current.type == nextType) return players
    return players.toMutableList().apply {
      this[index] = current.copy(type = nextType, profileId = null)
    }
  }

  fun updateColor(players: List<SetupPlayer>, index: Int, colorIndex: Int): List<SetupPlayer> {
    if (index !in players.indices) return players
    val normalized = Math.floorMod(colorIndex, COLOR_SLOT_COUNT)
    if (players[index].colorIndex == normalized) return players
    return players.toMutableList().apply { this[index] = this[index].copy(colorIndex = normalized) }
  }

  fun movePlayer(players: List<SetupPlayer>, fromIndex: Int, toIndex: Int): List<SetupPlayer> {
    if (fromIndex !in players.indices || toIndex !in players.indices || fromIndex == toIndex) {
      return players
    }
    return players.toMutableList().apply {
      val moved = removeAt(fromIndex)
      add(toIndex, moved)
    }
  }

  fun removePlayer(players: List<SetupPlayer>, index: Int): List<SetupPlayer> {
    if (index !in players.indices) return players
    return players.toMutableList().apply { removeAt(index) }
  }

  private fun addPlayer(players: List<SetupPlayer>, type: PlayerType): List<SetupPlayer> {
    if (!canAdd(players)) return players
    val nextName = nextDefaultName(players, type = type)
    val nextColor = nextUnusedColorIndex(players)
    return players + SetupPlayer(name = nextName, type = type, colorIndex = nextColor)
  }

  private fun nextUnusedColorIndex(players: List<SetupPlayer>): Int {
    val used = players.map { Math.floorMod(it.colorIndex, COLOR_SLOT_COUNT) }.toSet()
    return (0 until COLOR_SLOT_COUNT).firstOrNull { it !in used }
      ?: (players.size % COLOR_SLOT_COUNT)
  }

  private fun nextDefaultName(
    players: List<SetupPlayer>,
    type: PlayerType,
  ): String {
    val existing = players.map { it.name.trim() }.toSet()
    return generateSequence(1) { it + 1 }.map { defaultName(type, it) }.first { it !in existing }
  }
}
