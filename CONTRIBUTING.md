# Contributing to pock8s

pock8s is a Kubernetes admin app for Android, for people who love k9s and want the same speed on a phone or a tablet. It is
Kotlin Multiplatform with Compose Multiplatform, under the Apache License 2.0. This file says how to build and test it, how to
send a change, and which rules the code follows. The [README](README.md) says what the app does,
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) on one page how it is put together, [docs/spec.md](docs/spec.md) how and why in full
(it is the source of truth), [docs/ROADMAP.md](docs/ROADMAP.md) what is planned and what is not, and
[docs/decisions/](docs/decisions/) why some things are as they are.

The sibling app [poctos](https://poctos.johanneskueber.com) shows the machines of a Talos cluster. Both keep the same security model
and the same design language, so a rule that names poctos holds in both.

Never put a kubeconfig, a token, a key, a QR code of one, the value of a Secret, or a log or screenshot with your own addresses into
an issue, a pull request or a test. Report a vulnerability privately, see [SECURITY.md](SECURITY.md).

## Sending a change

1. For anything larger than a small fix, open an issue first. Some things are left out on purpose (the spec's "Scope" and the
   roadmap), and it is better to know before the work is done.
2. Fork the repository and make a branch from `main`. One subject per pull request.
3. Write the test first. A bug fix starts with a test that fails without it. A change without a test is not merged.
4. Run `./gradlew build detektCheck`. It must pass; CI runs the same.
5. A change that a user notices updates the guide in `site/content` in the same commit. Where the spec is wrong or unclear, change it
   in the same pull request and say why: code and spec do not drift apart.
6. Keep commits small and coherent, with a plain message in the imperative and the reason in its body.
7. Open the pull request against `main` and say what you ran, and what you did not.

What you send is under the Apache License 2.0 like the rest, as section 5 of the [license](LICENSE) says. The
[code of conduct](CODE_OF_CONDUCT.md) holds for everybody here.

## Building and testing

You need Linux on x86-64, JDK 27, Python 3 and the Android SDK. Other systems are not set up: the sums of the dependency
verification are those of a Linux host. `mise.toml` names the JDK and the tools CI uses: with [mise](https://mise.jdx.dev),
`mise trust && mise install` gets them, and `mise exec -- prek install` lets the checks of `.pre-commit-config.yaml` (whitespace,
secrets, ktlint, the workflows, fleetlint) run on each commit, in a few seconds. The Gradle wrapper fetches the rest.

### The first build

pock8s takes the Kubernetes client library, kube-kmp, from Maven Central, at the version in `gradle/libs.versions.toml`. Gradle checks
its files against their sums like those of any other library (see "Dependencies"). Clone pock8s from your fork, once you have one.

```
git clone https://github.com/johnnycube/pock8s
cd pock8s
export JAVA_HOME=<JDK 27>
export ANDROID_HOME=<Android SDK>            # or a file local.properties here with the line sdk.dir=<Android SDK>
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --install "platforms;android-37.2" "build-tools;37.0.0"
./gradlew :app-android:assembleDebug
```

The numbers of the two packages are those in `gradle/libs.versions.toml`. `sdkmanager` comes with the SDK's command line tools, and
asks you to accept their licences once. The debug APK is in `app-android/build/outputs/apk/debug`. It starts empty,
and no build has a fake in it. The demo cluster (`data-demo`) is in every build, in front of the gateway: it answers from memory and
opens no connection; a port-forward of it listens on the loopback address and answers itself. It comes only on request, with **Try the
demo cluster**: on Home without a cluster, on the empty Clusters screen, or at the end of the first step of adding a cluster. Tests add
it with `AddDemoCluster`. [Decision 0010](docs/decisions/0010-demo-cluster.md) says why it is built so. Debug builds before it added three demo clusters by themselves (`prod-eu-1`, `staging`,
`homelab`). If your phone or emulator still lists them, they can no longer be reached: remove them, or clear the app's data.

### Working on kube-kmp at the same time

If a change needs a change of the library too, build the app against a checkout of it. The Gradle property `kubekmp.local` names the
folder, and Gradle then builds the library from there instead of taking it from Maven Central:

```
git clone https://github.com/johnnycube/kube-kmp ../kube-kmp
./gradlew build -Pkubekmp.local=../kube-kmp --dependency-verification lenient
```

It is off by default, and a build with it says so in one line. CI and releases never use it: `settings.gradle.kts` refuses it where
the environment variable `CI` is set and for `releaseApk` and `playBundle`, and `tools/check-release.py` refuses a `gradle.properties` that
sets it.
With it the build does not compare the licences screen with the library, because a checkout has other modules than Maven Central. The
library's own build needs files that pock8s does not, and `gradle/verification-metadata.xml` has no sums of them: hence `lenient`,
which reports them and goes on. Give it for such a build only, and do not add their sums. A change of the app that needs a library
change waits for a release of the library, and then names the new version in `gradle/libs.versions.toml`.

### Every day

```
export JAVA_HOME=<JDK 27>
./gradlew build                              everything: tests, screenshots, lint, the fences, debug and release APKs
./gradlew detektCheck                        looks for faults, with the rules of config/detekt.yml; not part of build
./gradlew ktlintFormat                       fixes what ktlint can fix; build fails on the rest
./gradlew :domain:jvmTest                    the fast loop for the domain
./gradlew :descriptors:jvmTest               the descriptors; :descriptors:embedPacks after changing a pack, and commit both
./gradlew :data-kube:jvmTest                 the gateway; its live tests are skipped, see "Live tests"
./gradlew :data-kube-writes:jvmTest          the write channel: its refusals, WriterBytecodeTest, WritesArchitectureTest
./gradlew :data-helm:jvmTest                 the Helm decoder on releases of helm 3 and 4, and on hostile ones
./gradlew :data-observability:jvmTest        the decoders of metrics-server's and Prometheus's answers
./gradlew :data-demo:jvmTest                 the demo cluster, see "The demo cluster"
./gradlew :feature-shell:desktopTest         the UI tests and screenshots of one module
./gradlew :feature-detail:desktopTest --tests '*EditConflictTest*'   one test class
./gradlew :app-android:assembleDebug         a debug APK
./gradlew :app-android:verifyMinifiedIsRelease   the release code for an emulator, checked
./gradlew checkModuleDependencies            the module rule only
./gradlew checkCompileClasspaths checkWriteFence checkConfirmationFence   the write and confirmation fences only
./gradlew :domain:koverHtmlReport            which lines the tests of a module run; koverVerify, part of build, holds the bounds
./gradlew checkUnusedDependencies verifyLicenceIndex writeSbom   what the app is built from, see "Dependencies"
./gradlew -p build-logic test                the tests of the build's own checks
./gradlew :ui-kit:recordRoborazziDesktop     new golden screenshots of that module, see "Screenshots"
./gradlew :data-kube-writes:updateKotlinAbi  after a deliberate change of the write channel's public API
tools/check-library-signatures.py            kube-kmp's files on Maven Central: their sums, and signed by its key
tools/compare-apks.py A B                    two APKs or built checkouts, byte for byte but the signature
tools/sign_release_test.py                   the signing of a release, with a key made for the test; needs ANDROID_HOME
site/check-offline.sh                        builds the website without network and checks it, see "The website"
```

Once the dependencies are there, no test of `build` needs the internet, a cluster or a key of yours. `build` signs nothing: only an
invocation that names the task `releaseApk` or `playBundle` in full signs and reads a key. What GitHub publishes is not signed by Gradle:
[docs/RELEASING.md](docs/RELEASING.md) has the steps.

### Screenshots

Screenshots render on the desktop JVM with Roborazzi, no emulator. The goldens are in
`<module>/screenshots/<name>/<size>-<theme>.png`, and every test run compares with them, so `build` fails on a visual change; the
differences are in `<module>/build/outputs/roborazzi`. After an intended change, record the goldens of the module
(`./gradlew :ui-kit:recordRoborazziDesktop`, or `recordRoborazziDesktop` for all), look at every changed image, and commit them with
the code. A module gets screenshots with the plugin `io.github.takahirom.roborazzi`, `implementation(project(":ui-testing"))` in
`desktopTest` and `ScreenshotMatrix.capture("name") { Screen(state, onIntent = {}) }`.
A golden lets 0.2 % of its pixels differ (`ScreenshotMatrix.CHANGE_THRESHOLD`), so a changed word or mark can pass it: assert such
text as a node in a UI test, as `DescriptorSemanticsTest` does for a status word and a column header's mark.
A sample holds only characters the bundled fonts have, or that the terminal draws itself (`CellDrawing`): any other is drawn in a
system font, and the golden fails on another machine.

The pictures of the store listing are compared too: `StorePicturesTest` runs the app on the demo cluster, so a change of a screen they
show needs them recorded again ([branding/README.md](branding/README.md), "Screenshots of a store listing").

### On an emulator

A release build refuses a Keystore that is software only, as an emulator's is. A debug build accepts it and says so on the lock
screen. The build type `minified` is the release code for an emulator, under its own application id, and is never published:
`verifyMinifiedIsRelease` fails unless its files are those of the release APK, but for the manifest, the resource table and the
signature. `src/minified` holds nothing else than that check names, and there is no `src/release` ([docs/RELEASING.md](docs/RELEASING.md), "The
minified check"). The instrumented tests need an emulator with a PIN (`adb shell locksettings set-pin 1111`), unlocked before they start, and
are not part of `build`: `:data-db:connectedAndroidDeviceTest`, `:data-vault:connectedAndroidDeviceTest` and
`:app-android:connectedDebugAndroidTest`. Every window has `FLAG_SECURE`, so `adb exec-out screencap` is black;
`adb emu screenrecord screenshot <file>.png` captures the emulator's display.

### Live tests

The tests `Live*Test` of `data-kube` run against a real cluster. `build` and CI skip them, because `POCK8S_IT_KUBECONFIG` is not set.
**They run on a throwaway k3d cluster on your own computer and on nothing else**, with a kubeconfig that holds nothing else. Before
anything is sent, `LiveClusterGuard` (`domain-testing`) judges the kubeconfig and takes the context only when its name is
`k3d-pock8s-test` or another that starts with `k3d-pock8s-`, and its server is a loopback address over `https`. It refuses
everything else, and whatever it cannot read: another name, `localhost` and `0.0.0.0` (which k3d writes unless you name the
address), a `proxy-url`, a user with an exec plugin or an auth provider, the default kubeconfig, a file that is not there. It is a
list of what is allowed: never loosen it, and never add a cluster to it by name. `LiveTestGuardArchitectureTest` (`domain`) fails
for a live test that does not ask it. Most suites of `data-kube` run on `k3d-pock8s-test` only. They need `kubectl`, which writes
their setup. Every cluster a live test takes is made with `--api-port 127.0.0.1:<port>`, each with a port of its own:

```
k3d cluster create pock8s-test --api-port 127.0.0.1:6550 --kubeconfig-update-default=false
k3d kubeconfig get pock8s-test > <kubeconfig of the throwaway cluster>
POCK8S_IT_KUBECONFIG=<kubeconfig of the throwaway cluster> ./gradlew :data-kube:jvmTest --tests '*LiveAccessTest*'
```

`LiveFollowLogsTest` and `LiveUnwatchableKindsTest` also run on another throwaway cluster, whose context `POCK8S_IT_CONTEXT`
names. `LiveWatchRecoveryTest` pauses and stops its server, so it takes a cluster of its own: `POCK8S_IT_CONTEXT`, and in
`POCK8S_IT_PAUSE_SERVER` the server's container (`k3d-<name>-server-0`). `LiveSearchTest` takes three clusters:
`POCK8S_IT_SEARCH_KUBECONFIGS` lists their three kubeconfigs, separated by commas and with one context each; set it beside
`POCK8S_IT_KUBECONFIG`. Each is skipped without its variables.

The tests make namespaces (`POCK8S_IT_NAMESPACE_PREFIX`, by default `pock8s-it-`), policies, a webhook configuration, cluster role
bindings and CRDs of their own and delete them after; `LiveWriteChannelTest`, `LiveEditTest`, `LiveManifestTest` and `LiveRevealTest` label
all they make and first sweep what a killed run left. The webhook case of `LiveManifestTest` also needs `POCK8S_IT_WEBHOOK_HOST`, an
address of this computer that the cluster reaches (with k3d the gateway of its docker network). `LiveHelmTest` also needs `POCK8S_IT_HELM3` and `POCK8S_IT_HELM4`, the paths of a
helm 3 and a helm 4 binary; it runs them with folders of its own, so your helm setup is neither read nor changed. `data-helm`'s
`LiveHelmDecodeTest` takes the same three variables (`./gradlew :data-helm:jvmTest`): it installs, upgrades and uninstalls a
release with each helm and decodes it as the Helm screens show it, in a namespace `pock8s-it-helm-screens-<major>` it deletes after. `app-android`'s `LiveMetricsTest` takes `POCK8S_IT_METRICS_CONTEXT`, a throwaway cluster with k3s's metrics-server
(`./gradlew :app-android:testDebugUnitTest --tests '*LiveMetricsTest*'`): it compares the app's usage with `kubectl top`, scales
metrics-server to zero to see "unavailable", and scales it back. `LivePrometheusTest` takes `POCK8S_IT_PROMETHEUS_CONTEXT`, any throwaway
k3d cluster (`--tests '*LivePrometheusTest*'`): it installs a single-pod Prometheus in `pock8s-it-prometheus`, compares the app's
charts with Prometheus's own answers through the proxy, causes each warning (one with a user of its own, for which it needs
`openssl`), and deletes the namespace, the user's certificate request and its ClusterRoles after. `LiveConfirmedWritesTest`
takes `POCK8S_IT_ACTIONS_CONTEXT`, a throwaway k3d cluster without any operator (`--tests '*LiveConfirmedWritesTest*'`): it scales,
restarts and deletes through `ActionFlow`, with a delete whose screen is gone, one cancelled from the shell, one stopped by the lock
and a namespace by its typed name, in namespaces `pock8s-it-writes*` only. With the kubeconfig set, a test task is never up to date and never from the cache.
A check for leaks reads the texts of a failure (`textsOf`), never its `toString`, which hides the server's words.

The packs have a test rig of their own. Each pack's contract test (`FluxPackContractTest`, `CertManagerPackContractTest`, `CloudNativePgPackContractTest`, `ArgoCdPackContractTest`, `CiliumPackContractTest`, all on
`PackContractTest`, in `app-android`, the one module that sees the YAML reader and the engine) reads every fixture of `descriptors/packs/fixtures/<pack>`, real objects of the operator recorded with `kubectl get -o json` (except Cilium's, written from its CRDs and code: see their README),
and holds what the engine makes of it to the golden of the same name in `descriptors/packs/contract/<pack>`: each column, the health,
each section field and relation, the actions offered and the exact call of each. It also fails when a path of the pack is empty on
every fixture. After an intended change of a pack, write the goldens again with `POCK8S_RECORD_CONTRACT=1` and read their diff.
`LivePacksTest` (Flux), `LiveCertManagerPackTest`, `LiveCloudNativePgPackTest` and `LiveArgoCdPackTest` run the pack on a live operator with kubectl as the oracle of every path
(`LivePackOracle`; every relation's target must exist, but those a test names as missing on purpose), and each action
dry run first and then for real (the cert-manager test sends the Renew after a failure at both places on every run);
`tools/pack-rig.sh up <dir>` makes their throwaway k3d cluster
with the operators `POCK8S_RIG_PACKS` names (`flux`, the default, with a registry of the test's sources and a git server;
`argo-cd`, Argo CD's core install with the same git server; `cilium`, Cilium's CRDs only;
`cert-manager`; `cloudnative-pg` with an S3 store in the cluster and the VolumeSnapshot CRDs, and with `cert-manager` beside it also the
Barman Cloud plugin), and prints the environment the tests need (`POCK8S_IT_KUBECONFIG`, `POCK8S_IT_FLUX_CONTEXT`,
`POCK8S_IT_FLUX_REGISTRY`, `POCK8S_IT_FLUX_GIT`, `POCK8S_IT_CERT_MANAGER_CONTEXT`, `POCK8S_IT_CNPG_CONTEXT`, `POCK8S_IT_CNPG_STORE`,
`POCK8S_IT_CNPG_BARMAN_CLOUD`, `POCK8S_IT_ARGO_CD_CONTEXT`, `POCK8S_IT_ARGO_CD_GIT`, `POCK8S_IT_CILIUM_CONTEXT`); `tools/pack-rig.sh down <dir>` deletes it. Without the registry and the git server the test makes only failed
and suspended objects, so the ready and progressing health rules are then checked on the fixtures alone. The tests work in namespaces
labelled `pock8s-it=packs` and delete them first and last; the cert-manager test also labels and deletes its ClusterIssuers and the
CustomResourceDefinition of the foreign issuer kind it denies a request for, and the Argo CD test its Applications, ApplicationSets and
AppProject in `argocd`. `LiveCiliumFixturesTest` runs no operator: on a rig of `cilium`, Cilium's CRDs and nothing else of it,
it has the API server admit each Cilium fixture unchanged (`POCK8S_IT_CILIUM_CONTEXT`; its namespaces are `pock8s-it-cilium-*`
and its cluster-wide objects labelled `pock8s-it=cilium`). The same `LiveClusterGuard` judges their contexts.

```
POCK8S_IT_KUBECONFIG=... POCK8S_IT_FLUX_CONTEXT=... POCK8S_IT_FLUX_REGISTRY=... POCK8S_IT_FLUX_GIT=... ./gradlew :app-android:testDebugUnitTest --tests '*LivePacksTest*'
POCK8S_IT_KUBECONFIG=... POCK8S_IT_CERT_MANAGER_CONTEXT=... ./gradlew :app-android:testDebugUnitTest --tests '*LiveCertManagerPackTest*'
POCK8S_IT_KUBECONFIG=... POCK8S_IT_CNPG_CONTEXT=... POCK8S_IT_CNPG_STORE=... POCK8S_IT_CNPG_BARMAN_CLOUD=1 ./gradlew :app-android:testDebugUnitTest --tests '*LiveCloudNativePgPackTest*'
POCK8S_IT_KUBECONFIG=... POCK8S_IT_ARGO_CD_CONTEXT=... POCK8S_IT_ARGO_CD_GIT=... ./gradlew :app-android:testDebugUnitTest --tests '*LiveArgoCdPackTest*'
POCK8S_IT_KUBECONFIG=... POCK8S_IT_CILIUM_CONTEXT=... ./gradlew :app-android:testDebugUnitTest --tests '*LiveCiliumFixturesTest*'
```

### Dependencies

Everything that Gradle resolves, for the app, kube-kmp among it, and for build-logic, is checked against the SHA-256 sums in
`gradle/verification-metadata.xml`. No key and no group is trusted; only `-sources.jar` and `-javadoc.jar` files, which an IDE
downloads, are exempt. Not covered are the Android SDK packages, the JDK and the actions, which are pinned by commit. After a change
of a version, of a plugin or of Kotlin, write the sums again on Linux with empty caches, without `kubekmp.local`, and review the diff
before you commit it:

```
tmp=$(mktemp -d -p ~/.cache)   # on disk: the fresh Gradle home holds several GB
GRADLE_USER_HOME=$tmp/gradle KONAN_DATA_DIR=$tmp/konan ./gradlew --no-daemon --write-verification-metadata sha256 \
  help clean build detektCheck koverHtmlReport writeSbom assembleAndroidTest assembleAndroidDeviceTest
rm -rf "$tmp"
./gradlew clean                # the outputs still name files of the deleted Gradle home
```

Empty caches matter: a Gradle home that has been used skips POMs that a fresh CI runner downloads. The command adds sums and keeps
the old ones. To drop what is no longer used, empty `<components>` first and keep `<configuration>`: a sum that nothing needs turns the
vulnerability scan red for a library that is not there. `aapt2` and the Kotlin/Native distribution differ per operating system. Never
add a sum without knowing why the file changed; a failed check writes what it missed to `build/reports/dependency-verification`.

The sums say that a file is the one that was downloaded when they were written, not who made it. For kube-kmp
`tools/check-library-signatures.py` says that: it downloads the files these sums belong to and checks their signatures with the key in
`gradle/kube-kmp.asc`. CI and the release workflow run it.

Robolectric's Android jars come through Gradle too, so no test downloads anything. A Robolectric test on a new SDK level needs the
version of `android-all-instrumented` in the catalog and in the list `robolectricAndroidAll` of `app-android/build.gradle.kts`.

Renovate proposes updates (`renovate.json`): a version that is a week old, a security fix at once, and nothing is merged by itself.
It may not write the sums; then its pull request fails until you have written them as above. Ktor and OkHttp, which the tests use,
stay at the versions of kube-kmp, and are raised by hand together with it.

The build reads what the release APK is built from. A library under a licence that `Licences` in build-logic does not allow, or
another one than the licences screen says, fails it, and so does a jar that is added as a file, or a library that the code does not
use: the root build file lists the few that are needed all the same. `writeSbom` lists them for a release. The workflow
"Vulnerabilities" looks them up, and what the build itself uses, on pull requests and each week. The same by hand:

```
./gradlew writeSbom
mise exec -- osv-scanner scan source --offline-vulnerabilities --download-offline-databases --no-resolve \
  --config app-android/osv-scanner.toml --lockfile app-android/build/outputs/sbom/pock8s-<version>.cdx.json
mise exec -- grype sbom:app-android/build/outputs/sbom/pock8s-<version>.cdx.json --config app-android/grype.yaml --fail-on negligible
```

Grype knows the C code in the native libraries. Its database takes some 4 GB; `GRYPE_DB_CACHE_DIR` and `TMPDIR` say where.

A finding in what the app ships is fixed before the next release. Where R8 leaves the code at fault out of the APK, it may be accepted
for a time in `app-android/osv-scanner.toml`; one in the build's own tools in `gradle/osv-scanner.toml`. Each has a reason and a date.
One in SQLite or LibTomCrypt goes to `app-android/grype.yaml`, with the version it was looked at for.

### Workflows and releases

Actions are pinned by commit, with the version in a comment, and they match the pins of kube-kmp. To update one, resolve the tag of the
release to its commit (`git ls-remote https://github.com/<owner>/<repo> refs/tags/<tag>`, and its `^{}` line for an annotated tag).
`actionlint` and `zizmor` check the workflows, in the hook and in CI. The step "Fit the build into the runner" stands in three workflows;
keep the copies the same. `release.yml` builds a pushed version tag and leaves the unsigned APK and the unsigned bundle for Google Play in a
draft release; the maintainer signs both on their own computer with `scripts/release.sh`. No workflow signs or needs a secret. A release or
upload key, its password or the service account for Google Play never enters the repository, GitHub, a log or a command line.
`gradlew build` makes no bundle; `:app-android:verifyBundleIsRelease` makes one, unsigned, and compares it with the release APK, as CI does.
`scripts/` and `tools/sign-*.py` with their tests are the same in poctos but for the names: change both.

Two builds of one commit give the same unsigned APK ([docs/RELEASING.md](docs/RELEASING.md), "Reproduce a release"). So no date,
path, commit, host name or anything else of the machine may enter a resource, an asset or the code. After a change of the Android
Gradle plugin, of Kotlin or of a code generator, compare two builds of different folders with `tools/compare-apks.py`.

## Modules

| Module | Content | May depend on |
| --- | --- | --- |
| `domain` | Model, ports, use cases, and the rules of the writes. Pure Kotlin: no platform code, no YAML, no JSON | coroutines, the Metro runtime |
| `domain-testing` | Hand-written fakes of every port, `TestTime`, fixtures, `EditRig` (the edit use cases on fake sessions, for screen tests). Tests only | `domain` |
| `navigation` | Serializable `Route`, `DrillStack`, `Navigator` | `domain`, kotlinx.serialization |
| `descriptors` | The descriptor model, parser, JSONPath subset and engine, the built-in packs (`packs/`) and the published schema (`schema/`). It reads no YAML: `data-kube` hands it trees with lines. The app loads the packs at start, off the main thread (`DescriptorStartup`). A list row keeps of its object only the subtrees the paths of the descriptor's columns and health rules start with (`KeptFields.plan` in `domain`), never a Secret's, and the engine reads only those | `domain`, kotlinx.serialization JSON |
| `terminal-core` | The terminal emulator: UTF-8 decoder, ANSI parser, screen and scrollback, key and paste encoder | nothing |
| `data-db` | The encrypted database: clusters, the settings document of each, identities, consent, navigation state, the logs, the discovery cache | `domain`; JSON for the settings document only |
| `data-vault` | Android only: the vault on the Keystore, client certificate keys, the key of the database, the biometric prompt and its proofs | `domain` |
| `data-kube` | The gateway: sessions, the connection probe, the kubeconfig reader, OIDC login, discovery, live tables, objects, events, logs, YAML, schemas, access reviews, the sealing of a manifest's Secrets, and the one mapping from `KubeException` to `KubeFailure`. It sends no write itself. JVM target, which Android uses | `domain`, `data-kube-writes`, `kube-kmp` |
| `data-kube-writes` | The write channel, the only code that sends a write, opens an exec or forwards a port to a cluster. JVM target | `domain`, `kube-kmp` |
| `data-helm` | The decoder of Helm's stored releases: base64, gzip (java.util.zip on the JVM) and JSON, each within `HelmLimits`, and the bounded YAML emitter of the values (no YAML library). Reads no cluster, sends nothing. JVM target | `domain`; of the libraries only coroutines and JSON |
| `data-observability` | The decoders of metrics-server's answers (node and pod usage and the APIService's condition, within `MetricsLimits`) and of Prometheus's query API (matrix and vector results, within `PrometheusLimits`). Reads no cluster, sends nothing. JVM target | `domain`; of the libraries only JSON |
| `ui-kit` | The design system, `UntrustedText`, and the confirmation sheet, the only maker of a `Confirmation` | `domain`, Compose |
| `ui-testing` | `ScreenshotMatrix`, `RecreationTester`, `MarkingKeyboardPrivacy`. Tests only | `domain`, `navigation`, `ui-kit` |
| `feature-shell`, `-palette`, `-clusters`, `-resources`, `-detail`, `-access`, `-logs`, `-terminal`, `-portforward`, `-settings`, `-helm` | The screens: the shell with Home, the pickers and the lock screen; the command palette; adding and setting up clusters; lists; detail, YAML, edit and apply; My Access; logs; the terminal; port-forward; settings and licences; Helm releases | `domain`, `navigation`, `ui-kit`; `feature-terminal` also `terminal-core` |
| `data-demo` | The demo cluster: `DemoSessionFactory`, which stands in front of the gateway and answers for the demo's id alone from memory, its row, and the action log that leaves it out. Checks tickets and grants as the gateway does. Opens no connection; a port-forward listens on the loopback address. JVM target | `domain`; of the libraries only coroutines |
| `app-android` | The Android shell, the Metro graph, the platform services, the app lock and the exported entries | everything; `domain-testing` in tests only |
| `branding`, `site` | The logo and its generators; the website and the guide. Not part of the Gradle build | |

- Dependencies point inward: features and adapters depend on `domain`, never on each other. Features call use cases only.
- `checkModuleDependencies`, part of `check`, enforces the last column. A module is classified by its name (`data-*`,
  `feature-*`, `app-*`); a name that fits no layer fails. A new kind of module goes into `ModuleDependencyRules.kt`.
- Only `data-kube` and `data-kube-writes` know `kube-kmp`. `data-helm` decodes Helm's releases and knows no client: the gateway reads
  the storage Secrets, the domain hands their value to the decoder and seals the manifest. `data-observability` does the same for
  metrics-server's and Prometheus's answers. Only `app-android` depends on `descriptors`, and only `ui-kit`, the features
  and the app may use `terminal-core`.
- A use case is one class with one `operator fun invoke`, ports in its constructor and a test class of its own. Metro wires
  everything at compile time: `AppGraph` holds what there is once, `ClusterGraph` what belongs to one open cluster, at most three at a
  time, and goes at a lock, a removal or when another cluster takes its place.
- State flows one way: intent, use case, state. The view models of a route live in the route's own store (`RouteViewModels`), kept
  through rotation and the death of the process and cleared when the route leaves the stack; never in the store of the activity.
- The root build file reads the model through `modelRead(users) { … }` before any task runs, and a task's inputs evaluate only
  `taken()`. Under `org.gradle.parallel` a provider that reads the model while tasks run races with other modules, and an empty
  answer broke the fence once. So no such provider may reach a compile task, a compilation or a task container.

## Product rules

- Secure by default: no analytics, no crash upload, no account, no relay server.
- Credentials live in the vault only. Never in the database, never in a log.
- The contents of a Secret are never written to disk, not even in a snapshot.
- Nothing is hidden silently. A kind that is forbidden sits behind a visible counter row, an action that is forbidden stays visible and
  disabled with the missing permission. What the app says about RBAC is a comfort; the API server decides.
- A cluster is behind a write window and read-only until that is open. No code path may bypass `ActionGuard`, the command palette
  included.
- Delete is never a swipe and never without a confirmation.
- Descriptors are data: no scripting, no expression language, one declared API call per action. Every feature works on unknown CRDs
  first, descriptors only add comfort.

## Writes

A write changes a cluster, and trust decides which cluster answers. A change to either needs an issue and a decision before the code,
its own section in the spec, a test for every rule it touches, and a description in the pull request of what can now be sent, to whom,
and what happens when it fails. Expect a slower review than for anything else. The spec's
"Production guard rails" and "Security model" have the whole design.

The fence around the writes, so that no other code can send one:

- **One channel.** Only `data-kube-writes` declares kube-kmp's writes artifact and opts in to its marker `KubeWriteApi`. Every send
  checks that the guard of the app's graph issued the ticket, takes the ticket once, and goes out on a writer built in `writerFor`
  alone, with a `TicketCheck` that kube-kmp asks before every attempt and every connection of a forward: the confirmed server
  (`SERVER_CHANGED` if not), exactly the rendered request (`TICKET_REFUSED`), the ticket still good (`LAPSED`), and the first attempt
  only (`RETRY`). Metro builds the channel once; its constructor is private, and tests use `KubeWriteChannels.forTests(guard)`.
- **What is sent** is the body the dry run showed, byte for byte, never rendered again. `EditBodies` refuses one that is not canonical,
  holds the token of a masked value or names another object. A new object of a manifest is looked up first, and nothing is sent when it
  exists.
- **What comes back** never shows the value of a Secret: `SecretValues` takes them out of every text of the server. Whether admission
  refused a write is judged once, on the server's own answer, before that. A write whose answer is lost is told and logged as unknown,
  and never sent again.
- **The compile classpath.** `checkCompileClasspaths` judges what every compilation really resolves: the writes artifact only in the
  write channel, no test output and no marker of the test fixtures in a main compilation. `data-kube` and `data-kube-writes` build for
  the JVM only.
- **Canaries.** `checkWriteFence` compiles the snippets in `build-logic/src/main/resources/writeFence/<module>/` and requires the
  errors that each `// expect: ID` line names. What must fail is in `data-kube` and `feature-terminal`, and the twins in
  `data-kube-writes` must compile. A snippet without `// expect:` in a corpus that must fail is an error. `WriteFenceReportsTest` pins
  the size of each corpus and which must fail (`MUST_FAIL`).
- **The channel's inside.** `WriterBytecodeTest` reads the compiled classes: one writer, with a `TicketCheck`. The committed ABI dump
  (`data-kube-writes/api/`) shows that no public declaration names a type of the writes artifact. After a deliberate change run
  `updateKotlinAbi` and commit the dump; `./gradlew updateKotlinAbi build` works in one go.
- **Confirmations.** Only the confirmation sheet of `ui-kit` makes a `Confirmation`. The constructor of each kind carries the internal
  marker `ConfirmationMaker`; the build file of `ui-kit` opts in by a flag, and the root build file does it for test compilations.
  Never add the flag to another module or name the marker in a source. Every kind is a final class with a marked constructor, never a
  data class, whose `copy` would skip it, and never an object. `checkConfirmationFence` compiles forgeries in `feature-terminal`, which
  must fail, and their twins in `ui-kit`; `CONFIRMATION_SNIPPETS` pins both.
- **Suppressions.** Name a suppressed diagnostic only as a plain literal in upper case (`@Suppress("DEPRECATION")`). The compiler
  matches the name in any case but turns a suppressed error into an error only for the upper-case spelling. So
  `WriteGateArchitectureTest` refuses every other spelling, and any suppression of a visibility, an opt-in or a `DEPRECATION_ERROR`
  error in any case. The names of detekt's rules that it lets pass are listed there.
- **A new setting of one cluster is a member of its settings document**, not a column or a table: a property with a default in
  `ClusterSettings` and its member in `ClusterSettingsCodec`, by the rules of `docs/spec.md`, "Cluster settings document".
  A setting that needs re-authentication does not belong there. `ClusterSettingsArchitectureTest` names the members and the
  use cases that write.
- **No `expect` or `actual` in main code outside `domain`**, but for `DriverLock` in `data-db`, `portForwardPort` in
  `data-kube-writes`, and `platformKeyStamps` and `platformObscuredTouches` in `ui-kit`: common code calls an expected constructor without its marker, so an alias would make a confirmation. A new one
  needs a reviewed entry in `noMainCodeOutsideTheDomainAliasesAnExpectedClass`.
- Build files can defeat all of this, so a change to one is always reviewed by a person.

## The demo cluster

`data-demo` answers for the demo cluster by hand, so a change to the app often needs its part there. Run `./gradlew :data-demo:jvmTest`
for the module, and `./gradlew :domain:jvmTest` for the scans of `WriteGateArchitectureTest`.

- **A new kind** the demo shall have: a class of `DemoObject` (the compiler then asks for its fields in `DemoContent`), its objects in
  `DemoWorld`, its type in `DemoCatalog`, its columns in `DemoTables`, and the right to read it in `DemoAccess`.
  `theAccountHasExactlyTheseRights` holds the list of rights and changes with it. If Home samples the kind, `DemoSession.summary` has to
  answer for it, or Home shows a gap. A kind the demo does not have needs nothing.
- **A new action.** For a new `StandardChange` the compiler stops in `DemoWrites`: carry it out in `DemoChanges`, or refuse it. What the
  demo refuses, its account may not do (`DemoAccess`), so that the app shows it disabled with the missing permission.
- **A new action of a pack** on a kind of the demo: the demo takes no patch by its text but the one of `DemoRenewal`. Leave its permission
  out of `DemoAccess`, or do the same for it.
- **A new port of `ClusterSession`, or a new method of one.** A port with a default answers "not available" for the demo by itself. Decide
  whether that is right. `theVisitKnowsEveryPortOfASession` fails until the visit in `DemoOpensNoSocketTest` uses the port; give a new
  method of a port its place there too. A new method of `ActionLogStore` that writes leaves the demo out in `DemoActionLog`.
- **A branch on `isDemo`** never stands in a step of a write; `noStepOfAWriteKnowsTheDemo` reads those steps. Prefer a right the account
  does not have, or the port's own answer. A screen may say that something is not offered.
- **Data** is made up and stays so: addresses from the ranges for documentation, hosts under `.invalid`, no date written down, no key.
  `DemoSourcesTest` holds that, and that nothing but the one listener's file can reach a socket. Logs, objects and events tell one story:
  read `DemoWorld` first.
- **Texts.** What works on the demo and what does not is in the guide (`site/content/docs/demo.md`) and in `docs/spec.md`, "The demo
  cluster".

## Secrets

- Every read but one masks the values of a Secret. The one is `ClusterSession.secretValues`, which only `RevealSecretValue` calls, on a
  `RevealGrant` of the graph's one `SecretReveals`, after a fresh authentication for one cluster and one Secret. A grant ends after two
  minutes, at a lock, in the background, at Hide and when its screen leaves, and its values are wiped. The annotation
  `last-applied-configuration` is not revealed; every other annotation of a Secret is masked and revealed like a value.
- An informer keeps what its source hands it, so the sources of a Secret's list and detail (`SecretSources.kt`) take the values off
  first. A new path that lists or watches Secrets does the same and gets a case in `SecretMemoryTest`.
- Grants, values, the factory, the authority and the use cases of the reveal are final classes with private constructors, never a data
  class and never open. `CapabilityFenceTest` holds forgeries of them, `WriteGateArchitectureTest` keeps each to its home.
- A value is shown inline only, never in a dialog, a sheet or a menu, and cannot be selected. It is copied only by the tap on Copy,
  through `TextCopier.copySecret`. It is never logged, put into an exception, a saved state, a `toString`, a test tag or an
  announcement. The security log gets one line per reveal, with the namespace and the name.
- A manifest's Secret is sealed when its text comes in. Only `SealManifest` takes a text in, and a paste into the editor goes through
  `SealManifest.inEditor`. `ManifestSeals` holds the values, and the lock drops them. A text whose values cannot be replaced for sure is
  refused whole. A sealed value is shown only through `RequestSealedReveal` and `RevealSealedValue`. A Secret inside another kind is
  not sealed. Overwriting a value does not reach the response body, the parsed object or the strings handed to a screen; do not claim
  more.

## What the app hands out and takes in

Each of these is one place in the code with a test that looks for a second one. Most are lists of words over the sources, not proofs; a
list is widened only with a case that shows the gap.

- **The clipboard.** Every sensitive copy has a deferred clear. It runs from `MainActivity.onWindowFocusChanged`, never from a
  composition, and counts its 60 seconds on elapsed realtime. The only clear without a look at the clipboard (`clearUnseen`) is for a
  clip known to be the app's while the device is not interactive; it has four callers, the focus lost as the screen goes off, the
  screen-off broadcast, the lock and the timer. Never clear blindly anywhere else. The claim that a clip is the app's ends at a focus
  lost while interactive and when the app goes to the background. "Copied" follows `sensitiveCopyHeld` and goes with it
  (`ClipboardFocusWiringTest`, `SensitiveClipboardTest`).
- **The lock.** The lock screen asks for its prompt only once its window has the focus, or at a resume while the view has it
  (`LockGate`). When the prompt closes, for any reason, a clear that is due is tried again, always with a look. No refresh of a login
  starts once a lock began; a lock waits a moment for one already sent, except at screen off, at the device's lock and at a return after
  the device slept.
- **The keyboard.** A field of technical text goes inside `PrivateKeyboard`, which sets Android's flags for no personalised
  learning and no suggestions, with a `MarkingKeyboardPrivacy` test; a field of names or commands that never takes prose
  passes `keysOnly`, which also asks for a visible password's keyboard. They are requests: Gboard still showed suggestions
  with the two flags alone, so no text may promise that none appear. Fields of digits only and password fields stay outside.
- **A picked file.** `DocumentReader`, one for the app, reads it after the unlock, within 30 seconds, two reads at once, and zeroes the
  bytes on every way out but the handover. An exception of the provider is caught in the read, as it would end the app.
- **The scanner.** `QrScanActivity` is not exported, sets `FLAG_SECURE` itself and opens only while `scanWanted` holds. It ends at its
  stop, at a pause with the screen off and at a decode, and releases the camera at that moment. `ScannerArchitectureTest` keeps the
  scanner and the file readers free of any way to keep or send what they read; those files hold no raw string and no import alias.
  poctos has the same scanner, reader and test: a change belongs into both.
- **The import.** The review shows the server of a context whole: it never gets a `maxLines`.
- **Open from another app** (the spec has a section of that name). `OpenClusterActivity` is exported and takes one action with the
  category `DEFAULT` only: no data, no `BROWSABLE` and no permission, as poctos looks for an entry without one. It reads one array of
  strings on a copy of the extras whose class loader loads nothing, never sets a result, never reads the referrer, and starts
  `MainActivity` with the launcher's intent, never with `CLEAR_TOP`. `RequestedServer.parse` checks the addresses.
  `ClusterOpenRequests` holds one request in memory, for 60 seconds or the phone's longer time to act, and hands it out only while unlocked. A screen that holds input
  always asks first: add a new route of that kind to `Route.holdsInput` in `ShellState.kt`. The names of the action and the extra stand in
  poctos's `AndroidPock8sApp` too.
- **The web** (the spec, "Links to the web"). `WebLink` lists the only pages the app links to, and `AndroidWebBrowser` is the only code
  that opens one, with nothing but the address. A new address, or a new way to the web, needs a decision first.
- The exported components are `MainActivity`, `LoginLinkActivity` and `OpenClusterActivity`, and only `LoginLinkActivity` takes a link
  (`verifyReleaseManifest`).

## Screens

- Status is never shown by colour alone; use the six states of `HealthState`.
- The accent is Kubernetes blue, close to the blue of "in progress": only for what the spec lists ("Status language"), never for a
  heading, a link, a field name or a plain icon. Use `TextAction` for a text action, `RowAction` inside a row, `ToggleChip` for a chip
  that can be selected and `selectedRow` for a selected row, never Material's `TextButton` or `FilterChip`. A divider names
  `colors.line`. `Pock8sColorsContrastTest` measures the tokens.
- Text from a cluster goes through `UntrustedText`. Other text lives in `composeResources/values/strings.xml` of its module, never in
  the code.
- Tablets are first class: the layout follows the window size class, and a stretched phone layout is a defect (the spec's "Tablet
  requirements"). A window under 480 dp high, a phone held sideways, is compact whatever its width. Rotation, resizing and split
  screen keep the scroll position, the selection, the filters and what runs.
- A tap that is itself a decision (reveal, trust, allow, open a write window, or send a write without a sheet) goes in
  `ObscuredTouchGuard` and in the list of `ObscuredTouchArchitectureTest`. The confirmations have it built in.
- A page of the cluster screens shows its notice through `ClusterPage(notice = ...)`, above the part that scrolls.
- A text field whose value a view model holds goes through `rememberFieldText`: the field owns its text, and a late answer to an
  earlier letter never comes back into it. Each change carries a number (`edit` in the intent); the model stores the highest
  it has heard in the same value as the text and hands it back (`typed` in the state). It never goes back, also not when
  the model clears or resets the text. A field that keeps its text in the composition needs nothing.
- A view model that normalises a text (digits, capitals, a length) hands the same function to its field as `clean`, so the
  field never shows what is not used.
- A sheet, a picker or a question over a screen is an `Overlay`, or a dialog or menu of the platform: Back closes it before the screen.
  A panel drawn any other way calls `LocalSystemBack` itself. Each has a test that presses Back (`BackTester`).
- A list's ages run by one clock that only their own text reads (`LocalListClock`); nothing else is composed each second. They
  count on the monotonic clock from what the server's cell said when the row was read. An object's time refines the cell's words only
  within the 10 seconds an answer may take; where it does not agree, words exact to the second run by themselves and coarser ones stay.
- A screen with a field, and a sheet, pad only by the part of the keyboard above the dock (`aboveKeyboard`), never by `imePadding` alone,
  which leaves a band of the dock's height. The panel of sealed values shares its height with the editor by the rules that
  `ApplySealedLayoutTest` measures; keep the lines of the editor when you change it.

## Tests

- Fakes of ports are written by hand; no mocking library. Common code is tested in `commonTest`, and in `jvmTest` only where a test
  needs the JVM.
- Every screen has goldens at compact, medium and expanded width, in light and dark (`ScreenshotMatrix`).
- A screen that holds state has a test of its recreation: `RecreationTester` for what the UI saves, as the `StateRestorationTester` of
  Compose is not there on the desktop, and a second view model on the same `SavedStateHandle` for the rest.
- A test that reads files outside its module declares them as inputs of its task in the root `build.gradle.kts` (`repositoryFiles`,
  `licenceFiles`, `kotlinFiles`). Otherwise the build cache hands back an old pass.
- A budget is no limit in seconds, as a busy computer is two to three times slower. `Budget`, a copy in the `desktopTest` of each module
  that has one, counts the items a list composed and compares the allocated bytes and, with a wide limit, the CPU time of a big input
  with those of a small one. Common code uses `WallBudget` of `domain-testing`.
- A UI test counts as hung after `ScreenshotMatrix.TEST_TIMEOUT`, which the root build file sets for the `runTest` that Compose puts
  around it as well.
- A regex runs on ICU on Android, not on the JDK's engine. Escape every `{`, `}` and `]` that is meant literally. Use no `\p{..}`,
  `\h`, `\R`, `\X`, class intersection, unbounded lookbehind, back reference beyond the groups, or `[:` in a class. `\d \w \s \b` and
  `(?i)` are Unicode-aware there, so a validator spells `[0-9]`. `AndroidRegexArchitectureTest` walks every regex by these rules and
  keeps `RegexDeviceTest.PATTERNS` equal to them: paste the list it prints.
- No real kubeconfig, token or key is ever read, printed or committed. A made-up one that gitleaks takes for real gets its exact text
  into `.gitleaks.toml`.

## The website

`site/` is the website with the user guide (Hugo, with a vendored theme); [site/README.md](site/README.md) has the details.
`cd site && hugo server` shows it, and `site/check-offline.sh` builds it without network and checks it. Describe only what is built.

## Style

- Kotlin official style, lines of at most 140 characters, trailing commas, no wildcard imports: ktlint checks it, with the rules in
  `.editorconfig`. The commit that brought the old code into this form is in `.git-blame-ignore-revs`, which GitHub reads by itself;
  for your own `git blame` say `git config blame.ignoreRevsFile .git-blame-ignore-revs`.
- KDoc says why, not what. No comment repeats the code.
- Comments and documents are plain, short English and say what is true today.
- Names are lowercase: pock8s, poctos, kube-kmp.
