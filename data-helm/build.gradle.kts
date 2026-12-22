import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The decoder of Helm's stored releases (M7-5): base64, gzip and JSON, each within the domain's HelmLimits. It reads hostile
// bytes and nothing else: no cluster, no network, no file. The gateway (data-kube) reads the storage Secrets and the domain
// hands their value here. Logic lives in commonMain; jvmMain inflates the gzip with java.util.zip, which Android has too.
// JVM only for now, which Android uses; iOS gets its inflater after 1.0.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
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
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

// HelmArchitectureTest reads the main sources as text: a change in them alone must run it again.
tasks.withType<Test>().configureEach {
    inputs.dir("src/commonMain").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("commonMainSources")
    inputs.dir("src/jvmMain").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("jvmMainSources")
}
