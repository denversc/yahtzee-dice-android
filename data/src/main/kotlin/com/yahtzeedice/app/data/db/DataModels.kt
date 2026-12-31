package com.yahtzeedice.app.data.db

import com.yahtzeedice.app.engine.BotIntelligence
import com.yahtzeedice.app.engine.YahtzeeCategory
import com.yahtzeedice.app.engine.YahtzeeRules

enum class PlayerKind {
  HUMAN,
  BOT,
}

enum class GameOutcome {
  WIN,
  LOSS,
  TIE,
  SOLO,
}

sealed interface DeleteProfileResult {
  data object Deleted : DeleteProfileResult

  data object Archived : DeleteProfileResult

  data object RejectedBuiltInBot : DeleteProfileResult

  data object NotFound : DeleteProfileResult
}

object MatchupKeys {
  /**
   * Returns a canonical unordered multiset key when every player has a profile ID, or `null` if any
   * player is an ad-hoc guest.
   */
  fun rosterKeyOrNull(profileIds: List<Long?>): String? {
    if (profileIds.isEmpty() || profileIds.any { it == null }) return null
    return profileIds.filterNotNull().sorted().joinToString(separator = "|")
  }
}

data class PlayerProfileRecord(
  val id: Long,
  val displayName: String,
  val playerKind: PlayerKind,
  val botIntelligence: BotIntelligence?,
  val colorIndex: Int?,
  val isArchived: Boolean,
  val createdAt: String,
)

data class CompletedGamePlayerRecord(
  val seatIndex: Int,
  val profileId: Long?,
  val displayNameSnapshot: String,
  val playerKind: PlayerKind,
  val botIntelligence: BotIntelligence?,
  val botProfileToken: String? = null,
  val colorIndex: Int,
  val scores: Map<YahtzeeCategory, Int>,
  val outcome: GameOutcome? = null,
) {
  val upperSubtotal: Int
    get() = YahtzeeCategory.upperCategories.sumOf { scores[it] ?: 0 }

  val upperBonus: Int
    get() =
      if (upperSubtotal >= YahtzeeRules.UPPER_BONUS_THRESHOLD) {
        YahtzeeRules.UPPER_BONUS_POINTS
      } else {
        0
      }

  val lowerSubtotal: Int
    get() = YahtzeeCategory.lowerCategories.sumOf { scores[it] ?: 0 }

  val grandTotal: Int
    get() = upperSubtotal + upperBonus + lowerSubtotal
}

data class CompletedGameRecord(
  val gameId: String,
  val orderRandomized: Boolean,
  val completedAt: String,
  val players: List<CompletedGamePlayerRecord>,
  val matchupId: Long? = null,
  val hasGuestPlayer: Boolean = players.any { it.profileId == null },
  val winningScore: Int? = null,
  val winnerCount: Int? = null,
)
