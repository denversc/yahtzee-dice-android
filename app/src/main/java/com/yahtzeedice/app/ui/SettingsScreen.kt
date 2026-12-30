package com.yahtzeedice.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.yahtzeedice.app.BuildConfig
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.GameStateStore.SoundSettings
import com.yahtzeedice.app.data.GameStateStore.VibrationSettings
import com.yahtzeedice.app.ui.theme.ThemeMode
import kotlinx.coroutines.launch

private const val GITHUB_REPO_URL = "https://github.com/denversc/yahtzee-dice-android"
private const val APACHE_LICENSE_URL = "https://www.apache.org/licenses/LICENSE-2.0"
private const val SLIDE_DURATION_MS = 280
private val ABOUT_ICON_SIZE = 72.dp
private val ABOUT_ICON_FOREGROUND_SIZE = 100.dp
private val ABOUT_ICON_SHAPE = RoundedCornerShape(18.dp)
private val HUB_CARD_SHAPE = RoundedCornerShape(16.dp)
private val ICON_BACKGROUND_COLOR = Color(0xFF1B5E4A)

private enum class SettingsSubpage(
  val titleRes: Int,
  val icon: ImageVector,
) {
  APPEARANCE(
    titleRes = R.string.settings_section_appearance,
    icon = Icons.Rounded.Palette,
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
  listOf(SettingsSubpage.APPEARANCE, SettingsSubpage.VIBRATION, SettingsSubpage.SOUND)
private val META_HUB_SUBPAGES = listOf(SettingsSubpage.ABOUT)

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  themeMode: ThemeMode,
  fullScreenEnabled: Boolean,
  vibrationSettings: VibrationSettings,
  soundSettings: SoundSettings,
  onThemeModeSelected: (ThemeMode) -> Unit,
  onFullScreenChanged: (Boolean) -> Unit,
  onVibrationSettingsChanged: ((VibrationSettings) -> VibrationSettings) -> Unit,
  onSoundSettingsChanged: ((SoundSettings) -> SoundSettings) -> Unit,
  onNavigateBack: () -> Unit,
) {
  var activeSubpage by remember { mutableStateOf<SettingsSubpage?>(null) }
  val snackbarHostState = remember { SnackbarHostState() }
  val coroutineScope = rememberCoroutineScope()
  val linkCopiedMessage = stringResource(R.string.about_link_copied)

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
              contentDescription = "Back",
            )
          }
        },
      )
    },
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
  ) { innerPadding ->
    AnimatedContent(
      targetState = activeSubpage,
      transitionSpec = {
        val enteringSubpage = targetState != null
        val enterSlide =
          slideInHorizontally(animationSpec = tween(SLIDE_DURATION_MS)) { fullWidth ->
            if (enteringSubpage) fullWidth else -fullWidth / 3
          } + fadeIn(animationSpec = tween(SLIDE_DURATION_MS))
        val exitSlide =
          slideOutHorizontally(animationSpec = tween(SLIDE_DURATION_MS)) { fullWidth ->
            if (enteringSubpage) -fullWidth / 3 else fullWidth
          } + fadeOut(animationSpec = tween(SLIDE_DURATION_MS))
        enterSlide togetherWith exitSlide
      },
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
            themeMode = themeMode,
            fullScreenEnabled = fullScreenEnabled,
            innerPadding = innerPadding,
            onThemeModeSelected = onThemeModeSelected,
            onFullScreenChanged = onFullScreenChanged,
          )
        SettingsSubpage.VIBRATION ->
          VibrationSettingsPage(
            settings = vibrationSettings,
            innerPadding = innerPadding,
            onSettingsChanged = onVibrationSettingsChanged,
          )
        SettingsSubpage.SOUND ->
          SoundSettingsPage(
            settings = soundSettings,
            innerPadding = innerPadding,
            onSettingsChanged = onSoundSettingsChanged,
          )
        SettingsSubpage.ABOUT ->
          AboutSettingsPage(
            innerPadding = innerPadding,
            onLinkCopied = {
              coroutineScope.launch { snackbarHostState.showSnackbar(linkCopiedMessage) }
            },
          )
      }
    }
  }
}

@Composable
private fun SettingsSubpageColumn(
  innerPadding: PaddingValues,
  content: @Composable () -> Unit,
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
  ) {
    content()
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

@Composable
private fun AppearanceSettingsPage(
  themeMode: ThemeMode,
  fullScreenEnabled: Boolean,
  innerPadding: PaddingValues,
  onThemeModeSelected: (ThemeMode) -> Unit,
  onFullScreenChanged: (Boolean) -> Unit,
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
            Text(text = stringResource(option.labelRes), maxLines = 1)
          }
        }
      }
    }

    HorizontalDivider()

    Row(
      modifier =
        Modifier.fillMaxWidth()
          .heightIn(min = 56.dp)
          .clip(MaterialTheme.shapes.small)
          .clickable(role = Role.Switch) { onFullScreenChanged(!fullScreenEnabled) }
          .padding(vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = stringResource(R.string.settings_full_screen_label),
          style = MaterialTheme.typography.bodyLarge,
        )
        Text(
          text = stringResource(R.string.settings_full_screen_subtitle),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Switch(checked = fullScreenEnabled, onCheckedChange = null)
    }
  }
}

@Composable
private fun VibrationSettingsPage(
  settings: VibrationSettings,
  innerPadding: PaddingValues,
  onSettingsChanged: ((VibrationSettings) -> VibrationSettings) -> Unit,
) {
  SettingsSubpageColumn(innerPadding = innerPadding) {
    Column {
      ToggleSwitchRow(
        title = stringResource(R.string.settings_vibrate_roll_label),
        subtitle = stringResource(R.string.settings_vibrate_roll_subtitle),
        checked = settings.rollDice,
        onToggle = { onSettingsChanged { it.copy(rollDice = !it.rollDice) } },
      )
      HorizontalDivider()
      ToggleSwitchRow(
        title = stringResource(R.string.settings_vibrate_hold_label),
        subtitle = stringResource(R.string.settings_vibrate_hold_subtitle),
        checked = settings.holdDie,
        onToggle = { onSettingsChanged { it.copy(holdDie = !it.holdDie) } },
      )
      HorizontalDivider()
      ToggleSwitchRow(
        title = stringResource(R.string.settings_vibrate_score_label),
        subtitle = stringResource(R.string.settings_vibrate_score_subtitle),
        checked = settings.scoreCategory,
        onToggle = { onSettingsChanged { it.copy(scoreCategory = !it.scoreCategory) } },
      )
      HorizontalDivider()
      ToggleSwitchRow(
        title = stringResource(R.string.settings_vibrate_undo_label),
        subtitle = stringResource(R.string.settings_vibrate_undo_subtitle),
        checked = settings.undoScore,
        onToggle = { onSettingsChanged { it.copy(undoScore = !it.undoScore) } },
      )
    }
  }
}

@Composable
private fun SoundSettingsPage(
  settings: SoundSettings,
  innerPadding: PaddingValues,
  onSettingsChanged: ((SoundSettings) -> SoundSettings) -> Unit,
) {
  SettingsSubpageColumn(innerPadding = innerPadding) {
    Column {
      ToggleSwitchRow(
        title = stringResource(R.string.settings_sound_roll_label),
        subtitle = stringResource(R.string.settings_sound_roll_subtitle),
        checked = settings.rollDice,
        onToggle = { onSettingsChanged { it.copy(rollDice = !it.rollDice) } },
      )
      HorizontalDivider()
      ToggleSwitchRow(
        title = stringResource(R.string.settings_sound_hold_label),
        subtitle = stringResource(R.string.settings_sound_hold_subtitle),
        checked = settings.holdDie,
        onToggle = { onSettingsChanged { it.copy(holdDie = !it.holdDie) } },
      )
      HorizontalDivider()
      ToggleSwitchRow(
        title = stringResource(R.string.settings_sound_score_label),
        subtitle = stringResource(R.string.settings_sound_score_subtitle),
        checked = settings.scoreCategory,
        onToggle = { onSettingsChanged { it.copy(scoreCategory = !it.scoreCategory) } },
      )
      HorizontalDivider()
      ToggleSwitchRow(
        title = stringResource(R.string.settings_sound_undo_label),
        subtitle = stringResource(R.string.settings_sound_undo_subtitle),
        checked = settings.undoScore,
        onToggle = { onSettingsChanged { it.copy(undoScore = !it.undoScore) } },
      )
    }
  }
}

@Composable
private fun ToggleSwitchRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onToggle: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 56.dp)
        .clip(MaterialTheme.shapes.small)
        .clickable(role = Role.Switch, onClick = onToggle)
        .padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(text = title, style = MaterialTheme.typography.bodyLarge)
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(checked = checked, onCheckedChange = null)
  }
}

@Composable
private fun AboutSettingsPage(
  innerPadding: PaddingValues,
  onLinkCopied: () -> Unit,
) {
  SettingsSubpageColumn(innerPadding = innerPadding) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Box(
        modifier =
          Modifier.size(ABOUT_ICON_SIZE).clip(ABOUT_ICON_SHAPE).background(ICON_BACKGROUND_COLOR),
        contentAlignment = Alignment.Center,
      ) {
        Image(
          painter = painterResource(R.drawable.ic_launcher_foreground),
          contentDescription = null,
          modifier = Modifier.requiredSize(ABOUT_ICON_FOREGROUND_SIZE),
        )
      }
      Spacer(modifier = Modifier.size(6.dp))
      Text(
        text = stringResource(R.string.version_label, BuildConfig.VERSION_NAME),
        style = MaterialTheme.typography.titleMedium,
      )
      Text(
        text = BuildConfig.BUILD_TIME_UTC,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    HorizontalDivider()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      AboutLinkRow(
        iconPainter = painterResource(R.drawable.ic_github_mark),
        title = stringResource(R.string.about_github_title),
        subtitle = stringResource(R.string.about_github_subtitle),
        url = GITHUB_REPO_URL,
        onLinkCopied = onLinkCopied,
      )
      AboutLinkRow(
        iconPainter = rememberVectorPainter(Icons.Rounded.Gavel),
        title = stringResource(R.string.about_license_title),
        subtitle = stringResource(R.string.about_license_subtitle),
        url = APACHE_LICENSE_URL,
        onLinkCopied = onLinkCopied,
      )
    }
  }
}

@Composable
private fun AboutLinkRow(
  iconPainter: Painter,
  title: String,
  subtitle: String,
  url: String,
  onLinkCopied: () -> Unit,
) {
  val uriHandler = LocalUriHandler.current
  val context = LocalContext.current
  val clipboard = LocalClipboard.current
  val hapticFeedback = LocalHapticFeedback.current
  val coroutineScope = rememberCoroutineScope()
  val longClickLabel = stringResource(R.string.about_link_more_options)
  val copyLabel = stringResource(R.string.about_link_copy)
  val shareLabel = stringResource(R.string.about_link_share)
  var menuExpanded by remember { mutableStateOf(false) }

  Box(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .heightIn(min = 48.dp)
          .clip(MaterialTheme.shapes.small)
          .combinedClickable(
            role = Role.Button,
            onLongClickLabel = longClickLabel,
            onLongClick = {
              hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
              menuExpanded = true
            },
            onClick = {
              try {
                uriHandler.openUri(url)
              } catch (_: IllegalArgumentException) {
                // AndroidUriHandler rethrows ActivityNotFoundException as IllegalArgumentException.
              } catch (_: ActivityNotFoundException) {
                // Ignore when no browser or activity is available to handle the URL.
              }
            },
          )
          .padding(vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        painter = iconPainter,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(24.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(text = title, style = MaterialTheme.typography.bodyLarge)
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    DropdownMenu(
      expanded = menuExpanded,
      onDismissRequest = { menuExpanded = false },
    ) {
      DropdownMenuItem(
        text = { Text(text = copyLabel) },
        leadingIcon = { Icon(imageVector = Icons.Rounded.ContentCopy, contentDescription = null) },
        onClick = {
          menuExpanded = false
          coroutineScope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(title, url)))
            onLinkCopied()
          }
        },
      )
      DropdownMenuItem(
        text = { Text(text = shareLabel) },
        leadingIcon = { Icon(imageVector = Icons.Rounded.Share, contentDescription = null) },
        onClick = {
          menuExpanded = false
          val shareIntent =
            Intent(Intent.ACTION_SEND).apply {
              type = "text/plain"
              putExtra(Intent.EXTRA_TEXT, url)
            }
          try {
            context.startActivity(Intent.createChooser(shareIntent, shareLabel))
          } catch (_: ActivityNotFoundException) {
            // Ignore when no activity is available to handle sharing.
          }
        },
      )
    }
  }
}
