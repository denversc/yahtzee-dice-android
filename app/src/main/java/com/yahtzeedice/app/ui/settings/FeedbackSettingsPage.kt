package com.yahtzeedice.app.ui.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.ActionFeedbackSettings
import com.yahtzeedice.app.data.VibrationSettings

internal enum class FeedbackAction(
  @StringRes val titleRes: Int,
  @StringRes val vibrationSubtitleRes: Int,
  @StringRes val soundSubtitleRes: Int,
  val isEnabled: (ActionFeedbackSettings) -> Boolean,
  val toggle: (ActionFeedbackSettings) -> ActionFeedbackSettings,
) {
  ROLL(
    titleRes = R.string.settings_feedback_roll_label,
    vibrationSubtitleRes = R.string.settings_vibrate_roll_subtitle,
    soundSubtitleRes = R.string.settings_sound_roll_subtitle,
    isEnabled = { it.rollDice },
    toggle = { it.copy(rollDice = !it.rollDice) },
  ),
  HOLD(
    titleRes = R.string.settings_feedback_hold_label,
    vibrationSubtitleRes = R.string.settings_vibrate_hold_subtitle,
    soundSubtitleRes = R.string.settings_sound_hold_subtitle,
    isEnabled = { it.holdDie },
    toggle = { it.copy(holdDie = !it.holdDie) },
  ),
  SCORE(
    titleRes = R.string.settings_feedback_score_label,
    vibrationSubtitleRes = R.string.settings_vibrate_score_subtitle,
    soundSubtitleRes = R.string.settings_sound_score_subtitle,
    isEnabled = { it.scoreCategory },
    toggle = { it.copy(scoreCategory = !it.scoreCategory) },
  ),
  UNDO(
    titleRes = R.string.settings_feedback_undo_label,
    vibrationSubtitleRes = R.string.settings_vibrate_undo_subtitle,
    soundSubtitleRes = R.string.settings_sound_undo_subtitle,
    isEnabled = { it.undoScore },
    toggle = { it.copy(undoScore = !it.undoScore) },
  ),
}

@Composable
internal fun VibrationSettingsPage(
  settings: VibrationSettings,
  onUpdateVibration: ((VibrationSettings) -> VibrationSettings) -> Unit,
  animateBotTurns: Boolean = true,
) {
  val actionRows =
    actionFeedbackToggleItems(
      settings = settings.actions,
      subtitleResFor = { it.vibrationSubtitleRes },
      onUpdateActions = { transform ->
        onUpdateVibration { it.copy(actions = transform(it.actions)) }
      },
    )
  val afterBotTurnRow =
    ToggleRowItem(
      title = stringResource(R.string.settings_vibrate_after_bot_label),
      subtitle = stringResource(R.string.settings_vibrate_after_bot_subtitle),
      checked = settings.afterBotTurn,
      onToggle = { onUpdateVibration { it.copy(afterBotTurn = !it.afterBotTurn) } },
      enabled = animateBotTurns,
      disabledNote = stringResource(R.string.settings_requires_animate_bot_turns),
    )
  ToggleSwitchGroup(items = actionRows + afterBotTurnRow)
}

@Composable
internal fun SoundSettingsPage(
  settings: ActionFeedbackSettings,
  onUpdateSound: ((ActionFeedbackSettings) -> ActionFeedbackSettings) -> Unit,
) {
  ToggleSwitchGroup(
    items =
      actionFeedbackToggleItems(
        settings = settings,
        subtitleResFor = { it.soundSubtitleRes },
        onUpdateActions = onUpdateSound,
      ),
  )
}

@Composable
private fun actionFeedbackToggleItems(
  settings: ActionFeedbackSettings,
  subtitleResFor: (FeedbackAction) -> Int,
  onUpdateActions: ((ActionFeedbackSettings) -> ActionFeedbackSettings) -> Unit,
): List<ToggleRowItem> =
  FeedbackAction.entries.map { action ->
    ToggleRowItem(
      title = stringResource(action.titleRes),
      subtitle = stringResource(subtitleResFor(action)),
      checked = action.isEnabled(settings),
      onToggle = { onUpdateActions(action.toggle) },
    )
  }
