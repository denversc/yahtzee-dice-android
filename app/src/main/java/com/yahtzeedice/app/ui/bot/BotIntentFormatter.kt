package com.yahtzeedice.app.ui.bot

import com.yahtzeedice.app.bot.BotIntent
import kotlin.random.Random

/** Formats a typed [BotIntent] into a short user-facing status phrase for the bot status card. */
interface BotIntentFormatter {
  fun format(
    intent: BotIntent,
    previousText: String? = null,
    random: Random = Random.Default,
  ): String
}

/**
 * Curated 20-phrase-per-situation formatter mixing concise and playful tabletop lines without
 * immediate back-to-back repeats.
 */
object CuratedBotIntentFormatter : BotIntentFormatter {
  override fun format(
    intent: BotIntent,
    previousText: String?,
    random: Random,
  ): String {
    val candidates = phrasesFor(intent)
    val nonRepeating =
      if (previousText != null && candidates.size > 1) {
        candidates.filter { it != previousText }
      } else {
        candidates
      }
    return nonRepeating[random.nextInt(nonRepeating.size)]
  }

  internal fun phrasesFor(intent: BotIntent): List<String> = BotIntentPhrases.forIntent(intent)
}
