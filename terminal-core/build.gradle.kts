import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The terminal emulator core (backlog M0-6, docs/decisions/0004): bytes from a pod in, a screen of cells out, keys in,
// bytes to the pod out. Pure Kotlin with the standard library alone, so the hostile-input parser shares nothing with
// the app and runs on every target the app will have.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
