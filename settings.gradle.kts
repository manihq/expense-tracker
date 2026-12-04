pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven("https://jitpack.io") { content { includeGroup("com.github.manihq.performance-guard") } }
    }
    resolutionStrategy {
        eachPlugin {
            // JitPack serves the Gradle plugin as a regular artifact, so map the plugin ID to it.
            if (requested.id.id == "io.github.manihq.performance-guard") {
                useModule("com.github.manihq.performance-guard:performance-guard-gradle-plugin:${requested.version}")
            }
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Performance Guard runtime, KSP processor and compiler plugin (only with -PperformanceGuard=true).
        maven("https://jitpack.io") { content { includeGroup("com.github.manihq.performance-guard") } }
    }
}

rootProject.name = "expense-agent"
include(":app")
