package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence

/** Registry mapping each [BotIntelligence] tier to its [BotStrategy] implementation. */
object BotStrategies {
  private val beginnerByPersonality: Map<BeginnerPersonality, BotStrategy> =
    BeginnerPersonality.entries.associateWith { personality ->
      if (personality == BeginnerPersonality.BALANCED) {
        BeginnerBotStrategy
      } else {
        BeginnerBotStrategy(personality)
      }
    }

  /**
   * Returns the [BotStrategy] for [intelligence].
   *
   * `INTERMEDIATE` and `EXPERT` currently route to [MonkeyBotStrategy] until their dedicated
   * strategies are implemented.
   */
  fun forIntelligence(
    intelligence: BotIntelligence,
    beginnerPersonality: BeginnerPersonality = BeginnerPersonality.BALANCED,
  ): BotStrategy =
    when (intelligence) {
      BotIntelligence.MONKEY -> MonkeyBotStrategy
      BotIntelligence.BEGINNER -> beginnerByPersonality.getValue(beginnerPersonality)
      BotIntelligence.INTERMEDIATE -> MonkeyBotStrategy
      BotIntelligence.EXPERT -> MonkeyBotStrategy
    }
}
