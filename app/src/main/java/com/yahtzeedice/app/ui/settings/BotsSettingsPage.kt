package com.yahtzeedice.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.yahtzeedice.app.R

@Composable
internal fun BotsSettingsPage(
  botCommentaryEnabled: Boolean,
  botTurnAnimationEnabled: Boolean,
  innerPadding: PaddingValues,
  onBotCommentaryChanged: (Boolean) -> Unit,
  onBotTurnAnimationChanged: (Boolean) -> Unit,
) {
  SettingsSubpageColumn(innerPadding = innerPadding) {
    Column {
      ToggleSwitchRow(
        title = stringResource(R.string.settings_bot_commentary_label),
        subtitle = stringResource(R.string.settings_bot_commentary_subtitle),
        checked = botCommentaryEnabled,
        onToggle = { onBotCommentaryChanged(!botCommentaryEnabled) },
      )
      HorizontalDivider()
      ToggleSwitchRow(
        title = stringResource(R.string.settings_bot_turn_animation_label),
        subtitle = stringResource(R.string.settings_bot_turn_animation_subtitle),
        checked = botTurnAnimationEnabled,
        onToggle = { onBotTurnAnimationChanged(!botTurnAnimationEnabled) },
      )
    }
  }
}
