package com.yahtzeedice.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.AppSettings
import com.yahtzeedice.app.ui.horizontalParallaxTransition

private val HUB_CARD_SHAPE = RoundedCornerShape(16.dp)

private enum class SettingsSubpage(
  val titleRes: Int,
  val icon: ImageVector,
) {
  APPEARANCE(
    titleRes = R.string.settings_section_appearance,
    icon = Icons.Rounded.Palette,
  ),
  BOTS(
    titleRes = R.string.settings_section_bots,
    icon = Icons.Rounded.SmartToy,
  ),
  VIBRATION(
    titleRes = R.string.settings_section_vibration,
    icon = Icons.Rounded.Vibration,
  ),
  SOUND(
    titleRes = R.string.settings_section_sound,
    icon = Icons.AutoMirrored.Rounded.VolumeUp,
  ),
  ABOUT(
    titleRes = R.string.settings_section_about,
    icon = Icons.Rounded.Info,
  ),
}

private val PRIMARY_HUB_SUBPAGES =
  listOf(
    SettingsSubpage.APPEARANCE,
    SettingsSubpage.BOTS,
    SettingsSubpage.VIBRATION,
    SettingsSubpage.SOUND,
  )
private val META_HUB_SUBPAGES = listOf(SettingsSubpage.ABOUT)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  settings: AppSettings,
  onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
  onNavigateBack: () -> Unit,
) {
  var activeSubpage by rememberSaveable { mutableStateOf<SettingsSubpage?>(null) }

  val handleBack = {
    if (activeSubpage != null) {
      activeSubpage = null
    } else {
      onNavigateBack()
    }
  }
  BackHandler(onBack = handleBack)

  Scaffold(
    modifier = Modifier.fillMaxSize().safeDrawingPadding(),
    contentWindowInsets = WindowInsets(0),
    topBar = {
      TopAppBar(
        windowInsets = WindowInsets(0),
        title = {
          Text(
            text =
              activeSubpage?.let { stringResource(it.titleRes) }
                ?: stringResource(R.string.settings_title),
          )
        },
        navigationIcon = {
          IconButton(onClick = handleBack) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = stringResource(R.string.navigate_back),
            )
          }
        },
      )
    },
  ) { innerPadding ->
    AnimatedContent(
      targetState = activeSubpage,
      transitionSpec = { horizontalParallaxTransition(entering = targetState != null) },
      label = "settings_subpage",
    ) { subpage ->
      when (subpage) {
        null ->
          SettingsHubPage(
            innerPadding = innerPadding,
            onSubpageClick = { activeSubpage = it },
          )
        SettingsSubpage.APPEARANCE ->
          AppearanceSettingsPage(
            themeMode = settings.themeMode,
            hideStatusBar = settings.hideStatusBar,
            rollAnimationEnabled = settings.rollAnimationEnabled,
            innerPadding = innerPadding,
            onThemeModeSelected = { mode -> onUpdateSettings { it.copy(themeMode = mode) } },
            onHideStatusBarChanged = { enabled ->
              onUpdateSettings { it.copy(hideStatusBar = enabled) }
            },
            onRollAnimationChanged = { enabled ->
              onUpdateSettings { it.copy(rollAnimationEnabled = enabled) }
            },
          )
        SettingsSubpage.BOTS ->
          BotsSettingsPage(
            botCommentaryEnabled = settings.bots.commentaryEnabled,
            botTurnAnimationEnabled = settings.bots.turnAnimationEnabled,
            innerPadding = innerPadding,
            onBotCommentaryChanged = { enabled ->
              onUpdateSettings { it.copy(bots = it.bots.copy(commentaryEnabled = enabled)) }
            },
            onBotTurnAnimationChanged = { enabled ->
              onUpdateSettings { it.copy(bots = it.bots.copy(turnAnimationEnabled = enabled)) }
            },
          )
        SettingsSubpage.VIBRATION ->
          FeedbackSettingsPage(
            settings = settings.vibration.actions,
            items = VIBRATION_FEEDBACK_ITEMS,
            innerPadding = innerPadding,
            onSettingsChanged = { transform ->
              onUpdateSettings {
                it.copy(vibration = it.vibration.copy(actions = transform(it.vibration.actions)))
              }
            },
            extraToggles =
              listOf(
                ExtraFeedbackToggle(
                  titleRes = R.string.settings_vibrate_after_bot_label,
                  subtitleRes = R.string.settings_vibrate_after_bot_subtitle,
                  checked = settings.vibration.afterBotTurn,
                  onToggle = {
                    onUpdateSettings {
                      it.copy(
                        vibration = it.vibration.copy(afterBotTurn = !it.vibration.afterBotTurn),
                      )
                    }
                  },
                ),
              ),
          )
        SettingsSubpage.SOUND ->
          FeedbackSettingsPage(
            settings = settings.sound,
            items = SOUND_FEEDBACK_ITEMS,
            innerPadding = innerPadding,
            onSettingsChanged = { transform ->
              onUpdateSettings { it.copy(sound = transform(it.sound)) }
            },
          )
        SettingsSubpage.ABOUT -> AboutSettingsPage(innerPadding = innerPadding)
      }
    }
  }
}

@Composable
private fun SettingsHubPage(
  innerPadding: PaddingValues,
  onSubpageClick: (SettingsSubpage) -> Unit,
) {
  SettingsSubpageColumn(innerPadding = innerPadding) {
    SettingsHubCard(subpages = PRIMARY_HUB_SUBPAGES, onSubpageClick = onSubpageClick)
    SettingsHubCard(subpages = META_HUB_SUBPAGES, onSubpageClick = onSubpageClick)
  }
}

@Composable
private fun SettingsHubCard(
  subpages: List<SettingsSubpage>,
  onSubpageClick: (SettingsSubpage) -> Unit,
) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = HUB_CARD_SHAPE,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      subpages.forEachIndexed { index, subpage ->
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .heightIn(min = 60.dp)
              .clickable(role = Role.Button) { onSubpageClick(subpage) }
              .padding(horizontal = 16.dp, vertical = 14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          Icon(
            imageVector = subpage.icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = stringResource(subpage.titleRes),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
          )
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (index < subpages.lastIndex) {
          HorizontalDivider(
            modifier = Modifier.padding(start = 56.dp, end = 16.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
          )
        }
      }
    }
  }
}
