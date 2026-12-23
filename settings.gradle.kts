pluginManagement {
    // Build checks of this repository: the module dependency rule and the release manifest check.
    includeBuild("build-logic")
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "pock8s"

// The client library lives in its own repository. During development it is built from
// the sibling checkout, so a change in the library is visible in the app at once.
// Gradle replaces io.github.johnnycube:kube-kmp-* with the included projects.
includeBuild("../kube-kmp")

include(
    ":domain",
    ":domain-testing",
    ":navigation",
    ":descriptors",
    ":terminal-core",
    ":data-db",
    ":data-vault",
    ":data-kube",
    ":data-kube-writes",
    ":data-helm",
    ":data-observability",
    ":ui-kit",
    ":ui-testing",
    ":feature-shell",
    ":feature-palette",
    ":feature-clusters",
    ":feature-resources",
    ":feature-detail",
    ":feature-events",
    ":feature-access",
    ":feature-logs",
    ":feature-terminal",
    ":feature-portforward",
    ":feature-settings",
    ":feature-helm",
    ":app-android",
)
