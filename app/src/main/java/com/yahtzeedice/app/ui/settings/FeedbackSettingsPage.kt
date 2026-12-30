package com.yahtzeedice.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.ActionFeedbackSettings

internal data class FeedbackToggleSpec(
  val titleRes: Int,
  val subtitleRes: Int,
  val isEnabled: (ActionFeedbackSettings) -> Boolean,
  val toggle: (ActionFeedbackSettings) -> ActionFeedbackSettings,
)

internal val VIBRATION_FEEDBACK_ITEMS: List<FeedbackToggleSpec> =
  listOf(
    FeedbackToggleSpec(
      titleRes = R.string.settings_vibrate_roll_label,
      subtitleRes = R.string.settings_vibrate_roll_subtitle,
      isEnabled = { it.rollDice },
      toggle = { it.copy(rollDice = !it.rollDice) },
    ),
    FeedbackToggleSpec(
      titleRes = R.string.settings_vibrate_hold_label,
      subtitleRes = R.string.settings_vibrate_hold_subtitle,
      isEnabled = { it.holdDie },
      toggle = { it.copy(holdDie = !it.holdDie) },
    ),
    FeedbackToggleSpec(
      titleRes = R.string.settings_vibrate_score_label,
      subtitleRes = R.string.settings_vibrate_score_subtitle,
      isEnabled = { it.scoreCategory },
      toggle = { it.copy(scoreCategory = !it.scoreCategory) },
    ),
    FeedbackToggleSpec(
      titleRes = R.string.settings_vibrate_undo_label,
      subtitleRes = R.string.settings_vibrate_undo_subtitle,
      isEnabled = { it.undoScore },
      toggle = { it.copy(undoScore = !it.undoScore) },
    ),
  )

internal val SOUND_FEEDBACK_ITEMS: List<FeedbackToggleSpec> =
  listOf(
    FeedbackToggleSpec(
      titleRes = R.string.settings_sound_roll_label,
      subtitleRes = R.string.settings_sound_roll_subtitle,
      isEnabled = { it.rollDice },
      toggle = { it.copy(rollDice = !it.rollDice) },
    ),
    FeedbackToggleSpec(
      titleRes = R.string.settings_sound_hold_label,
      subtitleRes = R.string.settings_sound_hold_subtitle,
      isEnabled = { it.holdDie },
      toggle = { it.copy(holdDie = !it.holdDie) },
    ),
    FeedbackToggleSpec(
      titleRes = R.string.settings_sound_score_label,
      subtitleRes = R.string.settings_sound_score_subtitle,
      isEnabled = { it.scoreCategory },
      toggle = { it.copy(scoreCategory = !it.scoreCategory) },
    ),
    FeedbackToggleSpec(
      titleRes = R.string.settings_sound_undo_label,
      subtitleRes = R.string.settings_sound_undo_subtitle,
      isEnabled = { it.undoScore },
      toggle = { it.copy(undoScore = !it.undoScore) },
    ),
  )

internal data class ExtraFeedbackToggle(
  val titleRes: Int,
  val subtitleRes: Int,
  val checked: Boolean,
  val onToggle: () -> Unit,
)

@Composable
internal fun FeedbackSettingsPage(
  settings: ActionFeedbackSettings,
  items: List<FeedbackToggleSpec>,
  innerPadding: PaddingValues,
  onSettingsChanged: ((ActionFeedbackSettings) -> ActionFeedbackSettings) -> Unit,
  extraToggles: List<ExtraFeedbackToggle> = emptyList(),
) {
  SettingsSubpageColumn(innerPadding = innerPadding) {
    Column {
      items.forEachIndexed { index, item ->
        ToggleSwitchRow(
          title = stringResource(item.titleRes),
          subtitle = stringResource(item.subtitleRes),
          checked = item.isEnabled(settings),
          onToggle = { onSettingsChanged(item.toggle) },
        )
        if (index < items.lastIndex || extraToggles.isNotEmpty()) {
          HorizontalDivider()
        }
      }
      extraToggles.forEachIndexed { index, extra ->
        ToggleSwitchRow(
          title = stringResource(extra.titleRes),
          subtitle = stringResource(extra.subtitleRes),
          checked = extra.checked,
          onToggle = extra.onToggle,
        )
        if (index < extraToggles.lastIndex) {
          HorizontalDivider()
        }
      }
    }
  }
}
