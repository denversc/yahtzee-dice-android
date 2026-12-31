package com.yahtzeedice.app.data.stats

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeSorted
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import java.time.format.DateTimeParseException
import org.junit.Test

class Rfc3339TimestampsAndKeysTest {

  @Test
  fun formatAlwaysIncludesThreeFractionalDigitsAndSortsWholeSecondsCorrectly() {
    val wholeSecond = Instant.parse("2026-12-31T19:42:48Z")
    val millis123 = Instant.parse("2026-12-31T19:42:48.123Z")
    val millis001 = Instant.parse("2026-12-31T19:42:48.001Z")
    val nextSecond = Instant.parse("2026-12-31T19:42:49Z")

    val formattedWhole = Rfc3339Timestamps.format(wholeSecond)
    val formatted001 = Rfc3339Timestamps.format(millis001)
    val formatted123 = Rfc3339Timestamps.format(millis123)
    val formattedNext = Rfc3339Timestamps.format(nextSecond)

    formattedWhole shouldBe "2026-12-31T19:42:48.000Z"
    formatted001 shouldBe "2026-12-31T19:42:48.001Z"
    formatted123 shouldBe "2026-12-31T19:42:48.123Z"
    formattedNext shouldBe "2026-12-31T19:42:49.000Z"

    // Instant.toString() breaks lexicographical sort ('.' < 'Z'); fixed-width does not.
    listOf(formattedWhole, formatted001, formatted123, formattedNext).shouldBeSorted()
    Rfc3339Timestamps.parse(formattedWhole) shouldBe wholeSecond
    Rfc3339Timestamps.parse(formatted123) shouldBe millis123
  }

  @Test
  fun parseRejectsInvalidCalendarDatesStrictly() {
    shouldThrow<DateTimeParseException> { Rfc3339Timestamps.parse("2026-02-31T12:00:00.000Z") }
  }

  @Test
  fun rosterKeyOrNullProducesCanonicalUnorderedMultisetOrNullForGuestsAndEmpty() {
    MatchupKeys.rosterKeyOrNull(emptyList()).shouldBeNull()
    MatchupKeys.rosterKeyOrNull(listOf(null)).shouldBeNull()
    MatchupKeys.rosterKeyOrNull(listOf(1L, null, 2L)).shouldBeNull()

    MatchupKeys.rosterKeyOrNull(listOf(4L, 2L)) shouldBe "2|4"
    MatchupKeys.rosterKeyOrNull(listOf(2L, 4L)) shouldBe "2|4"
    MatchupKeys.rosterKeyOrNull(listOf(4L, 2L, 4L)) shouldBe "2|4|4"
    MatchupKeys.rosterKeyOrNull(listOf(1L, 1L)) shouldBe "1|1"
    MatchupKeys.rosterKeyOrNull(listOf(12L, 2L, 1L)) shouldBe "1|2|12"
  }
}
