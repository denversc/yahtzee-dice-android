package com.yahtzeedice.app.ui.settings

import com.yahtzeedice.app.data.ActionFeedbackSettings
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
}
