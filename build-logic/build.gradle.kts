import org.gradle.api.provider.Provider
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JvmVendorSpec
import org.gradle.plugin.use.PluginDependency

plugins {
  `kotlin-dsl`
}

kotlin {
  jvmToolchain {
    languageVersion.set(JavaLanguageVersion.of(25))
    vendor.set(JvmVendorSpec.ADOPTIUM)
  }
}

dependencies {
  implementation(libs.plugins.kotlin.jvm.toDependency())
}

gradlePlugin {
  plugins {
    register("yahtzeeBuildHelpers") {
      id = "yahtzee.build-helpers"
      implementationClass = "com.yahtzeedice.buildlogic.YahtzeeBuildHelpersPlugin"
    }
    register("yahtzeeKotlinJvm") {
      id = "yahtzee.kotlin.jvm"
      implementationClass = "com.yahtzeedice.buildlogic.YahtzeeKotlinJvmPlugin"
    }
  }
}

private fun Provider<PluginDependency>.toDependency(): Provider<String> = map {
  "${it.pluginId}:${it.pluginId}.gradle.plugin:${it.version}"
}
