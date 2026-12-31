package com.yahtzeedice.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.BotSettings
import com.yahtzeedice.app.data.DefaultBotIntelligenceSetting
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.ui.bot.presentation

internal fun BotIntelligence.toDefaultIntelligenceSetting(): DefaultBotIntelligenceSetting =
  when (this) {
    BotIntelligence.MONKEY -> DefaultBotIntelligenceSetting.MONKEY
    BotIntelligence.BEGINNER -> DefaultBotIntelligenceSetting.BEGINNER
    BotIntelligence.INTERMEDIATE -> DefaultBotIntelligenceSetting.INTERMEDIATE
    BotIntelligence.EXPERT -> DefaultBotIntelligenceSetting.EXPERT
  }

internal fun BotSettings.lastUsedResolvedIntelligence(): BotIntelligence =
  copy(defaultIntelligence = DefaultBotIntelligenceSetting.LAST_USED).resolvedDefaultIntelligence()

private data class DefaultBotDifficultyOption(
  val setting: DefaultBotIntelligenceSetting,
  val title: String,
  val subtitle: String,
)

@Composable
internal fun BotsSettingsPage(
  settings: BotSettings,
  onUpdateBots: ((BotSettings) -> BotSettings) -> Unit,
) {
  val lastUsedLabel =
    stringResource(settings.lastUsedResolvedIntelligence().presentation().labelRes)
  val options = buildList {
    add(
      DefaultBotDifficultyOption(
        setting = DefaultBotIntelligenceSetting.LAST_USED,
        title = stringResource(R.string.settings_default_bot_last_used_label),
        subtitle = stringResource(R.string.settings_default_bot_last_used_subtitle, lastUsedLabel),
      ),
    )
    BotIntelligence.entries.forEach { tier ->
      val presentation = tier.presentation()
      add(
        DefaultBotDifficultyOption(
          setting = tier.toDefaultIntelligenceSetting(),
          title = stringResource(presentation.labelRes),
          subtitle = stringResource(presentation.subtitleRes),
        ),
      )
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = stringResource(R.string.settings_default_bot_difficulty_label),
        style = MaterialTheme.typography.bodyLarge,
      )
      Text(
        text = stringResource(R.string.settings_default_bot_difficulty_subtitle),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = SETTINGS_CARD_SHAPE,
      color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
      Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
        options.forEachIndexed { index, option ->
          DefaultBotDifficultyOptionRow(
            title = option.title,
            subtitle = option.subtitle,
            selected = settings.defaultIntelligence == option.setting,
            onSelect = { onUpdateBots { it.copy(defaultIntelligence = option.setting) } },
          )
          if (index < options.lastIndex) {
            HorizontalDivider(
              modifier = Modifier.padding(horizontal = 16.dp),
              color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
          }
        }
      }
    }
  }

  ToggleSwitchGroup(
    showTopDivider = true,
    items =
      listOf(
        ToggleRowItem(
          title = stringResource(R.string.settings_bot_commentary_label),
          subtitle = stringResource(R.string.settings_bot_commentary_subtitle),
          checked = settings.commentaryEnabled,
          onToggle = { onUpdateBots { it.copy(commentaryEnabled = !it.commentaryEnabled) } },
        ),
        ToggleRowItem(
          title = stringResource(R.string.settings_bot_turn_animation_label),
          subtitle = stringResource(R.string.settings_bot_turn_animation_subtitle),
          checked = settings.turnAnimationEnabled,
          onToggle = {
            onUpdateBots { it.copy(turnAnimationEnabled = !it.turnAnimationEnabled) }
          },
        ),
      ),
  )
}

@Composable
private fun DefaultBotDifficultyOptionRow(
  title: String,
  subtitle: String,
  selected: Boolean,
  onSelect: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 56.dp)
        .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
        .padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    RadioButton(selected = selected, onClick = null)
    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = title,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
