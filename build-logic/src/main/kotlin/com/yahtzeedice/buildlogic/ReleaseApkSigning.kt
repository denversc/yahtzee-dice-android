package com.yahtzeedice.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory

val ProviderFactory.yahtzeeDiceReleaseApkSigningEnabled: Provider<Boolean>
  get() =
    gradleProperty("yahtzeeDiceReleaseApkSigningEnabled")
      .map { raw ->
        when (val trimmed = raw.trim()) {
          "true" -> true
          "false" -> false
          else ->
            throw GradleException(
              "Invalid yahtzeeDiceReleaseApkSigningEnabled '$trimmed'; expected 'true' or 'false'",
            )
        }
      }
      .orElse(true)
