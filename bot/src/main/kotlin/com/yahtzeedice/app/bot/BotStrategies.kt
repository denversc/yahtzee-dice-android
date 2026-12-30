package com.yahtzeedice.app.bot

import com.yahtzeedice.app.engine.BotIntelligence

/** Registry mapping each [BotIntelligence] tier to its [BotStrategy] implementation. */
object BotStrategies {
  /**
   * Returns the [BotStrategy] for [intelligence].
   *
   * `INTERMEDIATE` and `EXPERT` currently route to [MonkeyBotStrategy] until their dedicated
   * strategies are implemented.
   */
  fun forIntelligence(intelligence: BotIntelligence): BotStrategy =
    when (intelligence) {
      BotIntelligence.MONKEY -> MonkeyBotStrategy
      BotIntelligence.BEGINNER -> BeginnerBotStrategy
      BotIntelligence.INTERMEDIATE -> MonkeyBotStrategy
      BotIntelligence.EXPERT -> MonkeyBotStrategy
    }
}
