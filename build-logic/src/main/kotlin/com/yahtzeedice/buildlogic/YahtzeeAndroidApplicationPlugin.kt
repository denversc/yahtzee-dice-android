package com.yahtzeedice.buildlogic

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.of
import org.gradle.kotlin.dsl.register

abstract class CurrentInstantValueSource : ValueSource<Instant, ValueSourceParameters.None> {
  override fun obtain(): Instant = Instant.now()
}

class YahtzeeAndroidApplicationPlugin : Plugin<Project> {
  override fun apply(target: Project) {
    with(target) {
      pluginManager.apply("com.android.application")
      configureYahtzeeJvmToolchain()

      val formattedBuildTimeUtc = resolveFormattedBuildTimeUtc()
      extensions.configure<ApplicationExtension> {
        defaultConfig {
          buildConfigField("String", "BUILD_TIME_UTC", "\"$formattedBuildTimeUtc\"")
        }
      }

      val exportReleaseMetadata =
        tasks.register<ExportReleaseMetadataTask>("exportReleaseMetadata") {
          group = "help"
          description = "Exports release versionName and versionCode for CI."
          outputs.upToDateWhen { false }
        }

      extensions.configure<ApplicationAndroidComponentsExtension> {
        finalizeDsl { extension ->
          val versionName = extension.defaultConfig.versionName
          val versionCode = extension.defaultConfig.versionCode
          exportReleaseMetadata.configure {
            appVersionName.set(
              requireNotNull(versionName) { "android.defaultConfig.versionName must be set" },
            )
            appVersionCode.set(
              requireNotNull(versionCode) { "android.defaultConfig.versionCode must be set" },
            )
          }
        }
      }
    }
  }

  private fun Project.resolveFormattedBuildTimeUtc(): String {
    val buildTimeSourceRaw =
      providers.gradleProperty("yahtzeeDiceBuildTime").orElse("0").get().trim()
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

  private companion object {
    val BUILD_TIME_FORMATTER: DateTimeFormatter =
      DateTimeFormatter.ofPattern("MMM d, yyyy HH:mm 'UTC'", Locale.US).withZone(ZoneOffset.UTC)
  }
}
