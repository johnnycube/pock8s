import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `kotlin-dsl`
}

// Same bytecode level as the app modules, whatever JDK runs Gradle.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

gradlePlugin {
    plugins {
        create("sourceFolders") {
            id = "pock8s.source-folders"
            implementationClass = "io.github.johnnycube.pock8s.buildlogic.SourceFoldersPlugin"
        }
        create("moduleDependencies") {
            id = "pock8s.module-dependencies"
            implementationClass = "io.github.johnnycube.pock8s.buildlogic.ModuleDependenciesPlugin"
        }
    }
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation(gradleTestKit())
}

tasks.test {
    useJUnitPlatform()
}
