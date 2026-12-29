import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.HostTestBuilder
import com.android.build.api.variant.Variant
import io.github.johnnycube.pock8s.buildlogic.ApkLicences
import io.github.johnnycube.pock8s.buildlogic.LicenceAssets
import io.github.johnnycube.pock8s.buildlogic.Licences
import io.github.johnnycube.pock8s.buildlogic.PlayBundle
import io.github.johnnycube.pock8s.buildlogic.ReleasePermissions
import io.github.johnnycube.pock8s.buildlogic.ReleaseSigning
import io.github.johnnycube.pock8s.buildlogic.Sbom
import io.github.johnnycube.pock8s.buildlogic.SerialR8
import io.github.johnnycube.pock8s.buildlogic.VerifyApkLicences
import io.github.johnnycube.pock8s.buildlogic.VerifyBundleIsRelease
import io.github.johnnycube.pock8s.buildlogic.VerifyLicenceIndex
import io.github.johnnycube.pock8s.buildlogic.VerifyReleaseManifest
import io.github.johnnycube.pock8s.buildlogic.VerifySameCode
import io.github.johnnycube.pock8s.buildlogic.VerifySbom
import io.github.johnnycube.pock8s.buildlogic.WriteSbom
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.provider.Provider
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.metro)
}

// Signing, see docs/RELEASING.md. Two tasks sign, each with a key of its own: releaseApk the APK with the release key, playBundle
// the bundle for Google Play with the upload key. Only an invocation that names one of them reads its key, from outside the
// repository: POCK8S_RELEASE_KEYSTORE or POCK8S_PLAY_UPLOAD_KEYSTORE names it, as a Gradle property or an environment variable.
// build, check, assembleRelease and bundleRelease build unsigned files and read no key file, with or without a keystore on the
// machine. Without its key each of the two tasks refuses to run.
val signing = ReleaseSigning.resolve(
    taskNames = gradle.startParameter.taskNames,
    setting = { name -> providers.gradleProperty(name).orElse(providers.environmentVariable(name)).orNull },
    injected = providers.gradlePropertiesPrefixedBy(ReleaseSigning.INJECTED_SIGNING).get().keys,
    userHome = File(System.getProperty("user.home")),
    baseDir = rootDir,
)
// The upload key is not among AGP's keys: AGP would sign the APK with it too.
val releaseKey = (signing as? ReleaseSigning.Key)?.takeIf { it.use == ReleaseSigning.Use.RELEASE }
val uploadKey = (signing as? ReleaseSigning.Key)?.takeIf { it.use == ReleaseSigning.Use.PLAY_UPLOAD }

// What must not be signed stops here, before the first task: the command line can name releaseApk without running it
// (`help --task releaseApk`), and AGP would sign a bundle with the release key too.
gradle.taskGraph.whenReady {
    ReleaseSigning.refusal(signing, allTasks.map { it.path }, project.path)?.let { throw GradleException(it) }
}

android {
    namespace = "io.github.johnnycube.pock8s"
    compileSdk {
        version = release(libs.versions.android.compile.sdk.major.get().toInt()) {
            minorApiLevel = libs.versions.android.compile.sdk.minor.get().toInt()
        }
    }
    buildToolsVersion = libs.versions.android.build.tools.get()

    defaultConfig {
        applicationId = "io.github.johnnycube.pock8s"
        minSdk = libs.versions.android.min.sdk.get().toInt()
        targetSdk = libs.versions.android.target.sdk.get().toInt()
        versionCode = 13
        versionName = "1.0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        if (releaseKey != null) {
            create("release") {
                storeFile = releaseKey.keystore
                storeType = "pkcs12"
                // One password for store and key (docs/RELEASING.md).
                storePassword = releaseKey.password
                keyAlias = releaseKey.alias
                keyPassword = releaseKey.password
                // Android 11 (minSdk 30) verifies APK Signature Scheme v3, so the JAR signature (v1) would add nothing.
                // v2 stays for tools that read only v2; v3 carries the certificate lineage for a future key rotation.
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = false
            }
        }
    }

    buildTypes {
        release {
            if (releaseKey != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // AGP otherwise writes the commit into META-INF/version-control-info.textproto, or an error when it finds no
            // .git folder, as in a git worktree or a source archive: the same source gave two APKs (docs/RELEASING.md,
            // "Reproduce a release"). The release's tag names the commit.
            vcsInfo.include = false
        }
        // The release build on an emulator (docs/RELEASING.md, "The minified check"): the same code, R8 run and rules as
        // release, but an app of its own that is debuggable when installed, so the vault accepts the emulator's software
        // Keystore. The build type itself is not debuggable: for a debuggable one R8 runs without its optimizations, and
        // the check would prove a different app. The flag comes from src/minified/AndroidManifest.xml instead, and
        // verifyMinifiedIsRelease compares the two APKs file by file. Never signed with the release key.
        create("minified") {
            initWith(getByName("release"))
            applicationIdSuffix = ".minified"
            versionNameSuffix = "-minified"
            // "this." keeps the line: F-Droid's build server deletes every line that starts with "signingConfig =" before it
            // builds (fdroidserver's remove_signing_keys), and without it the check below stops the build.
            this.signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
    }

    // AGP otherwise adds the dependency list to the APK signing block and to the bundle, encrypted so that only Google Play can
    // read it. F-Droid rejects APKs with blobs nobody else can check, and the SBOM says the same in the open.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    testOptions {
        // Robolectric tests read the real manifest and the XML resources (network security config, backup rules).
        unitTests.isIncludeAndroidResources = true
    }
}

// Whether AGP generates resource values: without the feature a variant's resValues only warn, and none can be set.
var resValuesEnabled = false

androidComponents {
    // Release hygiene. A debuggable release must not even configure, so the check sits on the finalized DSL; the merged
    // manifest check below catches what libraries or manifest edits add.
    finalizeDsl { extension ->
        resValuesEnabled = extension.buildFeatures.resValues
            ?: providers.gradleProperty("android.defaults.buildfeatures.resvalues").map(String::toBoolean).getOrElse(false)
        val release = extension.buildTypes.getByName("release")
        check(!release.isDebuggable && !release.isJniDebuggable) { "The release build type must not be debuggable." }
        // The minified check build may be installed beside a release and must never pass for one or update one.
        val minified = extension.buildTypes.getByName("minified")
        check(minified.applicationIdSuffix == ".minified" && minified.signingConfig?.name == "debug") {
            "The minified build type must keep its own application id and the debug signature."
        }
        check(!minified.isDebuggable && minified.isMinifyEnabled && minified.isShrinkResources) {
            "The minified build type must be built like release: R8 leaves its optimizations out of a debuggable build type."
        }
    }

    // The tests of src/test already run against debug and release; the minified build is the release code.
    beforeVariants(selector().withBuildType("minified")) { variant -> variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = false }

    // The minified check on an emulator proves the release build only while both hold the same code.
    val verifyMinified = tasks.register<VerifySameCode>("verifyMinifiedIsRelease") {
        group = "verification"
        description = "Fails unless the minified APK holds the files of the release APK: dex, libraries, resources, assets."
        // The manifest and the resource table are not compared: what goes into them is checked instead, what src/minified
        // adds, that release has no sources of its own, and the build types' values.
        minifiedSources.set(layout.projectDirectory.dir("src/minified"))
        releaseSources.set(layout.projectDirectory.dir("src/release"))
        report.set(layout.buildDirectory.file("reports/minified-is-release.txt"))
    }

    // Manifest placeholders and generated resource values go into the two files the comparison leaves out, from the
    // build type's DSL or from a variant callback: the minified build type must have release's.
    fun Variant.manifestAndResourceValues(): Provider<Map<String, String>> {
        val placeholders = manifestPlaceholders.map { values -> values.mapKeys { (name, _) -> "manifest placeholder $name" } }
        if (!resValuesEnabled) return placeholders
        return placeholders.zip(resValues) { ours, generated ->
            ours + generated.entries.associate { (key, value) -> "resource value ${key.type}/${key.name}" to value.value }
        }
    }
    onVariants(selector().withBuildType("release")) { variant ->
        verifyMinified.configure {
            releaseApk.set(variant.artifacts.get(SingleArtifact.APK))
            releaseValues.set(variant.manifestAndResourceValues())
        }
    }
    onVariants(selector().withBuildType("minified")) { variant ->
        verifyMinified.configure {
            minifiedApk.set(variant.artifacts.get(SingleArtifact.APK))
            minifiedValues.set(variant.manifestAndResourceValues())
        }
    }
    // No minified APK is assembled without the comparison: what goes onto the emulator is the checked one.
    tasks.matching { it.name == "check" || it.name == "assembleMinified" }.configureEach { dependsOn(verifyMinified) }
    // build runs R8 for both build types: one after the other, so two R8 runs never share the daemon's memory (CI's runner
    // is small, see ci.yml). The names come from AGP; the check stops a build whose R8 tasks the order no longer covers.
    tasks.matching { it.name == SerialR8.MINIFIED }.configureEach { mustRunAfter(SerialR8.RELEASE) }
    gradle.taskGraph.whenReady {
        val planned = allTasks.filter { it.project == project }
            .associate { task -> task.name to task.mustRunAfter.getDependencies(task).map { it.name }.toSet() }
        SerialR8.problem(planned)?.let { throw GradleException(it) }
    }

    onVariants(selector().withBuildType("release")) { variant ->
        val taskName = "verify${variant.name.replaceFirstChar { it.uppercase() }}Manifest"
        val verify = tasks.register<VerifyReleaseManifest>(taskName) {
            group = "verification"
            description = "Fails if the merged ${variant.name} manifest is debuggable, or allows, exports or asks for what it must not."
            mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            // See docs/decisions/0003.
            allowedExported.set(
                setOf(
                    "io.github.johnnycube.pock8s.app.MainActivity",
                    // The OIDC app link: takes only https://pock8s.johanneskueber.com/oidc/callback, checked by the gateway.
                    "io.github.johnnycube.pock8s.app.clusters.LoginLinkActivity",
                    // Open a cluster by its server's address, for any app (spec, "Open from another app"): no permission, no
                    // BROWSABLE; it reads one string array and answers nothing.
                    "io.github.johnnycube.pock8s.app.clusters.OpenClusterActivity",
                ),
            )
            // No web page may start anything but the login link.
            allowedBrowsable.set(setOf("io.github.johnnycube.pock8s.app.clusters.LoginLinkActivity"))
            // Only the system and the shell hold DUMP; the profile installer receiver of androidx uses it.
            allowedGuardPermissions.set(setOf("android.permission.DUMP"))
            // Exactly these, each with its reason in build-logic.
            allowedPermissions.set(ReleasePermissions.allowed.keys)
            report.set(layout.buildDirectory.file("reports/release-manifest/${variant.name}.txt"))
        }
        tasks.matching { it.name == "check" || it.name == "assemble${variant.name.replaceFirstChar { c -> c.uppercase() }}" }
            .configureEach { dependsOn(verify) }
    }

    // The licence texts travel in every APK: ui-kit/licenses (the fonts) and app-android/licenses (the app, the libraries,
    // their notices and the index of the Licences screen), unchanged, as the assets under licenses/. The repository keeps
    // the one source.
    val licenceSource = files(ApkLicences.SOURCES.map { rootProject.layout.projectDirectory.dir(it) })
    onVariants { variant ->
        val copy = tasks.register<LicenceAssets>("${variant.name}LicenceAssets") { licences.from(licenceSource) }
        variant.sources.assets?.addGeneratedSourceDirectory(copy, LicenceAssets::outputDir)
    }
    // The release APK and the index are checked in `check`, so `./gradlew build` fails when a text is missing or changed
    // or a library ships without its licence; releaseApk depends on both checks, whatever else the invocation names.
    onVariants(selector().withBuildType("release")) { variant ->
        val verify = tasks.register<VerifyApkLicences>("verifyReleaseLicences") {
            group = "verification"
            description = "Fails unless the release APK holds every text of the licence folders, unchanged, under assets/licenses/."
            apkDirectory.set(variant.artifacts.get(SingleArtifact.APK))
            licences.from(licenceSource)
            report.set(layout.buildDirectory.file("reports/release-licences.txt"))
        }
        // What a build file names by its path, `files("x.jar")`, in the app or in any module: none may ship.
        val namelessFiles = variant.runtimeConfiguration.incoming
            .artifactView { componentFilter { it !is ModuleComponentIdentifier && it !is ProjectComponentIdentifier } }
            .artifacts.resolvedArtifacts.map { Sbom.nameless(it) }
        // The screen lists what the index says, so the index is held against what the release APK is built from.
        val index = tasks.register<VerifyLicenceIndex>("verifyLicenceIndex") {
            group = "verification"
            description = "Fails unless every library of the release runtime classpath has its licence in the index of the Licences screen."
            licences.from(licenceSource)
            // The root NOTICE, which the index copies unchanged.
            appNotice.set(rootProject.layout.projectDirectory.file("NOTICE"))
            // The NOTICE that kube-kmp's jars carry, which the index copies unchanged.
            libraryJars.from(
                variant.runtimeConfiguration.incoming.artifactView {
                    componentFilter {
                        it is ModuleComponentIdentifier && it.group == "io.github.johnnycube" && it.module == "kube-kmp-client-jvm"
                    }
                }.files,
            )
            // The index names the modules of kube-kmp as Maven Central has them. A checkout (kubekmp.local) gives other modules
            // and no jar from a repository, so the index is held against a release of the library only.
            val fromCheckout = providers.gradleProperty("kubekmp.local").isPresent
            onlyIf("kube-kmp comes from Maven Central, not from -Pkubekmp.local") { !fromCheckout }
            // The module's group and name: an included build such as a checkout of the library appears as it does from Maven. The
            // root build's own projects are not libraries.
            val resolution = variant.runtimeConfiguration.incoming.resolutionResult
            modules.set(
                resolution.rootComponent.map {
                    resolution.allComponents
                        .filter { component ->
                            val id = component.id
                            !(id is ProjectComponentIdentifier && id.build.buildPath == ":")
                        }
                        .mapNotNull { component -> component.moduleVersion?.let { "${it.group}:${it.name}" } }
                        .toSortedSet()
                },
            )
            pomLicences.set(
                resolution.rootComponent.map {
                    Licences.ofPoms(project, resolution.allComponents.map { it.id }.filterIsInstance<ModuleComponentIdentifier>())
                },
            )
            nameless.set(namelessFiles)
            report.set(layout.buildDirectory.file("reports/licence-index.txt"))
        }
        // What the release APK is built from, for its GitHub release and the vulnerability scan (docs/RELEASING.md, "The SBOM").
        val classpath = variant.runtimeConfiguration.incoming
        // Only what comes from a repository has a file to take the sum of; a checkout of kube-kmp (kubekmp.local) has none.
        val files = classpath.artifactView { componentFilter { it is ModuleComponentIdentifier } }.artifacts.resolvedArtifacts
        val shipped = classpath.resolutionResult.rootComponent.zip(files) { root, artifacts -> Sbom.libraries(root, artifacts) }
        tasks.register<WriteSbom>("writeSbom") {
            group = "publishing"
            description = "Lists what the release APK is built from, as CycloneDX."
            versionName.set(variant.outputs.single().versionName)
            libraries.set(shipped)
            nameless.set(namelessFiles)
            direct.set(classpath.resolutionResult.rootComponent.map { Sbom.direct(it) })
            licences.from(licenceSource)
            sbom.set(layout.buildDirectory.file("outputs/sbom/pock8s-${android.defaultConfig.versionName}.cdx.json"))
        }
        val verifySbom = tasks.register<VerifySbom>("verifySbom") {
            group = "verification"
            description = "Fails unless the list of writeSbom has every library that the release APK names, in its version."
            apkDirectory.set(variant.artifacts.get(SingleArtifact.APK))
            libraries.set(shipped)
            report.set(layout.buildDirectory.file("reports/sbom.txt"))
        }
        tasks.matching { it.name == "check" }.configureEach { dependsOn(verify, index, verifySbom) }
    }

    // The bundle for Google Play. Google builds its APKs from it, so what was tested as the release APK has to be in it.
    onVariants(selector().withBuildType("release")) { variant ->
        val unsigned = variant.artifacts.get(SingleArtifact.BUNDLE)
        tasks.register<VerifyBundleIsRelease>("verifyBundleIsRelease") {
            group = "verification"
            description = "Fails unless the release bundle holds the files of the release APK: dex, libraries, assets."
            releaseApk.set(variant.artifacts.get(SingleArtifact.APK))
            bundle.set(unsigned)
            report.set(layout.buildDirectory.file("reports/bundle-is-release.txt"))
        }
        tasks.register<PlayBundle>("playBundle") {
            group = "build"
            description = "Signs the release bundle for Google Play with the upload key, into build/outputs/play."
            // The checks of releaseApk, on the unsigned APK of the same code, and that the bundle holds that code.
            dependsOn("verifyReleaseManifest", "verifyReleaseLicences", "verifyLicenceIndex", "verifySbom", "verifyBundleIsRelease")
            unsignedBundle.set(unsigned)
            fileName.set("pock8s-${android.defaultConfig.versionName}.aab")
            key.set(uploadKey)
            outputDir.set(layout.buildDirectory.dir("outputs/play"))
        }
    }

    // Signing settings that are present but broken fail the release packaging with the reason instead of producing an
    // unsigned APK; every other task, `./gradlew build` on a machine without settings included, is unaffected.
    val signingProblem = (signing as? ReleaseSigning.Misconfigured)?.problem
    val checkSigning = tasks.register("checkReleaseSigning") {
        group = "verification"
        description = "Fails if releaseApk was asked for and the signing settings cannot sign (docs/RELEASING.md)."
        doLast { if (signingProblem != null) throw GradleException("$signingProblem See docs/RELEASING.md.") }
    }
    tasks.matching { it.name == "packageRelease" }.configureEach { dependsOn(checkSigning) }

    onVariants(selector().withBuildType("release")) { variant ->
        val apkName = "pock8s-${android.defaultConfig.versionName}.apk"
        val unsignedReason = (signing as? ReleaseSigning.Unsigned)?.reason ?: signingProblem
        val outputDir = layout.buildDirectory.dir("outputs/release")
        // A task of its own, so that it fails before anything is copied: the unsigned APK is excluded below, and the Sync
        // would leave the list of what the app is built from alone.
        val requireKey = tasks.register("requireReleaseKey") {
            group = "verification"
            description = "Fails unless the release key signs the release APK (docs/RELEASING.md)."
            doLast {
                if (unsignedReason != null) {
                    throw GradleException("releaseApk needs the release key. $unsignedReason See docs/RELEASING.md.")
                }
            }
        }
        // A signed build of one's own, in app-android/build/outputs/release: pock8s-<version>.apk, its SHA-256 in sha256sum format and
        // the list of what it is built from. What is published is signed by tools/sign-release.py (docs/RELEASING.md).
        tasks.register<Sync>("releaseApk") {
            group = "build"
            description = "Copies the signed release APK to build/outputs/release/$apkName with its SHA-256 and its SBOM."
            // What it signs has passed the manifest and licence checks, also when nothing else of the invocation asks for them.
            dependsOn(requireKey, "verify${variant.name.replaceFirstChar { it.uppercase() }}Manifest")
            dependsOn("verifyReleaseLicences", "verifyLicenceIndex", "verifySbom")
            from(variant.artifacts.get(SingleArtifact.APK)) {
                include("*.apk")
                // An unsigned build of the same variant may have left its APK in the directory.
                exclude("*-unsigned.apk")
                rename { apkName }
            }
            from(tasks.named("writeSbom"))
            into(outputDir)
            doLast {
                val apk = outputDir.get().file(apkName).asFile
                val digest = MessageDigest.getInstance("SHA-256").digest(apk.readBytes()).joinToString("") { "%02x".format(it) }
                outputDir.get().file("$apkName.sha256").asFile.writeText("$digest  $apkName\n")
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Robolectric's Android framework jars come through Gradle, so gradle/verification-metadata.xml checks them, and the
// tests run Robolectric offline from that directory instead of letting it download from Maven Central.
// One configuration per jar: in a single one, Gradle's conflict resolution would keep only the highest version.
val robolectricAndroidAll = listOf(libs.robolectric.android.all.sdk30, libs.robolectric.android.all.sdk36).map { jar ->
    configurations.detachedConfiguration(dependencies.create("${jar.get().module}:${jar.get().version}")).apply {
        isTransitive = false
    }
}
val robolectricJars = tasks.register<Sync>("robolectricAndroidAll") {
    from(robolectricAndroidAll)
    into(layout.buildDirectory.dir("robolectric/android-all"))
}
tasks.withType<Test>().configureEach {
    val jarDir = robolectricJars.map { it.destinationDir.absolutePath }
    inputs.files(robolectricJars).withPropertyName("robolectricAndroidAll").withNormalizer(ClasspathNormalizer::class)
    systemProperty("robolectric.offline", "true")
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Drobolectric.dependency.dir=${jarDir.get()}") })
    // LiveHelmScreensTest runs only on the throwaway k3d cluster these name, with real helm binaries: the live environment
    // is an input, and a live run is never up to date nor taken from the cache.
    val live = listOf("POCK8S_IT_KUBECONFIG", "POCK8S_IT_HELM_CONTEXT", "POCK8S_IT_HELM3", "POCK8S_IT_HELM4")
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

// The packs' fixtures and goldens: the contract tests read them from descriptors/packs, an input of every test run.
// POCK8S_RECORD_CONTRACT=1 writes the goldens again; the live pack tests run only with POCK8S_IT_KUBECONFIG and
// POCK8S_IT_FLUX_CONTEXT (Flux; POCK8S_IT_FLUX_REGISTRY and POCK8S_IT_FLUX_GIT add its ready and progressing objects) or
// POCK8S_IT_CERT_MANAGER_CONTEXT (cert-manager) or POCK8S_IT_CNPG_CONTEXT with POCK8S_IT_CNPG_STORE (CloudNativePG;
// POCK8S_IT_CNPG_BARMAN_CLOUD=1 adds its Barman Cloud plugin) or POCK8S_IT_ARGO_CD_CONTEXT with POCK8S_IT_ARGO_CD_GIT (Argo CD;
// POCK8S_IT_ARGO_CD_PROGRESSIVE=1 adds a RollingSync, POCK8S_IT_ARGO_CD_RECORD=<dir> writes its fixtures there) or
// POCK8S_IT_CILIUM_CONTEXT (Cilium's CRDs only, which the Cilium fixtures are checked against) set, and a live run is never
// up to date. The live usage test runs with POCK8S_IT_METRICS_CONTEXT, a k3d cluster with its metrics-server, the live
// Prometheus test with POCK8S_IT_PROMETHEUS_CONTEXT, a k3d cluster it installs a small Prometheus on and removes it
// from; with POCK8S_IT_PROMETHEUS_STACK, the namespace of a kube-prometheus-stack installed there, it also reads that.
val packFiles = rootProject.layout.projectDirectory.dir("descriptors/packs")
tasks.withType<Test>().configureEach {
    inputs.dir(packFiles).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("packFiles")
    val packsPath = packFiles.asFile.absolutePath
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dpock8s.packs=$packsPath") })
    val live = listOf(
        "POCK8S_RECORD_CONTRACT",
        "POCK8S_IT_KUBECONFIG",
        "POCK8S_IT_FLUX_CONTEXT",
        "POCK8S_IT_FLUX_REGISTRY",
        "POCK8S_IT_FLUX_GIT",
        "POCK8S_IT_CERT_MANAGER_CONTEXT",
        "POCK8S_IT_CNPG_CONTEXT",
        "POCK8S_IT_CNPG_STORE",
        "POCK8S_IT_CNPG_BARMAN_CLOUD",
        "POCK8S_IT_ARGO_CD_CONTEXT",
        "POCK8S_IT_ARGO_CD_GIT",
        "POCK8S_IT_ARGO_CD_PROGRESSIVE",
        "POCK8S_IT_ARGO_CD_RECORD",
        "POCK8S_IT_CILIUM_CONTEXT",
        "POCK8S_IT_METRICS_CONTEXT",
        "POCK8S_IT_PROMETHEUS_CONTEXT",
        "POCK8S_IT_PROMETHEUS_STACK",
    ).associateWith { System.getenv(it) ?: "" }
    for ((name, value) in live) {
        environment(name, value)
        inputs.property(name, value)
    }
    if (live.values.any { it.isNotBlank() }) {
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
    }
}

// The pictures of the store listing, which StorePicturesTest compares with what it draws. POCK8S_RECORD_STORE_PICTURES=1 writes
// them again (branding/README.md, "Screenshots of a store listing").
val storePictures = rootProject.layout.projectDirectory.dir("fastlane/metadata/android/en-US/images")
tasks.withType<Test>().configureEach {
    inputs.dir(storePictures).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("storePictures")
    val record = System.getenv("POCK8S_RECORD_STORE_PICTURES") ?: ""
    environment("POCK8S_RECORD_STORE_PICTURES", record)
    inputs.property("POCK8S_RECORD_STORE_PICTURES", record)
    if (record.isNotBlank()) {
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
    }
}

dependencies {
    implementation(project(":domain"))
    // The descriptor engine and its built-in packs; only the app depends on it, data-kube reads their YAML.
    implementation(project(":descriptors"))
    implementation(project(":navigation"))
    implementation(project(":ui-kit"))
    implementation(project(":feature-shell"))
    implementation(project(":feature-palette"))
    implementation(project(":feature-clusters"))
    implementation(project(":feature-resources"))
    implementation(project(":feature-detail"))
    implementation(project(":feature-access"))
    implementation(project(":feature-helm"))
    implementation(project(":feature-settings"))
    implementation(project(":feature-logs"))
    implementation(project(":feature-terminal"))
    // The keys of the terminal's input connection (AndroidTerminalKeyboard).
    implementation(project(":terminal-core"))
    implementation(project(":feature-portforward"))
    implementation(project(":data-db"))
    implementation(project(":data-vault"))
    implementation(project(":data-kube"))
    implementation(project(":data-kube-writes"))
    implementation(project(":data-helm"))
    implementation(project(":data-observability"))
    // The demo cluster, which stands in front of the gateway in every build.
    implementation(project(":data-demo"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.zxing.core)
    // CameraX's API has Guava's ListenableFuture, and the version it asks for has a known fault (GHSA-xxph-c9ww-hj94).
    constraints { implementation(libs.guava.android) }
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.viewmodel.savedstate)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(project(":domain-testing"))
    // StorePicturesTest runs the whole app on a database without SQLCipher, which a JVM does not have.
    testImplementation(libs.sqldelight.driver.android)
    testImplementation(kotlin("test"))
    // LiveHelmScreensTest reads `helm list -o json` and `helm history -o json`.
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Instrumented tests on an emulator: ./gradlew :app-android:connectedDebugAndroidTest
    androidTestImplementation(project(":domain-testing"))
    androidTestImplementation(kotlin("test"))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
