import com.yahtzeedice.buildlogic.ExportReleaseMetadataTask
import com.yahtzeedice.buildlogic.configureYahtzeeJvmToolchain
import com.yahtzeedice.buildlogic.resolveBuildTimeUtc

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  id("yahtzee.build-helpers")
}

android {
  namespace = "com.yahtzeedice.app"
  compileSdk {
    version =
      release(37) {
        minorApiLevel = 1
      }
  }

  defaultConfig {
    applicationId = "com.yahtzeedice.app"
    minSdk = 37
    targetSdk = 37
    versionCode = 2_000_001
    versionName = "2.0.1-dev11"
    buildConfigField("String", "BUILD_TIME_UTC", "\"${resolveBuildTimeUtc(providers)}\"")
  }

  buildTypes {
    release {
      val releaseApkSigningEnabled =
        providers
          .gradleProperty("yahtzeeDiceReleaseApkSigningEnabled")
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
          .get()
      if (releaseApkSigningEnabled) {
        signingConfig = signingConfigs.getByName("debug")
      }
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro",
      )
    }
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  lint {
    warningsAsErrors = true
  }
}

configureYahtzeeJvmToolchain()

dependencies {
  implementation(project(":engine"))
  implementation(project(":bot"))
  implementation(project(":dice-physics"))

  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.serialization.json)

  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)

  testImplementation(libs.junit)
  testImplementation(libs.kotest.assertions.core)
  testImplementation(libs.kotlinx.coroutines.test)
}

tasks.register<ExportReleaseMetadataTask>("exportReleaseMetadata") {
  group = "help"
  description = "Exports release versionName and versionCode for CI."
  outputs.upToDateWhen { false }
  appVersionName.set(requireNotNull(android.defaultConfig.versionName))
  appVersionCode.set(requireNotNull(android.defaultConfig.versionCode))
}
