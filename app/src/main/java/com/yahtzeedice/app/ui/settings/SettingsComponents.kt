package com.yahtzeedice.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal val SETTINGS_CARD_SHAPE = RoundedCornerShape(16.dp)

internal data class ToggleRowItem(
  val title: String,
  val subtitle: String,
  val checked: Boolean,
  val onToggle: () -> Unit,
  val enabled: Boolean = true,
  val disabledNote: String? = null,
)

@Composable
internal fun SettingsSubpageColumn(
  innerPadding: PaddingValues,
  content: @Composable ColumnScope.() -> Unit,
) {
  val layoutDirection = LocalLayoutDirection.current
  Column(
    modifier =
      Modifier.fillMaxSize()
        .padding(
          top = innerPadding.calculateTopPadding(),
          start = innerPadding.calculateStartPadding(layoutDirection),
          end = innerPadding.calculateEndPadding(layoutDirection),
        )
        .verticalScroll(rememberScrollState())
        .padding(
          start = 16.dp,
          end = 16.dp,
          top = 12.dp,
          bottom = 16.dp + innerPadding.calculateBottomPadding(),
        ),
    verticalArrangement = Arrangement.spacedBy(20.dp),
    content = content,
  )
}

@Composable
internal fun ToggleSwitchGroup(
  items: List<ToggleRowItem>,
  modifier: Modifier = Modifier,
  showTopDivider: Boolean = false,
) {
  Column(modifier = modifier) {
    if (showTopDivider && items.isNotEmpty()) {
      HorizontalDivider()
    }
    items.forEachIndexed { index, item ->
      ToggleSwitchRow(
        title = item.title,
        subtitle = item.subtitle,
        checked = item.checked,
        onToggle = item.onToggle,
        enabled = item.enabled,
        disabledNote = item.disabledNote,
      )
      if (index < items.lastIndex) {
        HorizontalDivider()
      }
    }
  }
}

@Composable
private fun ToggleSwitchRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onToggle: () -> Unit,
  enabled: Boolean = true,
  disabledNote: String? = null,
) {
  val titleColor =
    if (enabled) {
      MaterialTheme.colorScheme.onSurface
    } else {
      MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }
  val subtitleColor =
    if (enabled) {
      MaterialTheme.colorScheme.onSurfaceVariant
    } else {
      MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    }
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 56.dp)
        .clip(MaterialTheme.shapes.small)
        .toggleable(
          value = checked,
          enabled = enabled,
          role = Role.Switch,
          onValueChange = { onToggle() },
        )
        .padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(text = title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = subtitleColor,
      )
      if (!enabled && !disabledNote.isNullOrBlank()) {
        Text(
          text = disabledNote,
          style = MaterialTheme.typography.bodySmall,
          color = subtitleColor,
        )
      }
    }
    Switch(checked = checked, onCheckedChange = null, enabled = enabled)
  }
}
