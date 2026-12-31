package com.yahtzeedice.app.ui.bot

import com.yahtzeedice.app.engine.BotIntelligence
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import org.junit.Test

class BotTierPresentationTest {
  @Test
  fun everyBotIntelligenceTierHasValidUniqueLabelAndSubtitleResources() {
    val presentations = BotIntelligence.entries.map { it.presentation() }

    presentations.all { it.labelRes != 0 && it.subtitleRes != 0 }.shouldBeTrue()
    val labels = presentations.map { it.labelRes }.toSet()
    val subtitles = presentations.map { it.subtitleRes }.toSet()
    labels shouldHaveSize BotIntelligence.entries.size
    subtitles shouldHaveSize BotIntelligence.entries.size
    (labels intersect subtitles).shouldBeEmpty()
  }
}
