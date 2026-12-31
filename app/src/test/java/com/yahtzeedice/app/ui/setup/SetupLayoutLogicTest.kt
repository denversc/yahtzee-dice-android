package com.yahtzeedice.app.ui.setup

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import org.junit.Test

class SetupLayoutLogicTest {

  @Test
  fun shouldStackSetupControlsTriggersOnNarrowWidthOrLargeFontScale() {
    shouldStackSetupControls(maxWidthDp = 299f, fontScale = 1.0f).shouldBeTrue()
    shouldStackSetupControls(maxWidthDp = 300f, fontScale = 1.0f).shouldBeFalse()
    shouldStackSetupControls(maxWidthDp = 360f, fontScale = 1.35f).shouldBeTrue()
    shouldStackSetupControls(maxWidthDp = 360f, fontScale = 1.34f).shouldBeFalse()
  }
}
