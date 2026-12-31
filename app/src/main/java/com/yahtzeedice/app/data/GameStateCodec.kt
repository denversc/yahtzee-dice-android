package com.yahtzeedice.app.data

import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.bot.BotStrategies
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
import kotlin.enums.enumEntries
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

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

  fun encodeSession(session: GameSession): String =
    json.encodeToString(
      GameSessionDto(
        state = session.state.toDto(),
        lastScoredCells =
          if (session.lastScoredCells.isEmpty()) {
            null
          } else {
            json.encodeToJsonElement(session.lastScoredCells.map { it.toDto() })
          },
        lastPlayers = session.lastPlayers.map { it.toDto() },
        botProfiles =
          if (session.botProfiles.isEmpty()) {
            null
          } else {
            json.encodeToJsonElement(
              session.botProfiles.entries.associate { (index, profile) ->
                index.toString() to BotStrategies.encodeProfile(profile)
              },
            )
          },
        isSetupOpen = session.isSetupOpen,
        draftSetupPlayers = session.draftSetupPlayers?.map { it.toDto() },
        draftDefaultBotIntelligence = session.draftDefaultBotIntelligence?.name,
        draftLastAddedBotIndex = session.draftLastAddedBotIndex,
        draftHasAddedBot = session.draftHasAddedBot,
      ),
    )

  fun decodeSession(raw: String?): GameSession {
    if (raw.isNullOrBlank()) return GameSession()
    val dto =
      runCatching { json.decodeFromString<GameSessionDto>(raw) }.getOrNull() ?: return GameSession()
    val state = decodeState(dto.state)
    val lastScoredCells = decodeLastScoredCells(dto.lastScoredCells, state)
    val lastPlayers = decodeLastPlayers(dto.lastPlayers)
    val botProfiles = decodeBotProfiles(dto.botProfiles, state)
    val draftSetupPlayers = dto.draftSetupPlayers?.let(::decodeDraftSetupPlayers)
    val draftDefaultBotIntelligence =
      enumValueOrNull<BotIntelligence>(dto.draftDefaultBotIntelligence)
    val draftLastAddedBotIndex =
      dto.draftLastAddedBotIndex?.takeIf { idx ->
        draftSetupPlayers != null &&
          idx in draftSetupPlayers.indices &&
          draftSetupPlayers[idx].isBot
      }
    return GameSession(
      state = state,
      lastScoredCells = lastScoredCells,
      lastPlayers = lastPlayers,
      botProfiles = botProfiles,
      isSetupOpen = dto.isSetupOpen,
      draftSetupPlayers = draftSetupPlayers,
      draftDefaultBotIntelligence = draftDefaultBotIntelligence,
      draftLastAddedBotIndex = draftLastAddedBotIndex,
      draftHasAddedBot = dto.draftHasAddedBot,
    )
  }

  private inline fun <reified T> decodeElementOrNull(element: JsonElement?): T? {
    if (element == null || element is JsonNull) return null
    return runCatching { json.decodeFromJsonElement<T>(element) }.getOrNull()
  }

  private inline fun <reified E : Enum<E>> enumValueOrNull(name: String?): E? {
    if (name == null) return null
    return enumEntries<E>().firstOrNull { it.name == name }
  }

  private fun decodeLastPlayers(dtos: List<SetupPlayerDto>): List<SetupPlayer> =
    decodeDraftSetupPlayers(dtos).ifEmpty { SetupPlayers.DEFAULT_PLAYERS }

  private fun decodeDraftSetupPlayers(dtos: List<SetupPlayerDto>): List<SetupPlayer> =
    dtos
      .asSequence()
      .filter { it.name.isNotBlank() }
      .take(YahtzeeRules.MAX_PLAYERS)
      .mapIndexed { index, dto ->
        val rawColor = dto.colorIndex ?: index
        SetupPlayer(
          name = dto.name.take(SetupPlayers.MAX_PLAYER_NAME_LENGTH),
          type = decodePlayerType(dto.type, dto.botIntelligence),
          colorIndex = Math.floorMod(rawColor, SetupPlayers.COLOR_SLOT_COUNT),
        )
      }
      .toList()

  private fun decodeState(dto: GameStateDto?): YahtzeeGameState {
    if (dto == null) return YahtzeeGameState()
    val phase = enumValueOrNull<GamePhase>(dto.phase) ?: GamePhase.SETUP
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
    val dto = decodeElementOrNull<TurnSnapshotDto>(element) ?: return null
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
    element: JsonElement?,
    state: YahtzeeGameState,
  ): List<LastScoredCell> {
    if (state.phase != GamePhase.PLAYING) return emptyList()
    val items = decodeElementOrNull<List<JsonElement>>(element) ?: return emptyList()
    val valid = mutableListOf<LastScoredCell>()
    for (item in items) {
      val dto = decodeElementOrNull<LastScoredCellDto>(item) ?: continue
      val cell = validateLastScoredCell(dto, state) ?: continue
      valid.removeAll { it.playerIndex == cell.playerIndex }
      valid.add(cell)
    }
    return valid
  }

  private fun validateLastScoredCell(
    dto: LastScoredCellDto,
    state: YahtzeeGameState,
  ): LastScoredCell? {
    val category = enumValueOrNull<YahtzeeCategory>(dto.category) ?: return null
    if (dto.playerIndex !in state.players.indices) return null
    if (state.players[dto.playerIndex].scores[category] == null) return null
    return LastScoredCell(playerIndex = dto.playerIndex, category = category)
  }

  private fun decodeBotProfiles(
    element: JsonElement?,
    state: YahtzeeGameState,
  ): Map<Int, BotProfile> {
    val rawMap = decodeElementOrNull<Map<String, JsonElement>>(element) ?: return emptyMap()
    return buildMap {
      for ((rawIndex, rawValue) in rawMap) {
        val playerIndex = rawIndex.toIntOrNull() ?: continue
        val intelligence = state.players.getOrNull(playerIndex)?.botIntelligence ?: continue
        val rawToken = decodeElementOrNull<String>(rawValue) ?: continue
        val profile = BotStrategies.decodeProfile(intelligence, rawToken) ?: continue
        put(playerIndex, profile)
      }
    }
  }

  private fun decodePlayers(dtos: List<PlayerScorecardDto>): List<PlayerScorecard> =
    dtos.take(YahtzeeRules.MAX_PLAYERS).mapIndexed { index, dto ->
      val type = decodePlayerType(dto.type, dto.botIntelligence)
      val fallbackName = SetupPlayers.defaultName(type, index + 1)
      val scores = buildMap {
        for ((key, points) in dto.scores) {
          val category = enumValueOrNull<YahtzeeCategory>(key)
          if (category != null && points >= 0) {
            put(category, points)
          }
        }
      }
      val rawColor = dto.colorIndex ?: index
      PlayerScorecard(
        name = dto.name.ifBlank { fallbackName }.take(SetupPlayers.MAX_PLAYER_NAME_LENGTH),
        scores = scores,
        type = type,
        colorIndex = Math.floorMod(rawColor, SetupPlayers.COLOR_SLOT_COUNT),
      )
    }

  private fun decodePlayerType(rawType: String?, rawIntelligence: String?): PlayerType {
    if (rawType != PLAYER_TYPE_BOT) return PlayerType.Human
    val intelligence =
      enumValueOrNull<BotIntelligence>(rawIntelligence) ?: SetupPlayers.DEFAULT_BOT_INTELLIGENCE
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
      colorIndex = Math.floorMod(colorIndex, SetupPlayers.COLOR_SLOT_COUNT),
    )

  private fun SetupPlayer.toDto(): SetupPlayerDto =
    SetupPlayerDto(
      name = name,
      type = type.toDtoType(),
      botIntelligence = type.toDtoIntelligence(),
      colorIndex = Math.floorMod(colorIndex, SetupPlayers.COLOR_SLOT_COUNT),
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
  @SerialName("last_players") val lastPlayers: List<SetupPlayerDto> = emptyList(),
  @SerialName("bot_personalities") val botProfiles: JsonElement? = null,
  @SerialName("is_setup_open") val isSetupOpen: Boolean = false,
  @SerialName("draft_setup_players") val draftSetupPlayers: List<SetupPlayerDto>? = null,
  @SerialName("draft_default_bot_intelligence") val draftDefaultBotIntelligence: String? = null,
  @SerialName("draft_last_added_bot_index") val draftLastAddedBotIndex: Int? = null,
  @SerialName("draft_has_added_bot") val draftHasAddedBot: Boolean = false,
)

@Serializable
private data class SetupPlayerDto(
  @SerialName("name") val name: String,
  @SerialName("type") val type: String? = null,
  @SerialName("bot_intelligence") val botIntelligence: String? = null,
  @SerialName("color_index") val colorIndex: Int? = null,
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
  @SerialName("color_index") val colorIndex: Int? = null,
)

@Serializable
private data class LastScoredCellDto(
  @SerialName("player_index") val playerIndex: Int,
  @SerialName("category") val category: String,
)
