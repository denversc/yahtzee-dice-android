package com.yahtzeedice.app.data.db

import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.SetupPlayers
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

interface YahtzeeRepository {
  // --- Profiles ---
  fun observeActiveProfiles(): Flow<List<PlayerProfileRecord>>

  fun observeAllProfiles(includeArchived: Boolean = true): Flow<List<PlayerProfileRecord>>

  suspend fun getBotProfile(intelligence: BotIntelligence): PlayerProfileRecord

  suspend fun createHumanProfile(name: String, colorIndex: Int?): PlayerProfileRecord

  suspend fun updateProfile(id: Long, name: String, colorIndex: Int?)

  /** Transactional: rejects built-in BOTs; hard-deletes if 0 games; otherwise archives. */
  suspend fun deleteOrArchiveProfile(id: Long): DeleteProfileResult

  suspend fun unarchiveProfile(id: Long)

  // --- Matchups ---
  fun observeMatchupSummaries(): Flow<List<MatchupSummary>>

  suspend fun setMatchupPinned(matchupId: Long, pinned: Boolean)

  suspend fun renameMatchup(matchupId: Long, customName: String?)

  // --- Game recording ---
  /**
   * Idempotently inserts or replaces the completed game and all player scorecards inside a single
   * Room transaction. Validates invariants and derives all calculated fields internally.
   */
  suspend fun upsertCompletedGame(record: CompletedGameRecord)

  /**
   * Deletes the game by [gameId] (cascade-deletes player results) and recomputes or removes its
   * parent matchup row if it now has 0 games.
   */
  suspend fun deleteGame(gameId: String)

  // --- Stats queries ---
  fun observeMatchupDetail(matchupId: Long): Flow<MatchupSummary?>

  fun observePlayerLifetimeStats(profileId: Long): Flow<PlayerStatsSummary?>

  fun observePlayerMatchupBreakdown(profileId: Long): Flow<List<MatchupSummary>>

  fun observeRecentGames(
    matchupId: Long? = null,
    profileId: Long? = null,
    limit: Int = DEFAULT_RECENT_GAMES_LIMIT,
  ): Flow<List<CompletedGameRecord>>

  fun observeGameDetail(gameId: String): Flow<CompletedGameRecord?>

  companion object {
    const val DEFAULT_RECENT_GAMES_LIMIT = 20
  }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RoomYahtzeeRepository(
  private val database: YahtzeeDatabase,
  private val nowProvider: () -> String = Rfc3339Timestamps::now,
) : YahtzeeRepository {
  private val profileDao = database.playerProfileDao()
  private val matchupDao = database.matchupDao()
  private val gameDao = database.completedGameDao()

  override fun observeActiveProfiles(): Flow<List<PlayerProfileRecord>> =
    profileDao.observeActiveProfiles().map { rows -> rows.map(PlayerProfileEntity::toRecord) }

  override fun observeAllProfiles(includeArchived: Boolean): Flow<List<PlayerProfileRecord>> =
    profileDao.observeAllProfiles(includeArchived).map { rows ->
      rows.map(PlayerProfileEntity::toRecord)
    }

  override suspend fun getBotProfile(intelligence: BotIntelligence): PlayerProfileRecord =
    checkNotNull(profileDao.getBotProfile(intelligence.name)) {
        "Built-in bot profile missing for intelligence=${intelligence.name}"
      }
      .toRecord()

  override suspend fun createHumanProfile(name: String, colorIndex: Int?): PlayerProfileRecord {
    val trimmed = name.trim()
    require(trimmed.isNotEmpty()) { "Profile display name must not be blank" }
    require(trimmed.length <= SetupPlayers.MAX_PLAYER_NAME_LENGTH) {
      "Profile display name exceeds max length ${SetupPlayers.MAX_PLAYER_NAME_LENGTH}"
    }
    if (colorIndex != null) {
      require(colorIndex in 0 until SetupPlayers.COLOR_SLOT_COUNT) {
        "colorIndex must be in 0 until ${SetupPlayers.COLOR_SLOT_COUNT}, got $colorIndex"
      }
    }
    val entity =
      PlayerProfileEntity(
        displayName = trimmed,
        playerKind = PlayerKind.HUMAN.name,
        botIntelligence = null,
        colorIndex = colorIndex,
        isArchived = false,
        createdAt = nowProvider(),
      )
    val insertedId = profileDao.insert(entity)
    return entity.copy(id = insertedId).toRecord()
  }

  override suspend fun updateProfile(id: Long, name: String, colorIndex: Int?) {
    val trimmed = name.trim()
    require(trimmed.isNotEmpty()) { "Profile display name must not be blank" }
    require(trimmed.length <= SetupPlayers.MAX_PLAYER_NAME_LENGTH) {
      "Profile display name exceeds max length ${SetupPlayers.MAX_PLAYER_NAME_LENGTH}"
    }
    if (colorIndex != null) {
      require(colorIndex in 0 until SetupPlayers.COLOR_SLOT_COUNT) {
        "colorIndex must be in 0 until ${SetupPlayers.COLOR_SLOT_COUNT}, got $colorIndex"
      }
    }
    profileDao.updateProfile(id = id, name = trimmed, colorIndex = colorIndex)
  }

  override suspend fun deleteOrArchiveProfile(id: Long): DeleteProfileResult =
    database.useWriterConnection { transactor ->
      transactor.immediateTransaction {
        val existing =
          profileDao.getById(id) ?: return@immediateTransaction DeleteProfileResult.NotFound
        if (existing.playerKind == PlayerKind.BOT.name) {
          return@immediateTransaction DeleteProfileResult.RejectedBuiltInBot
        }
        val gameCount = profileDao.countGamesForProfile(id)
        if (gameCount == 0) {
          profileDao.deleteById(id)
          DeleteProfileResult.Deleted
        } else {
          profileDao.archiveById(id)
          DeleteProfileResult.Archived
        }
      }
    }

  override suspend fun unarchiveProfile(id: Long) {
    profileDao.unarchiveById(id)
  }

  override fun observeMatchupSummaries(): Flow<List<MatchupSummary>> =
    matchupDao.observeAllOrdered().flatMapLatest { matchups ->
      if (matchups.isEmpty()) {
        flowOf(emptyList())
      } else {
        val matchupIds = matchups.map(MatchupEntity::id)
        combine(
          profileDao.observeAllProfiles(includeArchived = true),
          gameDao.observeGamePlayerResultCountForMatchups(matchupIds),
        ) { profiles, _ ->
          buildMatchupSummaries(matchups, profiles.associateBy(PlayerProfileEntity::id))
        }
      }
    }

  override fun observeMatchupDetail(matchupId: Long): Flow<MatchupSummary?> =
    combine(
      matchupDao.observeById(matchupId),
      profileDao.observeAllProfiles(includeArchived = true),
      gameDao.observeBestSeatRowsForMatchup(matchupId),
    ) { matchup, profiles, rows ->
      if (matchup == null) {
        null
      } else {
        database.useReaderConnection { transactor ->
          transactor.deferredTransaction {
            val profileMap = profiles.associateBy(PlayerProfileEntity::id)
            val matchupPlayers = matchupDao.getMatchupPlayersByMatchupIds(listOf(matchup.id))
            buildSingleMatchupSummary(matchup, matchupPlayers, profileMap, rows)
          }
        }
      }
    }

  override fun observePlayerLifetimeStats(profileId: Long): Flow<PlayerStatsSummary?> =
    combine(
      profileDao.observeById(profileId),
      gameDao.observeBestSeatRowsForProfile(profileId),
    ) { profile, rows ->
      if (profile == null) {
        null
      } else {
        computePlayerStats(
          profileId = profile.id,
          displayName = profile.displayName,
          rows = rows,
        )
      }
    }

  override fun observePlayerMatchupBreakdown(profileId: Long): Flow<List<MatchupSummary>> =
    matchupDao.observeMatchupsForProfile(profileId).flatMapLatest { matchups ->
      if (matchups.isEmpty()) {
        flowOf(emptyList())
      } else {
        val matchupIds = matchups.map(MatchupEntity::id)
        combine(
          profileDao.observeAllProfiles(includeArchived = true),
          gameDao.observeGamePlayerResultCountForMatchups(matchupIds),
        ) { profiles, _ ->
          buildMatchupSummaries(matchups, profiles.associateBy(PlayerProfileEntity::id))
        }
      }
    }

  override suspend fun setMatchupPinned(matchupId: Long, pinned: Boolean) {
    matchupDao.setPinned(matchupId, pinned)
  }

  override suspend fun renameMatchup(matchupId: Long, customName: String?) {
    val normalized = customName?.trim()?.ifEmpty { null }
    matchupDao.rename(matchupId, normalized)
  }

  override suspend fun upsertCompletedGame(record: CompletedGameRecord) {
    require(record.gameId.isNotBlank()) { "gameId must not be blank" }
    require(record.players.size in YahtzeeRules.MIN_PLAYERS..YahtzeeRules.MAX_PLAYERS) {
      "players.size must be in ${YahtzeeRules.MIN_PLAYERS}..${YahtzeeRules.MAX_PLAYERS}, got ${record.players.size}"
    }
    val expectedSeats = (0 until record.players.size).toSet()
    val actualSeats = record.players.map(CompletedGamePlayerRecord::seatIndex).toSet()
    require(actualSeats == expectedSeats) {
      "seatIndex values must cover 0 until ${record.players.size}, got $actualSeats"
    }
    for (player in record.players) {
      require(player.colorIndex in 0 until SetupPlayers.COLOR_SLOT_COUNT) {
        "colorIndex must be in 0 until ${SetupPlayers.COLOR_SLOT_COUNT}, got ${player.colorIndex}"
      }
      require(player.scores.size == YahtzeeCategory.entries.size) {
        "Player at seat ${player.seatIndex} must have all ${YahtzeeCategory.entries.size} category scores"
      }
      require(player.scores.values.all { it >= 0 }) {
        "Category scores must be non-negative for seat ${player.seatIndex}"
      }
      when (player.playerKind) {
        PlayerKind.HUMAN ->
          require(player.botIntelligence == null) {
            "HUMAN player at seat ${player.seatIndex} must have null botIntelligence"
          }
        PlayerKind.BOT ->
          require(player.botIntelligence != null) {
            "BOT player at seat ${player.seatIndex} must specify botIntelligence"
          }
      }
    }

    // Validate timestamp format strictly.
    Rfc3339Timestamps.parse(record.completedAt)

    val sortedPlayers = record.players.sortedBy(CompletedGamePlayerRecord::seatIndex)
    val profileIds = sortedPlayers.map(CompletedGamePlayerRecord::profileId)
    val rosterKey = MatchupKeys.rosterKeyOrNull(profileIds)
    val hasGuestPlayer = profileIds.any { it == null }
    val distinctNonNullProfiles = profileIds.filterNotNull().distinct()
    val isSolo = sortedPlayers.size == 1 || (!hasGuestPlayer && distinctNonNullProfiles.size == 1)

    val winningScore = sortedPlayers.maxOf(CompletedGamePlayerRecord::grandTotal)
    val winnerCount = sortedPlayers.count { it.grandTotal == winningScore }

    database.useWriterConnection { transactor ->
      transactor.immediateTransaction {
        // Verify non-null profileIds exist and match player_kind / bot_intelligence.
        if (distinctNonNullProfiles.isNotEmpty()) {
          val profilesById =
            profileDao.getByIds(distinctNonNullProfiles).associateBy(PlayerProfileEntity::id)
          for (player in sortedPlayers) {
            val pid = player.profileId ?: continue
            val profile =
              profilesById[pid]
                ?: throw IllegalArgumentException("Referenced profile_id=$pid does not exist")
            require(profile.playerKind == player.playerKind.name) {
              "profile_id=$pid has player_kind=${profile.playerKind}, expected ${player.playerKind.name}"
            }
            require(profile.botIntelligence == player.botIntelligence?.name) {
              "profile_id=$pid has bot_intelligence=${profile.botIntelligence}, expected ${player.botIntelligence?.name}"
            }
          }
        }

        val newMatchupId: Long? =
          if (rosterKey != null) {
            val insertedMatchupId =
              matchupDao.insertOrIgnore(
                MatchupEntity(
                  rosterKey = rosterKey,
                  customName = null,
                  isPinned = false,
                  createdAt = record.completedAt,
                  lastPlayedAt = record.completedAt,
                ),
              )
            if (insertedMatchupId != -1L) {
              val seatCounts = profileIds.filterNotNull().groupingBy { it }.eachCount()
              matchupDao.insertMatchupPlayers(
                seatCounts.map { (pid, count) ->
                  MatchupPlayerEntity(
                    matchupId = insertedMatchupId,
                    profileId = pid,
                    seatCount = count,
                  )
                },
              )
              insertedMatchupId
            } else {
              checkNotNull(matchupDao.getByRosterKey(rosterKey)) {
                  "Matchup row missing for roster_key=$rosterKey after INSERT OR IGNORE"
                }
                .id
            }
          } else {
            null
          }

        val existingGame = gameDao.getByGameId(record.gameId)
        val oldMatchupId = existingGame?.matchupId

        val gameRowId =
          if (existingGame == null) {
            gameDao.insertGame(
              CompletedGameEntity(
                gameId = record.gameId,
                matchupId = newMatchupId,
                hasGuestPlayer = hasGuestPlayer,
                playerCount = sortedPlayers.size,
                orderRandomized = record.orderRandomized,
                winningScore = winningScore,
                winnerCount = winnerCount,
                completedAt = record.completedAt,
              ),
            )
          } else {
            gameDao.updateGame(
              existingGame.copy(
                matchupId = newMatchupId,
                hasGuestPlayer = hasGuestPlayer,
                playerCount = sortedPlayers.size,
                orderRandomized = record.orderRandomized,
                winningScore = winningScore,
                winnerCount = winnerCount,
                completedAt = record.completedAt,
              ),
            )
            gameDao.deleteResultsForGame(existingGame.id)
            existingGame.id
          }

        val resultEntities = sortedPlayers.map { player ->
          val outcome =
            when {
              isSolo -> GameOutcome.SOLO
              winnerCount == 1 && player.grandTotal == winningScore -> GameOutcome.WIN
              winnerCount > 1 && player.grandTotal == winningScore -> GameOutcome.TIE
              else -> GameOutcome.LOSS
            }
          player.toEntity(gameRowId = gameRowId, outcome = outcome)
        }
        gameDao.insertResults(resultEntities)

        if (oldMatchupId != null && oldMatchupId != newMatchupId) {
          recomputeOrPruneMatchup(oldMatchupId)
        }
        if (newMatchupId != null) {
          recomputeOrPruneMatchup(newMatchupId)
        }
      }
    }
  }

  override suspend fun deleteGame(gameId: String) {
    database.useWriterConnection { transactor ->
      transactor.immediateTransaction {
        val existing = gameDao.getByGameId(gameId) ?: return@immediateTransaction
        gameDao.deleteGameById(existing.id)
        val matchupId = existing.matchupId
        if (matchupId != null) {
          recomputeOrPruneMatchup(matchupId)
        }
      }
    }
  }

  override fun observeRecentGames(
    matchupId: Long?,
    profileId: Long?,
    limit: Int,
  ): Flow<List<CompletedGameRecord>> =
    gameDao.observeRecentGames(matchupId, profileId, limit).map { games ->
      if (games.isEmpty()) {
        emptyList()
      } else {
        database.useReaderConnection { transactor ->
          transactor.deferredTransaction {
            val resultsByGame =
              gameDao
                .getResultsForGames(games.map(CompletedGameEntity::id))
                .groupBy(
                  GamePlayerResultEntity::gameRowId,
                )
            games.map { game ->
              CompletedGameRecord(
                gameId = game.gameId,
                orderRandomized = game.orderRandomized,
                completedAt = game.completedAt,
                matchupId = game.matchupId,
                hasGuestPlayer = game.hasGuestPlayer,
                winningScore = game.winningScore,
                winnerCount = game.winnerCount,
                players = resultsByGame[game.id].orEmpty().map(GamePlayerResultEntity::toRecord),
              )
            }
          }
        }
      }
    }

  override fun observeGameDetail(gameId: String): Flow<CompletedGameRecord?> =
    gameDao.observeByGameId(gameId).map { game ->
      if (game == null) {
        null
      } else {
        database.useReaderConnection { transactor ->
          transactor.deferredTransaction {
            val results = gameDao.getResultsForGames(listOf(game.id))
            CompletedGameRecord(
              gameId = game.gameId,
              orderRandomized = game.orderRandomized,
              completedAt = game.completedAt,
              matchupId = game.matchupId,
              hasGuestPlayer = game.hasGuestPlayer,
              winningScore = game.winningScore,
              winnerCount = game.winnerCount,
              players = results.map(GamePlayerResultEntity::toRecord),
            )
          }
        }
      }
    }

  private suspend fun recomputeOrPruneMatchup(matchupId: Long) {
    val remaining = gameDao.countGamesForMatchup(matchupId)
    if (remaining == 0) {
      matchupDao.deleteById(matchupId)
    } else {
      val maxCompletedAt = gameDao.maxCompletedAtForMatchup(matchupId)
      if (maxCompletedAt != null) {
        matchupDao.updateLastPlayedAt(matchupId, maxCompletedAt)
      }
    }
  }

  private suspend fun buildMatchupSummaries(
    matchups: List<MatchupEntity>,
    profilesById: Map<Long, PlayerProfileEntity>,
  ): List<MatchupSummary> = database.useReaderConnection { transactor ->
    transactor.deferredTransaction {
      val matchupIds = matchups.map(MatchupEntity::id)
      val matchupPlayersByMatchup =
        matchupDao.getMatchupPlayersByMatchupIds(matchupIds).groupBy(MatchupPlayerEntity::matchupId)
      val rowsByMatchup = gameDao.getBestSeatRowsForMatchups(matchupIds).groupBy { it.matchupId }
      matchups.map { matchup ->
        buildSingleMatchupSummary(
          matchup = matchup,
          matchupPlayers = matchupPlayersByMatchup[matchup.id].orEmpty(),
          profilesById = profilesById,
          rows = rowsByMatchup[matchup.id].orEmpty(),
        )
      }
    }
  }

  private fun buildSingleMatchupSummary(
    matchup: MatchupEntity,
    matchupPlayers: List<MatchupPlayerEntity>,
    profilesById: Map<Long, PlayerProfileEntity>,
    rows: List<BestSeatProjectionRow>,
  ): MatchupSummary {
    val distinctGameCount = rows.map(BestSeatProjectionRow::gameRowId).distinct().size
    val expandedPlayers = buildList {
      for (mp in matchupPlayers) {
        val profile = profilesById[mp.profileId] ?: continue
        repeat(mp.seatCount) { add(profile.toRecord()) }
      }
    }
    val rowsByProfile = rows.groupBy(BestSeatProjectionRow::profileId)
    val stats = matchupPlayers.mapNotNull { mp ->
      val profile = profilesById[mp.profileId] ?: return@mapNotNull null
      computePlayerStats(
        profileId = profile.id,
        displayName = profile.displayName,
        rows = rowsByProfile[profile.id].orEmpty(),
      )
    }
    return MatchupSummary(
      matchupId = matchup.id,
      rosterKey = matchup.rosterKey,
      customName = matchup.customName,
      isPinned = matchup.isPinned,
      players = expandedPlayers,
      gamesPlayed = distinctGameCount,
      lastPlayedAt = matchup.lastPlayedAt,
      playerStats = stats,
    )
  }

  companion object {
    /**
     * Collapses duplicate seats for the same profile in the same game using the deterministic
     * `BestSeat` rule:
     * 1. `grand_total DESC`
     * 2. `upper_bonus DESC`
     * 3. `yahtzee DESC`
     * 4. `seat_index ASC`
     *
     * Expects [rows] to be ordered by `completed_at DESC, game_row_id DESC`.
     */
    internal fun computePlayerStats(
      profileId: Long,
      displayName: String,
      rows: List<BestSeatProjectionRow>,
    ): PlayerStatsSummary {
      if (rows.isEmpty()) {
        return PlayerStatsSummary(
          profileId = profileId,
          displayName = displayName,
          gamesPlayed = 0,
          wins = 0,
          losses = 0,
          ties = 0,
          averageScore = 0.0,
          medianScore = 0.0,
          highScore = 0,
          lowScore = 0,
          upperBonusCount = 0,
          yahtzeeCount = 0,
          currentStreak = 0,
          recentOutcomes = emptyList(),
        )
      }

      // Preserve completed_at DESC, game_row_id DESC order while selecting BestSeat per game.
      val bestPerGame = LinkedHashMap<Long, BestSeatProjectionRow>()
      for (row in rows) {
        val current = bestPerGame[row.gameRowId]
        if (current == null || isBetterSeat(row, current)) {
          bestPerGame[row.gameRowId] = row
        }
      }
      val collapsed = bestPerGame.values.toList()

      val scores = collapsed.map(BestSeatProjectionRow::grandTotal)
      val sortedScores = scores.sorted()
      val median =
        if (sortedScores.size % 2 == 1) {
          sortedScores[sortedScores.size / 2].toDouble()
        } else {
          val upper = sortedScores[sortedScores.size / 2]
          val lower = sortedScores[sortedScores.size / 2 - 1]
          (lower + upper) / 2.0
        }

      var wins = 0
      var losses = 0
      var ties = 0
      var upperBonusCount = 0
      var yahtzeeCount = 0
      val multiplayerOutcomes = mutableListOf<GameOutcome>()

      for (row in collapsed) {
        val outcome = GameOutcome.valueOf(row.outcome)
        if (row.upperBonus > 0) upperBonusCount += 1
        if (row.yahtzee > 0) yahtzeeCount += 1
        when (outcome) {
          GameOutcome.WIN -> {
            wins += 1
            multiplayerOutcomes += outcome
          }
          GameOutcome.LOSS -> {
            losses += 1
            multiplayerOutcomes += outcome
          }
          GameOutcome.TIE -> {
            ties += 1
            multiplayerOutcomes += outcome
          }
          GameOutcome.SOLO -> Unit
        }
      }

      val streak = computeCurrentStreak(multiplayerOutcomes)

      return PlayerStatsSummary(
        profileId = profileId,
        displayName = displayName,
        gamesPlayed = collapsed.size,
        wins = wins,
        losses = losses,
        ties = ties,
        averageScore = scores.average(),
        medianScore = median,
        highScore = sortedScores.last(),
        lowScore = sortedScores.first(),
        upperBonusCount = upperBonusCount,
        yahtzeeCount = yahtzeeCount,
        currentStreak = streak,
        recentOutcomes = multiplayerOutcomes,
      )
    }

    private fun isBetterSeat(
      candidate: BestSeatProjectionRow,
      current: BestSeatProjectionRow,
    ): Boolean {
      if (candidate.grandTotal != current.grandTotal) {
        return candidate.grandTotal > current.grandTotal
      }
      if (candidate.upperBonus != current.upperBonus) {
        return candidate.upperBonus > current.upperBonus
      }
      if (candidate.yahtzee != current.yahtzee) {
        return candidate.yahtzee > current.yahtzee
      }
      return candidate.seatIndex < current.seatIndex
    }

    private fun computeCurrentStreak(multiplayerOutcomesNewestFirst: List<GameOutcome>): Int {
      val first = multiplayerOutcomesNewestFirst.firstOrNull() ?: return 0
      if (first == GameOutcome.TIE) return 0
      var count = 0
      for (outcome in multiplayerOutcomesNewestFirst) {
        if (outcome == first) count += 1 else break
      }
      return if (first == GameOutcome.WIN) count else -count
    }
  }
}

private fun PlayerProfileEntity.toRecord(): PlayerProfileRecord =
  PlayerProfileRecord(
    id = id,
    displayName = displayName,
    playerKind = PlayerKind.valueOf(playerKind),
    botIntelligence = botIntelligence?.let(BotIntelligence::valueOf),
    colorIndex = colorIndex,
    isArchived = isArchived,
    createdAt = createdAt,
  )

private fun CompletedGamePlayerRecord.toEntity(
  gameRowId: Long,
  outcome: GameOutcome,
): GamePlayerResultEntity =
  GamePlayerResultEntity(
    gameRowId = gameRowId,
    seatIndex = seatIndex,
    profileId = profileId,
    displayNameSnapshot = displayNameSnapshot,
    playerKind = playerKind.name,
    botIntelligence = botIntelligence?.name,
    botProfileToken = botProfileToken,
    colorIndex = colorIndex,
    outcome = outcome.name,
    ones = scores.getValue(YahtzeeCategory.ONES),
    twos = scores.getValue(YahtzeeCategory.TWOS),
    threes = scores.getValue(YahtzeeCategory.THREES),
    fours = scores.getValue(YahtzeeCategory.FOURS),
    fives = scores.getValue(YahtzeeCategory.FIVES),
    sixes = scores.getValue(YahtzeeCategory.SIXES),
    upperSubtotal = upperSubtotal,
    upperBonus = upperBonus,
    lowerSubtotal = lowerSubtotal,
    grandTotal = grandTotal,
    threeOfAKind = scores.getValue(YahtzeeCategory.THREE_OF_A_KIND),
    fourOfAKind = scores.getValue(YahtzeeCategory.FOUR_OF_A_KIND),
    fullHouse = scores.getValue(YahtzeeCategory.FULL_HOUSE),
    smallStraight = scores.getValue(YahtzeeCategory.SMALL_STRAIGHT),
    largeStraight = scores.getValue(YahtzeeCategory.LARGE_STRAIGHT),
    yahtzee = scores.getValue(YahtzeeCategory.YAHTZEE),
    chance = scores.getValue(YahtzeeCategory.CHANCE),
  )

private fun GamePlayerResultEntity.toRecord(): CompletedGamePlayerRecord =
  CompletedGamePlayerRecord(
    seatIndex = seatIndex,
    profileId = profileId,
    displayNameSnapshot = displayNameSnapshot,
    playerKind = PlayerKind.valueOf(playerKind),
    botIntelligence = botIntelligence?.let(BotIntelligence::valueOf),
    botProfileToken = botProfileToken,
    colorIndex = colorIndex,
    scores =
      mapOf(
        YahtzeeCategory.ONES to ones,
        YahtzeeCategory.TWOS to twos,
        YahtzeeCategory.THREES to threes,
        YahtzeeCategory.FOURS to fours,
        YahtzeeCategory.FIVES to fives,
        YahtzeeCategory.SIXES to sixes,
        YahtzeeCategory.THREE_OF_A_KIND to threeOfAKind,
        YahtzeeCategory.FOUR_OF_A_KIND to fourOfAKind,
        YahtzeeCategory.FULL_HOUSE to fullHouse,
        YahtzeeCategory.SMALL_STRAIGHT to smallStraight,
        YahtzeeCategory.LARGE_STRAIGHT to largeStraight,
        YahtzeeCategory.YAHTZEE to yahtzee,
        YahtzeeCategory.CHANCE to chance,
      ),
    outcome = GameOutcome.valueOf(outcome),
  )
