package com.yahtzeedice.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.getByType

class YahtzeeKotlinJvmPlugin : Plugin<Project> {
  override fun apply(target: Project) {
    with(target) {
      pluginManager.apply("org.jetbrains.kotlin.jvm")
      configureYahtzeeJvmToolchain()

      val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
      dependencies {
        add("testImplementation", libs.findLibrary("junit").get())
        add("testImplementation", libs.findLibrary("kotest-assertions-core").get())
      }
    }
  }
}
