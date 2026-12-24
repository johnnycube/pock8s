import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The Kubernetes gateway: with its write channel (data-kube-writes), the only module that knows kube-kmp. It implements
// the cluster ports of the domain (sessions, discovery, live tables, objects, events, YAML, schemas, access reviews), the
// kubeconfig reader and the connection probe, and wires the write channel's write, exec and port-forward ports into
// every session; it sends no write itself. Logic lives in commonMain; jvmMain holds what needs JSSE (client
// certificates). The JVM target also serves Android: kube-kmp ships one JVM artifact for both, with OkHttp and CIO
// engines.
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
        // kube-kmp and the write channel on the JVM compilation, the only one that runs (it compiles commonMain too, the
        // module having one target). kube-kmp-client depends on the writes artifact as `implementation`, which keeps it
        // off this module's JVM classpath, but a shared metadata compilation sees a dependency's commonMain
        // `implementation` too, so declared on commonMain the writes artifact would reach this module's metadata/main,
        // which checkCompileClasspaths refuses (M4-5, step A3).
        jvmMain.dependencies {
            implementation(project(":data-kube-writes"))
            implementation(libs.kube.kmp.core)
            implementation(libs.kube.kmp.transport)
            implementation(libs.kube.kmp.client)
            implementation(libs.kube.kmp.config)
            implementation(libs.kube.kmp.yaml)
            implementation(libs.kube.kmp.auth)
            implementation(libs.kube.kmp.auth.ktor)
            implementation(libs.kube.kmp.crypto)
        }
        commonTest.dependencies {
            implementation(project(":domain-testing"))
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.turbine)
            implementation(libs.kube.kmp.testing)
            implementation(libs.ktor.client.mock)
        }
        jvmTest.dependencies {
            // GatewayTlsTest looks into the engine's connection pool; kube-kmp brings the engine at run time only.
            implementation(libs.ktor.client.okhttp)
            implementation(libs.okhttp.mockwebserver)
            implementation(libs.okhttp.tls)
        }
    }
}

tasks.withType<Test>().configureEach {
    // Live tests against a throwaway cluster run only when POCK8S_IT_KUBECONFIG names its kubeconfig (see LiveClusterTest);
    // POCK8S_IT_WEBHOOK_HOST is the address the cluster reaches this computer on (LiveManifestTest's webhook). The live
    // environment is the task's input, so a run with it never counts as the same as one without. A cluster's state is
    // not an input Gradle can see, so a live run is never up to date and never taken from the build cache either.
    val live = listOf("POCK8S_IT_KUBECONFIG", "POCK8S_IT_NAMESPACE_PREFIX", "POCK8S_IT_WEBHOOK_HOST")
        .associateWith { System.getenv(it) ?: "" }
    for ((name, value) in live) {
        environment(name, value)
        inputs.property(name, value)
    }
    if (live.getValue("POCK8S_IT_KUBECONFIG").isNotBlank()) {
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
    }
}
