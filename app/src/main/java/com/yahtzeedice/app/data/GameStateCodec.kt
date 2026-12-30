package com.yahtzeedice.app.data

import com.yahtzeedice.app.bot.BeginnerPersonality
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerScorecard
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.TurnSnapshot
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules
import com.yahtzeedice.app.engine.botIntelligenceOrNull
import com.yahtzeedice.app.engine.isBot
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

data class GameSession(
  val state: YahtzeeGameState = YahtzeeGameState(),
  val lastScoredCells: List<LastScoredCell> = emptyList(),
  val lastPlayers: List<SetupPlayer> = SetupPlayers.DEFAULT_PLAYERS,
  val botPersonalities: Map<Int, BeginnerPersonality> = emptyMap(),
)

object GameStateCodec {
  private const val PLAYER_TYPE_HUMAN = "HUMAN"
  private const val PLAYER_TYPE_BOT = "BOT"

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
    lastScoredCells: List<LastScoredCell>,
    lastPlayers: List<SetupPlayer>,
    botPersonalities: Map<Int, BeginnerPersonality> = emptyMap(),
  ): String =
    json.encodeToString(
      GameSessionDto(
        state = state.toDto(),
        lastScoredCells =
          if (lastScoredCells.isEmpty()) {
            null
          } else {
            json.encodeToJsonElement(lastScoredCells.map { it.toDto() })
          },
        lastScored = lastScoredCells.lastOrNull()?.let { json.encodeToJsonElement(it.toDto()) },
        lastPlayers = lastPlayers.map { it.toDto() },
        lastPlayerNames = lastPlayers.map { it.name },
        botPersonalities =
          if (botPersonalities.isEmpty()) {
            null
          } else {
            json.encodeToJsonElement(
              botPersonalities.entries.associate { (index, personality) ->
                index.toString() to personality.name
              },
            )
          },
      ),
    )

  fun decodeSession(raw: String?): GameSession {
    if (raw.isNullOrBlank()) return GameSession()
    val dto =
      runCatching { json.decodeFromString<GameSessionDto>(raw) }.getOrNull() ?: return GameSession()
    val state = decodeState(dto.state)
    val lastScoredCells = decodeLastScoredCells(dto.lastScoredCells, dto.lastScored, state)
    val lastPlayers = decodeLastPlayers(dto)
    val botPersonalities = decodeBotPersonalities(dto.botPersonalities, state)
    return GameSession(
      state = state,
      lastScoredCells = lastScoredCells,
      lastPlayers = lastPlayers,
      botPersonalities = botPersonalities,
    )
  }

  private fun decodeLastPlayers(dto: GameSessionDto): List<SetupPlayer> {
    if (dto.lastPlayers.isNotEmpty()) {
      val decoded =
        dto.lastPlayers
          .asSequence()
          .filter { it.name.isNotBlank() }
          .take(YahtzeeRules.MAX_PLAYERS)
          .map {
            SetupPlayer(
              name = it.name.take(SetupPlayers.MAX_PLAYER_NAME_LENGTH),
              type = decodePlayerType(it.type, it.botIntelligence),
            )
          }
          .toList()
      if (decoded.isNotEmpty()) return decoded
    }
    return dto.lastPlayerNames
      .asSequence()
      .filter { it.isNotBlank() }
      .take(YahtzeeRules.MAX_PLAYERS)
      .map {
        SetupPlayer(
          name = it.take(SetupPlayers.MAX_PLAYER_NAME_LENGTH),
          type = PlayerType.Human,
        )
      }
      .toList()
      .ifEmpty { SetupPlayers.DEFAULT_PLAYERS }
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
    val showDiceBeforeRoll = phase == GamePhase.PLAYING && rollCount == 0 && dto.showDiceBeforeRoll
    val lastScoreSnapshot =
      if (phase == GamePhase.SETUP || players.any { it.isBot }) {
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
      showDiceBeforeRoll = showDiceBeforeRoll,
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
    if (players.any { it.isBot }) return null
    if (dto.currentPlayerIndex !in players.indices) return null
    return TurnSnapshot(
      players = players,
      currentPlayerIndex = dto.currentPlayerIndex,
      dice = dto.dice,
      held = dto.held,
      rollCount = dto.rollCount,
    )
  }

  private fun decodeLastScoredCells(
    listElement: JsonElement?,
    singleElement: JsonElement?,
    state: YahtzeeGameState,
  ): List<LastScoredCell> {
    if (state.phase != GamePhase.PLAYING) return emptyList()
    if (listElement != null && listElement !is JsonNull) {
      val dtos =
        runCatching { json.decodeFromJsonElement<List<LastScoredCellDto>>(listElement) }.getOrNull()
          ?: return emptyList()
      val valid = mutableListOf<LastScoredCell>()
      for (dto in dtos) {
        val cell = validateLastScoredCell(dto, state) ?: continue
        valid.removeAll { it.playerIndex == cell.playerIndex }
        valid.add(cell)
      }
      return valid
    }
    val legacySingle = decodeSingleLastScored(singleElement, state)
    return if (legacySingle != null) listOf(legacySingle) else emptyList()
  }

  private fun decodeSingleLastScored(
    element: JsonElement?,
    state: YahtzeeGameState,
  ): LastScoredCell? {
    if (element == null || element is JsonNull) return null
    val dto =
      runCatching { json.decodeFromJsonElement<LastScoredCellDto>(element) }.getOrNull()
        ?: return null
    return validateLastScoredCell(dto, state)
  }

  private fun validateLastScoredCell(
    dto: LastScoredCellDto,
    state: YahtzeeGameState,
  ): LastScoredCell? {
    val category = YahtzeeCategory.entries.firstOrNull { it.name == dto.category } ?: return null
    if (dto.playerIndex !in state.players.indices) return null
    if (state.players[dto.playerIndex].scores[category] == null) return null
    return LastScoredCell(playerIndex = dto.playerIndex, category = category)
  }

  private fun decodeBotPersonalities(
    element: JsonElement?,
    state: YahtzeeGameState,
  ): Map<Int, BeginnerPersonality> {
    if (element == null || element is JsonNull) return emptyMap()
    val rawMap =
      runCatching { json.decodeFromJsonElement<Map<String, String>>(element) }.getOrNull()
        ?: return emptyMap()
    return buildMap {
      for ((rawIndex, rawPersonality) in rawMap) {
        val playerIndex = rawIndex.toIntOrNull() ?: continue
        if (playerIndex !in state.players.indices) continue
        if (state.players[playerIndex].botIntelligence != BotIntelligence.BEGINNER) continue
        val personality =
          BeginnerPersonality.entries.firstOrNull { it.name == rawPersonality } ?: continue
        put(playerIndex, personality)
      }
    }
  }

  private fun decodePlayers(dtos: List<PlayerScorecardDto>): List<PlayerScorecard> =
    dtos.take(YahtzeeRules.MAX_PLAYERS).mapIndexed { index, dto ->
      val type = decodePlayerType(dto.type, dto.botIntelligence)
      val fallbackName = if (type.isBot) "Bot ${index + 1}" else "Player ${index + 1}"
      val scores = buildMap {
        for ((key, points) in dto.scores) {
          val category = YahtzeeCategory.entries.firstOrNull { it.name == key }
          if (category != null && points >= 0) {
            put(category, points)
          }
        }
      }
      PlayerScorecard(
        name = dto.name.ifBlank { fallbackName }.take(SetupPlayers.MAX_PLAYER_NAME_LENGTH),
        scores = scores,
        type = type,
      )
    }

  private fun decodePlayerType(rawType: String?, rawIntelligence: String?): PlayerType {
    if (rawType != PLAYER_TYPE_BOT) return PlayerType.Human
    val intelligence =
      BotIntelligence.entries.firstOrNull { it.name == rawIntelligence }
        ?: SetupPlayers.DEFAULT_BOT_INTELLIGENCE
    return PlayerType.Bot(intelligence)
  }

  private fun PlayerType.toDtoType(): String = if (isBot) PLAYER_TYPE_BOT else PLAYER_TYPE_HUMAN

  private fun PlayerType.toDtoIntelligence(): String? = botIntelligenceOrNull?.name

  private fun YahtzeeGameState.toDto(): GameStateDto =
    GameStateDto(
      phase = phase.name,
      players = players.map { it.toDto() },
      currentPlayerIndex = currentPlayerIndex,
      dice = dice,
      held = held,
      rollCount = rollCount,
      rollSequence = rollSequence,
      showDiceBeforeRoll = showDiceBeforeRoll,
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
      type = type.toDtoType(),
      botIntelligence = type.toDtoIntelligence(),
    )

  private fun SetupPlayer.toDto(): SetupPlayerDto =
    SetupPlayerDto(
      name = name,
      type = type.toDtoType(),
      botIntelligence = type.toDtoIntelligence(),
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
  @SerialName("last_scored_cells") val lastScoredCells: JsonElement? = null,
  @SerialName("last_scored") val lastScored: JsonElement? = null,
  @SerialName("last_players") val lastPlayers: List<SetupPlayerDto> = emptyList(),
  @SerialName("last_player_names") val lastPlayerNames: List<String> = emptyList(),
  @SerialName("bot_personalities") val botPersonalities: JsonElement? = null,
)

@Serializable
private data class SetupPlayerDto(
  @SerialName("name") val name: String,
  @SerialName("type") val type: String? = null,
  @SerialName("bot_intelligence") val botIntelligence: String? = null,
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
  @SerialName("show_dice_before_roll") val showDiceBeforeRoll: Boolean = false,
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
  @SerialName("type") val type: String? = null,
  @SerialName("bot_intelligence") val botIntelligence: String? = null,
)

@Serializable
private data class LastScoredCellDto(
  @SerialName("player_index") val playerIndex: Int,
  @SerialName("category") val category: String,
)
