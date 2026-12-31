package com.yahtzeedice.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class BestSeatProjectionRow(
  @ColumnInfo(name = "game_row_id") val gameRowId: Long,
  @ColumnInfo(name = "matchup_id") val matchupId: Long?,
  @ColumnInfo(name = "seat_index") val seatIndex: Int,
  @ColumnInfo(name = "profile_id") val profileId: Long,
  @ColumnInfo(name = "grand_total") val grandTotal: Int,
  @ColumnInfo(name = "upper_bonus") val upperBonus: Int,
  @ColumnInfo(name = "yahtzee") val yahtzee: Int,
  @ColumnInfo(name = "outcome") val outcome: String,
  @ColumnInfo(name = "completed_at") val completedAt: String,
)

@Dao
interface PlayerProfileDao {
  @Query(
    """
    SELECT * FROM player_profiles
    WHERE is_archived = 0
    ORDER BY player_kind ASC, display_name ASC, id ASC
    """,
  )
  fun observeActiveProfiles(): Flow<List<PlayerProfileEntity>>

  @Query(
    """
    SELECT * FROM player_profiles
    WHERE (:includeArchived = 1 OR is_archived = 0)
    ORDER BY is_archived ASC, player_kind ASC, display_name ASC, id ASC
    """,
  )
  fun observeAllProfiles(includeArchived: Boolean): Flow<List<PlayerProfileEntity>>

  @Query("SELECT * FROM player_profiles WHERE id = :id")
  suspend fun getById(id: Long): PlayerProfileEntity?

  @Query("SELECT * FROM player_profiles WHERE id = :id")
  fun observeById(id: Long): Flow<PlayerProfileEntity?>

  @Query("SELECT * FROM player_profiles WHERE id IN (:ids)")
  suspend fun getByIds(ids: List<Long>): List<PlayerProfileEntity>

  @Query("SELECT * FROM player_profiles WHERE bot_intelligence = :intelligence LIMIT 1")
  suspend fun getBotProfile(intelligence: String): PlayerProfileEntity?

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insert(entity: PlayerProfileEntity): Long

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertOrIgnore(entity: PlayerProfileEntity): Long

  @Query(
    """
    UPDATE player_profiles
    SET display_name = :name, color_index = :colorIndex
    WHERE id = :id
    """,
  )
  suspend fun updateProfile(id: Long, name: String, colorIndex: Int?)

  @Query("SELECT COUNT(*) FROM game_player_results WHERE profile_id = :profileId")
  suspend fun countGamesForProfile(profileId: Long): Int

  @Query("DELETE FROM player_profiles WHERE id = :id") suspend fun deleteById(id: Long): Int

  @Query("UPDATE player_profiles SET is_archived = 1 WHERE id = :id")
  suspend fun archiveById(id: Long): Int

  @Query("UPDATE player_profiles SET is_archived = 0 WHERE id = :id")
  suspend fun unarchiveById(id: Long): Int
}

@Dao
interface MatchupDao {
  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertOrIgnore(entity: MatchupEntity): Long

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insertMatchupPlayers(entities: List<MatchupPlayerEntity>)

  @Query("SELECT * FROM matchups WHERE roster_key = :rosterKey LIMIT 1")
  suspend fun getByRosterKey(rosterKey: String): MatchupEntity?

  @Query("SELECT * FROM matchups WHERE id = :id LIMIT 1")
  suspend fun getById(id: Long): MatchupEntity?

  @Query("SELECT * FROM matchups WHERE id = :id LIMIT 1")
  fun observeById(id: Long): Flow<MatchupEntity?>

  @Query(
    """
    SELECT * FROM matchups
    ORDER BY is_pinned DESC, last_played_at DESC, id DESC
    """,
  )
  fun observeAllOrdered(): Flow<List<MatchupEntity>>

  @Query(
    """
    SELECT m.* FROM matchups m
    INNER JOIN matchup_players mp ON mp.matchup_id = m.id
    WHERE mp.profile_id = :profileId
    ORDER BY m.is_pinned DESC, m.last_played_at DESC, m.id DESC
    """,
  )
  fun observeMatchupsForProfile(profileId: Long): Flow<List<MatchupEntity>>

  @Query("SELECT * FROM matchup_players WHERE matchup_id IN (:matchupIds) ORDER BY profile_id ASC")
  suspend fun getMatchupPlayersByMatchupIds(matchupIds: List<Long>): List<MatchupPlayerEntity>

  @Query("UPDATE matchups SET is_pinned = :pinned WHERE id = :matchupId")
  suspend fun setPinned(matchupId: Long, pinned: Boolean)

  @Query("UPDATE matchups SET custom_name = :customName WHERE id = :matchupId")
  suspend fun rename(matchupId: Long, customName: String?)

  @Query("UPDATE matchups SET last_played_at = :lastPlayedAt WHERE id = :matchupId")
  suspend fun updateLastPlayedAt(matchupId: Long, lastPlayedAt: String)

  @Query("DELETE FROM matchups WHERE id = :matchupId") suspend fun deleteById(matchupId: Long)
}

@Dao
interface CompletedGameDao {
  @Query("SELECT * FROM completed_games WHERE game_id = :gameId LIMIT 1")
  suspend fun getByGameId(gameId: String): CompletedGameEntity?

  @Query("SELECT * FROM completed_games WHERE game_id = :gameId LIMIT 1")
  fun observeByGameId(gameId: String): Flow<CompletedGameEntity?>

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insertGame(entity: CompletedGameEntity): Long

  @Update suspend fun updateGame(entity: CompletedGameEntity)

  @Query("DELETE FROM completed_games WHERE id = :id") suspend fun deleteGameById(id: Long)

  @Query("DELETE FROM game_player_results WHERE game_row_id = :gameRowId")
  suspend fun deleteResultsForGame(gameRowId: Long)

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insertResults(entities: List<GamePlayerResultEntity>)

  @Query("SELECT COUNT(*) FROM completed_games WHERE matchup_id = :matchupId")
  suspend fun countGamesForMatchup(matchupId: Long): Int

  @Query("SELECT MAX(completed_at) FROM completed_games WHERE matchup_id = :matchupId")
  suspend fun maxCompletedAtForMatchup(matchupId: Long): String?

  @Query(
    """
    SELECT * FROM game_player_results
    WHERE game_row_id IN (:gameRowIds)
    ORDER BY game_row_id ASC, seat_index ASC
    """,
  )
  suspend fun getResultsForGames(gameRowIds: List<Long>): List<GamePlayerResultEntity>

  @Query(
    """
    SELECT * FROM completed_games
    WHERE (:matchupId IS NULL OR matchup_id = :matchupId)
      AND (
        :profileId IS NULL
        OR EXISTS (
          SELECT 1 FROM game_player_results gpr
          WHERE gpr.game_row_id = completed_games.id AND gpr.profile_id = :profileId
        )
      )
    ORDER BY completed_at DESC, id DESC
    LIMIT :limit
    """,
  )
  fun observeRecentGames(
    matchupId: Long?,
    profileId: Long?,
    limit: Int,
  ): Flow<List<CompletedGameEntity>>

  @Query(
    """
    SELECT
      g.id AS game_row_id,
      g.matchup_id AS matchup_id,
      r.seat_index AS seat_index,
      r.profile_id AS profile_id,
      r.grand_total AS grand_total,
      r.upper_bonus AS upper_bonus,
      r.yahtzee AS yahtzee,
      r.outcome AS outcome,
      g.completed_at AS completed_at
    FROM game_player_results r
    INNER JOIN completed_games g ON g.id = r.game_row_id
    WHERE r.profile_id = :profileId
    ORDER BY g.completed_at DESC, g.id DESC
    """,
  )
  fun observeBestSeatRowsForProfile(profileId: Long): Flow<List<BestSeatProjectionRow>>

  @Query(
    """
    SELECT
      g.id AS game_row_id,
      g.matchup_id AS matchup_id,
      r.seat_index AS seat_index,
      r.profile_id AS profile_id,
      r.grand_total AS grand_total,
      r.upper_bonus AS upper_bonus,
      r.yahtzee AS yahtzee,
      r.outcome AS outcome,
      g.completed_at AS completed_at
    FROM game_player_results r
    INNER JOIN completed_games g ON g.id = r.game_row_id
    WHERE g.matchup_id = :matchupId AND r.profile_id IS NOT NULL
    ORDER BY g.completed_at DESC, g.id DESC
    """,
  )
  fun observeBestSeatRowsForMatchup(matchupId: Long): Flow<List<BestSeatProjectionRow>>

  @Query(
    """
    SELECT
      g.id AS game_row_id,
      g.matchup_id AS matchup_id,
      r.seat_index AS seat_index,
      r.profile_id AS profile_id,
      r.grand_total AS grand_total,
      r.upper_bonus AS upper_bonus,
      r.yahtzee AS yahtzee,
      r.outcome AS outcome,
      g.completed_at AS completed_at
    FROM game_player_results r
    INNER JOIN completed_games g ON g.id = r.game_row_id
    WHERE g.matchup_id IN (:matchupIds) AND r.profile_id IS NOT NULL
    ORDER BY g.completed_at DESC, g.id DESC
    """,
  )
  suspend fun getBestSeatRowsForMatchups(matchupIds: List<Long>): List<BestSeatProjectionRow>

  @Query(
    """
    SELECT COUNT(*) FROM game_player_results r
    INNER JOIN completed_games g ON g.id = r.game_row_id
    WHERE g.matchup_id IN (:matchupIds)
    """,
  )
  fun observeGamePlayerResultCountForMatchups(matchupIds: List<Long>): Flow<Int>
}
