import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.metro)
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
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
            api(libs.metro.runtime)
        }
        commonTest.dependencies {
            implementation(project(":domain-testing"))
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
        }
    }
}

// WriteGateArchitectureTest reads the Kotlin, Java and build files of the whole repository, not only this module's. They are
// inputs of the test, so a change anywhere (a new file in another module, an edited build file) reruns it instead of
// reusing a cached pass (the same reason as the goldens in the root build file).
tasks.named<Test>("jvmTest") {
    inputs.files(
        rootProject.fileTree(rootDir) {
            include("**/*.kt", "**/*.java", "**/*.kts", "**/*.gradle", "**/*.properties")
            exclude("**/build/**", "**/.gradle/**", "**/.kotlin/**", ".notes/**", ".git/**", "site/**")
        },
    ).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("repositorySources")
}
