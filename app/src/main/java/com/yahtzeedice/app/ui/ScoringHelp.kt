package com.yahtzeedice.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.yahtzeedice.app.engine.YahtzeeCategory

sealed interface ScoringHelpTarget {
  data class Category(val category: YahtzeeCategory) : ScoringHelpTarget

  data object UpperBonus : ScoringHelpTarget
}

private data class ScoringHelpSpec(
  val target: ScoringHelpTarget,
  val title: String,
  val ruleSegments: List<Pair<String, Boolean>>,
  val exampleDice: List<Int>? = null,
  val highlightIndices: Set<Int> = emptySet(),
  val exampleScore: Int? = null,
)

private val UPPER_HELP_SPECS =
  listOf(
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.ONES),
      title = "Ones",
      ruleSegments = listOf("Add up all your 1s." to false),
      exampleDice = listOf(1, 1, 1, 4, 6),
      highlightIndices = setOf(0, 1, 2),
      exampleScore = 3,
    ),
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.TWOS),
      title = "Twos",
      ruleSegments = listOf("Add up all your 2s." to false),
      exampleDice = listOf(1, 2, 2, 5, 2),
      highlightIndices = setOf(1, 2, 4),
      exampleScore = 6,
    ),
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.THREES),
      title = "Threes",
      ruleSegments = listOf("Add up all your 3s." to false),
      exampleDice = listOf(1, 3, 4, 3, 6),
      highlightIndices = setOf(1, 3),
      exampleScore = 6,
    ),
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.FOURS),
      title = "Fours",
      ruleSegments = listOf("Add up all your 4s." to false),
      exampleDice = listOf(2, 4, 4, 4, 5),
      highlightIndices = setOf(1, 2, 3),
      exampleScore = 12,
    ),
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.FIVES),
      title = "Fives",
      ruleSegments = listOf("Add up all your 5s." to false),
      exampleDice = listOf(1, 5, 3, 5, 6),
      highlightIndices = setOf(1, 3),
      exampleScore = 10,
    ),
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.SIXES),
      title = "Sixes",
      ruleSegments = listOf("Add up all your 6s." to false),
      exampleDice = listOf(2, 6, 6, 6, 6),
      highlightIndices = setOf(1, 2, 3, 4),
      exampleScore = 24,
    ),
    ScoringHelpSpec(
      target = ScoringHelpTarget.UpperBonus,
      title = "Upper Bonus (+35)",
      ruleSegments =
        listOf(
          "Score " to false,
          "63 or more" to true,
          " across Ones–Sixes to earn " to false,
          "35 bonus points" to true,
          " (three of each number hits 63)." to false,
        ),
    ),
  )

private val LOWER_HELP_SPECS =
  listOf(
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.THREE_OF_A_KIND),
      title = "Three of a Kind",
      ruleSegments =
        listOf(
          "At least 3 matching dice. Scores the total of " to false,
          "all 5 dice" to true,
          "." to false,
        ),
      exampleDice = listOf(4, 4, 4, 2, 5),
      highlightIndices = setOf(0, 1, 2),
      exampleScore = 19,
    ),
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.FOUR_OF_A_KIND),
      title = "Four of a Kind",
      ruleSegments =
        listOf(
          "At least 4 matching dice. Scores the total of " to false,
          "all 5 dice" to true,
          "." to false,
        ),
      exampleDice = listOf(5, 5, 5, 5, 2),
      highlightIndices = setOf(0, 1, 2, 3),
      exampleScore = 22,
    ),
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.FULL_HOUSE),
      title = "Full House",
      ruleSegments =
        listOf(
          "3 of one number and 2 of another (exact 3 + 2). Worth a fixed " to false,
          "25 points" to true,
          "." to false,
        ),
      exampleDice = listOf(2, 2, 2, 5, 5),
      highlightIndices = setOf(0, 1, 2, 3, 4),
      exampleScore = 25,
    ),
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.SMALL_STRAIGHT),
      title = "Small Straight",
      ruleSegments =
        listOf(
          "Any 4 consecutive numbers (1-2-3-4, 2-3-4-5, or 3-4-5-6). Worth a fixed " to false,
          "30 points" to true,
          "." to false,
        ),
      exampleDice = listOf(1, 2, 3, 4, 6),
      highlightIndices = setOf(0, 1, 2, 3),
      exampleScore = 30,
    ),
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.LARGE_STRAIGHT),
      title = "Large Straight",
      ruleSegments =
        listOf(
          "5 consecutive numbers (1-2-3-4-5 or 2-3-4-5-6). Worth a fixed " to false,
          "40 points" to true,
          "." to false,
        ),
      exampleDice = listOf(2, 3, 4, 5, 6),
      highlightIndices = setOf(0, 1, 2, 3, 4),
      exampleScore = 40,
    ),
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.YAHTZEE),
      title = "Yahtzee",
      ruleSegments =
        listOf(
          "All 5 dice match the same number. Worth a fixed " to false,
          "50 points" to true,
          "." to false,
        ),
      exampleDice = listOf(6, 6, 6, 6, 6),
      highlightIndices = setOf(0, 1, 2, 3, 4),
      exampleScore = 50,
    ),
    ScoringHelpSpec(
      target = ScoringHelpTarget.Category(YahtzeeCategory.CHANCE),
      title = "Chance",
      ruleSegments =
        listOf(
          "Any combination of dice—no requirements. Scores the total of " to false,
          "all 5 dice" to true,
          "." to false,
        ),
      exampleDice = listOf(1, 3, 4, 5, 6),
      highlightIndices = setOf(0, 1, 2, 3, 4),
      exampleScore = 19,
    ),
  )

private val HELP_SPEC_BY_TARGET: Map<ScoringHelpTarget, ScoringHelpSpec> =
  (UPPER_HELP_SPECS + LOWER_HELP_SPECS).associateBy { it.target }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScoringHelpScreen(
  onNavigateBack: () -> Unit,
) {
  BackHandler(onBack = onNavigateBack)

  Scaffold(
    modifier = Modifier.fillMaxSize().safeDrawingPadding(),
    contentWindowInsets = WindowInsets(0),
    topBar = {
      TopAppBar(
        windowInsets = WindowInsets(0),
        title = { Text("How to Score") },
        navigationIcon = {
          IconButton(onClick = onNavigateBack) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = "Back",
            )
          }
        },
      )
    },
  ) { innerPadding ->
    Column(
      verticalArrangement = Arrangement.spacedBy(16.dp),
      modifier =
        Modifier.fillMaxSize()
          .padding(innerPadding)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
      Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text =
            buildAnnotatedString {
              append("Roll up to ")
              withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("3 times") }
              append(" per turn. Tap any die to ")
              withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("hold") }
              append(
                " it between rolls, then tap any open row to record your score. Each row can only be used once—if a row scores ",
              )
              withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("0") }
              append(", you can still pick it.")
            },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.padding(16.dp),
        )
      }

      HelpSectionCard(title = "Upper Section", specs = UPPER_HELP_SPECS)
      HelpSectionCard(title = "Lower Section", specs = LOWER_HELP_SPECS)

      Text(
        text =
          buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Tip: ") }
            append(
              "Long-press any row on the scorecard during a game to pop up its rule right away.",
            )
          },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScoringHelpBottomSheet(
  target: ScoringHelpTarget,
  fullScreenEnabled: Boolean,
  onDismiss: () -> Unit,
) {
  val spec = HELP_SPEC_BY_TARGET[target] ?: return
  val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
  val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    contentWindowInsets = { WindowInsets.navigationBars },
  ) {
    // Keep status bar hidden on the sheet window when Hide Status Bar mode is active.
    if (fullScreenEnabled) {
      val sheetView = LocalView.current
      SideEffect {
        val window = (sheetView.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, sheetView)
        controller.systemBarsBehavior =
          WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.statusBars())
        controller.show(WindowInsetsCompat.Type.navigationBars())
      }
    }
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .padding(horizontal = 24.dp)
          .padding(bottom = (24.dp + navBarBottomPadding).coerceAtLeast(28.dp)),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      HelpEntryRow(spec = spec, showLargeHeader = true)
    }
  }
}

@Composable
private fun HelpSectionCard(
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
      border =
        androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
private fun HelpEntryRow(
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
          text =
            buildAnnotatedString {
              spec.ruleSegments.forEach { (segment, isBold) ->
                if (isBold) {
                  withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(segment) }
                } else {
                  append(segment)
                }
              }
            },
          style =
            if (showLargeHeader) MaterialTheme.typography.bodyMedium
            else MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    if (spec.exampleDice != null && spec.exampleScore != null) {
      // Render across the full width below the rule so the score pill never gets squeezed.
      MiniExampleDiceRow(
        dice = spec.exampleDice,
        highlightIndices = spec.highlightIndices,
        score = spec.exampleScore,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MiniExampleDiceRow(
  dice: List<Int>,
  highlightIndices: Set<Int>,
  score: Int,
  modifier: Modifier = Modifier,
) {
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(5.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
    itemVerticalAlignment = Alignment.CenterVertically,
    modifier = modifier,
  ) {
    dice.forEachIndexed { index, face ->
      val highlighted = index in highlightIndices
      MiniExampleDie(face = face, highlighted = highlighted)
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
          text = "$score",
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
      val r = size.minDimension * 0.13f
      val lo = size.minDimension * 0.2f
      val mid = size.minDimension * 0.5f
      val hi = size.minDimension * 0.8f
      fun pip(x: Float, y: Float) {
        drawCircle(color = pipColor, radius = r, center = Offset(x, y))
      }
      when (face) {
        1 -> pip(mid, mid)
        2 -> {
          pip(lo, lo)
          pip(hi, hi)
        }
        3 -> {
          pip(lo, lo)
          pip(mid, mid)
          pip(hi, hi)
        }
        4 -> {
          pip(lo, lo)
          pip(hi, lo)
          pip(lo, hi)
          pip(hi, hi)
        }
        5 -> {
          pip(lo, lo)
          pip(hi, lo)
          pip(mid, mid)
          pip(lo, hi)
          pip(hi, hi)
        }
        6 -> {
          pip(lo, lo)
          pip(hi, lo)
          pip(lo, mid)
          pip(hi, mid)
          pip(lo, hi)
          pip(hi, hi)
        }
      }
    }
  }
}
