import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The write channel of the gateway (M4-5): the only module that sends a write, opens an exec or forwards a port. It
// implements the domain's write, exec and port-forward ports for each session of data-kube, which wires them, and checks
// every ticket against the app's one guard and the server the user confirmed before the request goes out. Step A2 built
// it on the library's read artifacts; step A3 moves it to the library's writes artifact, which only this module may
// declare (checkModuleDependencies, checkCompileClasspaths). JVM only, like data-kube: the fence does not hold on
// Kotlin/Native, and Android consumes the JVM artifact.
//
// Metro builds the channel in the app's graph (spec, "The write channel"): its constructor is private, so a second
// channel needs Metro's generated factory, which the domain's suppression rule keeps out of reach.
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

    sourceSets {
        commonMain.dependencies {
            implementation(project(":domain"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kube.kmp.core)
            implementation(libs.kube.kmp.client)
            implementation(libs.kube.kmp.stream)
        }
        commonTest.dependencies {
            implementation(project(":domain-testing"))
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.kube.kmp.testing)
        }
    }
}
