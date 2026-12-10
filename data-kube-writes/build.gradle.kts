import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

// The write channel of the gateway (M4-5): the only module that sends a write, opens an exec or forwards a port. It
// implements the domain's write, exec and port-forward ports for each session of data-kube, which wires them, and checks
// every ticket against the app's one guard, and lets kube-kmp ask its check (TicketCheck) right before each attempt
// leaves. It is the only module that declares the library's writes artifact and enables its marker
// (checkModuleDependencies, checkCompileClasspaths); without the artifact no source of another module can name a writer.
// JVM only, like data-kube: the fence does not hold on Kotlin/Native, and Android consumes the JVM artifact.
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

    // The library's write marker, here and nowhere else: no source names it (WriteGateArchitectureTest).
    compilerOptions { optIn.add("io.github.johnnycube.kubekmp.writes.KubeWriteApi") }

    // The module's public API, recorded in api/ and checked by `check` (Kotlin's ABI validation; after a deliberate change
    // run `./gradlew :data-kube-writes:updateKotlinAbi` and commit the dump). WriterBytecodeTest reads the dump: no public
    // declaration may name a type of kube-kmp's writes artifact (M4-5, design 6.1 and 6.2).
    @OptIn(ExperimentalAbiValidation::class)
    abiValidation {}

    sourceSets {
        commonMain.dependencies {
            implementation(project(":domain"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kube.kmp.core)
            // The PEM parser and SHA-256 kube-kmp describes a write's trust with, for the confirmed side (TicketCheck).
            implementation(libs.kube.kmp.crypto)
            implementation(libs.kube.kmp.client)
            implementation(libs.kube.kmp.stream)
            implementation(libs.kube.kmp.writes)
        }
        commonTest.dependencies {
            implementation(project(":domain-testing"))
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.kube.kmp.testing)
        }
    }
}
