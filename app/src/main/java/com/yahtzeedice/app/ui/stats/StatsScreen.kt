package com.yahtzeedice.app.ui.stats

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yahtzeedice.app.R
import com.yahtzeedice.app.data.db.CompletedGameRecord
import com.yahtzeedice.app.data.db.DeleteProfileResult
import com.yahtzeedice.app.data.db.GameOutcome
import com.yahtzeedice.app.data.db.MatchupSummary
import com.yahtzeedice.app.data.db.PlayerKind
import com.yahtzeedice.app.data.db.PlayerProfileRecord
import com.yahtzeedice.app.data.db.PlayerStatsSummary
import com.yahtzeedice.app.data.db.YahtzeeRepository
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.ui.setup.CreateProfileDialog
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class StatsTab {
  MATCHUPS,
  PLAYERS,
}

private sealed interface StatsDestination {
  data class Root(val tab: StatsTab) : StatsDestination

  data class MatchupDetail(val matchupId: Long) : StatsDestination

  data class PlayerDetail(val profileId: Long) : StatsDestination

  data class GameDetail(val gameId: String, val subtitle: String) : StatsDestination
}

private val StatsBackStackSaver =
  listSaver<List<StatsDestination>, String>(
    save = { stack ->
      stack.map { dest ->
        when (dest) {
          is StatsDestination.Root -> "R:${dest.tab.name}"
          is StatsDestination.MatchupDetail -> "M:${dest.matchupId}"
          is StatsDestination.PlayerDetail -> "P:${dest.profileId}"
          is StatsDestination.GameDetail -> "G:${dest.gameId}\n${dest.subtitle}"
        }
      }
    },
    restore = { encoded ->
      encoded
        .mapNotNull { entry ->
          when {
            entry.startsWith("R:") -> {
              val tab =
                StatsTab.entries.firstOrNull { it.name == entry.removePrefix("R:") }
                  ?: StatsTab.MATCHUPS
              StatsDestination.Root(tab)
            }
            entry.startsWith("M:") ->
              entry.removePrefix("M:").toLongOrNull()?.let(StatsDestination::MatchupDetail)
            entry.startsWith("P:") ->
              entry.removePrefix("P:").toLongOrNull()?.let(StatsDestination::PlayerDetail)
            entry.startsWith("G:") -> {
              val payload = entry.removePrefix("G:")
              val idx = payload.indexOf('\n')
              if (idx < 0) {
                StatsDestination.GameDetail(payload, "")
              } else {
                StatsDestination.GameDetail(payload.substring(0, idx), payload.substring(idx + 1))
              }
            }
            else -> null
          }
        }
        .ifEmpty { listOf(StatsDestination.Root(StatsTab.MATCHUPS)) }
    },
  )

@Composable
fun StatsScreen(
  repository: YahtzeeRepository?,
  onPlayMatchup: (MatchupSummary) -> Unit,
  onNavigateBack: () -> Unit,
) {
  if (repository == null) {
    Surface(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
      Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Text(stringResource(R.string.stats_unavailable))
          Spacer(modifier = Modifier.height(12.dp))
          TextButton(onClick = onNavigateBack) { Text(stringResource(R.string.navigate_back)) }
        }
      }
    }
    return
  }

  var backStack by
    rememberSaveable(stateSaver = StatsBackStackSaver) {
      mutableStateOf(listOf<StatsDestination>(StatsDestination.Root(StatsTab.MATCHUPS)))
    }
  val current = backStack.last()

  val popBack: () -> Unit = {
    if (backStack.size > 1) {
      backStack = backStack.dropLast(1)
    } else {
      onNavigateBack()
    }
  }
  val popAfterGameDeleted: (Long?) -> Unit = { deletedMatchupId ->
    val withoutGame = if (backStack.size > 1) backStack.dropLast(1) else backStack
    val top = withoutGame.lastOrNull()
    backStack =
      if (
        deletedMatchupId != null &&
          top is StatsDestination.MatchupDetail &&
          top.matchupId == deletedMatchupId &&
          withoutGame.size > 1
      ) {
        withoutGame.dropLast(1)
      } else {
        withoutGame
      }
  }
  val push: (StatsDestination) -> Unit = { destination -> backStack = backStack + destination }

  BackHandler(onBack = popBack)

  Surface(
    color = MaterialTheme.colorScheme.background,
    modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
  ) {
    when (current) {
      is StatsDestination.Root ->
        StatsRootView(
          selectedTab = current.tab,
          repository = repository,
          onSelectTab = { tab ->
            backStack = backStack.dropLast(1) + StatsDestination.Root(tab)
          },
          onOpenMatchup = { id -> push(StatsDestination.MatchupDetail(id)) },
          onOpenPlayer = { id -> push(StatsDestination.PlayerDetail(id)) },
          onPlayMatchup = onPlayMatchup,
          onNavigateBack = popBack,
        )
      is StatsDestination.MatchupDetail ->
        MatchupDetailView(
          matchupId = current.matchupId,
          repository = repository,
          onOpenGame = { gameId, subtitle ->
            push(StatsDestination.GameDetail(gameId = gameId, subtitle = subtitle))
          },
          onPlayMatchup = onPlayMatchup,
          onNavigateBack = popBack,
        )
      is StatsDestination.PlayerDetail ->
        PlayerDetailView(
          profileId = current.profileId,
          repository = repository,
          onOpenMatchup = { id -> push(StatsDestination.MatchupDetail(id)) },
          onNavigateBack = popBack,
        )
      is StatsDestination.GameDetail ->
        GameDetailView(
          gameId = current.gameId,
          subtitle = current.subtitle,
          repository = repository,
          onGameDeleted = popAfterGameDeleted,
          onNavigateBack = popBack,
        )
    }
  }
}

@Composable
private fun StatsTopBar(
  title: String,
  onNavigateBack: () -> Unit,
  actions: @Composable () -> Unit = {},
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
  ) {
    IconButton(onClick = onNavigateBack) {
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
        contentDescription = stringResource(R.string.navigate_back),
      )
    }
    Text(
      text = title,
      style = MaterialTheme.typography.titleLarge,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f).padding(end = 8.dp),
    )
    actions()
  }
}

@Composable
private fun StatsRootView(
  selectedTab: StatsTab,
  repository: YahtzeeRepository,
  onSelectTab: (StatsTab) -> Unit,
  onOpenMatchup: (Long) -> Unit,
  onOpenPlayer: (Long) -> Unit,
  onPlayMatchup: (MatchupSummary) -> Unit,
  onNavigateBack: () -> Unit,
) {
  Column(modifier = Modifier.fillMaxSize()) {
    StatsTopBar(
      title = stringResource(R.string.stats_title),
      onNavigateBack = onNavigateBack,
    )
    PrimaryTabRow(selectedTabIndex = selectedTab.ordinal) {
      Tab(
        selected = selectedTab == StatsTab.MATCHUPS,
        onClick = { onSelectTab(StatsTab.MATCHUPS) },
        text = { Text(stringResource(R.string.stats_tab_matchups)) },
      )
      Tab(
        selected = selectedTab == StatsTab.PLAYERS,
        onClick = { onSelectTab(StatsTab.PLAYERS) },
        text = { Text(stringResource(R.string.stats_tab_players)) },
      )
    }
    when (selectedTab) {
      StatsTab.MATCHUPS ->
        MatchupsTabContent(
          repository = repository,
          onOpenMatchup = onOpenMatchup,
          onPlayMatchup = onPlayMatchup,
        )
      StatsTab.PLAYERS ->
        PlayersTabContent(
          repository = repository,
          onOpenPlayer = onOpenPlayer,
        )
    }
  }
}

@Composable
private fun MatchupsTabContent(
  repository: YahtzeeRepository,
  onOpenMatchup: (Long) -> Unit,
  onPlayMatchup: (MatchupSummary) -> Unit,
) {
  val matchups by repository.observeMatchupSummaries().collectAsStateWithLifecycle(emptyList())
  val pinned = remember(matchups) { matchups.filter { it.isPinned } }
  val recent = remember(matchups) { matchups.filterNot { it.isPinned } }

  if (matchups.isEmpty()) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().padding(32.dp)) {
      Text(
        text = stringResource(R.string.stats_empty_matchups),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
    }
    return
  }

  LazyColumn(
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    modifier = Modifier.fillMaxSize(),
  ) {
    if (pinned.isNotEmpty()) {
      item { SectionLabel(stringResource(R.string.stats_section_pinned)) }
      items(pinned, key = { "pin-${it.matchupId}" }) { matchup ->
        MatchupCard(
          matchup = matchup,
          onClick = { onOpenMatchup(matchup.matchupId) },
          onPlay = { onPlayMatchup(matchup) },
        )
      }
    }
    if (recent.isNotEmpty()) {
      item {
        if (pinned.isNotEmpty()) Spacer(modifier = Modifier.height(6.dp))
        SectionLabel(stringResource(R.string.stats_section_recent))
      }
      items(recent, key = { "rec-${it.matchupId}" }) { matchup ->
        MatchupCard(
          matchup = matchup,
          onClick = { onOpenMatchup(matchup.matchupId) },
          onPlay = { onPlayMatchup(matchup) },
        )
      }
    }
  }
}

@Composable
private fun MatchupCard(
  matchup: MatchupSummary,
  onClick: () -> Unit,
  onPlay: () -> Unit,
) {
  val solo = isSoloMatchup(matchup.players)
  val primaryStats = matchup.playerStats.firstOrNull()
  val secondaryStats = matchup.playerStats.getOrNull(1)
  val title = matchupDisplayTitle(matchup)

  Surface(
    onClick = onClick,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(14.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      verticalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.fillMaxWidth().padding(14.dp),
    ) {
      Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            if (matchup.isPinned) {
              Icon(
                imageVector = Icons.Rounded.Star,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(16.dp),
              )
            }
            Text(
              text = title,
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            if (solo) {
              SmallBadge(text = stringResource(R.string.stats_solo_badge))
            }
          }
          Text(
            text = "${matchup.gamesPlayed} games · ${formatTimestamp(matchup.lastPlayedAt)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Button(
          onClick = onPlay,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
          shape = RoundedCornerShape(999.dp),
          modifier = Modifier.height(32.dp),
        ) {
          Text(
            text = stringResource(R.string.stats_play),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
          )
        }
      }
      if (primaryStats != null) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Row(
          horizontalArrangement = Arrangement.SpaceBetween,
          modifier = Modifier.fillMaxWidth(),
        ) {
          if (solo) {
            Text(
              text = "Avg ${formatAvg(primaryStats.averageScore)}",
              style = MaterialTheme.typography.bodySmall,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = "High ${primaryStats.highScore}",
              style = MaterialTheme.typography.bodySmall,
              fontWeight = FontWeight.SemiBold,
            )
          } else {
            val winText =
              if (primaryStats.multiplayerGamesPlayed == 0) {
                "—"
              } else {
                formatPercent(primaryStats.winPercentage)
              }
            Text(
              text = "${primaryStats.wins}–${primaryStats.losses}–${primaryStats.ties} · $winText",
              style = MaterialTheme.typography.bodySmall,
              fontWeight = FontWeight.SemiBold,
            )
            val avgText =
              if (secondaryStats != null) {
                "Avg ${formatAvg(primaryStats.averageScore)} vs ${formatAvg(secondaryStats.averageScore)}"
              } else {
                "Avg ${formatAvg(primaryStats.averageScore)}"
              }
            Text(
              text = avgText,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun MatchupDetailView(
  matchupId: Long,
  repository: YahtzeeRepository,
  onOpenGame: (String, String) -> Unit,
  onPlayMatchup: (MatchupSummary) -> Unit,
  onNavigateBack: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val matchup by repository.observeMatchupDetail(matchupId).collectAsStateWithLifecycle(null)
  val recentGames by
    repository
      .observeRecentGames(matchupId = matchupId, limit = 30)
      .collectAsStateWithLifecycle(emptyList())
  var menuExpanded by remember { mutableStateOf(false) }
  var showRenameDialog by rememberSaveable { mutableStateOf(false) }

  val current = matchup
  val title = current?.let(::matchupDisplayTitle) ?: stringResource(R.string.stats_title)

  Column(modifier = Modifier.fillMaxSize()) {
    StatsTopBar(
      title = title,
      onNavigateBack = onNavigateBack,
      actions = {
        if (current != null) {
          IconButton(
            onClick = {
              scope.launch {
                withContext(NonCancellable) {
                  runCatching { repository.setMatchupPinned(matchupId, !current.isPinned) }
                }
              }
            },
          ) {
            Icon(
              imageVector = if (current.isPinned) Icons.Rounded.Star else Icons.Rounded.StarOutline,
              contentDescription =
                stringResource(
                  if (current.isPinned) R.string.stats_unpin_matchup
                  else R.string.stats_pin_matchup,
                ),
              tint =
                if (current.isPinned) {
                  MaterialTheme.colorScheme.tertiary
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
          }
          Box {
            IconButton(onClick = { menuExpanded = true }) {
              Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = stringResource(R.string.stats_more_options),
              )
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
              DropdownMenuItem(
                text = { Text(stringResource(R.string.stats_rename_matchup)) },
                onClick = {
                  menuExpanded = false
                  showRenameDialog = true
                },
              )
            }
          }
        }
      },
    )

    if (current == null) {
      Box(contentAlignment = Alignment.Center, modifier = Modifier.weight(1f).fillMaxWidth()) {
        Text(
          text = stringResource(R.string.stats_empty_games),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      return@Column
    }

    val solo = isSoloMatchup(current.players)
    val primaryStats = current.playerStats.firstOrNull()

    LazyColumn(
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier.weight(1f).fillMaxWidth(),
    ) {
      // Head-to-head KPI grid
      item {
        val pairs = current.playerStats.chunked(2)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          pairs.forEach { rowStats ->
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.fillMaxWidth(),
            ) {
              rowStats.forEach { stats ->
                val profile = current.players.firstOrNull { it.id == stats.profileId }
                val value =
                  if (solo || stats.multiplayerGamesPlayed == 0) {
                    formatAvg(stats.averageScore)
                  } else {
                    formatPercent(stats.winPercentage)
                  }
                val subtitle =
                  if (solo) {
                    "${stats.gamesPlayed} games · Hi ${stats.highScore}"
                  } else {
                    "${stats.wins}–${stats.losses}–${stats.ties} · Avg ${formatAvg(stats.averageScore)}"
                  }
                KpiCard(
                  label = stats.displayName.removeSuffix(" Bot"),
                  value = value,
                  subtitle = subtitle,
                  dotColorIndex = profile?.colorIndex,
                  modifier = Modifier.weight(1f),
                )
              }
              if (rowStats.size == 1) {
                Spacer(modifier = Modifier.weight(1f))
              }
            }
          }
        }
      }

      // Core stats card
      if (primaryStats != null) {
        item {
          Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              verticalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.fillMaxWidth().padding(14.dp),
            ) {
              SectionLabel(
                "${stringResource(R.string.stats_section_core_stats)} (${primaryStats.displayName.removeSuffix(" Bot")})",
              )
              Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Text(
                  "Median ${formatMedian(primaryStats.medianScore)}",
                  style = MaterialTheme.typography.bodySmall,
                )
                Text("High ${primaryStats.highScore}", style = MaterialTheme.typography.bodySmall)
                Text("Low ${primaryStats.lowScore}", style = MaterialTheme.typography.bodySmall)
              }
              HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
              Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Text(
                  "Bonus ${formatPercent(primaryStats.upperBonusRate)}",
                  style = MaterialTheme.typography.bodySmall,
                )
                Text(
                  "Yahtzees ${primaryStats.yahtzeeCount}",
                  style = MaterialTheme.typography.bodySmall,
                )
                Text(
                  "Streak ${formatStreak(primaryStats.currentStreak)}",
                  style = MaterialTheme.typography.bodySmall,
                )
              }
              if (!solo && primaryStats.recentOutcomes.isNotEmpty()) {
                HorizontalDivider(
                  color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Text(
                    text = stringResource(R.string.stats_section_recent),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    primaryStats.recentOutcomes.take(8).forEach { outcome ->
                      OutcomeBadge(outcome = outcome)
                    }
                  }
                }
              }
            }
          }
        }
      }

      item { SectionLabel(stringResource(R.string.stats_section_recent_games)) }

      if (recentGames.isEmpty()) {
        item {
          Text(
            text = stringResource(R.string.stats_empty_games),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        items(recentGames, key = { it.gameId }) { game ->
          val primaryPlayer =
            primaryStats?.let { stats ->
              game.players.firstOrNull { it.profileId == stats.profileId }
            } ?: game.players.firstOrNull()
          val scoreLine = game.players.joinToString(" – ") { it.grandTotal.toString() }
          val orderLabel =
            if (game.orderRandomized) {
              "⇄"
            } else {
              stringResource(R.string.stats_fixed_badge)
            }
          Surface(
            onClick = { onOpenGame(game.gameId, "$title · ${formatTimestamp(game.completedAt)}") },
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
              modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
              Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                  text = scoreLine,
                  style = MaterialTheme.typography.bodyMedium,
                  fontWeight = FontWeight.SemiBold,
                )
                Text(
                  text = "${formatTimestamp(game.completedAt)} · $orderLabel",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              primaryPlayer?.outcome?.let { outcome -> OutcomeBadge(outcome = outcome) }
            }
          }
        }
      }
    }

    HorizontalDivider()
    Box(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
      Button(
        onClick = { onPlayMatchup(current) },
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(stringResource(R.string.action_play_again))
      }
    }
  }

  if (showRenameDialog && current != null) {
    RenameMatchupDialog(
      initialName = current.customName.orEmpty(),
      onSave = { name ->
        showRenameDialog = false
        scope.launch {
          withContext(NonCancellable) { runCatching { repository.renameMatchup(matchupId, name) } }
        }
      },
      onDismiss = { showRenameDialog = false },
    )
  }
}

@Composable
private fun RenameMatchupDialog(
  initialName: String,
  onSave: (String?) -> Unit,
  onDismiss: () -> Unit,
) {
  var name by rememberSaveable { mutableStateOf(initialName) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.stats_rename_matchup_title)) },
    text = {
      OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(60) },
        label = { Text(stringResource(R.string.stats_custom_name_label)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
    },
    confirmButton = {
      TextButton(onClick = { onSave(name.trim().ifEmpty { null }) }) {
        Text(stringResource(R.string.stats_save))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.setup_cancel)) }
    },
  )
}

@Composable
private fun PlayersTabContent(
  repository: YahtzeeRepository,
  onOpenPlayer: (Long) -> Unit,
) {
  val scope = rememberCoroutineScope()
  val allProfiles by
    repository.observeAllProfiles(includeArchived = true).collectAsStateWithLifecycle(emptyList())
  var showCreateDialog by rememberSaveable { mutableStateOf(false) }
  var showArchived by rememberSaveable { mutableStateOf(false) }

  val activeHumans =
    remember(allProfiles) {
      allProfiles.filter { it.playerKind == PlayerKind.HUMAN && !it.isArchived }
    }
  val archivedHumans =
    remember(allProfiles) {
      allProfiles.filter { it.playerKind == PlayerKind.HUMAN && it.isArchived }
    }
  val bots = remember(allProfiles) { allProfiles.filter { it.playerKind == PlayerKind.BOT } }

  LazyColumn(
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    modifier = Modifier.fillMaxSize(),
  ) {
    item { SectionLabel(stringResource(R.string.stats_section_human_profiles)) }

    if (activeHumans.isEmpty()) {
      item {
        Text(
          text = stringResource(R.string.stats_empty_profiles),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
      }
    } else {
      items(activeHumans, key = { "human-${it.id}" }) { profile ->
        PlayerProfileCard(
          profile = profile,
          repository = repository,
          onClick = { onOpenPlayer(profile.id) },
        )
      }
    }

    item {
      OutlinedButton(
        onClick = { showCreateDialog = true },
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(stringResource(R.string.setup_add_profile))
      }
    }

    if (archivedHumans.isNotEmpty()) {
      item {
        TextButton(onClick = { showArchived = !showArchived }) {
          Text(
            text =
              if (showArchived) {
                stringResource(R.string.stats_hide_archived)
              } else {
                stringResource(R.string.stats_show_archived, archivedHumans.size)
              },
          )
        }
      }
      if (showArchived) {
        item { SectionLabel(stringResource(R.string.stats_section_archived)) }
        items(archivedHumans, key = { "arch-${it.id}" }) { profile ->
          Surface(
            onClick = { onOpenPlayer(profile.id) },
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
              ColorDot(colorIndex = profile.colorIndex)
              Text(
                text = profile.displayName,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
              )
              TextButton(
                onClick = {
                  scope.launch {
                    withContext(NonCancellable) {
                      runCatching { repository.unarchiveProfile(profile.id) }
                    }
                  }
                },
              ) {
                Text(stringResource(R.string.stats_unarchive))
              }
            }
          }
        }
      }
    }

    item {
      Spacer(modifier = Modifier.height(6.dp))
      SectionLabel(stringResource(R.string.stats_section_bots))
    }
    items(bots, key = { "bot-${it.id}" }) { bot ->
      PlayerProfileRow(
        profile = bot,
        repository = repository,
        onClick = { onOpenPlayer(bot.id) },
      )
    }
  }

  if (showCreateDialog) {
    CreateProfileDialog(
      initialColorIndex = activeHumans.size % SetupPlayers.COLOR_SLOT_COUNT,
      onCreate = { name, colorIndex ->
        showCreateDialog = false
        scope.launch {
          withContext(NonCancellable) {
            runCatching { repository.createHumanProfile(name, colorIndex) }
          }
        }
      },
      onDismiss = { showCreateDialog = false },
    )
  }
}

@Composable
private fun PlayerProfileCard(
  profile: PlayerProfileRecord,
  repository: YahtzeeRepository,
  onClick: () -> Unit,
) {
  val stats by repository.observePlayerLifetimeStats(profile.id).collectAsStateWithLifecycle(null)
  val current = stats

  Surface(
    onClick = onClick,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(14.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      verticalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.fillMaxWidth().padding(14.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        ColorDot(colorIndex = profile.colorIndex)
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = profile.displayName,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
          )
          val gamesText =
            if (current == null) {
              "0 games"
            } else if (current.multiplayerGamesPlayed != current.gamesPlayed) {
              "${current.gamesPlayed} games (${current.multiplayerGamesPlayed} multiplayer)"
            } else {
              "${current.gamesPlayed} games"
            }
          Text(
            text = gamesText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Icon(
          imageVector = Icons.Rounded.ChevronRight,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (current != null && current.gamesPlayed > 0) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Row(
          horizontalArrangement = Arrangement.SpaceBetween,
          modifier = Modifier.fillMaxWidth(),
        ) {
          val winText =
            if (current.multiplayerGamesPlayed == 0) {
              "—"
            } else {
              "${current.wins}–${current.losses}–${current.ties} · ${formatPercent(current.winPercentage)}"
            }
          Text(
            text = winText,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = "Avg ${formatAvg(current.averageScore)}",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}

@Composable
private fun PlayerProfileRow(
  profile: PlayerProfileRecord,
  repository: YahtzeeRepository,
  onClick: () -> Unit,
) {
  val stats by repository.observePlayerLifetimeStats(profile.id).collectAsStateWithLifecycle(null)
  Surface(
    onClick = onClick,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(12.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
      ColorDot(colorIndex = profile.colorIndex)
      Text(
        text = profile.displayName.removeSuffix(" Bot"),
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.weight(1f),
      )
      val games = stats?.gamesPlayed ?: 0
      val summaryText =
        if (games == 0) {
          "0 games"
        } else {
          "$games games · Avg ${formatAvg(stats!!.averageScore)}"
        }
      Text(
        text = summaryText,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun PlayerDetailView(
  profileId: Long,
  repository: YahtzeeRepository,
  onOpenMatchup: (Long) -> Unit,
  onNavigateBack: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val allProfiles by
    repository.observeAllProfiles(includeArchived = true).collectAsStateWithLifecycle(emptyList())
  val stats by repository.observePlayerLifetimeStats(profileId).collectAsStateWithLifecycle(null)
  val matchups by
    repository.observePlayerMatchupBreakdown(profileId).collectAsStateWithLifecycle(emptyList())
  val profile = remember(allProfiles, profileId) { allProfiles.firstOrNull { it.id == profileId } }

  var menuExpanded by remember { mutableStateOf(false) }
  var showEditDialog by rememberSaveable { mutableStateOf(false) }
  var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }

  Column(modifier = Modifier.fillMaxSize()) {
    StatsTopBar(
      title = (profile?.displayName ?: stats?.displayName ?: "").removeSuffix(" Bot"),
      onNavigateBack = onNavigateBack,
      actions = {
        if (profile != null && profile.isArchived) {
          SmallBadge(
            text = stringResource(R.string.stats_section_archived),
            modifier = Modifier.padding(end = 6.dp),
          )
        }
        if (profile != null && profile.playerKind == PlayerKind.HUMAN) {
          Box {
            IconButton(onClick = { menuExpanded = true }) {
              Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = stringResource(R.string.stats_more_options),
              )
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
              DropdownMenuItem(
                text = { Text(stringResource(R.string.stats_edit_profile)) },
                onClick = {
                  menuExpanded = false
                  showEditDialog = true
                },
              )
              if (profile.isArchived) {
                DropdownMenuItem(
                  text = { Text(stringResource(R.string.stats_unarchive)) },
                  onClick = {
                    menuExpanded = false
                    scope.launch {
                      withContext(NonCancellable) {
                        runCatching { repository.unarchiveProfile(profile.id) }
                      }
                    }
                  },
                )
              } else {
                DropdownMenuItem(
                  text = { Text(stringResource(R.string.stats_delete_or_archive)) },
                  onClick = {
                    menuExpanded = false
                    showDeleteConfirm = true
                  },
                )
              }
            }
          }
        }
      },
    )

    val currentStats = stats
    LazyColumn(
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier.fillMaxSize(),
    ) {
      if (currentStats != null) {
        item { PlayerLifetimeKpiGrid(stats = currentStats) }
      }
      item {
        Spacer(modifier = Modifier.height(4.dp))
        SectionLabel(stringResource(R.string.stats_section_by_matchup))
      }
      if (matchups.isEmpty()) {
        item {
          Text(
            text = stringResource(R.string.stats_empty_games),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        items(matchups, key = { it.matchupId }) { matchup ->
          val playerInMatchup = matchup.playerStats.firstOrNull { it.profileId == profileId }
          val solo = isSoloMatchup(matchup.players)
          Surface(
            onClick = { onOpenMatchup(matchup.matchupId) },
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
              modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
              ) {
                Text(
                  text = matchupDisplayTitle(matchup),
                  style = MaterialTheme.typography.bodyMedium,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = "${matchup.gamesPlayed} games",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              if (playerInMatchup != null) {
                Column(horizontalAlignment = Alignment.End) {
                  val winLabel =
                    if (solo || playerInMatchup.multiplayerGamesPlayed == 0) {
                      "—"
                    } else {
                      formatPercent(playerInMatchup.winPercentage)
                    }
                  Text(
                    text = winLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                  )
                  val detail =
                    if (solo) {
                      "Avg ${formatAvg(playerInMatchup.averageScore)} · Hi ${playerInMatchup.highScore}"
                    } else {
                      "${playerInMatchup.wins}–${playerInMatchup.losses}–${playerInMatchup.ties} · Avg ${formatAvg(playerInMatchup.averageScore)}"
                    }
                  Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }
        }
      }
    }
  }

  if (showEditDialog && profile != null) {
    CreateProfileDialog(
      initialName = profile.displayName,
      initialColorIndex = profile.colorIndex ?: 0,
      title = stringResource(R.string.stats_edit_profile),
      confirmLabel = stringResource(R.string.stats_save),
      onCreate = { name, colorIndex ->
        showEditDialog = false
        scope.launch {
          withContext(NonCancellable) {
            runCatching { repository.updateProfile(profile.id, name, colorIndex) }
          }
        }
      },
      onDismiss = { showEditDialog = false },
    )
  }

  if (showDeleteConfirm && profile != null) {
    AlertDialog(
      onDismissRequest = { showDeleteConfirm = false },
      title = { Text(stringResource(R.string.stats_delete_profile_title)) },
      text = { Text(stringResource(R.string.stats_delete_profile_body)) },
      confirmButton = {
        TextButton(
          onClick = {
            showDeleteConfirm = false
            scope.launch {
              val result =
                withContext(NonCancellable) {
                  runCatching { repository.deleteOrArchiveProfile(profile.id) }.getOrNull()
                }
              when (result) {
                DeleteProfileResult.Deleted -> onNavigateBack()
                DeleteProfileResult.Archived,
                DeleteProfileResult.RejectedBuiltInBot,
                DeleteProfileResult.NotFound,
                null -> Unit
              }
            }
          },
        ) {
          Text(stringResource(R.string.stats_delete_or_archive))
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteConfirm = false }) {
          Text(stringResource(R.string.setup_cancel))
        }
      },
    )
  }
}

@Composable
private fun PlayerLifetimeKpiGrid(stats: PlayerStatsSummary) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      KpiCard(
        label = stringResource(R.string.stats_win_rate),
        value =
          if (stats.multiplayerGamesPlayed == 0) {
            "—"
          } else {
            formatPercent(stats.winPercentage)
          },
        subtitle =
          if (stats.multiplayerGamesPlayed == 0) {
            "No multiplayer games"
          } else {
            "${stats.wins}–${stats.losses}–${stats.ties} (${stats.multiplayerGamesPlayed} MP)"
          },
        modifier = Modifier.weight(1f),
      )
      KpiCard(
        label = stringResource(R.string.stats_avg_score),
        value = if (stats.gamesPlayed == 0) "—" else formatAvg(stats.averageScore),
        subtitle =
          if (stats.gamesPlayed == 0) {
            "0 games"
          } else {
            "High ${stats.highScore} · Med ${formatMedian(stats.medianScore)}"
          },
        modifier = Modifier.weight(1f),
      )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
      KpiCard(
        label = stringResource(R.string.stats_upper_bonus),
        value = if (stats.gamesPlayed == 0) "—" else formatPercent(stats.upperBonusRate),
        subtitle = "${stats.upperBonusCount} of ${stats.gamesPlayed} games",
        modifier = Modifier.weight(1f),
      )
      KpiCard(
        label = stringResource(R.string.stats_yahtzees),
        value = stats.yahtzeeCount.toString(),
        subtitle = "Streak: ${formatStreak(stats.currentStreak)}",
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
private fun GameDetailView(
  gameId: String,
  subtitle: String,
  repository: YahtzeeRepository,
  onGameDeleted: (Long?) -> Unit,
  onNavigateBack: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val game by repository.observeGameDetail(gameId).collectAsStateWithLifecycle(null)
  var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }

  val current = game
  Column(modifier = Modifier.fillMaxSize()) {
    StatsTopBar(
      title = stringResource(R.string.stats_game_details),
      onNavigateBack = onNavigateBack,
      actions = {
        if (current != null) {
          SmallBadge(
            text =
              stringResource(
                if (current.orderRandomized) {
                  R.string.stats_randomized_badge
                } else {
                  R.string.stats_fixed_badge
                },
              ),
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(end = 12.dp),
          )
        }
      },
    )

    if (current == null) {
      Box(contentAlignment = Alignment.Center, modifier = Modifier.weight(1f).fillMaxWidth()) {
        Text(
          text = stringResource(R.string.stats_empty_games),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      return@Column
    }

    Column(
      verticalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      ScorecardInspectionTable(game = current)
    }

    HorizontalDivider()
    Row(
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier.fillMaxWidth().padding(16.dp),
    ) {
      OutlinedButton(
        onClick = { showDeleteConfirm = true },
        colors =
          ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        shape = RoundedCornerShape(12.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.Delete,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(stringResource(R.string.stats_delete_game))
      }
      Button(
        onClick = onNavigateBack,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.weight(1f),
      ) {
        Text(stringResource(R.string.setup_done))
      }
    }
  }

  if (showDeleteConfirm) {
    AlertDialog(
      onDismissRequest = { showDeleteConfirm = false },
      title = { Text(stringResource(R.string.stats_delete_game_title)) },
      text = { Text(stringResource(R.string.stats_delete_game_body)) },
      confirmButton = {
        TextButton(
          onClick = {
            showDeleteConfirm = false
            val parentMatchupId = current?.matchupId
            scope.launch {
              val matchupStillExists =
                withContext(NonCancellable) {
                  runCatching {
                      repository.deleteGame(gameId)
                      parentMatchupId != null &&
                        repository.observeMatchupDetail(parentMatchupId).firstOrNull() != null
                    }
                    .getOrDefault(true)
                }
              onGameDeleted(if (matchupStillExists) null else parentMatchupId)
            }
          },
        ) {
          Text(
            text = stringResource(R.string.stats_delete_game),
            color = MaterialTheme.colorScheme.error,
          )
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteConfirm = false }) {
          Text(stringResource(R.string.setup_cancel))
        }
      },
    )
  }
}

@Composable
private fun ScorecardInspectionTable(game: CompletedGameRecord) {
  val categoryWidth = 116.dp
  val seatWidth = 76.dp
  val minTableWidth = categoryWidth + seatWidth * game.players.size
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shape = RoundedCornerShape(14.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .widthIn(min = minTableWidth)
          .padding(10.dp),
    ) {
      // Header row
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(vertical = 6.dp),
      ) {
        Text(
          text = stringResource(R.string.stats_category),
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.width(categoryWidth),
        )
        game.players.forEach { seat ->
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
            modifier = Modifier.width(seatWidth).padding(start = 4.dp),
          ) {
            ColorDot(colorIndex = seat.colorIndex, size = 7.dp)
            Spacer(modifier = Modifier.width(3.dp))
            Text(
              text = seat.displayNameSnapshot,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            Text(
              text = " #${seat.seatIndex + 1}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
            )
          }
        }
      }
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      YahtzeeCategory.upperCategories.forEach { category ->
        ScorecardTableRow(
          label = categoryShortLabel(category),
          values = game.players.map { (it.scores[category] ?: 0).toString() },
          categoryWidth = categoryWidth,
          seatWidth = seatWidth,
        )
      }
      ScorecardTableRow(
        label = stringResource(R.string.stats_upper_bonus),
        values = game.players.map { it.upperBonus.toString() },
        categoryWidth = categoryWidth,
        seatWidth = seatWidth,
        bold = true,
      )
      YahtzeeCategory.lowerCategories.forEach { category ->
        ScorecardTableRow(
          label = categoryShortLabel(category),
          values = game.players.map { (it.scores[category] ?: 0).toString() },
          categoryWidth = categoryWidth,
          seatWidth = seatWidth,
        )
      }
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
      ) {
        Text(
          text = stringResource(R.string.stats_total),
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.width(categoryWidth),
        )
        game.players.forEach { seat ->
          val isWinner = seat.outcome == GameOutcome.WIN || seat.outcome == GameOutcome.TIE
          Text(
            text = seat.grandTotal.toString(),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color =
              if (isWinner) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.onSurface
              },
            textAlign = TextAlign.End,
            modifier = Modifier.width(seatWidth).padding(start = 4.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun ScorecardTableRow(
  label: String,
  values: List<String>,
  categoryWidth: androidx.compose.ui.unit.Dp,
  seatWidth: androidx.compose.ui.unit.Dp,
  bold: Boolean = false,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.padding(vertical = 4.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
      modifier = Modifier.width(categoryWidth),
    )
    values.forEach { value ->
      Text(
        text = value,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        textAlign = TextAlign.End,
        modifier = Modifier.width(seatWidth).padding(start = 4.dp),
      )
    }
  }
  HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
}
