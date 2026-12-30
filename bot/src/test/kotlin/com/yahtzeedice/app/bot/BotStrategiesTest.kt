package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import org.junit.Assert.assertSame
import org.junit.Test

class BotStrategiesTest {

  @Test
  fun forIntelligenceRoutesMonkeyBeginnerAndPlaceholderTiers() {
    assertSame(MonkeyBotStrategy, BotStrategies.forIntelligence(BotIntelligence.MONKEY))
    assertSame(BeginnerBotStrategy, BotStrategies.forIntelligence(BotIntelligence.BEGINNER))
    assertSame(MonkeyBotStrategy, BotStrategies.forIntelligence(BotIntelligence.INTERMEDIATE))
    assertSame(MonkeyBotStrategy, BotStrategies.forIntelligence(BotIntelligence.EXPERT))
  }
}
