package com.yahtzeedice.app.data

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.Test

class AppSettingsCodecTest {

  @Test
  fun settingsRoundTripDefaultSettingsWithExpectedWireKeys() {
    val defaultSettings = AppSettings()
    val encoded = GameStateCodec.encodeSettings(defaultSettings)

    encoded shouldContain """"hide_status_bar":true"""
    encoded shouldContain """"turn_transition_animation_enabled":true"""
    encoded shouldContain """"bot_thinking_animation_enabled":true"""
    encoded shouldContain """"animate_turns":true"""
    encoded shouldContain """"bots":{"""
    encoded shouldContain """"vibration":{"""
    encoded shouldNotContain "full_screen_enabled"
    encoded shouldNotContain "vibrate_after_bot_turn"
    encoded shouldNotContain "default_intelligence"
    encoded shouldNotContain "last_used_intelligence"
    encoded shouldNotContain "turn_animation_enabled"
    GameStateCodec.decodeSettings(encoded) shouldBe defaultSettings
  }

  @Test
  fun settingsRoundTripCustomizedNestedBotVibrationAndSoundSettings() {
    for (mode in ThemeMode.entries) {
      val customized =
        AppSettings(
          themeMode = mode,
          hideStatusBar = false,
          rollAnimationEnabled = false,
          turnTransitionAnimationEnabled = false,
          botThinkingAnimationEnabled = false,
          bots =
            BotSettings(
              animateTurns = false,
              commentaryEnabled = false,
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
  fun settingsDecodeReturnsDefaultsForMissingNullMalformedOrInvalidEnum() {
    val invalidInputs =
      listOf(
        null,
        "",
        "   ",
        "{not valid json",
        "[]",
        "null",
        """{"theme_mode":"UNKNOWN_MODE"}""",
      )
    for (raw in invalidInputs) {
      GameStateCodec.decodeSettings(raw) shouldBe AppSettings()
    }
  }

  @Test
  fun settingsDecodePreservesPartialFieldsAndIgnoresLegacyAndUnknownKeys() {
    val partialWithExtra =
      """
      {
        "theme_mode": "DARK",
        "hide_status_bar": false,
        "future_key": 123,
        "bots": {
          "commentary_enabled": false,
          "turn_animation_enabled": false,
          "default_intelligence": "EXPERT",
          "last_used_intelligence": "MONKEY",
          "future_bot_key": true
        },
        "vibration": {
          "actions": {"roll_dice": false, "extra": true},
          "after_bot_turn": false
        }
      }
      """
        .trimIndent()

    GameStateCodec.decodeSettings(partialWithExtra) shouldBe
      AppSettings(
        themeMode = ThemeMode.DARK,
        hideStatusBar = false,
        rollAnimationEnabled = true,
        turnTransitionAnimationEnabled = true,
        botThinkingAnimationEnabled = true,
        bots =
          BotSettings(
            animateTurns = true,
            commentaryEnabled = false,
          ),
        vibration =
          VibrationSettings(
            actions = ActionFeedbackSettings(rollDice = false),
            afterBotTurn = false,
          ),
        sound = ActionFeedbackSettings(),
      )
  }
}
