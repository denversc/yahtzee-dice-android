package com.yahtzeedice.app.data

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.GamePhase
import com.yahtzeedice.app.engine.PlayerType
import com.yahtzeedice.app.engine.SetupPlayer
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import io.kotest.matchers.shouldBe
import org.junit.Test

class BotPlayByPlayCodecTest {

  @Test
  fun encodesAndDecodesBotPlayByPlayEntriesRoundTrip() {
    val game =
      YahtzeeRules.startNewGame(
        listOf(
          SetupPlayer("Alice", PlayerType.Human),
          SetupPlayer("Bot 1", PlayerType.Bot(BotIntelligence.ADVANCED)),
        ),
      )
    val entries =
      listOf(
        BotPlayByPlayEntry(
          playerIndex = 1,
          playerName = "Bot 1",
          botIntelligence = BotIntelligence.ADVANCED,
          roundNumber = 1,
          rolls =
            listOf(
              BotPlayByPlayRoll(
                rollNumber = 1,
                dice = listOf(6, 6, 2, 3, 4),
                held = listOf(true, true, false, false, false),
                message = "Keeping the sixes.",
              ),
              BotPlayByPlayRoll(
                rollNumber = 2,
                dice = listOf(6, 6, 6, 1, 5),
                held = listOf(true, true, true, false, false),
                message = "Chasing more sixes.",
              ),
            ),
          scoredCategory = YahtzeeCategory.SIXES,
          scoredPoints = 18,
        ),
      )
    val session =
      GameSession(
        gameId = "pbp-roundtrip",
        state = game.copy(phase = GamePhase.PLAYING),
        botPlayByPlay = entries,
      )

    val encoded = GameStateCodec.encodeSession(session)
    val decoded = GameStateCodec.decodeSession(encoded)

    decoded.botPlayByPlay shouldBe entries
  }

  @Test
  fun omitsOrIgnoresMalformedBotPlayByPlayEntries() {
    val raw =
      """
      {
        "game_id": "pbp-malformed",
        "bot_play_by_play": [
          {
            "player_index": 1,
            "player_name": "Bad Tier",
            "bot_intelligence": "UNKNOWN_TIER",
            "round_number": 1,
            "rolls": [],
            "scored_category": "ONES",
            "scored_points": 3
          },
          {
            "player_index": 1,
            "player_name": "Good Bot",
            "bot_intelligence": "BEGINNER",
            "round_number": 2,
            "rolls": [
              {
                "roll_number": 1,
                "dice": [1, 2, 3],
                "held": [true, false, false],
                "message": "Invalid dice count"
              },
              {
                "roll_number": 2,
                "dice": [5, 5, 5, 2, 3],
                "held": [true, true, true, false, false],
                "message": "Going for fives."
              }
            ],
            "scored_category": "FIVES",
            "scored_points": 15
          }
        ]
      }
      """.trimIndent()

    val decoded = GameStateCodec.decodeSession(raw)
    decoded.botPlayByPlay shouldBe
      listOf(
        BotPlayByPlayEntry(
          playerIndex = 1,
          playerName = "Good Bot",
          botIntelligence = BotIntelligence.BEGINNER,
          roundNumber = 2,
          rolls =
            listOf(
              BotPlayByPlayRoll(
                rollNumber = 2,
                dice = listOf(5, 5, 5, 2, 3),
                held = listOf(true, true, true, false, false),
                message = "Going for fives.",
              ),
            ),
          scoredCategory = YahtzeeCategory.FIVES,
          scoredPoints = 15,
        ),
      )
  }

  @Test
  fun skipsOnlyBrokenItemInArrayAndDeduplicatesAndValidatesRanges() {
    val raw =
      """
      {
        "game_id": "pbp-hardened",
        "bot_play_by_play": [
          {
            "player_index": 1,
            "bot_intelligence": "BEGINNER",
            "round_number": 1,
            "scored_category": "ONES",
            "scored_points": 3
          },
          {
            "player_index": -1,
            "player_name": "Neg Player",
            "bot_intelligence": "BEGINNER",
            "round_number": 1,
            "rolls": [],
            "scored_category": "ONES",
            "scored_points": 3
          },
          {
            "player_index": 1,
            "player_name": "Zero Round",
            "bot_intelligence": "BEGINNER",
            "round_number": 0,
            "rolls": [],
            "scored_category": "ONES",
            "scored_points": 3
          },
          {
            "player_index": 1,
            "player_name": "Valid Bot",
            "bot_intelligence": "BEGINNER",
            "round_number": 1,
            "rolls": [
              {
                "roll_number": 4,
                "dice": [1, 2, 3, 4, 5],
                "held": [false, false, false, false, false],
                "message": "Invalid roll number"
              },
              {
                "roll_number": 1,
                "dice": [1, 2, 7, 4, 5],
                "held": [false, false, false, false, false],
                "message": "Invalid die value"
              },
              {
                "roll_number": 1,
                "dice": [6, 6, 6, 2, 3],
                "held": [true, true, true, false, false],
                "message": "Keeping sixes."
              }
            ],
            "scored_category": "SIXES",
            "scored_points": 18
          },
          {
            "player_index": 1,
            "player_name": "Duplicate Valid Bot",
            "bot_intelligence": "BEGINNER",
            "round_number": 1,
            "rolls": [],
            "scored_category": "SIXES",
            "scored_points": 12
          }
        ]
      }
      """.trimIndent()

    val decoded = GameStateCodec.decodeSession(raw)
    decoded.botPlayByPlay shouldBe
      listOf(
        BotPlayByPlayEntry(
          playerIndex = 1,
          playerName = "Valid Bot",
          botIntelligence = BotIntelligence.BEGINNER,
          roundNumber = 1,
          rolls =
            listOf(
              BotPlayByPlayRoll(
                rollNumber = 1,
                dice = listOf(6, 6, 6, 2, 3),
                held = listOf(true, true, true, false, false),
                message = "Keeping sixes.",
              ),
            ),
          scoredCategory = YahtzeeCategory.SIXES,
          scoredPoints = 18,
        ),
      )
  }
}
