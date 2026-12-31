package com.yahtzeedice.app.data

import com.yahtzeedice.app.bot.BotProfile
import com.yahtzeedice.app.bot.BotTemperament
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
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.Test

class GameStateCodecTest {

  @Test
  fun sessionRoundTripsSetupPhase() {
    val setupSession =
      GameSession(
        state = YahtzeeGameState(phase = GamePhase.SETUP),
        lastScoredCells = emptyList(),
        lastPlayers = listOf(SetupPlayer("Alice"), SetupPlayer("Bob")),
      )

    val encoded = GameStateCodec.encodeSession(setupSession)
    encoded shouldNotContain """"last_scored":"""
    encoded shouldNotContain """"last_player_names":"""
    GameStateCodec.decodeSession(encoded) shouldBe setupSession
  }

  @Test
  fun sessionRoundTripsPlayingPhaseWithSnapshotAndLastScoredCell() {
    val aliceBeforeScore =
      PlayerScorecard(
        name = "Alice",
        scores = mapOf(YahtzeeCategory.ONES to 3, YahtzeeCategory.YAHTZEE to 50),
      )
    val bob =
      PlayerScorecard(
        name = "Bob",
        scores = mapOf(YahtzeeCategory.FULL_HOUSE to 25),
      )
    val aliceAfterScore =
      aliceBeforeScore.copy(scores = aliceBeforeScore.scores + (YahtzeeCategory.SIXES to 18))
    val snapshot =
      TurnSnapshot(
        players = listOf(aliceBeforeScore, bob),
        currentPlayerIndex = 0,
        dice = listOf(6, 6, 6, 2, 3),
        held = listOf(true, true, true, false, false),
        rollCount = 2,
      )
    val session =
      GameSession(
        state =
          YahtzeeGameState(
            phase = GamePhase.PLAYING,
            players = listOf(aliceAfterScore, bob),
            currentPlayerIndex = 1,
            dice = listOf(1, 2, 3, 4, 5),
            held = listOf(false, true, false, true, false),
            rollCount = 0,
            rollSequence = 17,
            lastScoreSnapshot = snapshot,
          ),
        lastScoredCells = listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.SIXES)),
        lastPlayers = listOf(SetupPlayer("Alice"), SetupPlayer("Bob")),
      )

    GameStateCodec.decodeSession(GameStateCodec.encodeSession(session)) shouldBe session
  }

  @Test
  fun sessionRoundTripsGameOverClearingLastScoredCellsWhilePreservingSnapshot() {
    val completedScores = YahtzeeCategory.entries.associateWith { 10 }
    val finalPlayer = PlayerScorecard(name = "Solo", scores = completedScores)
    val gameOverSnapshot =
      TurnSnapshot(
        players =
          listOf(PlayerScorecard(name = "Solo", scores = completedScores - YahtzeeCategory.CHANCE)),
        currentPlayerIndex = 0,
        dice = listOf(2, 2, 2, 2, 2),
        held = listOf(false, false, false, false, false),
        rollCount = 3,
      )
    val gameOverState =
      YahtzeeGameState(
        phase = GamePhase.GAME_OVER,
        players = listOf(finalPlayer),
        currentPlayerIndex = 0,
        dice = YahtzeeRules.INITIAL_DICE,
        held = YahtzeeRules.INITIAL_HELD,
        rollCount = 0,
        rollSequence = 39,
        lastScoreSnapshot = gameOverSnapshot,
      )
    val gameId = "game-over-roundtrip"
    val encoded =
      GameStateCodec.encodeSession(
        GameSession(
          gameId = gameId,
          state = gameOverState,
          lastScoredCells =
            listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.CHANCE)),
          lastPlayers = listOf(SetupPlayer("Solo")),
        ),
      )

    GameStateCodec.decodeSession(encoded) shouldBe
      GameSession(
        gameId = gameId,
        state = gameOverState,
        lastScoredCells = emptyList(),
        lastPlayers = listOf(SetupPlayer("Solo")),
      )
  }

  @Test
  fun sessionRoundTripsBotPlayersAllIntelligenceTiersPreservedDiceAndMultiLastScoredCells() {
    val roster =
      listOf(
        SetupPlayer("Alice", PlayerType.Human),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
        SetupPlayer("Bot 2", PlayerType.Bot(BotIntelligence.BEGINNER)),
        SetupPlayer("Bot 3", PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
        SetupPlayer("Bot 4", PlayerType.Bot(BotIntelligence.ADVANCED)),
        SetupPlayer("Hal", PlayerType.Bot(BotIntelligence.EXPERT)),
      )
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          roster.mapIndexed { idx, p ->
            PlayerScorecard(
              name = p.name,
              scores =
                when (idx) {
                  0 -> mapOf(YahtzeeCategory.ONES to 3)
                  1 -> mapOf(YahtzeeCategory.FOURS to 12)
                  2 -> mapOf(YahtzeeCategory.CHANCE to 19)
                  else -> emptyMap()
                },
              type = p.type,
            )
          },
        currentPlayerIndex = 3,
        dice = listOf(2, 3, 4, 5, 6),
        held = listOf(true, false, true, false, false),
        rollCount = 0,
        rollSequence = 5,
        showDiceBeforeRoll = true,
        lastScoreSnapshot = null,
      )
    val session =
      GameSession(
        state = state,
        lastScoredCells =
          listOf(
            LastScoredCell(playerIndex = 0, category = YahtzeeCategory.ONES),
            LastScoredCell(playerIndex = 1, category = YahtzeeCategory.FOURS),
            LastScoredCell(playerIndex = 2, category = YahtzeeCategory.CHANCE),
          ),
        lastPlayers = roster,
      )

    GameStateCodec.decodeSession(GameStateCodec.encodeSession(session)) shouldBe session
  }

  @Test
  fun sessionRoundTripsBotProfilesUsingBotProfilesWireKey() {
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(name = "Alice", type = PlayerType.Human),
            PlayerScorecard(name = "Bot 1", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
            PlayerScorecard(name = "Bot 2", type = PlayerType.Bot(BotIntelligence.MONKEY)),
            PlayerScorecard(name = "Bot 3", type = PlayerType.Bot(BotIntelligence.INTERMEDIATE)),
            PlayerScorecard(name = "Bot 4", type = PlayerType.Bot(BotIntelligence.ADVANCED)),
          ),
        currentPlayerIndex = 1,
        dice = listOf(1, 2, 3, 4, 5),
        held = listOf(false, false, false, false, false),
        rollCount = 0,
        rollSequence = 2,
      )
    val profiles =
      mapOf(
        3 to BotProfile.Temperament(BotTemperament.AGGRESSIVE),
        4 to BotProfile.Temperament(BotTemperament.BONUS_MINDED),
      )
    val session =
      GameSession(
        state = state,
        lastScoredCells = emptyList(),
        lastPlayers = state.players.map { SetupPlayer(it.name, it.type) },
        botProfiles = profiles,
      )

    val encoded = GameStateCodec.encodeSession(session)
    encoded shouldContain """"bot_profiles":{"3":"AGGRESSIVE","4":"BONUS_MINDED"}"""
    GameStateCodec.decodeSession(encoded) shouldBe session
  }

  @Test
  fun sessionRoundTripsAllFourTemperamentsForAdvancedSeatsAcrossPlayingAndGameOver() {
    val players =
      listOf(
        PlayerScorecard(
          name = "Advanced 1",
          scores = mapOf(YahtzeeCategory.SIXES to 24),
          type = PlayerType.Bot(BotIntelligence.ADVANCED),
          colorIndex = 0,
        ),
        PlayerScorecard(
          name = "Advanced 2",
          scores = mapOf(YahtzeeCategory.FULL_HOUSE to 25),
          type = PlayerType.Bot(BotIntelligence.ADVANCED),
          colorIndex = 1,
        ),
        PlayerScorecard(
          name = "Advanced 3",
          scores = mapOf(YahtzeeCategory.LARGE_STRAIGHT to 40),
          type = PlayerType.Bot(BotIntelligence.ADVANCED),
          colorIndex = 2,
        ),
        PlayerScorecard(
          name = "Advanced 4",
          scores = mapOf(YahtzeeCategory.YAHTZEE to 50),
          type = PlayerType.Bot(BotIntelligence.ADVANCED),
          colorIndex = 3,
        ),
      )
    val profiles =
      mapOf(
        0 to BotProfile.Temperament(BotTemperament.BALANCED),
        1 to BotProfile.Temperament(BotTemperament.AGGRESSIVE),
        2 to BotProfile.Temperament(BotTemperament.CONSERVATIVE),
        3 to BotProfile.Temperament(BotTemperament.BONUS_MINDED),
      )
    val playingSession =
      GameSession(
        state =
          YahtzeeGameState(
            phase = GamePhase.PLAYING,
            players = players,
            currentPlayerIndex = 2,
            dice = listOf(6, 6, 6, 2, 2),
            held = listOf(true, true, true, false, false),
            rollCount = 1,
            rollSequence = 8,
          ),
        lastScoredCells =
          listOf(LastScoredCell(playerIndex = 1, category = YahtzeeCategory.FULL_HOUSE)),
        lastPlayers = players.map(PlayerScorecard::toSetupPlayer),
        botProfiles = profiles,
      )

    val encodedPlaying = GameStateCodec.encodeSession(playingSession)
    encodedPlaying shouldContain
      """"bot_profiles":{"0":"BALANCED","1":"AGGRESSIVE","2":"CONSERVATIVE","3":"BONUS_MINDED"}"""
    GameStateCodec.decodeSession(encodedPlaying) shouldBe playingSession

    val completedScores = YahtzeeCategory.entries.associateWith { 12 }
    val gameOverSession =
      GameSession(
        state =
          YahtzeeGameState(
            phase = GamePhase.GAME_OVER,
            players = players.map { it.copy(scores = completedScores) },
            currentPlayerIndex = 3,
            rollSequence = 52,
          ),
        lastScoredCells = emptyList(),
        lastPlayers = players.map(PlayerScorecard::toSetupPlayer),
        botProfiles = profiles,
      )
    val encodedGameOver = GameStateCodec.encodeSession(gameOverSession)
    encodedGameOver shouldContain
      """"bot_profiles":{"0":"BALANCED","1":"AGGRESSIVE","2":"CONSERVATIVE","3":"BONUS_MINDED"}"""
    GameStateCodec.decodeSession(encodedGameOver) shouldBe gameOverSession
  }

  @Test
  fun decodeSessionReturnsDefaultForBlankMalformedAndEmptyJson() {
    val invalidInputs = listOf(null, "", "   ", "{bad json", "[]", "null", "{}")
    val defaultSession = GameSession()
    for (raw in invalidInputs) {
      val decoded = GameStateCodec.decodeSession(raw)
      decoded.copy(gameId = defaultSession.gameId) shouldBe defaultSession
      decoded.gameId.isNotBlank() shouldBe true
    }
  }

  @Test
  fun decodeSessionFailsGracefullyWhenGameIdOrProfileIdMissingAndAcceptsExplicitNullProfileId() {
    val missingGameId =
      """
      {
        "state": {
          "phase": "PLAYING",
          "players": [{"name": "Alice", "profile_id": null, "scores": {"ONES": 3}}],
          "current_player_index": 0,
          "dice": [1, 2, 3, 4, 5],
          "held": [false, false, false, false, false],
          "roll_count": 0,
          "roll_sequence": 1,
          "show_dice_before_roll": false
        }
      }
      """
        .trimIndent()
    GameStateCodec.decodeSession(missingGameId).state shouldBe YahtzeeGameState()

    GameStateCodec.decodeSession(sessionJson(gameId = "")).state shouldBe YahtzeeGameState()
    GameStateCodec.decodeSession(sessionJson(gameId = "   ")).state shouldBe YahtzeeGameState()

    val missingProfileIdInPlayers =
      sessionJson(
        playersJson = """[{"name": "Alice", "scores": {"ONES": 3}}]""",
      )
    GameStateCodec.decodeSession(missingProfileIdInPlayers).state shouldBe YahtzeeGameState()

    val missingProfileIdInLastPlayers =
      sessionJson(
        lastPlayersJson = """[{"name": "Alice"}]""",
      )
    GameStateCodec.decodeSession(missingProfileIdInLastPlayers).state shouldBe YahtzeeGameState()

    val explicitNullAndNonNullProfileId =
      sessionJson(
        gameId = "game-profile-test",
        orderRandomized = true,
        playersJson =
          """
          [
            {"name": "Guest", "profile_id": null, "scores": {"ONES": 3}},
            {"name": "Alice", "profile_id": 42, "scores": {"TWOS": 6}}
          ]
          """
            .trimIndent(),
        lastPlayersJson =
          """
          [
            {"name": "Guest", "profile_id": null},
            {"name": "Alice", "profile_id": 42}
          ]
          """
            .trimIndent(),
      )
    val decoded = GameStateCodec.decodeSession(explicitNullAndNonNullProfileId)
    decoded.gameId shouldBe "game-profile-test"
    decoded.orderRandomized shouldBe true
    decoded.state.players.map(PlayerScorecard::profileId) shouldBe listOf(null, 42L)
    decoded.lastPlayers.map(SetupPlayer::profileId) shouldBe listOf(null, 42L)
  }

  @Test
  fun decodeSessionDefaultsLastPlayersWhenEmptyOrAllBlank() {
    val encodedEmpty =
      GameStateCodec.encodeSession(
        GameSession(state = YahtzeeGameState(), lastPlayers = emptyList()),
      )
    GameStateCodec.decodeSession(encodedEmpty).lastPlayers shouldBe SetupPlayers.DEFAULT_PLAYERS

    val blankLastPlayers =
      sessionJson(
        lastPlayersJson =
          """[{"name": "   ", "profile_id": null}, {"name": "", "profile_id": null}]""",
      )
    GameStateCodec.decodeSession(blankLastPlayers).lastPlayers shouldBe SetupPlayers.DEFAULT_PLAYERS
  }

  @Test
  fun decodeSessionSanitizesShowDiceBeforeRollWhenRollCountIsPositive() {
    val raw = sessionJson(rollCount = 1, showDiceBeforeRoll = true)
    GameStateCodec.decodeSession(raw).state.showDiceBeforeRoll shouldBe false
  }

  @Test
  fun decodeSessionFallsBackToSetupWhenNonSetupPhaseHasNoPlayers() {
    val raw =
      sessionJson(
        phase = "PLAYING",
        playersJson = "[]",
        lastPlayersJson = """[{"name": "Alice", "profile_id": null}]""",
      )
    val decoded = GameStateCodec.decodeSession(raw)

    decoded.state shouldBe YahtzeeGameState(phase = GamePhase.SETUP)
    decoded.lastScoredCells shouldBe emptyList()
    decoded.lastPlayers shouldBe listOf(SetupPlayer("Alice"))
  }

  @Test
  fun decodeSessionClampsOutOfBoundsStateFieldsAndDropsInvalidScores() {
    val raw =
      sessionJson(
        playersJson =
          """[{"name": "Alice", "profile_id": null, "scores": {"ONES": 4, "UNKNOWN_CAT": 99, "TWOS": -5}}]""",
        currentPlayerIndex = 7,
        diceJson = "[0, 2, 3, 4, 99]",
        heldJson = "[true, false]",
        rollCount = 10,
        rollSequence = -3,
        lastPlayersJson = """[{"name": "Alice", "profile_id": null}]""",
      )
    val decoded = GameStateCodec.decodeSession(raw)

    decoded.state.phase shouldBe GamePhase.PLAYING
    decoded.state.players shouldBe
      listOf(PlayerScorecard(name = "Alice", scores = mapOf(YahtzeeCategory.ONES to 4)))
    decoded.state.currentPlayerIndex shouldBe 0
    decoded.state.dice shouldBe listOf(1, 2, 3, 4, 6)
    decoded.state.held shouldBe YahtzeeRules.INITIAL_HELD
    decoded.state.rollCount shouldBe YahtzeeRules.MAX_ROLLS_PER_TURN
    decoded.state.rollSequence shouldBe 0
  }

  @Test
  fun decodeSessionSanitizesPlayerTypesDefaultNamesAndBotIntelligence() {
    val raw =
      sessionJson(
        playersJson =
          """
          [
            {"name": "", "profile_id": null, "scores": {}},
            {"name": "   ", "profile_id": null, "type": "BOT", "bot_intelligence": "FUTURE_TIER", "scores": {}}
          ]
          """
            .trimIndent(),
        lastPlayersJson =
          """
          [
            {"name": "Alice", "profile_id": null, "type": "UNKNOWN_TYPE"},
            {"name": "Bot 1", "profile_id": null, "type": "BOT", "bot_intelligence": null}
          ]
          """
            .trimIndent(),
      )
    val decoded = GameStateCodec.decodeSession(raw)

    decoded.state.players shouldBe
      listOf(
        PlayerScorecard(name = "Player 1", type = PlayerType.Human, colorIndex = 0),
        PlayerScorecard(
          name = "Bot 2",
          type = PlayerType.Bot(SetupPlayers.DEFAULT_BOT_INTELLIGENCE),
          colorIndex = 1,
        ),
      )
    decoded.lastPlayers shouldBe
      listOf(
        SetupPlayer("Alice", PlayerType.Human, colorIndex = 0),
        SetupPlayer("Bot 1", PlayerType.Bot(SetupPlayers.DEFAULT_BOT_INTELLIGENCE), colorIndex = 1),
      )
  }

  @Test
  fun decodeSessionDropsLastScoreSnapshotInBotGames() {
    val raw =
      sessionJson(
        playersJson =
          """
          [
            {"name": "Alice", "profile_id": null, "type": "HUMAN", "scores": {}},
            {"name": "Bot 1", "profile_id": null, "type": "BOT", "bot_intelligence": "MONKEY", "scores": {}}
          ]
          """
            .trimIndent(),
        lastScoreSnapshotJson =
          """
          {
            "players": [
              {"name": "Alice", "profile_id": null, "type": "HUMAN", "scores": {}},
              {"name": "Bot 1", "profile_id": null, "type": "BOT", "bot_intelligence": "MONKEY", "scores": {}}
            ],
            "current_player_index": 0,
            "dice": [1, 2, 3, 4, 5],
            "held": [false, false, false, false, false],
            "roll_count": 1
          }
          """
            .trimIndent(),
      )

    GameStateCodec.decodeSession(raw).state.lastScoreSnapshot.shouldBeNull()
  }

  @Test
  fun decodeSessionDropsCorruptLastScoreSnapshotWithoutWipingLiveGame() {
    val corruptSnapshots =
      listOf(
        """{"players":[],"current_player_index":0,"dice":[1,2,3,4,5],"held":[false,false,false,false,false],"roll_count":1}""",
        """{"players":[{"name":"Alice","profile_id":null,"scores":{}}],"current_player_index":0,"dice":[1,2],"held":[false,false,false,false,false],"roll_count":1}""",
        """{"players":[{"name":"Alice","profile_id":null,"scores":{}}],"current_player_index":0,"dice":[1,2,3,4,7],"held":[false,false,false,false,false],"roll_count":1}""",
        """{"players":[{"name":"Alice","profile_id":null,"scores":{}}],"current_player_index":0,"dice":[0,2,3,4,5],"held":[false,false,false,false,false],"roll_count":1}""",
        """{"players":[{"name":"Alice","profile_id":null,"scores":{}}],"current_player_index":0,"dice":[1,2,3,4,5],"held":[true,false],"roll_count":1}""",
        """{"players":[{"name":"Alice","profile_id":null,"scores":{}}],"current_player_index":0,"dice":[1,2,3,4,5],"held":[false,false,false,false,false],"roll_count":0}""",
        """{"players":[{"name":"Alice","profile_id":null,"scores":{}}],"current_player_index":0,"dice":[1,2,3,4,5],"held":[false,false,false,false,false],"roll_count":4}""",
        """{"players":[{"name":"Alice","profile_id":null,"scores":{}}],"current_player_index":1,"dice":[1,2,3,4,5],"held":[false,false,false,false,false],"roll_count":1}""",
        """{"players":[{"name":"Alice","profile_id":null,"scores":{}}],"current_player_index":-1,"dice":[1,2,3,4,5],"held":[false,false,false,false,false],"roll_count":1}""",
        """"not-an-object"""",
        """{}""",
        """{"players":"bad"}""",
      )

    for (badSnapshot in corruptSnapshots) {
      val raw =
        sessionJson(
          playersJson =
            """
            [
              {"name": "Alice", "profile_id": null, "scores": {"ONES": 3}},
              {"name": "Bob", "profile_id": null, "scores": {"TWOS": 6}}
            ]
            """
              .trimIndent(),
          currentPlayerIndex = 1,
          diceJson = "[2, 3, 4, 5, 6]",
          heldJson = "[true, false, true, false, false]",
          rollCount = 2,
          rollSequence = 9,
          lastScoreSnapshotJson = badSnapshot,
          lastScoredCellsJson = """[{"player_index": 0, "category": "ONES"}]""",
          lastPlayersJson =
            """[{"name": "Alice", "profile_id": null}, {"name": "Bob", "profile_id": null}]""",
        )

      val decoded = GameStateCodec.decodeSession(raw)
      decoded.state.phase shouldBe GamePhase.PLAYING
      decoded.state.players shouldBe
        listOf(
          PlayerScorecard(
            name = "Alice",
            scores = mapOf(YahtzeeCategory.ONES to 3),
            colorIndex = 0,
          ),
          PlayerScorecard(
            name = "Bob",
            scores = mapOf(YahtzeeCategory.TWOS to 6),
            colorIndex = 1,
          ),
        )
      decoded.state.currentPlayerIndex shouldBe 1
      decoded.state.dice shouldBe listOf(2, 3, 4, 5, 6)
      decoded.state.held shouldBe listOf(true, false, true, false, false)
      decoded.state.rollCount shouldBe 2
      decoded.state.rollSequence shouldBe 9
      decoded.state.lastScoreSnapshot.shouldBeNull()
      decoded.lastScoredCells shouldBe
        listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.ONES))
      decoded.lastPlayers shouldBe
        listOf(
          SetupPlayer("Alice", colorIndex = 0),
          SetupPlayer("Bob", colorIndex = 1),
        )
    }
  }

  @Test
  fun decodeSessionFiltersInvalidLastScoredCellsElementsWithoutWipingLiveGame() {
    val rawWithMixedElements =
      sessionJson(
        playersJson = """[{"name": "Alice", "profile_id": null, "scores": {"ONES": 3}}]""",
        lastScoredCellsJson =
          """
          [
            {"player_index": 0, "category": "SIXES"},
            {"player_index": 5, "category": "ONES"},
            {"player_index": -1, "category": "ONES"},
            {"player_index": 0, "category": "DOES_NOT_EXIST"},
            "corrupt",
            {},
            {"player_index": 0, "category": "ONES"}
          ]
          """
            .trimIndent(),
      )
    val decodedMixed = GameStateCodec.decodeSession(rawWithMixedElements)
    decodedMixed.state.phase shouldBe GamePhase.PLAYING
    decodedMixed.state.players.single().scores shouldBe mapOf(YahtzeeCategory.ONES to 3)
    decodedMixed.lastScoredCells shouldBe
      listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.ONES))

    val rawCorruptContainer = sessionJson(lastScoredCellsJson = """"corrupt"""")
    val decodedCorrupt = GameStateCodec.decodeSession(rawCorruptContainer)
    decodedCorrupt.state.phase shouldBe GamePhase.PLAYING
    decodedCorrupt.lastScoredCells shouldBe emptyList()
  }

  @Test
  fun decodeSessionDeduplicatesLastScoredCellsByPlayerKeepingLatestInOrder() {
    val raw =
      sessionJson(
        playersJson =
          """
          [
            {"name": "Alice", "profile_id": null, "scores": {"ONES": 3, "SIXES": 18}},
            {"name": "Bob", "profile_id": null, "scores": {"TWOS": 6}}
          ]
          """
            .trimIndent(),
        lastScoredCellsJson =
          """
          [
            {"player_index": 0, "category": "ONES"},
            {"player_index": 1, "category": "TWOS"},
            {"player_index": 0, "category": "SIXES"}
          ]
          """
            .trimIndent(),
      )

    GameStateCodec.decodeSession(raw).lastScoredCells shouldBe
      listOf(
        LastScoredCell(playerIndex = 1, category = YahtzeeCategory.TWOS),
        LastScoredCell(playerIndex = 0, category = YahtzeeCategory.SIXES),
      )
  }

  @Test
  fun decodeSessionFiltersInvalidBotProfilesAndCorruptJsonWithoutWipingLiveGame() {
    val mixedRaw =
      sessionJson(
        playersJson =
          """
          [
            {"name": "Alice", "profile_id": null, "type": "HUMAN"},
            {"name": "Bot 1", "profile_id": null, "type": "BOT", "bot_intelligence": "BEGINNER"},
            {"name": "Bot 2", "profile_id": null, "type": "BOT", "bot_intelligence": "MONKEY"},
            {"name": "Bot 3", "profile_id": null, "type": "BOT", "bot_intelligence": "INTERMEDIATE"},
            {"name": "Bot 4", "profile_id": null, "type": "BOT", "bot_intelligence": "ADVANCED"},
            {"name": "Bot 5", "profile_id": null, "type": "BOT", "bot_intelligence": "EXPERT"}
          ]
          """
            .trimIndent(),
        currentPlayerIndex = 1,
        botProfilesJson =
          """
          {
            "0": "BALANCED",
            "1": "BALANCED",
            "2": "AGGRESSIVE",
            "3": "BALANCED",
            "4": "CONSERVATIVE",
            "5": "BONUS_MINDED",
            "9": "AGGRESSIVE",
            "not_an_int": "BALANCED"
          }
          """
            .trimIndent(),
      )
    GameStateCodec.decodeSession(mixedRaw).botProfiles shouldBe
      mapOf(
        3 to BotProfile.Temperament(BotTemperament.BALANCED),
        4 to BotProfile.Temperament(BotTemperament.CONSERVATIVE),
      )

    val invalidTokenRaw =
      sessionJson(
        playersJson =
          """
          [
            {"name": "Bot 1", "profile_id": null, "type": "BOT", "bot_intelligence": "INTERMEDIATE"},
            {"name": "Bot 2", "profile_id": null, "type": "BOT", "bot_intelligence": "ADVANCED"}
          ]
          """
            .trimIndent(),
        botProfilesJson = """{"0": "UNKNOWN_TOKEN", "1": "balanced"}""",
      )
    GameStateCodec.decodeSession(invalidTokenRaw).botProfiles shouldBe emptyMap()

    val mixedTypeValueRaw =
      sessionJson(
        playersJson =
          """
          [
            {"name": "Bot 1", "profile_id": null, "type": "BOT", "bot_intelligence": "INTERMEDIATE"},
            {"name": "Bot 2", "profile_id": null, "type": "BOT", "bot_intelligence": "ADVANCED"}
          ]
          """
            .trimIndent(),
        botProfilesJson = """{"0": 123, "1": "BALANCED"}""",
      )
    GameStateCodec.decodeSession(mixedTypeValueRaw).botProfiles shouldBe
      mapOf(1 to BotProfile.Temperament(BotTemperament.BALANCED))

    val corruptContainerRaw =
      sessionJson(
        playersJson =
          """[{"name": "Bot 1", "profile_id": null, "type": "BOT", "bot_intelligence": "INTERMEDIATE"}]""",
        botProfilesJson = """"corrupt"""",
      )
    val recovered = GameStateCodec.decodeSession(corruptContainerRaw)
    recovered.state.phase shouldBe GamePhase.PLAYING
    recovered.botProfiles shouldBe emptyMap()
  }

  private fun sessionJson(
    gameId: String = "00000000-0000-0000-0000-000000000001",
    orderRandomized: Boolean = false,
    phase: String = "PLAYING",
    playersJson: String = """[{"name": "Alice", "profile_id": null, "scores": {"ONES": 3}}]""",
    currentPlayerIndex: Int = 0,
    diceJson: String = "[1, 2, 3, 4, 5]",
    heldJson: String = "[false, false, false, false, false]",
    rollCount: Int = 0,
    rollSequence: Int = 2,
    showDiceBeforeRoll: Boolean = false,
    lastScoreSnapshotJson: String? = null,
    lastScoredCellsJson: String? = null,
    lastPlayersJson: String? = null,
    botProfilesJson: String? = null,
  ): String {
    val stateFields = buildList {
      add(""""phase": "$phase"""")
      add(""""players": $playersJson""")
      add(""""current_player_index": $currentPlayerIndex""")
      add(""""dice": $diceJson""")
      add(""""held": $heldJson""")
      add(""""roll_count": $rollCount""")
      add(""""roll_sequence": $rollSequence""")
      add(""""show_dice_before_roll": $showDiceBeforeRoll""")
      if (lastScoreSnapshotJson != null) {
        add(""""last_score_snapshot": $lastScoreSnapshotJson""")
      }
    }
    val topFields = buildList {
      add(""""game_id": "$gameId"""")
      add(""""order_randomized": $orderRandomized""")
      add(""""state": {${stateFields.joinToString(", ")}}""")
      if (lastScoredCellsJson != null) {
        add(""""last_scored_cells": $lastScoredCellsJson""")
      }
      if (lastPlayersJson != null) {
        add(""""last_players": $lastPlayersJson""")
      }
      if (botProfilesJson != null) {
        add(""""bot_profiles": $botProfilesJson""")
      }
    }
    return "{${topFields.joinToString(", ")}}"
  }
}
