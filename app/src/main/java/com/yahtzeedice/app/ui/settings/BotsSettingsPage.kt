package com.yahtzeedice.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.yahtzeedice.app.R

@Composable
internal fun BotsSettingsPage(
  botCommentaryEnabled: Boolean,
  innerPadding: PaddingValues,
  onBotCommentaryChanged: (Boolean) -> Unit,
) {
  SettingsSubpageColumn(innerPadding = innerPadding) {
    Column {
      ToggleSwitchRow(
        title = stringResource(R.string.settings_bot_commentary_label),
        subtitle = stringResource(R.string.settings_bot_commentary_subtitle),
        checked = botCommentaryEnabled,
        onToggle = { onBotCommentaryChanged(!botCommentaryEnabled) },
      )
    }
  }
}
