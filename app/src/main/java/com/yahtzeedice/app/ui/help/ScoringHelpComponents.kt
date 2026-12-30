package com.yahtzeedice.app.ui.help

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.engine.RuleSegment
import com.yahtzeedice.app.engine.ScoringExample
import com.yahtzeedice.app.engine.ScoringHelpSpec
import com.yahtzeedice.app.engine.ScoringHelpTarget
import com.yahtzeedice.app.ui.ScorecardBonusLabel
import com.yahtzeedice.app.ui.ScorecardCategoryIcon
import com.yahtzeedice.app.ui.drawDiePips

internal fun List<RuleSegment>.toAnnotatedString(emphasizedWeight: FontWeight): AnnotatedString =
  buildAnnotatedString {
    forEach { segment ->
      if (segment.emphasized) {
        withStyle(SpanStyle(fontWeight = emphasizedWeight)) { append(segment.text) }
      } else {
        append(segment.text)
      }
    }
  }

@Composable
internal fun HelpSectionCard(
  title: String,
  specs: List<ScoringHelpSpec>,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = title,
      style = MaterialTheme.typography.titleSmall,
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier.padding(horizontal = 4.dp),
    )
    Surface(
      shape = RoundedCornerShape(16.dp),
      color = MaterialTheme.colorScheme.surface,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.fillMaxWidth()) {
        specs.forEachIndexed { index, spec ->
          Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            HelpEntryRow(spec = spec, showLargeHeader = false)
          }
          if (index < specs.lastIndex) {
            HorizontalDivider(
              thickness = 0.5.dp,
              color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            )
          }
        }
      }
    }
  }
}

@Composable
internal fun HelpEntryRow(
  spec: ScoringHelpSpec,
  showLargeHeader: Boolean,
) {
  val iconSize = if (showLargeHeader) 30.dp else 26.dp
  Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
    Row(
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(if (showLargeHeader) 40.dp else 32.dp),
      ) {
        when (val target = spec.target) {
          is ScoringHelpTarget.Category ->
            ScorecardCategoryIcon(category = target.category, iconSize = iconSize)
          ScoringHelpTarget.UpperBonus -> ScorecardBonusLabel(iconSize = iconSize)
        }
      }
      Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f),
      ) {
        Text(
          text = spec.title,
          style =
            if (showLargeHeader) MaterialTheme.typography.titleMedium
            else MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = spec.ruleSegments.toAnnotatedString(FontWeight.SemiBold),
          style =
            if (showLargeHeader) MaterialTheme.typography.bodyMedium
            else MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    spec.example?.let { example ->
      // Render across the full width below the rule so the score pill never gets squeezed.
      MiniExampleDiceRow(
        example = example,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

@Composable
private fun MiniExampleDiceRow(
  example: ScoringExample,
  modifier: Modifier = Modifier,
) {
  val description =
    "Example roll: ${example.dice.joinToString(", ")}, scores ${example.score} points"
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(5.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
    itemVerticalAlignment = Alignment.CenterVertically,
    modifier = modifier.clearAndSetSemantics { contentDescription = description },
  ) {
    example.dice.forEachIndexed { index, face ->
      MiniExampleDie(face = face, highlighted = index in example.highlightIndices)
    }
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(16.dp),
      )
      Surface(
        shape = RoundedCornerShape(99.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
      ) {
        Text(
          text = "${example.score}",
          style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onPrimaryContainer,
          maxLines = 1,
          softWrap = false,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
        )
      }
    }
  }
}

@Composable
private fun MiniExampleDie(
  face: Int,
  highlighted: Boolean,
) {
  val bg =
    if (highlighted) MaterialTheme.colorScheme.primaryContainer
    else MaterialTheme.colorScheme.surfaceContainerLow
  val borderColor =
    if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
  val pipColor =
    if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer
    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
  val shape = RoundedCornerShape(6.dp)

  Box(
    contentAlignment = Alignment.Center,
    modifier =
      Modifier.size(26.dp)
        .clip(shape)
        .background(bg)
        .border(width = if (highlighted) 1.5.dp else 1.dp, color = borderColor, shape = shape),
  ) {
    Canvas(modifier = Modifier.fillMaxSize().padding(4.dp)) {
      val dim = size.minDimension
      drawDiePips(
        face = face,
        lo = dim * 0.2f,
        mid = dim * 0.5f,
        hi = dim * 0.8f,
        top6 = dim * 0.2f,
        bot6 = dim * 0.8f,
        radius = dim * 0.13f,
        color = pipColor,
      )
    }
  }
}
