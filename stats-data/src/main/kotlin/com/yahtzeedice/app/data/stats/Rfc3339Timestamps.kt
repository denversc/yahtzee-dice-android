package com.yahtzeedice.app.data.stats

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.time.temporal.ChronoField

/**
 * Shared fixed-width UTC RFC 3339 timestamp helper (`yyyy-MM-dd'T'HH:mm:ss.SSSX`).
 *
 * Always emits exactly 3 fractional digits followed by `Z` so lexicographical SQLite ordering
 * matches chronological order even on whole seconds (unlike [Instant.toString], which omits
 * `.000`).
 */
object Rfc3339Timestamps {
  private val FORMATTER: DateTimeFormatter =
    DateTimeFormatterBuilder()
      .appendPattern("uuuu-MM-dd'T'HH:mm:ss")
      .appendFraction(ChronoField.MILLI_OF_SECOND, 3, 3, true)
      .appendLiteral('Z')
      .toFormatter()
      .withResolverStyle(ResolverStyle.STRICT)
      .withZone(ZoneOffset.UTC)

  fun format(instant: Instant): String = FORMATTER.format(instant)

  fun now(): String = format(Instant.now())

  fun parse(value: String): Instant = Instant.from(FORMATTER.parse(value))
}
