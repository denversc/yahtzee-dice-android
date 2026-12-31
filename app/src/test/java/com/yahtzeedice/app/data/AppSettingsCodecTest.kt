package com.yahtzeedice.app.data

import com.yahtzeedice.app.engine.BotIntelligence
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.Test

class AppSettingsCodecTest {

  @Test
  fun botSettingsResolvedDefaultIntelligenceHonorsExplicitTiersAndLastUsedFallback() {
    BotSettings(
        defaultIntelligence = DefaultBotIntelligenceSetting.LAST_USED,
        lastUsedIntelligence = null,
      )
      .resolvedDefaultIntelligence() shouldBe BotIntelligence.BEGINNER

    for (tier in BotIntelligence.entries) {
      BotSettings(
          defaultIntelligence = DefaultBotIntelligenceSetting.LAST_USED,
          lastUsedIntelligence = tier,
        )
        .resolvedDefaultIntelligence() shouldBe tier
    }

    val explicitCases =
      listOf(
        DefaultBotIntelligenceSetting.MONKEY to BotIntelligence.MONKEY,
        DefaultBotIntelligenceSetting.BEGINNER to BotIntelligence.BEGINNER,
        DefaultBotIntelligenceSetting.INTERMEDIATE to BotIntelligence.INTERMEDIATE,
        DefaultBotIntelligenceSetting.EXPERT to BotIntelligence.EXPERT,
      )
    for ((setting, expected) in explicitCases) {
      BotSettings(
          defaultIntelligence = setting,
          lastUsedIntelligence = BotIntelligence.EXPERT,
        )
        .resolvedDefaultIntelligence() shouldBe expected
    }
  }

  @Test
  fun settingsRoundTripDefaultSettingsWithExpectedWireKeys() {
    val defaultSettings = AppSettings()
    val encoded = GameStateCodec.encodeSettings(defaultSettings)

    encoded shouldContain """"hide_status_bar":true"""
    encoded shouldContain """"bots":{"""
    encoded shouldContain """"vibration":{"""
    encoded shouldNotContain "full_screen_enabled"
    encoded shouldNotContain "vibrate_after_bot_turn"
    GameStateCodec.decodeSettings(encoded) shouldBe defaultSettings
  }

  @Test
  fun settingsRoundTripCustomizedNestedBotVibrationAndSoundSettings() {
    for (mode in ThemeMode.entries) {
      for (defaultTier in DefaultBotIntelligenceSetting.entries) {
        val lastUsed =
          if (defaultTier == DefaultBotIntelligenceSetting.LAST_USED) {
            null
          } else {
            BotIntelligence.INTERMEDIATE
          }
        val customized =
          AppSettings(
            themeMode = mode,
            hideStatusBar = false,
            rollAnimationEnabled = false,
            bots =
              BotSettings(
                commentaryEnabled = false,
                turnAnimationEnabled = false,
                defaultIntelligence = defaultTier,
                lastUsedIntelligence = lastUsed,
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

    for (tier in BotIntelligence.entries) {
      val withLastUsed = AppSettings(bots = BotSettings(lastUsedIntelligence = tier))
      GameStateCodec.decodeSettings(GameStateCodec.encodeSettings(withLastUsed)) shouldBe
        withLastUsed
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
        """{"bots":{"default_intelligence":"UNKNOWN"}}""",
        """{"bots":{"last_used_intelligence":"UNKNOWN"}}""",
      )
    for (raw in invalidInputs) {
      GameStateCodec.decodeSettings(raw) shouldBe AppSettings()
    }
  }

  @Test
  fun settingsDecodePreservesPartialFieldsAndIgnoresUnknownKeys() {
    val partialWithExtra =
      """
      {
        "theme_mode": "DARK",
        "hide_status_bar": false,
        "future_key": 123,
        "bots": {
          "commentary_enabled": false,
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
        bots =
          BotSettings(
            commentaryEnabled = false,
            turnAnimationEnabled = true,
            defaultIntelligence = DefaultBotIntelligenceSetting.EXPERT,
            lastUsedIntelligence = BotIntelligence.MONKEY,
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
