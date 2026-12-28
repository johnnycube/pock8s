import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The demo cluster: a made-up cluster that answers from memory, for people without a cluster at hand and for whoever reviews the
// app. Common code on the domain alone: build-logic refuses any other module and any library but coroutines, and DemoSourcesTest
// any other main source set and any import that could reach a socket or a file.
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
        }
        jvmTest.dependencies {
            implementation(project(":domain-testing"))
            // The demo's row is stored in the app's own database, whose checks decide whether it is a valid cluster.
            implementation(project(":data-db"))
            // What the app reads the demo's Helm releases, usage and cert-manager objects with, and the pack itself with its YAML reader.
            implementation(project(":data-helm"))
            implementation(project(":data-kube"))
            implementation(project(":data-observability"))
            implementation(project(":descriptors"))
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

tasks.withType<Test>().configureEach {
    // DemoSourcesTest reads the main sources as text: a change in them alone must run it again.
    inputs.dir("src/commonMain").withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("commonMainSources")
    // Every test class in a process of its own: DemoOpensNoSocketTest takes the process's sockets away, which no process gives back.
    forkEvery = 1
}
