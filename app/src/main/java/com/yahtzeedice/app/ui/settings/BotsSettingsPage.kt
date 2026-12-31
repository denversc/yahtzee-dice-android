package com.yahtzeedice.app.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.BotSettings

@Composable
internal fun BotsSettingsPage(
  settings: BotSettings,
  onUpdateBots: ((BotSettings) -> BotSettings) -> Unit,
) {
  ToggleSwitchGroup(
    showTopDivider = false,
    items =
      listOf(
        ToggleRowItem(
          title = stringResource(R.string.settings_bot_animate_turns_label),
          subtitle = stringResource(R.string.settings_bot_animate_turns_subtitle),
          checked = settings.animateTurns,
          onToggle = { onUpdateBots { it.copy(animateTurns = !it.animateTurns) } },
        ),
        ToggleRowItem(
          title = stringResource(R.string.settings_bot_commentary_label),
          subtitle = stringResource(R.string.settings_bot_commentary_subtitle),
          checked = settings.commentaryEnabled,
          onToggle = { onUpdateBots { it.copy(commentaryEnabled = !it.commentaryEnabled) } },
          enabled = settings.animateTurns,
        ),
      ),
  )
}
