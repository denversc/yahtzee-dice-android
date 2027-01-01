import com.yahtzeedice.buildlogic.configureYahtzeeJvmToolchain

plugins {
  alias(libs.plugins.kotlin.jvm)
  alias(libs.plugins.kotlin.serialization)
  id("yahtzee.build-helpers")
}

configureYahtzeeJvmToolchain()

dependencies {
  implementation(project(":engine"))
  implementation(project(":bot"))
  implementation(libs.kotlinx.serialization.json)
  testImplementation(libs.junit)
  testImplementation(libs.kotest.assertions.core)
}

tasks.test { maxHeapSize = "4g" }

fun splitCliArgs(propertyName: String, defaultArgs: List<String>): List<String> =
  providers
    .gradleProperty(propertyName)
    .orNull
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?.split(Regex("\\s+")) ?: defaultArgs

tasks.register<JavaExec>("trainExpert") {
  group = "ml"
  description = "Trains Expert bot weights and exports .ymodel artifacts."
  mainClass.set("com.yahtzeedice.trainer.MainKt")
  classpath = sourceSets.main.get().runtimeClasspath
  workingDir = rootProject.projectDir
  maxHeapSize = "16g"
  args = splitCliArgs("trainArgs", listOf("train"))
}

tasks.register<JavaExec>("evalExpert") {
  group = "verification"
  description = "Evaluates trained Expert bot models against benchmark suites."
  mainClass.set("com.yahtzeedice.trainer.MainKt")
  classpath = sourceSets.main.get().runtimeClasspath
  workingDir = rootProject.projectDir
  maxHeapSize = "8g"
  args = splitCliArgs("evalArgs", listOf("eval"))
}
