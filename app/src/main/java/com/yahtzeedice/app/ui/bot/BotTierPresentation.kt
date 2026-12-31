package com.yahtzeedice.app.ui.bot

import androidx.annotation.StringRes
import com.yahtzeedice.app.R
import com.yahtzeedice.app.engine.BotIntelligence

/** Localized display label and playstyle subtitle for a [BotIntelligence] difficulty tier. */
internal data class BotTierPresentation(
  @StringRes val labelRes: Int,
  @StringRes val subtitleRes: Int,
)

/** Maps each [BotIntelligence] tier uniformly to its localized display label and subtitle. */
internal fun BotIntelligence.presentation(): BotTierPresentation =
  when (this) {
    BotIntelligence.MONKEY ->
      BotTierPresentation(
        labelRes = R.string.bot_tier_monkey_label,
        subtitleRes = R.string.bot_tier_monkey_subtitle,
      )
    BotIntelligence.BEGINNER ->
      BotTierPresentation(
        labelRes = R.string.bot_tier_beginner_label,
        subtitleRes = R.string.bot_tier_beginner_subtitle,
      )
    BotIntelligence.INTERMEDIATE ->
      BotTierPresentation(
        labelRes = R.string.bot_tier_intermediate_label,
        subtitleRes = R.string.bot_tier_intermediate_subtitle,
      )
    BotIntelligence.ADVANCED ->
      BotTierPresentation(
        labelRes = R.string.bot_tier_advanced_label,
        subtitleRes = R.string.bot_tier_advanced_subtitle,
      )
    BotIntelligence.EXPERT ->
      BotTierPresentation(
        labelRes = R.string.bot_tier_expert_label,
        subtitleRes = R.string.bot_tier_expert_subtitle,
      )
  }
