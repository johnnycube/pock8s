import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The decoders of the observability APIs: metrics-server's NodeMetrics and PodMetrics and the condition of its
// APIService, and Prometheus's query answers. They read hostile bytes and nothing else: no cluster, no network,
// no file. The gateway (data-kube) reads the answers within their body limits and the domain hands them here. JVM only
// for now, which Android uses.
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
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(project(":domain-testing"))
            implementation(kotlin("test"))
        }
    }
}

// ObservabilityArchitectureTest reads the main sources as text: a change in them alone must run it again.
tasks.withType<Test>().configureEach {
    inputs.dir("src/commonMain").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("commonMainSources")
}
