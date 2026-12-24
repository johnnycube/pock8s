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
        // The first repository that has a file wins, and --write-verification-metadata trusts what it gives. Our own library is on
        // Maven Central alone, so no other repository is asked for it: only the one inside exclusiveContent, which has nothing else.
        exclusiveContent {
            forRepository { mavenCentral { name = "KubeKmpOnMavenCentral" } }
            filter { includeGroup("io.github.johnnycube") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "pock8s"

// The Kubernetes client library lives in its own repository. The app takes it from Maven Central, at the version in
// gradle/libs.versions.toml. To work on both at once, name a checkout of the library: ./gradlew -Pkubekmp.local=../kube-kmp
// --dependency-verification lenient builds it from there, and Gradle replaces io.github.johnnycube:kube-kmp-* with its projects;
// lenient, as the library's own build needs files without a sum here. Never in CI, where the release
// APK is built, and never with releaseApk, the one task that signs: both refuse it here, before anything is built.
providers.gradleProperty("kubekmp.local").orNull?.let { checkout ->
    val ci = providers.environmentVariable("CI").orNull.let { it != null && it != "false" }
    if (ci || gradle.startParameter.taskNames.any { it.substringAfterLast(':') == "releaseApk" }) {
        throw GradleException("CI and releases take kube-kmp from Maven Central: build without -Pkubekmp.local. See CONTRIBUTING.md.")
    }
    logger.lifecycle("kube-kmp is built from the checkout $checkout, not taken from Maven Central (-Pkubekmp.local).")
    includeBuild(checkout)
}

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
