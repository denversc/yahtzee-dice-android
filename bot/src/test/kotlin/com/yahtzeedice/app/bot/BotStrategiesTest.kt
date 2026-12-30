package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import io.kotest.matchers.shouldBe
import org.junit.Assert.assertSame
import org.junit.Test

class BotStrategiesTest {

  @Test
  fun forIntelligenceReturnsMonkeyBotStrategyForEveryTier() {
    BotStrategies.forIntelligence(BotIntelligence.MONKEY) shouldBe MonkeyBotStrategy
    BotStrategies.forIntelligence(BotIntelligence.BEGINNER) shouldBe MonkeyBotStrategy
    BotStrategies.forIntelligence(BotIntelligence.INTERMEDIATE) shouldBe MonkeyBotStrategy
    BotStrategies.forIntelligence(BotIntelligence.EXPERT) shouldBe MonkeyBotStrategy

    BotIntelligence.entries.forEach { intelligence ->
      assertSame(MonkeyBotStrategy, BotStrategies.forIntelligence(intelligence))
    }
  }
}
