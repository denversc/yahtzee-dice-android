package com.yahtzeedice.app.data.db

import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.yahtzeedice.app.engine.BotIntelligence
import kotlinx.coroutines.Dispatchers

@Database(
  entities =
    [
      PlayerProfileEntity::class,
      MatchupEntity::class,
      MatchupPlayerEntity::class,
      CompletedGameEntity::class,
      GamePlayerResultEntity::class,
    ],
  version = 1,
  exportSchema = true,
)
abstract class YahtzeeDatabase : RoomDatabase() {
  abstract fun playerProfileDao(): PlayerProfileDao

  abstract fun matchupDao(): MatchupDao

  abstract fun completedGameDao(): CompletedGameDao

  companion object {
    const val DEFAULT_DB_NAME = "yahtzee.db"

    fun build(
      dbPath: String,
      nowProvider: () -> String = Rfc3339Timestamps::now,
    ): YahtzeeDatabase =
      configureAndBuild(Room.databaseBuilder<YahtzeeDatabase>(name = dbPath), nowProvider)

    fun buildInMemory(
      nowProvider: () -> String = Rfc3339Timestamps::now,
    ): YahtzeeDatabase =
      configureAndBuild(Room.inMemoryDatabaseBuilder<YahtzeeDatabase>(), nowProvider)

    /**
     * Applies the shared driver, coroutine context, and bot-seeding callback to a platform-created
     * [RoomDatabase.Builder] (e.g. Android's `Room.databaseBuilder(context, ...)` in `:app`).
     */
    fun configureAndBuild(
      builder: Builder<YahtzeeDatabase>,
      nowProvider: () -> String = Rfc3339Timestamps::now,
    ): YahtzeeDatabase =
      builder
        .setDriver(foreignKeysDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addCallback(seedBotsCallback(nowProvider))
        .build()

    private fun foreignKeysDriver(delegate: SQLiteDriver = BundledSQLiteDriver()): SQLiteDriver =
      object : SQLiteDriver {
        override fun open(fileName: String): SQLiteConnection =
          delegate.open(fileName).also { connection ->
            connection.execSQL("PRAGMA foreign_keys = ON")
          }
      }

    fun seedBotsCallback(
      nowProvider: () -> String = Rfc3339Timestamps::now,
    ): Callback =
      object : Callback() {
        override fun onCreate(connection: SQLiteConnection) {
          seedBuiltInBots(connection, nowProvider())
        }

        override fun onOpen(connection: SQLiteConnection) {
          if (isReadOnlyConnection(connection)) return
          try {
            seedBuiltInBots(connection, nowProvider())
          } catch (e: SQLiteException) {
            if (!isReadOnlyError(e)) throw e
          }
        }
      }

    private fun isReadOnlyError(error: SQLiteException): Boolean {
      val message = error.message ?: return false
      return message.contains("READONLY", ignoreCase = true) ||
        message.contains("error code 8", ignoreCase = true)
    }

    private fun isReadOnlyConnection(connection: SQLiteConnection): Boolean =
      connection.prepare("PRAGMA query_only").use { statement ->
        statement.step() && statement.getLong(0) != 0L
      }

    private fun seedBuiltInBots(connection: SQLiteConnection, createdAt: String) {
      connection
        .prepare(
          """
          INSERT OR IGNORE INTO player_profiles (
            display_name,
            player_kind,
            bot_intelligence,
            color_index,
            is_archived,
            created_at
          ) VALUES (?, ?, ?, NULL, 0, ?)
          """,
        )
        .use { statement ->
          for (tier in BotIntelligence.entries) {
            statement.reset()
            statement.bindText(1, "${tier.displayName} Bot")
            statement.bindText(2, PlayerKind.BOT.name)
            statement.bindText(3, tier.name)
            statement.bindText(4, createdAt)
            statement.step()
          }
        }
    }
  }
}
