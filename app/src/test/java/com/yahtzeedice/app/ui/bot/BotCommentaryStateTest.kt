package com.yahtzeedice.app.ui.bot

import com.yahtzeedice.app.bot.BotIntent
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import org.junit.Test

class BotCommentaryStateTest {

  @Test
  fun publishDeduplicatesActiveIntentPassesPreviousTextAndHonorsClearAndDisabled() {
    var formatCalls = 0
    val seenPreviousTexts = mutableListOf<String?>()
    val formatter =
      object : BotIntentFormatter {
        override fun format(
          intent: BotIntent,
          previousText: String?,
          random: Random,
        ): String {
          formatCalls++
          seenPreviousTexts += previousText
          return "$intent#$formatCalls"
        }
      }
    val state = BotCommentaryState(formatter = formatter, random = Random(1))

    // Disabled commentary returns null without invoking formatter.
    state.publish(
      intent = BotIntent.ChaseYahtzee,
      commentaryEnabled = false,
      currentStatusText = "stale",
    ) shouldBe null
    formatCalls shouldBe 0

    // First enabled publish formats fresh text.
    val first =
      state.publish(
        intent = BotIntent.ChaseYahtzee,
        commentaryEnabled = true,
        currentStatusText = null,
      )
    first shouldBe "ChaseYahtzee#1"
    formatCalls shouldBe 1

    // Same intent while text is already visible reuses existing text without re-formatting.
    state.publish(
      intent = BotIntent.ChaseYahtzee,
      commentaryEnabled = true,
      currentStatusText = first,
    ) shouldBe first
    formatCalls shouldBe 1

    // Null intent clears active intent and returns null.
    state.publish(
      intent = null,
      commentaryEnabled = true,
      currentStatusText = first,
    ) shouldBe null

    // Publishing same intent after clear reformats while preserving previousText repeat history.
    val second =
      state.publish(
        intent = BotIntent.ChaseYahtzee,
        commentaryEnabled = true,
        currentStatusText = null,
      )
    second shouldBe "ChaseYahtzee#2"
    seenPreviousTexts shouldBe listOf(null, "ChaseYahtzee#1")

    // Explicit clear resets active intent while still remembering last published text.
    state.clear()
    val third =
      state.publish(
        intent = BotIntent.ScoreYahtzee,
        commentaryEnabled = true,
        currentStatusText = null,
      )
    third shouldBe "ScoreYahtzee#3"
    seenPreviousTexts.last() shouldBe "ChaseYahtzee#2"
  }
}
