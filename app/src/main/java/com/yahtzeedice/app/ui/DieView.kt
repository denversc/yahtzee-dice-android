package com.yahtzeedice.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.ui.theme.DiePipDark
import com.yahtzeedice.app.ui.theme.DiePipRed
import com.yahtzeedice.app.ui.theme.IvoryDieBorder
import com.yahtzeedice.app.ui.theme.IvoryDieSurface
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Renders a single ivory 6-sided die with crisp vector pips, fixed slot layout, subtle held state
 * badge, and a short tumble animation triggered when [rollSequence] advances for unheld dice.
 */
@Composable
fun DieView(
  value: Int,
  isRolled: Boolean,
  isHeld: Boolean,
  canToggleHold: Boolean,
  rollSequence: Int,
  index: Int,
  onToggleHold: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var displayValue by remember { mutableIntStateOf(value) }
  var lastAnimatedSequence by remember { mutableIntStateOf(rollSequence) }
  val rotation = remember { Animatable(0f) }
  val hopOffset = remember { Animatable(0f) }

  LaunchedEffect(rollSequence, value, isRolled, isHeld) {
    if (!isRolled) {
      displayValue = value
      lastAnimatedSequence = rollSequence
      rotation.snapTo(0f)
      hopOffset.snapTo(0f)
      return@LaunchedEffect
    }
    if (rollSequence != lastAnimatedSequence && !isHeld) {
      lastAnimatedSequence = rollSequence
      val tiltDir = if (index % 2 == 0) 1f else -1f
      val tumbleJob = launch {
        rotation.snapTo(0f)
        rotation.animateTo(
          targetValue = 16f * tiltDir,
          animationSpec = tween(durationMillis = 100),
        )
        rotation.animateTo(
          targetValue = -12f * tiltDir,
          animationSpec = tween(durationMillis = 110),
        )
        rotation.animateTo(
          targetValue = 0f,
          animationSpec =
            spring(
              dampingRatio = Spring.DampingRatioMediumBouncy,
              stiffness = Spring.StiffnessMedium,
            ),
        )
      }
      val hopJob = launch {
        hopOffset.snapTo(0f)
        hopOffset.animateTo(targetValue = -18f, animationSpec = tween(durationMillis = 110))
        hopOffset.animateTo(
          targetValue = 0f,
          animationSpec =
            spring(
              dampingRatio = Spring.DampingRatioMediumBouncy,
              stiffness = Spring.StiffnessMediumLow,
            ),
        )
      }
      val shuffleFrames = 4 + (index % 2)
      repeat(shuffleFrames) {
        displayValue = Random.nextInt(1, 7)
        delay(48L)
      }
      displayValue = value
      tumbleJob.join()
      hopJob.join()
    } else {
      displayValue = value
      lastAnimatedSequence = rollSequence
    }
  }

  val scale by
    animateFloatAsState(
      targetValue = if (isHeld) 0.93f else 1f,
      animationSpec = spring(stiffness = Spring.StiffnessMedium),
      label = "die_scale",
    )

  val borderColor =
    when {
      isHeld -> MaterialTheme.colorScheme.primary
      isRolled -> IvoryDieBorder
      else -> MaterialTheme.colorScheme.outlineVariant
    }
  val borderWidth = if (isHeld) 3.dp else 1.5.dp
  val surfaceColor =
    if (isRolled) IvoryDieSurface else MaterialTheme.colorScheme.surfaceContainerHigh
  val elevation =
    when {
      !isRolled -> 0.dp
      isHeld -> 1.dp
      else -> 4.dp
    }

  val description =
    if (!isRolled) {
      "Die ${index + 1}, not rolled yet"
    } else if (isHeld) {
      "Die ${index + 1}, showing $value, held"
    } else {
      "Die ${index + 1}, showing $value"
    }

  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Top,
    modifier =
      modifier
        .semantics { contentDescription = description }
        .clickable(
          enabled = canToggleHold,
          role = Role.Checkbox,
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = onToggleHold,
        ),
  ) {
    Surface(
      shape = RoundedCornerShape(14.dp),
      color = surfaceColor,
      border = BorderStroke(borderWidth, borderColor),
      shadowElevation = elevation,
      modifier =
        Modifier
          .fillMaxWidth()
          .aspectRatio(1f)
          .graphicsLayer {
            scaleX = scale
            scaleY = scale
            rotationZ = rotation.value
            translationY = hopOffset.value
          },
    ) {
      Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().padding(8.dp)) {
        if (isRolled) {
          DiePips(
            face = displayValue,
            pipColor = if (displayValue == 1) DiePipRed else DiePipDark,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          Text(
            text = "?",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
          )
        }
      }
    }
    Spacer(modifier = Modifier.height(4.dp))
    Box(modifier = Modifier.height(16.dp), contentAlignment = Alignment.Center) {
      if (isHeld) {
        Surface(
          shape = RoundedCornerShape(99.dp),
          color = MaterialTheme.colorScheme.primary,
        ) {
          Text(
            text = "HELD",
            color = MaterialTheme.colorScheme.onPrimary,
            fontSize = 9.sp,
            lineHeight = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
          )
        }
      }
    }
  }
}

@Composable
fun StaticDiePreview(face: Int, modifier: Modifier = Modifier) {
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = IvoryDieSurface,
    border = BorderStroke(1.dp, IvoryDieBorder),
    shadowElevation = 3.dp,
    modifier = modifier.aspectRatio(1f),
  ) {
    DiePips(
      face = face,
      pipColor = if (face == 1) DiePipRed else DiePipDark,
      modifier = Modifier.fillMaxSize().padding(7.dp),
    )
  }
}

@Composable
private fun DiePips(face: Int, pipColor: Color, modifier: Modifier = Modifier) {
  Canvas(modifier = modifier) {
    val left = size.width * 0.2f
    val center = size.width * 0.5f
    val right = size.width * 0.8f
    val top = size.height * 0.2f
    val middle = size.height * 0.5f
    val bottom = size.height * 0.8f
    val radius = (minOf(size.width, size.height) * if (face == 1) 0.14f else 0.115f)

    val positions =
      when (face) {
        1 -> listOf(Offset(center, middle))
        2 -> listOf(Offset(left, top), Offset(right, bottom))
        3 -> listOf(Offset(left, top), Offset(center, middle), Offset(right, bottom))
        4 ->
          listOf(
            Offset(left, top),
            Offset(right, top),
            Offset(left, bottom),
            Offset(right, bottom),
          )
        5 ->
          listOf(
            Offset(left, top),
            Offset(right, top),
            Offset(center, middle),
            Offset(left, bottom),
            Offset(right, bottom),
          )
        6 ->
          listOf(
            Offset(left, top),
            Offset(right, top),
            Offset(left, middle),
            Offset(right, middle),
            Offset(left, bottom),
            Offset(right, bottom),
          )
        else -> emptyList()
      }

    positions.forEach { pos -> drawCircle(color = pipColor, radius = radius, center = pos) }
  }
}
