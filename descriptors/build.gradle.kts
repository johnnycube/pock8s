import org.jetbrains.kotlin.gradle.dsl.JvmTarget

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
        commonMain.dependencies {
            api(project(":domain"))
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

// The built-in packs as string constants in common code (0.5 design, section 2). The file is committed; after changing a
// pack run `./gradlew :descriptors:embedPacks`. BuiltInPacksTest fails while the constants and the files differ.
tasks.register<io.github.johnnycube.pock8s.buildlogic.EmbedTexts>("embedPacks") {
    group = "build"
    description = "Writes descriptors/packs/*.yaml as the string constants of BuiltInPackTexts.kt."
    sourceFiles.from(fileTree("packs") { include("*.yaml") })
    packageName.set("io.github.johnnycube.pock8s.descriptors")
    objectName.set("BuiltInPackTexts")
    generator.set("./gradlew :descriptors:embedPacks")
    output.set(layout.projectDirectory.file("src/commonMain/kotlin/io/github/johnnycube/pock8s/descriptors/BuiltInPackTexts.kt"))
}

// The JVM tests read the packs and the published schema from this module's folder: inputs, so a change in either alone
// never hands back an old pass from the build cache.
tasks.withType<Test>().configureEach {
    inputs.files(fileTree("packs"), fileTree("schema")).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("descriptorFiles")
}
