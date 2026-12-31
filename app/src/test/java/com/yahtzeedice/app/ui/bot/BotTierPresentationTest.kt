package com.yahtzeedice.app.ui.bot

import com.yahtzeedice.app.R
import com.yahtzeedice.app.engine.BotIntelligence
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.Test

class BotTierPresentationTest {
  @Test
  fun everyBotIntelligenceTierHasValidUniqueLabelAndSubtitleResources() {
    BotIntelligence.entries shouldBe
      listOf(
        BotIntelligence.MONKEY,
        BotIntelligence.BEGINNER,
        BotIntelligence.INTERMEDIATE,
        BotIntelligence.ADVANCED,
        BotIntelligence.EXPERT,
      )

    val presentations = BotIntelligence.entries.map { it.presentation() }

    presentations.all { it.labelRes != 0 && it.subtitleRes != 0 }.shouldBeTrue()
    val labels = presentations.map { it.labelRes }.toSet()
    val subtitles = presentations.map { it.subtitleRes }.toSet()
    labels shouldHaveSize BotIntelligence.entries.size
    subtitles shouldHaveSize BotIntelligence.entries.size
    (labels intersect subtitles).shouldBeEmpty()

    BotIntelligence.ADVANCED.presentation() shouldBe
      BotTierPresentation(
        labelRes = R.string.bot_tier_advanced_label,
        subtitleRes = R.string.bot_tier_advanced_subtitle,
      )
  }
}
