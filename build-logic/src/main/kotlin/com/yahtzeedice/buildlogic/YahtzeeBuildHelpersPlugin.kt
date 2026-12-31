package com.yahtzeedice.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project

/** Exposes shared `com.yahtzeedice.buildlogic` helper classes and functions to a build script. */
class YahtzeeBuildHelpersPlugin : Plugin<Project> {
  override fun apply(target: Project) = Unit
}
