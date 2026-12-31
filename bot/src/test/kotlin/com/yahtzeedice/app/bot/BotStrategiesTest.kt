package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence
import org.junit.Assert.assertSame
import org.junit.Test

class BotStrategiesTest {

  @Test
  fun forIntelligenceRoutesMonkeyBeginnerAndPlaceholderTiers() {
    assertSame(MonkeyBotStrategy, BotStrategies.forIntelligence(BotIntelligence.MONKEY))
    val defaultBeginner = BotStrategies.forIntelligence(BotIntelligence.BEGINNER)
    assert(defaultBeginner is BeginnerBotStrategy)
    assert((defaultBeginner as BeginnerBotStrategy).personality == BeginnerPersonality.BALANCED)
    assertSame(
      defaultBeginner,
      BotStrategies.forIntelligence(BotIntelligence.BEGINNER, BeginnerPersonality.BALANCED),
    )
    for (personality in BeginnerPersonality.entries) {
      val first = BotStrategies.forIntelligence(BotIntelligence.BEGINNER, personality)
      val second = BotStrategies.forIntelligence(BotIntelligence.BEGINNER, personality)
      assertSame(first, second)
    }
    assertSame(MonkeyBotStrategy, BotStrategies.forIntelligence(BotIntelligence.INTERMEDIATE))
    assertSame(MonkeyBotStrategy, BotStrategies.forIntelligence(BotIntelligence.EXPERT))
  }
}
