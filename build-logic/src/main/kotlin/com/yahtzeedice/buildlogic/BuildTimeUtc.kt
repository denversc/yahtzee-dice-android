package com.yahtzeedice.buildlogic

import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.gradle.api.GradleException
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.kotlin.dsl.of

abstract class CurrentInstantValueSource : ValueSource<Instant, ValueSourceParameters.None> {
  override fun obtain(): Instant = Instant.now()
}

private val BUILD_TIME_FORMATTER: DateTimeFormatter =
  DateTimeFormatter.ofPattern("MMM d, yyyy HH:mm 'UTC'", Locale.US).withZone(ZoneOffset.UTC)

fun resolveBuildTimeUtc(providers: ProviderFactory): String {
  val buildTimeSourceRaw = providers.gradleProperty("yahtzeeDiceBuildTime").orElse("0").get().trim()
  val buildTimeInstant: Instant =
    when {
      buildTimeSourceRaw.isEmpty() ->
        throw GradleException(
          "yahtzeeDiceBuildTime must not be blank; expected 'now', epoch millis, or ISO-8601 instant",
        )
      buildTimeSourceRaw == "now" -> providers.of(CurrentInstantValueSource::class) {}.get()
      else ->
        try {
          buildTimeSourceRaw.toLongOrNull()?.let(Instant::ofEpochMilli)
            ?: Instant.parse(buildTimeSourceRaw)
        } catch (e: DateTimeException) {
          throw GradleException(
            "Invalid yahtzeeDiceBuildTime '$buildTimeSourceRaw'; expected 'now', " +
              "a 64-bit signed epoch millisecond integer, or an ISO-8601 instant (e.g. 2026-12-27T06:20:06Z)",
            e,
          )
        }
    }
  return BUILD_TIME_FORMATTER.format(buildTimeInstant)
}
