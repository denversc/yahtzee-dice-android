package com.yahtzeedice.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.ThemeMode

private data class ThemeOption(
  val mode: ThemeMode,
  val labelRes: Int,
  val icon: ImageVector,
)

private val THEME_OPTIONS =
  listOf(
    ThemeOption(
      mode = ThemeMode.LIGHT,
      labelRes = R.string.settings_theme_light,
      icon = Icons.Rounded.LightMode,
    ),
    ThemeOption(
      mode = ThemeMode.DARK,
      labelRes = R.string.settings_theme_dark,
      icon = Icons.Rounded.DarkMode,
    ),
    ThemeOption(
      mode = ThemeMode.SYSTEM,
      labelRes = R.string.settings_theme_auto,
      icon = Icons.Rounded.Monitor,
    ),
  )

@Composable
internal fun AppearanceSettingsPage(
  themeMode: ThemeMode,
  fullScreenEnabled: Boolean,
  rollAnimationEnabled: Boolean,
  innerPadding: PaddingValues,
  onThemeModeSelected: (ThemeMode) -> Unit,
  onFullScreenChanged: (Boolean) -> Unit,
  onRollAnimationChanged: (Boolean) -> Unit,
) {
  SettingsSubpageColumn(innerPadding = innerPadding) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = stringResource(R.string.settings_theme_label),
          style = MaterialTheme.typography.bodyLarge,
        )
        Text(
          text = stringResource(R.string.settings_theme_subtitle),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        THEME_OPTIONS.forEachIndexed { index, option ->
          SegmentedButton(
            shape = SegmentedButtonDefaults.itemShape(index = index, count = THEME_OPTIONS.size),
            onClick = { onThemeModeSelected(option.mode) },
            selected = themeMode == option.mode,
            icon = {
              Icon(
                imageVector = option.icon,
                contentDescription = null,
                modifier = Modifier.size(SegmentedButtonDefaults.IconSize),
              )
            },
          ) {
            Text(
              text = stringResource(option.labelRes),
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }

    Column {
      HorizontalDivider()
      ToggleSwitchRow(
        title = stringResource(R.string.settings_full_screen_label),
        subtitle = stringResource(R.string.settings_full_screen_subtitle),
        checked = fullScreenEnabled,
        onToggle = { onFullScreenChanged(!fullScreenEnabled) },
      )
      HorizontalDivider()
      ToggleSwitchRow(
        title = stringResource(R.string.settings_roll_animation_label),
        subtitle = stringResource(R.string.settings_roll_animation_subtitle),
        checked = rollAnimationEnabled,
        onToggle = { onRollAnimationChanged(!rollAnimationEnabled) },
      )
    }
  }
}
