import com.yahtzeedice.buildlogic.configureYahtzeeJvmToolchain

plugins {
  alias(libs.plugins.kotlin.jvm)
  alias(libs.plugins.ksp)
  alias(libs.plugins.androidx.room)
  id("yahtzee.build-helpers")
}

room {
  schemaDirectory("$projectDir/schemas")
}

configureYahtzeeJvmToolchain()

dependencies {
  implementation(project(":engine"))
  implementation(libs.androidx.room.runtime)
  ksp(libs.androidx.room.compiler)
  implementation(libs.androidx.sqlite.bundled)
  implementation(libs.kotlinx.coroutines.core)

  testImplementation(libs.junit)
  testImplementation(libs.kotest.assertions.core)
  testImplementation(libs.kotlinx.coroutines.test)
}
