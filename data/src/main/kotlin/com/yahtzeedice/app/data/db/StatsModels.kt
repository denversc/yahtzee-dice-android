package com.yahtzeedice.app.data.db

data class PlayerStatsSummary(
  val profileId: Long,
  val displayName: String,
  val gamesPlayed: Int,
  val wins: Int,
  val losses: Int,
  val ties: Int,
  val averageScore: Double,
  val medianScore: Double,
  val highScore: Int,
  val lowScore: Int,
  val upperBonusCount: Int,
  val yahtzeeCount: Int,
  val currentStreak: Int,
  val recentOutcomes: List<GameOutcome>,
) {
  /** Number of non-solo games contributing to W-L-T, winPercentage, currentStreak, and recents. */
  val multiplayerGamesPlayed: Int
    get() = wins + losses + ties

  /** Percentage of multiplayer games won (`wins / multiplayerGamesPlayed * 100`). */
  val winPercentage: Double
    get() =
      if (multiplayerGamesPlayed == 0) 0.0 else (wins.toDouble() / multiplayerGamesPlayed) * 100.0

  val upperBonusRate: Double
    get() = if (gamesPlayed == 0) 0.0 else (upperBonusCount.toDouble() / gamesPlayed) * 100.0
}

data class MatchupSummary(
  val matchupId: Long,
  val rosterKey: String,
  val customName: String?,
  val isPinned: Boolean,
  val players: List<PlayerProfileRecord>,
  val gamesPlayed: Int,
  val lastPlayedAt: String,
  val playerStats: List<PlayerStatsSummary>,
)
