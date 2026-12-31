import com.diffplug.spotless.kotlin.KtfmtStep.TrailingCommaManagementStrategy

plugins {
  base
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.kotlin.compose) apply false
  alias(libs.plugins.kotlin.jvm) apply false
  alias(libs.plugins.kotlin.serialization) apply false
  alias(libs.plugins.ksp) apply false
  alias(libs.plugins.androidx.room) apply false
  alias(libs.plugins.spotless)
}

spotless {
  val ktfmtVersion = libs.versions.ktfmt.get()
  kotlin {
    target("**/*.kt")
    targetExclude("**/build/**", "worktrees/**", ".gradle/**")
    ktfmt(ktfmtVersion).googleStyle().configure {
      it.setTrailingCommaManagementStrategy(TrailingCommaManagementStrategy.COMPLETE)
    }
  }
  kotlinGradle {
    target("**/*.kts")
    targetExclude("**/build/**", "worktrees/**", ".gradle/**")
    ktfmt(ktfmtVersion).googleStyle().configure {
      it.setTrailingCommaManagementStrategy(TrailingCommaManagementStrategy.COMPLETE)
    }
  }
}
