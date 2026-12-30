package com.yahtzeedice.app.data

import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.TurnSnapshot
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

data class GameSession(
  val state: YahtzeeGameState = YahtzeeGameState(),
  val lastScored: LastScoredCell? = null,
  val lastPlayerNames: List<String> = DEFAULT_PLAYER_NAMES,
) {
  companion object {
    val DEFAULT_PLAYER_NAMES: List<String> = listOf("Player 1")
  }
}

object GameStateCodec {
  private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  fun encodeSettings(settings: AppSettings): String = json.encodeToString(settings)

  fun decodeSettings(raw: String?): AppSettings {
    if (raw.isNullOrBlank()) return AppSettings()
    return runCatching { json.decodeFromString<AppSettings>(raw) }.getOrDefault(AppSettings())
  }

  fun encodeSession(
    state: YahtzeeGameState,
    lastScored: LastScoredCell?,
    lastPlayerNames: List<String>,
  ): String =
    json.encodeToString(
      GameSessionDto(
        state = state.toDto(),
        lastScored = lastScored?.let { json.encodeToJsonElement(it.toDto()) },
        lastPlayerNames = lastPlayerNames,
      ),
    )

  fun decodeSession(raw: String?): GameSession {
    if (raw.isNullOrBlank()) return GameSession()
    val dto =
      runCatching { json.decodeFromString<GameSessionDto>(raw) }.getOrNull() ?: return GameSession()
    val state = decodeState(dto.state)
    val lastScored = decodeLastScored(dto.lastScored, state)
    val lastPlayerNames =
      dto.lastPlayerNames
        .asSequence()
        .filter { it.isNotBlank() }
        .take(YahtzeeRules.MAX_PLAYERS)
        .map { it.take(SetupPlayers.MAX_PLAYER_NAME_LENGTH) }
        .toList()
        .ifEmpty { GameSession.DEFAULT_PLAYER_NAMES }
    return GameSession(
      state = state,
      lastScored = lastScored,
      lastPlayerNames = lastPlayerNames,
    )
  }

  private fun decodeState(dto: GameStateDto?): YahtzeeGameState {
    if (dto == null) return YahtzeeGameState()
    val phase = GamePhase.entries.firstOrNull { it.name == dto.phase } ?: GamePhase.SETUP
    val players = decodePlayers(dto.players)
    if (phase != GamePhase.SETUP && players.isEmpty()) {
      return YahtzeeGameState(phase = GamePhase.SETUP)
    }
    val dice =
      if (dto.dice.size == YahtzeeRules.DICE_COUNT) {
        dto.dice.map { it.coerceIn(1, 6) }
      } else {
        YahtzeeRules.INITIAL_DICE
      }
    val held =
      if (dto.held.size == YahtzeeRules.DICE_COUNT) {
        dto.held
      } else {
        YahtzeeRules.INITIAL_HELD
      }
    val currentIndex =
      if (players.isEmpty()) 0 else dto.currentPlayerIndex.coerceIn(0, players.lastIndex)
    val rollCount = dto.rollCount.coerceIn(0, YahtzeeRules.MAX_ROLLS_PER_TURN)
    val rollSequence = dto.rollSequence.coerceAtLeast(0)
    val lastScoreSnapshot =
      if (phase == GamePhase.SETUP) {
        null
      } else {
        decodeSnapshot(dto.lastScoreSnapshot)
      }
    return YahtzeeGameState(
      phase = phase,
      players = players,
      currentPlayerIndex = currentIndex,
      dice = dice,
      held = held,
      rollCount = rollCount,
      rollSequence = rollSequence,
      lastScoreSnapshot = lastScoreSnapshot,
    )
  }

  private fun decodeSnapshot(element: JsonElement?): TurnSnapshot? {
    if (element == null || element is JsonNull) return null
    val dto =
      runCatching { json.decodeFromJsonElement<TurnSnapshotDto>(element) }.getOrNull()
        ?: return null
    if (dto.players.isEmpty() || dto.players.size > YahtzeeRules.MAX_PLAYERS) return null
    if (dto.dice.size != YahtzeeRules.DICE_COUNT || dto.dice.any { it !in 1..6 }) return null
    if (dto.held.size != YahtzeeRules.DICE_COUNT) return null
    if (dto.rollCount !in 1..YahtzeeRules.MAX_ROLLS_PER_TURN) return null
    val players = decodePlayers(dto.players)
    if (dto.currentPlayerIndex !in players.indices) return null
    return TurnSnapshot(
      players = players,
      currentPlayerIndex = dto.currentPlayerIndex,
      dice = dto.dice,
      held = dto.held,
      rollCount = dto.rollCount,
    )
  }

  private fun decodeLastScored(
    element: JsonElement?,
    state: YahtzeeGameState,
  ): LastScoredCell? {
    if (element == null || element is JsonNull) return null
    if (state.phase != GamePhase.PLAYING) return null
    val dto =
      runCatching { json.decodeFromJsonElement<LastScoredCellDto>(element) }.getOrNull()
        ?: return null
    val category = YahtzeeCategory.entries.firstOrNull { it.name == dto.category } ?: return null
    if (dto.playerIndex !in state.players.indices) return null
    if (state.players[dto.playerIndex].scores[category] == null) return null
    return LastScoredCell(playerIndex = dto.playerIndex, category = category)
  }

  private fun decodePlayers(dtos: List<PlayerScorecardDto>): List<PlayerScorecard> =
    dtos.take(YahtzeeRules.MAX_PLAYERS).mapIndexed { index, dto ->
      val scores = buildMap {
        for ((key, points) in dto.scores) {
          val category = YahtzeeCategory.entries.firstOrNull { it.name == key }
          if (category != null && points >= 0) {
            put(category, points)
          }
        }
      }
      PlayerScorecard(
        name = dto.name.ifBlank { "Player ${index + 1}" }.take(SetupPlayers.MAX_PLAYER_NAME_LENGTH),
        scores = scores,
      )
    }

  private fun YahtzeeGameState.toDto(): GameStateDto =
    GameStateDto(
      phase = phase.name,
      players = players.map { it.toDto() },
      currentPlayerIndex = currentPlayerIndex,
      dice = dice,
      held = held,
      rollCount = rollCount,
      rollSequence = rollSequence,
      lastScoreSnapshot = lastScoreSnapshot?.let { json.encodeToJsonElement(it.toDto()) },
    )

  private fun TurnSnapshot.toDto(): TurnSnapshotDto =
    TurnSnapshotDto(
      players = players.map { it.toDto() },
      currentPlayerIndex = currentPlayerIndex,
      dice = dice,
      held = held,
      rollCount = rollCount,
    )

  private fun PlayerScorecard.toDto(): PlayerScorecardDto =
    PlayerScorecardDto(
      name = name,
      scores = scores.entries.associate { (category, points) -> category.name to points },
    )

  private fun LastScoredCell.toDto(): LastScoredCellDto =
    LastScoredCellDto(
      playerIndex = playerIndex,
      category = category.name,
    )
}

@Serializable
private data class GameSessionDto(
  @SerialName("state") val state: GameStateDto? = null,
  @SerialName("last_scored") val lastScored: JsonElement? = null,
  @SerialName("last_player_names") val lastPlayerNames: List<String> = emptyList(),
)

@Serializable
private data class GameStateDto(
  @SerialName("phase") val phase: String = GamePhase.SETUP.name,
  @SerialName("players") val players: List<PlayerScorecardDto> = emptyList(),
  @SerialName("current_player_index") val currentPlayerIndex: Int = 0,
  @SerialName("dice") val dice: List<Int> = YahtzeeRules.INITIAL_DICE,
  @SerialName("held") val held: List<Boolean> = YahtzeeRules.INITIAL_HELD,
  @SerialName("roll_count") val rollCount: Int = 0,
  @SerialName("roll_sequence") val rollSequence: Int = 0,
  @SerialName("last_score_snapshot") val lastScoreSnapshot: JsonElement? = null,
)

@Serializable
private data class TurnSnapshotDto(
  @SerialName("players") val players: List<PlayerScorecardDto>,
  @SerialName("current_player_index") val currentPlayerIndex: Int,
  @SerialName("dice") val dice: List<Int>,
  @SerialName("held") val held: List<Boolean>,
  @SerialName("roll_count") val rollCount: Int,
)

@Serializable
private data class PlayerScorecardDto(
  @SerialName("name") val name: String,
  @SerialName("scores") val scores: Map<String, Int> = emptyMap(),
)

@Serializable
private data class LastScoredCellDto(
  @SerialName("player_index") val playerIndex: Int,
  @SerialName("category") val category: String,
)
