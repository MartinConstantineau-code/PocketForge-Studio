pluginManagement {
  plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
  }
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    mavenCentral()
    gradlePluginPortal()
  }
}

// CI and the documented local build path already run Gradle on Java 21, so resolving
// the optional toolchain-download plugin there adds a network failure mode without
// changing the selected toolchain. Keep automatic provisioning for older launch JVMs.
if (JavaVersion.current() < JavaVersion.VERSION_21) {
  apply(plugin = "org.gradle.toolchains.foojay-resolver-convention")
}

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
  }
}

rootProject.name = "ForgeLocal"

include(":app")
