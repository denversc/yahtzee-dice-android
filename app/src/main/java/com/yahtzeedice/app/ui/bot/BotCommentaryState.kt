package com.yahtzeedice.app.ui.bot

import com.yahtzeedice.app.bot.BotIntent
import kotlin.random.Random

/**
 * Tracks active bot commentary intent and formats non-repeating status text for the UI.
 *
 * Callers must synchronize access (for example, under the owning ViewModel's state lock).
 */
internal class BotCommentaryState(
  private val formatter: BotIntentFormatter = CuratedBotIntentFormatter,
  private val random: Random = Random.Default,
) {
  private var activeBotIntent: BotIntent? = null
  private var lastPublishedBotStatusText: String? = null

  /**
   * Computes the next bot status text for [intent], reusing [currentStatusText] when [intent]
   * matches the active intent and status text is already shown.
   */
  fun publish(
    intent: BotIntent?,
    commentaryEnabled: Boolean,
    currentStatusText: String?,
  ): String? {
    if (intent == null || !commentaryEnabled) {
      activeBotIntent = null
      return null
    }
    if (intent == activeBotIntent && currentStatusText != null) {
      return currentStatusText
    }
    val nextText =
      formatter.format(
        intent = intent,
        previousText = lastPublishedBotStatusText,
        random = random,
      )
    activeBotIntent = intent
    lastPublishedBotStatusText = nextText
    return nextText
  }

  /** Clears the active intent without forgetting [lastPublishedBotStatusText] repeat history. */
  fun clear() {
    activeBotIntent = null
  }
}
