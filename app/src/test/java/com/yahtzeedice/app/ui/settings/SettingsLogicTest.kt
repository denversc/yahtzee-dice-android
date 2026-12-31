package com.yahtzeedice.app.ui.settings

import com.yahtzeedice.app.data.ActionFeedbackSettings
import com.yahtzeedice.app.data.BotSettings
import com.yahtzeedice.app.data.DefaultBotIntelligenceSetting
import com.yahtzeedice.app.engine.BotIntelligence
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.Test

class SettingsLogicTest {

  @Test
  fun feedbackActionLensesReadAndToggleEachActionIndependently() {
    val allEnabled = ActionFeedbackSettings()

    for (action in FeedbackAction.entries) {
      action.isEnabled(allEnabled).shouldBeTrue()
      val toggledOff = action.toggle(allEnabled)
      action.isEnabled(toggledOff).shouldBeFalse()
      for (other in FeedbackAction.entries) {
        if (other != action) {
          other.isEnabled(toggledOff).shouldBeTrue()
        }
      }
      action.toggle(toggledOff) shouldBe allEnabled
    }
  }

  @Test
  fun feedbackActionsHaveUniqueNonZeroStringResources() {
    val actions = FeedbackAction.entries
    actions
      .all { it.titleRes != 0 && it.vibrationSubtitleRes != 0 && it.soundSubtitleRes != 0 }
      .shouldBeTrue()
    actions.map { it.titleRes }.toSet() shouldHaveSize actions.size
    actions.map { it.vibrationSubtitleRes }.toSet() shouldHaveSize actions.size
    actions.map { it.soundSubtitleRes }.toSet() shouldHaveSize actions.size
  }

  @Test
  fun botIntelligenceToDefaultSettingMapsAllTiersBijectively() {
    val mapped = BotIntelligence.entries.map { it.toDefaultIntelligenceSetting() }
    mapped.toSet() shouldHaveSize BotIntelligence.entries.size

    for (tier in BotIntelligence.entries) {
      val setting = tier.toDefaultIntelligenceSetting()
      BotSettings(defaultIntelligence = setting).resolvedDefaultIntelligence() shouldBe tier
    }
  }

  @Test
  fun lastUsedResolvedIntelligenceReflectsLastUsedRegardlessOfCurrentDefaultSetting() {
    BotSettings(
        defaultIntelligence = DefaultBotIntelligenceSetting.EXPERT,
        lastUsedIntelligence = null,
      )
      .lastUsedResolvedIntelligence() shouldBe BotIntelligence.BEGINNER

    for (tier in BotIntelligence.entries) {
      BotSettings(
          defaultIntelligence = DefaultBotIntelligenceSetting.EXPERT,
          lastUsedIntelligence = tier,
        )
        .lastUsedResolvedIntelligence() shouldBe tier
    }
  }
}
