package com.yahtzeedice.app.data

import com.yahtzeedice.app.bot.BeginnerPersonality
import com.yahtzeedice.app.bot.BotProfile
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
import org.junit.Test

class GameStateCodecTest {

  @Test
  fun settingsRoundTripDefaultAndCustomized() {
    val defaultSettings = AppSettings()
    GameStateCodec.decodeSettings(GameStateCodec.encodeSettings(defaultSettings)) shouldBe
      defaultSettings

    for (mode in ThemeMode.entries) {
      val customized =
        AppSettings(
          themeMode = mode,
          hideStatusBar = false,
          rollAnimationEnabled = false,
          bots =
            BotSettings(
              commentaryEnabled = false,
              turnAnimationEnabled = false,
              defaultIntelligence = DefaultBotIntelligenceSetting.EXPERT,
              lastUsedIntelligence = BotIntelligence.INTERMEDIATE,
            ),
          vibration =
            VibrationSettings(
              actions =
                ActionFeedbackSettings(
                  rollDice = false,
                  holdDie = true,
                  scoreCategory = false,
                  undoScore = true,
                ),
              afterBotTurn = false,
            ),
          sound =
            ActionFeedbackSettings(
              rollDice = true,
              holdDie = false,
              scoreCategory = true,
              undoScore = false,
            ),
        )
      GameStateCodec.decodeSettings(GameStateCodec.encodeSettings(customized)) shouldBe customized
    }
  }

  @Test
  fun settingsDecodeHandlesMissingNullMalformedAndUnknownKeys() {
    GameStateCodec.decodeSettings(null) shouldBe AppSettings()
    GameStateCodec.decodeSettings("") shouldBe AppSettings()
    GameStateCodec.decodeSettings("   ") shouldBe AppSettings()
    GameStateCodec.decodeSettings("{not valid json") shouldBe AppSettings()
    GameStateCodec.decodeSettings("[]") shouldBe AppSettings()
    GameStateCodec.decodeSettings("null") shouldBe AppSettings()
    GameStateCodec.decodeSettings("""{"theme_mode":"UNKNOWN_MODE"}""") shouldBe AppSettings()

    val partialWithExtra =
      """{"theme_mode":"DARK","hide_status_bar":false,"future_key":123,"vibration":{"actions":{"roll_dice":false,"extra":true},"after_bot_turn":false}}"""
    GameStateCodec.decodeSettings(partialWithExtra) shouldBe
      AppSettings(
        themeMode = ThemeMode.DARK,
        hideStatusBar = false,
        rollAnimationEnabled = true,
        vibration =
          VibrationSettings(
            actions = ActionFeedbackSettings(rollDice = false),
            afterBotTurn = false,
          ),
        sound = ActionFeedbackSettings(),
      )
  }

  @Test
  fun sessionRoundTripsSetupPlayingAndGameOverPhases() {
    val setupRoster = listOf(SetupPlayer("Alice"), SetupPlayer("Bob"))
    val setupEncoded =
      GameStateCodec.encodeSession(
        GameSession(
          state = YahtzeeGameState(phase = GamePhase.SETUP),
          lastScoredCells = emptyList(),
          lastPlayers = setupRoster,
        ),
      )
    GameStateCodec.decodeSession(setupEncoded) shouldBe
      GameSession(
        state = YahtzeeGameState(phase = GamePhase.SETUP),
        lastScoredCells = emptyList(),
        lastPlayers = setupRoster,
      )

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
    val playingState =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players = listOf(aliceAfterScore, bob),
        currentPlayerIndex = 1,
        dice = listOf(1, 2, 3, 4, 5),
        held = listOf(false, true, false, true, false),
        rollCount = 0,
        rollSequence = 17,
        lastScoreSnapshot = snapshot,
      )
    val lastScored = LastScoredCell(playerIndex = 0, category = YahtzeeCategory.SIXES)

    val playingEncoded =
      GameStateCodec.encodeSession(
        GameSession(
          state = playingState,
          lastScoredCells = listOf(lastScored),
          lastPlayers = setupRoster,
        ),
      )
    GameStateCodec.decodeSession(playingEncoded) shouldBe
      GameSession(
        state = playingState,
        lastScoredCells = listOf(lastScored),
        lastPlayers = setupRoster,
      )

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

    val gameOverEncoded =
      GameStateCodec.encodeSession(
        GameSession(
          state = gameOverState,
          lastScoredCells =
            listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.CHANCE)),
          lastPlayers = listOf(SetupPlayer("Solo")),
        ),
      )
    // lastScoredCells must be cleared when phase is GAME_OVER, while lastScoreSnapshot is
    // preserved.
    GameStateCodec.decodeSession(gameOverEncoded) shouldBe
      GameSession(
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
    val lastScoredCells =
      listOf(
        LastScoredCell(playerIndex = 0, category = YahtzeeCategory.ONES),
        LastScoredCell(playerIndex = 1, category = YahtzeeCategory.FOURS),
        LastScoredCell(playerIndex = 2, category = YahtzeeCategory.CHANCE),
      )

    val encoded =
      GameStateCodec.encodeSession(
        GameSession(
          state = state,
          lastScoredCells = lastScoredCells,
          lastPlayers = roster,
        ),
      )
    GameStateCodec.decodeSession(encoded) shouldBe
      GameSession(
        state = state,
        lastScoredCells = lastScoredCells,
        lastPlayers = roster,
      )

    // showDiceBeforeRoll is sanitized to false whenever rollCount > 0.
    val invalidShowFlag =
      """
      {
        "state": {
          "phase": "PLAYING",
          "players": [{"name": "Alice", "scores": {}}],
          "current_player_index": 0,
          "dice": [1, 2, 3, 4, 5],
          "held": [false, false, false, false, false],
          "roll_count": 1,
          "roll_sequence": 1,
          "show_dice_before_roll": true
        }
      }
      """
        .trimIndent()
    GameStateCodec.decodeSession(invalidShowFlag).state.showDiceBeforeRoll shouldBe false
  }

  @Test
  fun decodeSessionSanitizesUnknownPlayerAndBotFields() {
    val omittedTypesJson =
      """
      {
        "state": {
          "phase": "PLAYING",
          "players": [
            {"name": "Alice", "scores": {"ONES": 2}},
            {"name": "Bob", "scores": {}}
          ],
          "current_player_index": 1,
          "dice": [1, 2, 3, 4, 5],
          "held": [false, false, false, false, false],
          "roll_count": 1,
          "roll_sequence": 3
        },
        "last_players": [{"name": "Alice"}, {"name": "Bob"}]
      }
      """
        .trimIndent()
    val omittedTypesDecoded = GameStateCodec.decodeSession(omittedTypesJson)
    omittedTypesDecoded.state.players.all { !it.isBot } shouldBe true
    omittedTypesDecoded.lastPlayers shouldBe listOf(SetupPlayer("Alice"), SetupPlayer("Bob"))

    // Unknown bot intelligence falls back to MONKEY; blank bot name falls back to "Bot N";
    // snapshot in a bot game is dropped.
    val edgeBotJson =
      """
      {
        "state": {
          "phase": "PLAYING",
          "players": [
            {"name": "Alice", "type": "HUMAN", "scores": {}},
            {"name": "   ", "type": "BOT", "bot_intelligence": "FUTURE_TIER", "scores": {}}
          ],
          "current_player_index": 1,
          "dice": [1, 2, 3, 4, 5],
          "held": [false, false, false, false, false],
          "roll_count": 0,
          "roll_sequence": 2,
          "last_score_snapshot": {
            "players": [
              {"name": "Alice", "type": "HUMAN", "scores": {}},
              {"name": "Bot 2", "type": "BOT", "bot_intelligence": "MONKEY", "scores": {}}
            ],
            "current_player_index": 0,
            "dice": [1, 2, 3, 4, 5],
            "held": [false, false, false, false, false],
            "roll_count": 1
          }
        },
        "last_players": [
          {"name": "Alice", "type": "UNKNOWN_TYPE"},
          {"name": "Bot 1", "type": "BOT", "bot_intelligence": null}
        ]
      }
      """
        .trimIndent()
    val decodedEdge = GameStateCodec.decodeSession(edgeBotJson)
    decodedEdge.state.players shouldBe
      listOf(
        PlayerScorecard(name = "Alice", type = PlayerType.Human),
        PlayerScorecard(name = "Bot 2", type = PlayerType.Bot(BotIntelligence.MONKEY)),
      )
    decodedEdge.state.lastScoreSnapshot.shouldBeNull()
    decodedEdge.lastPlayers shouldBe
      listOf(
        SetupPlayer("Alice", PlayerType.Human),
        SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.MONKEY)),
      )
  }

  @Test
  fun decodeSessionMalformedJsonAndEmptyLastPlayersDefaultSafely() {
    val defaultSession =
      GameSession(
        state = YahtzeeGameState(),
        lastScoredCells = emptyList(),
        lastPlayers = SetupPlayers.DEFAULT_PLAYERS,
      )
    GameStateCodec.decodeSession(null) shouldBe defaultSession
    GameStateCodec.decodeSession("") shouldBe defaultSession
    GameStateCodec.decodeSession("   ") shouldBe defaultSession
    GameStateCodec.decodeSession("{bad json") shouldBe defaultSession
    GameStateCodec.decodeSession("[]") shouldBe defaultSession
    GameStateCodec.decodeSession("null") shouldBe defaultSession
    GameStateCodec.decodeSession("{}") shouldBe defaultSession

    val emptyNames =
      GameStateCodec.encodeSession(
        GameSession(
          state = YahtzeeGameState(),
          lastScoredCells = emptyList(),
          lastPlayers = emptyList(),
        ),
      )
    GameStateCodec.decodeSession(emptyNames).lastPlayers shouldBe SetupPlayers.DEFAULT_PLAYERS
  }

  @Test
  fun decodeSessionSanitizesInvalidStateFieldsAndEmptyPlayers() {
    val playingWithoutPlayers =
      """{"state":{"phase":"PLAYING","players":[]},"last_players":[{"name":"Alice"}]}"""
    val decodedEmpty = GameStateCodec.decodeSession(playingWithoutPlayers)
    decodedEmpty.state shouldBe YahtzeeGameState(phase = GamePhase.SETUP)
    decodedEmpty.lastScoredCells shouldBe emptyList()
    decodedEmpty.lastPlayers shouldBe listOf(SetupPlayer("Alice"))

    val outOfBoundsState =
      """
      {
        "state": {
          "phase": "PLAYING",
          "players": [
            {"name": "Alice", "scores": {"ONES": 4, "UNKNOWN_CAT": 99, "TWOS": -5}}
          ],
          "current_player_index": 7,
          "dice": [0, 2, 3, 4, 99],
          "held": [true, false],
          "roll_count": 10,
          "roll_sequence": -3
        },
        "last_players": [{"name": "Alice"}]
      }
      """
        .trimIndent()
    val decoded = GameStateCodec.decodeSession(outOfBoundsState)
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
  fun corruptLastScoreSnapshotDropsOnlyUndoAndPreservesLiveGame() {
    val corruptSnapshots =
      listOf(
        // Empty players in snapshot.
        """{"players":[],"current_player_index":0,"dice":[1,2,3,4,5],"held":[false,false,false,false,false],"roll_count":1}""",
        // Wrong dice count.
        """{"players":[{"name":"Alice","scores":{}}],"current_player_index":0,"dice":[1,2],"held":[false,false,false,false,false],"roll_count":1}""",
        // Die face out of 1..6.
        """{"players":[{"name":"Alice","scores":{}}],"current_player_index":0,"dice":[1,2,3,4,7],"held":[false,false,false,false,false],"roll_count":1}""",
        """{"players":[{"name":"Alice","scores":{}}],"current_player_index":0,"dice":[0,2,3,4,5],"held":[false,false,false,false,false],"roll_count":1}""",
        // Wrong held count.
        """{"players":[{"name":"Alice","scores":{}}],"current_player_index":0,"dice":[1,2,3,4,5],"held":[true,false],"roll_count":1}""",
        // rollCount outside 1..MAX_ROLLS_PER_TURN.
        """{"players":[{"name":"Alice","scores":{}}],"current_player_index":0,"dice":[1,2,3,4,5],"held":[false,false,false,false,false],"roll_count":0}""",
        """{"players":[{"name":"Alice","scores":{}}],"current_player_index":0,"dice":[1,2,3,4,5],"held":[false,false,false,false,false],"roll_count":4}""",
        // Out-of-range player index.
        """{"players":[{"name":"Alice","scores":{}}],"current_player_index":1,"dice":[1,2,3,4,5],"held":[false,false,false,false,false],"roll_count":1}""",
        """{"players":[{"name":"Alice","scores":{}}],"current_player_index":-1,"dice":[1,2,3,4,5],"held":[false,false,false,false,false],"roll_count":1}""",
        // Structurally invalid JSON type or missing required fields.
        """"not-an-object"""",
        """{}""",
        """{"players":"bad"}""",
      )

    for (badSnapshot in corruptSnapshots) {
      val raw =
        """
        {
          "state": {
            "phase": "PLAYING",
            "players": [
              {"name": "Alice", "scores": {"ONES": 3}},
              {"name": "Bob", "scores": {"TWOS": 6}}
            ],
            "current_player_index": 1,
            "dice": [2, 3, 4, 5, 6],
            "held": [true, false, true, false, false],
            "roll_count": 2,
            "roll_sequence": 9,
            "last_score_snapshot": $badSnapshot
          },
          "last_scored_cells": [{"player_index": 0, "category": "ONES"}],
          "last_players": [{"name": "Alice"}, {"name": "Bob"}]
        }
        """
          .trimIndent()

      val decoded = GameStateCodec.decodeSession(raw)
      decoded.state.phase shouldBe GamePhase.PLAYING
      decoded.state.players shouldBe
        listOf(
          PlayerScorecard(name = "Alice", scores = mapOf(YahtzeeCategory.ONES to 3)),
          PlayerScorecard(name = "Bob", scores = mapOf(YahtzeeCategory.TWOS to 6)),
        )
      decoded.state.currentPlayerIndex shouldBe 1
      decoded.state.dice shouldBe listOf(2, 3, 4, 5, 6)
      decoded.state.held shouldBe listOf(true, false, true, false, false)
      decoded.state.rollCount shouldBe 2
      decoded.state.rollSequence shouldBe 9
      decoded.state.lastScoreSnapshot.shouldBeNull()
      decoded.lastScoredCells shouldBe
        listOf(LastScoredCell(playerIndex = 0, category = YahtzeeCategory.ONES))
      decoded.lastPlayers shouldBe listOf(SetupPlayer("Alice"), SetupPlayer("Bob"))
    }
  }

  @Test
  fun decodeSessionClearsInvalidLastScoredWithoutWipingLiveGame() {
    val invalidLastScoredPayloads =
      listOf(
        // Category not yet scored for player 0.
        """{"player_index": 0, "category": "SIXES"}""",
        // Out-of-range player index.
        """{"player_index": 5, "category": "ONES"}""",
        """{"player_index": -1, "category": "ONES"}""",
        // Unknown category name.
        """{"player_index": 0, "category": "DOES_NOT_EXIST"}""",
        // Wrong JSON type.
        """"corrupt"""",
      )

    for (badLastScored in invalidLastScoredPayloads) {
      val raw =
        """
        {
          "state": {
            "phase": "PLAYING",
            "players": [{"name": "Alice", "scores": {"ONES": 3}}],
            "current_player_index": 0,
            "dice": [1, 1, 1, 4, 5],
            "held": [false, false, false, false, false],
            "roll_count": 0,
            "roll_sequence": 4
          },
          "last_scored_cells": [$badLastScored],
          "last_players": [{"name": "Alice"}]
        }
        """
          .trimIndent()

      val decoded = GameStateCodec.decodeSession(raw)
      decoded.state.phase shouldBe GamePhase.PLAYING
      decoded.state.players.single().scores shouldBe mapOf(YahtzeeCategory.ONES to 3)
      decoded.lastScoredCells shouldBe emptyList()
    }

    // Corrupt last_scored_cells list drops cleanly without wiping live game.
    val corruptList =
      """
      {
        "state": {
          "phase": "PLAYING",
          "players": [{"name": "Alice", "scores": {"ONES": 3}}],
          "current_player_index": 0,
          "dice": [1, 1, 1, 4, 5],
          "held": [false, false, false, false, false],
          "roll_count": 0,
          "roll_sequence": 4
        },
        "last_scored_cells": "corrupt"
      }
      """
        .trimIndent()
    GameStateCodec.decodeSession(corruptList).lastScoredCells shouldBe emptyList()
  }

  @Test
  fun sessionRoundTripsBotPersonalitiesAndFiltersInvalidEntriesWithoutWipingGame() {
    val state =
      YahtzeeGameState(
        phase = GamePhase.PLAYING,
        players =
          listOf(
            PlayerScorecard(name = "Alice", type = PlayerType.Human),
            PlayerScorecard(name = "Bot 1", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
            PlayerScorecard(name = "Bot 2", type = PlayerType.Bot(BotIntelligence.MONKEY)),
            PlayerScorecard(name = "Bot 3", type = PlayerType.Bot(BotIntelligence.BEGINNER)),
          ),
        currentPlayerIndex = 1,
        dice = listOf(1, 2, 3, 4, 5),
        held = listOf(false, false, false, false, false),
        rollCount = 0,
        rollSequence = 2,
      )
    val profiles =
      mapOf(
        1 to BotProfile.Beginner(BeginnerPersonality.YAHTZEE_DREAMER),
        3 to BotProfile.Beginner(BeginnerPersonality.STRAIGHT_FAN),
      )
    val encoded =
      GameStateCodec.encodeSession(
        GameSession(
          state = state,
          lastScoredCells = emptyList(),
          lastPlayers = state.players.map { SetupPlayer(it.name, it.type) },
          botProfiles = profiles,
        ),
      )
    val decoded = GameStateCodec.decodeSession(encoded)
    decoded.botProfiles shouldBe profiles

    // Invalid seat types, out-of-range keys, unknown names, and corrupt JSON types are safely
    // dropped while preserving valid Beginner entries and the live game.
    val mixedRaw =
      """
      {
        "state": {
          "phase": "PLAYING",
          "players": [
            {"name": "Alice", "type": "HUMAN"},
            {"name": "Bot 1", "type": "BOT", "bot_intelligence": "BEGINNER"},
            {"name": "Bot 2", "type": "BOT", "bot_intelligence": "MONKEY"}
          ],
          "current_player_index": 1,
          "dice": [1, 2, 3, 4, 5],
          "held": [false, false, false, false, false],
          "roll_count": 0,
          "roll_sequence": 2
        },
        "bot_personalities": {
          "0": "BALANCED",
          "1": "SAFE_SCORER",
          "2": "UPPER_HUNTER",
          "9": "HIGH_ROLLER",
          "not_an_int": "STRAIGHT_FAN"
        }
      }
      """
        .trimIndent()
    GameStateCodec.decodeSession(mixedRaw).botProfiles shouldBe
      mapOf(1 to BotProfile.Beginner(BeginnerPersonality.SAFE_SCORER))

    val corruptPersonalities =
      """
      {
        "state": {
          "phase": "PLAYING",
          "players": [{"name": "Bot 1", "type": "BOT", "bot_intelligence": "BEGINNER"}],
          "current_player_index": 0,
          "dice": [1, 2, 3, 4, 5],
          "held": [false, false, false, false, false],
          "roll_count": 0,
          "roll_sequence": 2
        },
        "bot_personalities": "corrupt"
      }
      """
        .trimIndent()
    val recovered = GameStateCodec.decodeSession(corruptPersonalities)
    recovered.state.phase shouldBe GamePhase.PLAYING
    recovered.botProfiles shouldBe emptyMap()
  }
}
