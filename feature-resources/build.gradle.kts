import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Screens and ViewModels of one feature. build-logic classifies the module as a feature by its name: production code
// may use domain, ui-kit and navigation only; tests may add domain-testing.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.roborazzi)
}

kotlin {
    android {
        namespace = "io.github.johnnycube.pock8s.feature.resources"
        compileSdk {
            version = release(libs.versions.android.compile.sdk.major.get().toInt()) {
                minorApiLevel = libs.versions.android.compile.sdk.minor.get().toInt()
            }
        }
        buildToolsVersion = libs.versions.android.build.tools.get()
        minSdk = libs.versions.android.min.sdk.get().toInt()
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
        // Compose resources (strings) are packaged as Android assets.
        androidResources {
            enable = true
        }
    }
    // The desktop JVM target runs the ViewModel, Compose UI and Roborazzi screenshot tests (decision 0001).
    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":domain"))
            implementation(project(":navigation"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.compose.components.resources)
            implementation(libs.lifecycle.viewmodel)
            implementation(libs.lifecycle.viewmodel.compose)
            implementation(libs.lifecycle.viewmodel.savedstate)
            implementation(libs.lifecycle.runtime.compose)
        }
        commonTest.dependencies {
            implementation(project(":domain-testing"))
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        getByName("desktopTest").dependencies {
            // Skia natives for every desktop OS, so the tests run the same on any developer machine and in CI.
            implementation(libs.skiko.awt.runtime.all)
            // Dispatchers.Main for ViewModels in end-to-end screen tests, as a desktop app has it.
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.compose.ui.test)
            implementation(libs.compose.ui.test.junit4)
            implementation(libs.roborazzi.compose.desktop)
            implementation(libs.junit4)
        }
    }
}

tasks.withType<Test>().configureEach {
    // Skiko loads its native library; this keeps the JDK from warning about it on every run.
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

compose.resources {
    packageOfResClass = "io.github.johnnycube.pock8s.feature.resources.generated"
}

// Baseline images live next to the tests so a review shows every changed screen. Record with
// ./gradlew :feature-resourcesecordRoborazziDesktop, compare with verifyRoborazziDesktop.
roborazzi {
    outputDir.set(layout.projectDirectory.dir("src/desktopTest/screenshots"))
}
