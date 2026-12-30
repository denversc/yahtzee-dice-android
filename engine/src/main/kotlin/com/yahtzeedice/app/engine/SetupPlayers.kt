package com.yahtzeedice.app.engine

/** Pure-JVM helpers for editing the player roster during game setup. */
object SetupPlayers {
  const val MAX_PLAYER_NAME_LENGTH = 100

  fun canAdd(names: List<String>): Boolean = names.size < YahtzeeRules.MAX_PLAYERS

  fun canRemove(names: List<String>): Boolean = names.size > YahtzeeRules.MIN_PLAYERS

  fun updateName(names: List<String>, index: Int, name: String): List<String> {
    if (index !in names.indices) return names
    val clamped = name.take(MAX_PLAYER_NAME_LENGTH)
    if (names[index] == clamped) return names
    return names.toMutableList().apply { this[index] = clamped }
  }

  fun addPlayer(names: List<String>): List<String> {
    if (!canAdd(names)) return names
    val existing = names.map { it.trim() }.toSet()
    val nextNumber = generateSequence(1) { it + 1 }.first { "Player $it" !in existing }
    return names + "Player $nextNumber"
  }

  fun removePlayer(names: List<String>, index: Int): List<String> {
    if (!canRemove(names) || index !in names.indices) return names
    return names.toMutableList().apply { removeAt(index) }
  }
}
