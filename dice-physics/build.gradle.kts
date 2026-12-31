import com.yahtzeedice.buildlogic.configureYahtzeeJvmToolchain

plugins {
  alias(libs.plugins.kotlin.jvm)
  id("yahtzee.build-helpers")
}

configureYahtzeeJvmToolchain()

dependencies {
  testImplementation(libs.junit)
  testImplementation(libs.kotest.assertions.core)
}
