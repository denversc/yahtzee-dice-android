package com.yahtzeedice.app.ui.bot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.engine.BotIntelligence

/** Reusable pill badge displaying a localized [BotIntelligence] difficulty tier. */
@Composable
internal fun BotTierBadge(
  tier: BotIntelligence,
  modifier: Modifier = Modifier,
  containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
  contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
  verticalPadding: Dp = 3.dp,
  showDropdownIcon: Boolean = false,
) {
  val label = stringResource(tier.presentation().labelRes)

  Surface(
    shape = RoundedCornerShape(99.dp),
    color = containerColor,
    modifier = modifier,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(2.dp),
      modifier =
        Modifier.padding(
          start = if (showDropdownIcon) 8.dp else 10.dp,
          end = if (showDropdownIcon) 4.dp else 10.dp,
          top = verticalPadding,
          bottom = verticalPadding,
        ),
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = contentColor,
        maxLines = 1,
        softWrap = false,
      )
      if (showDropdownIcon) {
        val chevronSize = 16.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
        Icon(
          imageVector = Icons.Rounded.ArrowDropDown,
          contentDescription = null,
          tint = contentColor,
          modifier = Modifier.size(chevronSize),
        )
      }
    }
  }
}
