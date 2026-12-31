package com.yahtzeedice.app.ui.dice

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.engine.YahtzeeGameState
import com.yahtzeedice.app.engine.YahtzeeRules

@Composable
internal fun DiceTraySlotsOverlay(
  game: YahtzeeGameState,
  canToggleHold: Boolean,
  accentColor: Color,
  onAccentColor: Color,
  onToggleHold: (Int) -> Unit,
  onSlotPositioned: (Int, LayoutCoordinates) -> Unit,
) {
  val rollDotInactiveColor = MaterialTheme.colorScheme.outlineVariant
  val rollHeaderColor = MaterialTheme.colorScheme.onSurface
  val latestOnToggleHold by rememberUpdatedState(onToggleHold)

  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier =
      Modifier.fillMaxWidth()
        .padding(
          start = DiceTrayLayoutDefaults.TrayHorizontalPadding,
          end = DiceTrayLayoutDefaults.TrayHorizontalPadding,
          top = DiceTrayLayoutDefaults.TrayTopPadding,
          bottom = DiceTrayLayoutDefaults.TrayBottomPadding,
        ),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
      modifier = Modifier.fillMaxWidth(),
    ) {
      if (game.rollCount > 0) {
        repeat(YahtzeeRules.MAX_ROLLS_PER_TURN) { idx ->
          val used = idx < game.rollCount
          Box(
            modifier =
              Modifier.size(9.dp)
                .clip(CircleShape)
                .background(if (used) accentColor else rollDotInactiveColor),
          )
          if (idx < YahtzeeRules.MAX_ROLLS_PER_TURN - 1) {
            Spacer(modifier = Modifier.width(5.dp))
          }
        }
        Spacer(modifier = Modifier.width(8.dp))
      } else if (game.isCurrentPlayerBot) {
        Icon(
          imageVector = Icons.Rounded.SmartToy,
          contentDescription = null,
          tint = accentColor,
          modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
      }
      Text(
        text = resolveDiceTrayHeaderText(diceTrayHeaderModel(game)),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = rollHeaderColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Spacer(modifier = Modifier.height(DiceTrayLayoutDefaults.HeaderDiceGap))

    Row(
      horizontalArrangement = Arrangement.spacedBy(DiceTrayLayoutDefaults.DiceSpacing),
      modifier = Modifier.fillMaxWidth(),
    ) {
      val hasVisibleDice = game.hasVisibleDice
      game.dice.forEachIndexed { index, value ->
        val isHeld = game.held[index]
        val description =
          resolveDieContentDescription(
            dieAccessibilityModel(
              index = index,
              face = value,
              isHeld = isHeld,
              isRolled = hasVisibleDice,
            ),
          )

        // Use pointerInput instead of clickable so holding/unholding skips system click sounds.
        Box(
          modifier =
            Modifier.weight(1f)
              .aspectRatio(1f)
              .semantics {
                contentDescription = description
                role = Role.Checkbox
                toggleableState = ToggleableState(isHeld)
                if (!canToggleHold) {
                  disabled()
                } else {
                  onClick {
                    latestOnToggleHold(index)
                    true
                  }
                }
              }
              .pointerInput(canToggleHold, index) {
                if (canToggleHold) {
                  detectTapGestures { latestOnToggleHold(index) }
                }
              }
              .onGloballyPositioned { coords -> onSlotPositioned(index, coords) },
        ) {
          if (hasVisibleDice && isHeld) {
            HeldBadge(
              containerColor = accentColor,
              contentColor = onAccentColor,
              modifier = Modifier.align(Alignment.BottomCenter).offset(y = 10.dp),
            )
          }
        }
      }
    }
  }
}

/** Compact accent-colored HELD badge overlapping the bottom edge of a held die slot. */
@Composable
internal fun HeldBadge(
  modifier: Modifier = Modifier,
  containerColor: Color = MaterialTheme.colorScheme.primary,
  contentColor: Color = MaterialTheme.colorScheme.onPrimary,
) {
  // Keep badge label scaled to the die slot width so it never clips at large system font sizes.
  val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
  val badgeFontSize = (8.5f / fontScale).sp
  val badgeLineHeight = (10f / fontScale).sp
  Surface(
    shape = RoundedCornerShape(99.dp),
    color = containerColor,
    modifier = modifier.height(15.dp).clearAndSetSemantics {},
  ) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
      Text(
        text = stringResource(R.string.held_badge),
        color = contentColor,
        fontSize = badgeFontSize,
        lineHeight = badgeLineHeight,
        fontWeight = FontWeight.Bold,
        letterSpacing = (0.6f / fontScale).sp,
        maxLines = 1,
        softWrap = false,
      )
    }
  }
}

@Composable
private fun resolveDiceTrayHeaderText(header: DiceTrayHeaderModel): String =
  when (header) {
    DiceTrayHeaderModel.RollToStart -> stringResource(R.string.dice_tray_roll_to_start)
    is DiceTrayHeaderModel.HumanTurn ->
      stringResource(R.string.dice_tray_human_turn, header.playerName)
    is DiceTrayHeaderModel.BotTurn -> stringResource(R.string.dice_tray_bot_turn, header.playerName)
    is DiceTrayHeaderModel.RollProgress ->
      stringResource(R.string.dice_tray_roll_progress, header.rollNumber, header.maxRolls)
  }

@Composable
private fun resolveDieContentDescription(model: DieAccessibilityModel): String =
  when (model) {
    is DieAccessibilityModel.Unrolled -> stringResource(R.string.cd_die_unrolled, model.dieNumber)
    is DieAccessibilityModel.Showing ->
      if (model.isHeld) {
        stringResource(R.string.cd_die_showing_held, model.dieNumber, model.face)
      } else {
        stringResource(R.string.cd_die_showing, model.dieNumber, model.face)
      }
  }
