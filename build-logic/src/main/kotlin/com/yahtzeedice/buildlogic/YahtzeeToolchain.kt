package com.yahtzeedice.buildlogic

import org.gradle.api.Project
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JvmVendorSpec
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.KotlinBaseExtension

internal fun Project.configureYahtzeeJvmToolchain() {
  extensions.configure<KotlinBaseExtension> {
    jvmToolchain {
      languageVersion.set(JavaLanguageVersion.of(25))
      vendor.set(JvmVendorSpec.ADOPTIUM)
    }
  }
}
