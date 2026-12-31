package com.yahtzeedice.app.data.stats

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
  tableName = "player_profiles",
  indices =
    [
      Index(value = ["is_archived", "player_kind", "display_name"]),
      Index(value = ["bot_intelligence"], unique = true),
    ],
)
data class PlayerProfileEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  @ColumnInfo(name = "display_name") val displayName: String,
  @ColumnInfo(name = "player_kind") val playerKind: String,
  @ColumnInfo(name = "bot_intelligence") val botIntelligence: String?,
  @ColumnInfo(name = "color_index") val colorIndex: Int?,
  @ColumnInfo(name = "is_archived") val isArchived: Boolean,
  @ColumnInfo(name = "created_at") val createdAt: String,
)

@Entity(
  tableName = "matchups",
  indices =
    [
      Index(value = ["roster_key"], unique = true),
      Index(
        value = ["is_pinned", "last_played_at", "id"],
        orders = [Index.Order.DESC, Index.Order.DESC, Index.Order.DESC],
      ),
    ],
)
data class MatchupEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  @ColumnInfo(name = "roster_key") val rosterKey: String,
  @ColumnInfo(name = "custom_name") val customName: String?,
  @ColumnInfo(name = "is_pinned") val isPinned: Boolean,
  @ColumnInfo(name = "created_at") val createdAt: String,
  @ColumnInfo(name = "last_played_at") val lastPlayedAt: String,
)

@Entity(
  tableName = "matchup_players",
  primaryKeys = ["matchup_id", "profile_id"],
  foreignKeys =
    [
      ForeignKey(
        entity = MatchupEntity::class,
        parentColumns = ["id"],
        childColumns = ["matchup_id"],
        onDelete = ForeignKey.CASCADE,
      ),
      ForeignKey(
        entity = PlayerProfileEntity::class,
        parentColumns = ["id"],
        childColumns = ["profile_id"],
        onDelete = ForeignKey.NO_ACTION,
      ),
    ],
  indices = [Index(value = ["profile_id", "matchup_id"])],
)
data class MatchupPlayerEntity(
  @ColumnInfo(name = "matchup_id") val matchupId: Long,
  @ColumnInfo(name = "profile_id") val profileId: Long,
  @ColumnInfo(name = "seat_count") val seatCount: Int,
)

@Entity(
  tableName = "completed_games",
  foreignKeys =
    [
      ForeignKey(
        entity = MatchupEntity::class,
        parentColumns = ["id"],
        childColumns = ["matchup_id"],
        onDelete = ForeignKey.NO_ACTION,
      ),
    ],
  indices =
    [
      Index(value = ["game_id"], unique = true),
      Index(
        value = ["matchup_id", "completed_at", "id"],
        orders = [Index.Order.ASC, Index.Order.DESC, Index.Order.DESC],
      ),
      Index(
        value = ["completed_at", "id"],
        orders = [Index.Order.DESC, Index.Order.DESC],
      ),
    ],
)
data class CompletedGameEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  @ColumnInfo(name = "game_id") val gameId: String,
  @ColumnInfo(name = "matchup_id") val matchupId: Long?,
  @ColumnInfo(name = "has_guest_player") val hasGuestPlayer: Boolean,
  @ColumnInfo(name = "player_count") val playerCount: Int,
  @ColumnInfo(name = "order_randomized") val orderRandomized: Boolean,
  @ColumnInfo(name = "winning_score") val winningScore: Int,
  @ColumnInfo(name = "winner_count") val winnerCount: Int,
  @ColumnInfo(name = "completed_at") val completedAt: String,
)

@Entity(
  tableName = "game_player_results",
  primaryKeys = ["game_row_id", "seat_index"],
  foreignKeys =
    [
      ForeignKey(
        entity = CompletedGameEntity::class,
        parentColumns = ["id"],
        childColumns = ["game_row_id"],
        onDelete = ForeignKey.CASCADE,
      ),
      ForeignKey(
        entity = PlayerProfileEntity::class,
        parentColumns = ["id"],
        childColumns = ["profile_id"],
        onDelete = ForeignKey.NO_ACTION,
      ),
    ],
  indices = [Index(value = ["profile_id", "game_row_id"])],
)
data class GamePlayerResultEntity(
  @ColumnInfo(name = "game_row_id") val gameRowId: Long,
  @ColumnInfo(name = "seat_index") val seatIndex: Int,
  @ColumnInfo(name = "profile_id") val profileId: Long?,
  @ColumnInfo(name = "display_name_snapshot") val displayNameSnapshot: String,
  @ColumnInfo(name = "player_kind") val playerKind: String,
  @ColumnInfo(name = "bot_intelligence") val botIntelligence: String?,
  @ColumnInfo(name = "bot_profile_token") val botProfileToken: String?,
  @ColumnInfo(name = "color_index") val colorIndex: Int,
  @ColumnInfo(name = "outcome") val outcome: String,
  @ColumnInfo(name = "ones") val ones: Int,
  @ColumnInfo(name = "twos") val twos: Int,
  @ColumnInfo(name = "threes") val threes: Int,
  @ColumnInfo(name = "fours") val fours: Int,
  @ColumnInfo(name = "fives") val fives: Int,
  @ColumnInfo(name = "sixes") val sixes: Int,
  @ColumnInfo(name = "upper_subtotal") val upperSubtotal: Int,
  @ColumnInfo(name = "upper_bonus") val upperBonus: Int,
  @ColumnInfo(name = "lower_subtotal") val lowerSubtotal: Int,
  @ColumnInfo(name = "grand_total") val grandTotal: Int,
  @ColumnInfo(name = "three_of_a_kind") val threeOfAKind: Int,
  @ColumnInfo(name = "four_of_a_kind") val fourOfAKind: Int,
  @ColumnInfo(name = "full_house") val fullHouse: Int,
  @ColumnInfo(name = "small_straight") val smallStraight: Int,
  @ColumnInfo(name = "large_straight") val largeStraight: Int,
  @ColumnInfo(name = "yahtzee") val yahtzee: Int,
  @ColumnInfo(name = "chance") val chance: Int,
)
