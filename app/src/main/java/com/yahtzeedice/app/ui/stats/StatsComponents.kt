package com.yahtzeedice.app.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.data.db.GameOutcome
import com.yahtzeedice.app.data.db.MatchupSummary
import com.yahtzeedice.app.data.db.PlayerProfileRecord
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.ui.harmonizedPlayerAccentPalette
import com.yahtzeedice.app.ui.theme.LocalIsDarkTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal fun formatTimestamp(rfc3339: String): String = runCatching {
  val instant = Instant.parse(rfc3339)
  val formatter = DateTimeFormatter.ofPattern("MMM d · h:mm a", Locale.getDefault())
  formatter.format(instant.atZone(ZoneId.systemDefault()))
}
  .getOrDefault(rfc3339.take(10))

internal fun formatPercent(value: Double): String = "${value.roundToInt()}%"

internal fun formatAvg(value: Double): String = value.roundToInt().toString()

internal fun formatMedian(value: Double): String =
  if (value % 1.0 == 0.0) value.toInt().toString() else "%.1f".format(Locale.US, value)

internal fun formatStreak(streak: Int): String =
  when {
    streak > 0 -> "+$streak W"
    streak < 0 -> "${streak} L"
    else -> "—"
  }

internal fun isSoloMatchup(players: List<PlayerProfileRecord>): Boolean {
  if (players.size <= 1) return true
  return players.map { it.id }.distinct().size == 1
}

internal fun matchupDisplayTitle(matchup: MatchupSummary): String {
  val custom = matchup.customName?.trim()
  if (!custom.isNullOrEmpty()) return custom
  val names = matchup.players.map { it.displayName.removeSuffix(" Bot") }
  return if (names.isEmpty()) "Matchup" else names.joinToString(" vs. ")
}

internal fun categoryShortLabel(category: YahtzeeCategory): String =
  when (category) {
    YahtzeeCategory.ONES -> "Ones"
    YahtzeeCategory.TWOS -> "Twos"
    YahtzeeCategory.THREES -> "Threes"
    YahtzeeCategory.FOURS -> "Fours"
    YahtzeeCategory.FIVES -> "Fives"
    YahtzeeCategory.SIXES -> "Sixes"
    YahtzeeCategory.THREE_OF_A_KIND -> "3 of a Kind"
    YahtzeeCategory.FOUR_OF_A_KIND -> "4 of a Kind"
    YahtzeeCategory.FULL_HOUSE -> "Full House"
    YahtzeeCategory.SMALL_STRAIGHT -> "Sm. Straight"
    YahtzeeCategory.LARGE_STRAIGHT -> "Lg. Straight"
    YahtzeeCategory.YAHTZEE -> "Yahtzee"
    YahtzeeCategory.CHANCE -> "Chance"
  }

@Composable
internal fun playerAccentColor(colorIndex: Int?): Color {
  val colorScheme = MaterialTheme.colorScheme
  val isDark = LocalIsDarkTheme.current
  val slot = Math.floorMod(colorIndex ?: 0, SetupPlayers.COLOR_SLOT_COUNT)
  return remember(
      colorScheme.primary,
      colorScheme.onPrimary,
      colorScheme.primaryContainer,
      colorScheme.onPrimaryContainer,
      slot,
      isDark,
    ) {
      harmonizedPlayerAccentPalette(
        primary = colorScheme.primary,
        onPrimary = colorScheme.onPrimary,
        primaryContainer = colorScheme.primaryContainer,
        onPrimaryContainer = colorScheme.onPrimaryContainer,
        colorSlot = slot,
        isDark = isDark,
      )
    }
    .accent
}

@Composable
internal fun ColorDot(
  colorIndex: Int?,
  modifier: Modifier = Modifier,
  size: Dp = 9.dp,
) {
  Box(
    modifier = modifier.size(size).clip(CircleShape).background(playerAccentColor(colorIndex)),
  )
}

@Composable
internal fun SectionLabel(
  text: String,
  modifier: Modifier = Modifier,
) {
  Text(
    text = text.uppercase(),
    style = MaterialTheme.typography.labelSmall,
    fontWeight = FontWeight.Bold,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = modifier.padding(horizontal = 4.dp, vertical = 2.dp),
  )
}

@Composable
internal fun SmallBadge(
  text: String,
  modifier: Modifier = Modifier,
  containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
  contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
  Surface(
    color = containerColor,
    contentColor = contentColor,
    shape = RoundedCornerShape(6.dp),
    modifier = modifier,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
    )
  }
}

@Composable
internal fun OutcomeBadge(
  outcome: GameOutcome,
  modifier: Modifier = Modifier,
) {
  val (label, bg, fg) =
    when (outcome) {
      GameOutcome.WIN ->
        Triple(
          "W",
          Color(0xFF1F7A5C).copy(alpha = 0.22f),
          MaterialTheme.colorScheme.primary,
        )
      GameOutcome.LOSS ->
        Triple(
          "L",
          MaterialTheme.colorScheme.errorContainer,
          MaterialTheme.colorScheme.onErrorContainer,
        )
      GameOutcome.TIE ->
        Triple(
          "T",
          MaterialTheme.colorScheme.tertiaryContainer,
          MaterialTheme.colorScheme.onTertiaryContainer,
        )
      GameOutcome.SOLO ->
        Triple(
          "SOLO",
          MaterialTheme.colorScheme.surfaceContainerHighest,
          MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
  SmallBadge(text = label, containerColor = bg, contentColor = fg, modifier = modifier)
}

@Composable
internal fun KpiCard(
  label: String,
  value: String,
  subtitle: String,
  modifier: Modifier = Modifier,
  dotColorIndex: Int? = null,
) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(14.dp),
    modifier = modifier,
  ) {
    Column(
      verticalArrangement = Arrangement.spacedBy(2.dp),
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (dotColorIndex != null) {
          ColorDot(colorIndex = dotColorIndex, size = 8.dp)
        }
        Text(
          text = label.uppercase(),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
      Text(
        text = value,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
    }
  }
}
