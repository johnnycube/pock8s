# Releasing pock8s

A release is a `v<version>` tag in this repository, signed by the maintainer. Pushing it starts
`.github/workflows/release.yml`, which checks the tag, tests and builds the APK, waits for the maintainer's approval, signs
and verifies the APK and publishes it as a GitHub Release. Obtainium follows those releases. Nothing is
published to a store yet.

kube-kmp has its own versions. Every release is built against the kube-kmp tag named in `.github/kube-kmp-ref`, never
against a branch. Up to 0.1.4 the two repositories had the same tags (pock8s 0.1.4 was built with kube-kmp `v0.1.4`);
pock8s 0.1.5 is built with kube-kmp `v0.2.0`, pock8s 0.2.0 with kube-kmp `v0.3.1`, pock8s 0.3.0 with kube-kmp `v0.4.0`, and pock8s 0.4.0 with kube-kmp `v0.5.0` (the 0.4.1 that was never tagged used it too).

F-Droid is not part of 1.0: it is to follow later, and then carries the same signature as the GitHub releases, through reproducible builds
(`docs/ROADMAP.md`, "Distribution and signing"). Google Play is not part of 1.0. If it follows later, it gets its own
key, Play App Signing with a key that Google generates plus a separate upload key; the release key below is never
uploaded to Google.

## The release key

| What | Where |
| --- | --- |
| Keystore | PKCS12, alias `pock8s`, kept outside the repository by whoever releases |
| Password | the same password protects store and key; kept in a file of mode 0600 beside the keystore, or wherever `POCK8S_RELEASE_KEYSTORE_PASSWORD_FILE` says |
| In CI | the secrets `RELEASE_KEYSTORE_BASE64` and `RELEASE_KEYSTORE_PASSWORD` of the environment `release` |
| Certificate SHA-256 | `EA:CA:20:7A:7A:F7:B7:1D:02:79:74:80:7C:2C:44:AC:34:63:B6:6C:8B:4D:6F:98:3B:1B:14:D5:33:60:05:E7` |

The build has no place of its own to look for a key. Each setting is a Gradle property (`-P` or
`~/.gradle/gradle.properties`) or an environment variable of the same name. They are for a build on the computer of whoever
holds the key; the release workflow signs with `apksigner` and not with Gradle:

| Setting | Meaning |
| --- | --- |
| `POCK8S_RELEASE_KEYSTORE` | The path of the keystore, outside the repository. Needed to sign |
| `POCK8S_RELEASE_KEYSTORE_PASSWORD_FILE` | A file with the password; without this setting the keystore's path plus `.password` |
| `POCK8S_RELEASE_KEYSTORE_PASSWORD` | The password itself; wins over the file. Prefer the file: a value on the command line ends up in the shell history and the process list |
| `POCK8S_RELEASE_KEY_ALIAS` | The alias; `pock8s` without this setting |

In a Gradle build only the task `releaseApk` signs, and only when the command line names it in full, as `releaseApk` or
`:app-android:releaseApk`. Every other build (`./gradlew build`, `assemble`, `assembleRelease`, a sync of the IDE)
packages an unsigned APK, `app-android-release-unsigned.apk`, and opens neither the keystore nor the password file,
also on the machine that holds the key. A release-signed APK installs over the real app and keeps its vault, so a
build of a working tree, an unreviewed branch included, must not leave one behind by accident. An abbreviated task
name (`relApk`) counts as another build: it reads no key, and the build stops before its first task and says to use
the full name. The key and the task go together the other way round too: a command that names `releaseApk` without
running it, as `assembleRelease help --task releaseApk` does, reads the password file and then stops before its first
task, so the settings above sign nothing but a build that runs `releaseApk`.

What a build that names `releaseApk` does with the settings (`ReleaseSigning` in `build-logic`, wired in
`app-android/build.gradle.kts`):

- **Keystore found:** the release APK is signed with APK Signature Scheme v2 and v3. v1 (JAR signing) is off,
  because every Android version since 7 verifies v2 or v3 instead and minSdk is 30; v4 is off, it only serves
  incremental installs from a computer. The whole command signs: in `./gradlew clean build
  :app-android:releaseApk`, `build` packages that same signed APK.
- **No setting** (every contributor): the build stops before its first task, because `releaseApk` needs the release
  key. A keystore somewhere on the machine is not looked for.
- **A setting is present but cannot sign** (`POCK8S_RELEASE_KEYSTORE` not set beside another setting, a missing
  keystore, no password, a password file that is empty or cannot be read): `packageRelease` fails in `checkReleaseSigning` with the reason. The build never falls back to an
  unsigned APK when signing was asked for.

`releaseApk` copies the signed APK to `app-android/build/outputs/release/pock8s-<version>.apk` and writes
`pock8s-<version>.apk.sha256` and `pock8s-<version>.cdx.json` ("The SBOM") beside it. The packaging step leaves the same signed APK in
`app-android/build/outputs/apk/release/`, until the next build of the release variant replaces it with the unsigned
one.

A build that names `releaseApk` reads the password at configuration time and hands it to the Android Gradle plugin;
no other build reads it. It is never printed, never put into `BuildConfig` or resources, and
`ReleaseSigning.Key.toString()` leaves it out. After a signed build of 0.1.0 it was found nowhere in `build/`,
`.gradle/` or the build log. The configuration cache is off in this repository; if it is ever turned on, Gradle keeps
the password in its encrypted cache under `.gradle/configuration-cache`. Keystores and password files are git-ignored
(`*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `*.password`) as a second line; they belong outside the repository anyway.

### Backup

Losing the key means no update can ever be installed over an existing installation: every user would have to
uninstall, which deletes the vault and all imported clusters. A leaked key lets anyone ship an "update". The copy in
the GitHub secrets cannot be read back, so it is no backup. So:

- Keep two offline copies of `release.jks` (for example an encrypted USB stick and a second one stored elsewhere)
  and keep the password apart from them, in a password manager. Never put either into a cloud drive, a repository
  or a chat; the secrets of the environment `release` are the only online copy.
- After making a backup, check it: `keytool -list -v -storetype PKCS12 -keystore <backup>/release.jks` must show the
  alias `pock8s` and the certificate SHA-256 above.
- If the key is ever leaked, stop releasing with it, delete the secrets and rotate it with `apksigner rotate`: the
  signing lineage that the v3 scheme carries lets installed apps accept updates signed with the new key. A lost key
  cannot be recovered or rotated.

## Settings on GitHub

These settings are what keeps anybody else from a release. The checks in the workflow are not: GitHub takes the workflow from the
tagged commit ("Who may sign a tag"). They are made before the first tag is pushed. GitHub refuses some of them for a private
repository on a free plan.

- **Ruleset for `main`:** no deletion, no force push.
- **Ruleset for the tags `v*`:** only the maintainer may create one, nobody may move or delete one.
- **Environment `release`:** the maintainer as required reviewer; "Prevent self-review" off, or the only maintainer cannot
  approve; no bypass by administrators; deployments from tags `v*` only, from no branch; the two signing secrets, and those
  nowhere else ("Secrets"). Make the environment before the tag: GitHub otherwise creates it at the first run, without a
  reviewer.
- **Actions, General:** only actions pinned to a full commit; approval for every run of an outside contributor; the workflow
  token reads only; Actions may not create or approve pull requests.
- **Security:** private vulnerability reporting, secret scanning and push protection on; CodeQL's default setup off, as
  `codeql.yml` does its work.

### Secrets

The maintainer sets them; no workflow creates or prints them.

| Secret | Where | Content | Used by |
| --- | --- | --- | --- |
| `RELEASE_KEYSTORE_BASE64` | environment `release` | `release.jks`, base64 | the job `sign` of `release.yml` |
| `RELEASE_KEYSTORE_PASSWORD` | environment `release` | the store and key password | the job `sign` of `release.yml` |
| `KUBE_KMP_DEPLOY_KEY` | repository | private half of a read-only deploy key of johnnycube/kube-kmp | `ci.yml`, `release.yml`, `verify-release.yml`, `vulnerabilities.yml` |

Every workflow on every branch can read a repository secret, so the two signing secrets are none. As secrets of the
environment they reach only a job that names it, for a tag `v*`, after the approval. A pull request from a fork gets no
secret at all, and no workflow here uses `pull_request_target`.

1. Set both in the environment:

   ```
   base64 -w0 "$POCK8S_RELEASE_KEYSTORE" | gh secret set RELEASE_KEYSTORE_BASE64 --env release --repo johnnycube/pock8s
   gh secret set RELEASE_KEYSTORE_PASSWORD --env release --repo johnnycube/pock8s < "$POCK8S_RELEASE_KEYSTORE.password"
   ```

2. Delete them from the repository secrets, where the release workflow up to 0.4.0 read them. GitHub cannot move a secret, only
   hold a second one, and the old workflow is still in the old tags: whoever can write to the repository could start it there and
   have the key without an approval.

   ```
   gh secret delete RELEASE_KEYSTORE_BASE64 --repo johnnycube/pock8s
   gh secret delete RELEASE_KEYSTORE_PASSWORD --repo johnnycube/pock8s
   ```

3. Look: `gh secret list --repo johnnycube/pock8s` shows neither name, and with `--env release` it shows both.

`ci.yml` and the job `check` of `release.yml` name no environment, and fail if they can read one of the two.

`KUBE_KMP_DEPLOY_KEY` is needed only for a kube-kmp that is not public. Without it the workflows read kube-kmp with their own
token, which can read public repositories. Once kube-kmp is public, delete the secret (`gh secret delete KUBE_KMP_DEPLOY_KEY
--repo johnnycube/pock8s`) and the deploy key in kube-kmp's settings: every workflow on every branch can read it.

```
ssh-keygen -t ed25519 -N "" -C "pock8s CI, read-only" -f kube-kmp-deploy
gh repo deploy-key add kube-kmp-deploy.pub --repo johnnycube/kube-kmp --title "pock8s CI (read-only)"
gh secret set KUBE_KMP_DEPLOY_KEY --repo johnnycube/pock8s < kube-kmp-deploy
shred -u kube-kmp-deploy kube-kmp-deploy.pub
```

`gh repo deploy-key add` creates a read-only key unless `--allow-write` is given; do not give it.

### Who may sign a tag

`.github/allowed_signers` holds the public SSH keys whose signature on a tag is accepted. The check reads the file from `main`,
not from the tagged commit, so it accepts no tag by a key that was taken out of it. To change a key, change the file on
`main` first. The tag of kube-kmp is checked against the same file.

The check holds for an honest tag only. GitHub runs the workflow as the tagged commit has it, and the workflow runs
`tools/check-release.py` of that commit. Whoever may push a tag `v*` can point it at a commit of their own whose check passes
always, or at an older commit of `main`, which has no such check. So it keeps the maintainer from releasing the wrong commit,
and stops nobody else. Two things do: the ruleset for the tags, and the approval of the environment `release`, given only after
the look that step 5 of "Release steps" describes.

## Release steps

1. **Prepare.** Both repositories are on `main`, clean, and CI is green. On `main` of this repository:
   `versionName` and `versionCode` in `app-android/build.gradle.kts` are the new version (see "Versions"),
   `docs/releases/v<version>.md` holds the release notes, `README.md` says what the release
   contains, and `.github/kube-kmp-ref` names the kube-kmp tag the app was tested against.
   `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` says in at most 500 characters what the release changes, for
   F-Droid. `tools/check-release.py` checks most of this; the workflow refuses a tag that it refuses, and a kube-kmp tag whose
   `version` differs.

   A new minor or major version also brings its guide to the website, in the same commit. When `docs/releases/v<version>.md`
   is there and `site/content` says nothing that stops being true with the release ("not yet", the roadmap), one command
   copies the guide and the screenshots it shows to `site/versions/vX.Y`, here `v1.0`, and makes it the version at the root
   of the website; the guides of the older versions stay under `/vX.Y/`. Then check and add it:

   ```
   site/shared/versions.py cut 1.0.0
   A11Y=require site/check-offline.sh
   git add site
   ```

   Pushing the tag deploys it; without the cut the deployment stops. A patch release needs no cut: the website reads its
   number and date from the tag. `site/README.md`, "Versions", has the details.

   For 1.0.0 the same commit also sets, on the website:

   - Before the cut, in `site/content`: `docs/roadmap.md` and its `description`, which speak of the way up to 1.0, and
     "pock8s is at 0.x" in `security.md`.
   - Before the cut, once the repository is public: the sentences that say it is not, or that the source is still to be
     published (`grep -rnE 'is private|is public|will be published' site/content`).
   - Once the repository is public, in `site/hugo.yaml`: `sourcePublic: true`, `codeRepository` under `seo.software` and the
     GitHub entry of the menu; the comments there have the lines.
   - After the cut, the guide of 0.4. Expected for 1.0.0 is to remove it; this is open until the maintainer confirms it:
     1. Delete `site/versions/v0.4/` and its line in `site/versions/versions.json`, with the comma that is then left at the
        end of the line before.
     2. Run `site/shared/versions.py config`.
     3. Run `A11Y=require site/check-offline.sh`, then `git add site`.

     To keep it under `/v0.4/` instead, the tag `v0.4.0` must exist in the repository that deploys. Without it
     `versions.py labels` stops the deployment of `v1.0.0`.

2. **kube-kmp.** If the release needs a kube-kmp change, release kube-kmp first: set its `version` in
   `build.gradle.kts`, tag the commit the app was tested against and push the tag. Its gate is a green run of its
   `compatibility.yml` for that commit (`../kube-kmp/docs/COMPATIBILITY.md`). Then put the tag into
   `.github/kube-kmp-ref` and build against it: `git -C ../kube-kmp tag -v v0.2.0` and a local `./gradlew build` with
   `../kube-kmp` checked out at the tag.

   ```
   git -C ../kube-kmp tag -s v0.2.0 -m "kube-kmp 0.2.0"
   git -C ../kube-kmp push origin v0.2.0
   ```

   Optionally run the app's CI against it first: `gh workflow run ci.yml -f kube-kmp-ref=v0.2.0`.

3. **Run the minified check** on an emulator, on the commit to be tagged and with kube-kmp at the tag in
   `.github/kube-kmp-ref` (see "The minified check").

4. **Check the commit, then tag it,** signed, check the tag, and push it. `tools/check-release.py` reads the commit, not the
   working tree; what it checks stands at its top.

   ```
   V=1.0.0
   git fetch --tags && tools/check-release.py "v$V" &&
     git tag -s "v$V" -m "pock8s $V" && tools/check-release.py --tagged "v$V" &&
     git push origin "v$V"
   ```

5. **Look, approve, and CI does the rest** (`gh run watch`). Before you approve, make sure that the run is the one of the tag you
   pushed. A green `check` proves nothing for a tag that somebody else made ("Who may sign a tag"):

   ```
   git fetch origin main
   git ls-remote origin "refs/tags/v$V^{}"     # the commit GitHub has for the tag
   git rev-parse "v$V^{commit}"                # yours: the same
   git merge-base --is-ancestor "v$V^{commit}" origin/main && echo "on main"
   ```

   The summary of the run must name that commit too, and the commit of the kube-kmp you tested against. Reject a run that you do
   not approve: it holds up every other release for up to 30 days.

   The jobs of `release.yml`:
   - `check` runs `tools/check-release.py --tagged`: the tag is signed by a key of `.github/allowed_signers`, names itself and a
     commit of `main`, and that commit has the notes, the version and a new `versionCode`. It also looks that there is no
     release yet, that the kube-kmp tag in `.github/kube-kmp-ref` is signed by a key of the same file and has its version, and
     that the signing secrets are no repository secrets. Nothing is built before.
   - `build` checks out that commit and the commit of that kube-kmp tag, and runs
     `./gradlew build detektCheck`, so tests, screenshots and lint gate the release. The APK it hands over is unsigned.
   - `sign` waits for the approval in the environment `release`. It runs neither Gradle nor anything else of this repository. It
     checks that the APK has the checksum `build` gave and that the key in the secret has the certificate above, signs with
     `apksigner` (v2 and v3) and deletes the key.
   - `verify` checks that the only signer is that certificate, that v2 and v3 signatures are present, that the APK is the
     unsigned one of `build` but for the signature (`tools/compare-apks.py`), and that it is `io.github.johnnycube.pock8s`
     with the tag's `versionName`. Then it writes the checksum.
   - `publish`, the only job with `contents: write`, checks that the files are the ones `verify` handed over and that the tag still
     names the commit, and runs
     `gh release create --verify-tag` with the notes file: not a draft and not a prerelease, because Obtainium skips
     prereleases by default, and with the APK as the only `.apk` asset, beside its checksum and its SBOM.
   - `attest` attests the APK and the SBOM ("What is attested").

   No job uses a cache.

6. **Check the published release:** download the APK and run the commands of "Verify" below. Optionally publish a
   release of the library too, for the kube-kmp tag in `.github/kube-kmp-ref` if step 2 made a new one. For pock8s
   0.1.5: `gh release create v0.2.0 --repo johnnycube/kube-kmp --notes "Built into pock8s 0.1.5."`

7. **Build it again and compare:** `gh workflow run verify-release.yml -f tag=v1.0.0` ("Reproduce a release").

A run that failed for a reason outside the code (a missing secret, a network error) goes on with "Re-run failed jobs", or
starts anew with `gh workflow run release.yml --ref v1.0.0`, as long as no release exists for the tag. `--ref` must be the tag:
a run from a branch is refused. If only `attest` failed, "Re-run failed jobs" is the way, for 7 days. A fix in the code needs a
new version; a tag is never moved.

The workflow in this form has not run on GitHub yet. As it comes from the tag, a fault in it cannot be repaired for that tag either.
So let a smaller version go through all six jobs, approval and attestation included, before a tag that matters.

### The SBOM

`pock8s-<version>.cdx.json` lists in CycloneDX what the release APK is built from: every library with its version, the
checksum of its file and its licence, the kube-kmp it was built with, and the fonts. Scanners read it, and so does the
workflow "Vulnerabilities". `./gradlew writeSbom` writes it, the same for the same source. It comes from the classpath
Gradle resolved, and the licences from the index of the licences screen, so there is no second list to keep. R8 leaves
out code that nothing calls, so little of a library may be left in the APK.

The native libraries contain code of other projects, which no POM names: SQLite, LibTomCrypt and LLVM's libunwind and
libc++abi in SQLCipher's, libyuv in CameraX's. `NativeParts` in build-logic lists them, and they are components inside their
library, SQLite and LibTomCrypt with version and CPE. CameraX does not say which libyuv it has, and the binary does not either, so that one has no version.

The workflow "Vulnerabilities" scans the list twice. OSV-Scanner covers the libraries from Maven and has no data for these
five. Grype goes by CPE and so covers SQLite and LibTomCrypt; a fix comes with a new SQLCipher. **No scan covers libyuv**,
as its version is not known, nor libunwind and libc++abi. Before a release, read <https://www.sqlite.org/cves.html> too: what SQLite's authors say of a
CVE is often more exact.

Two checks of every build hold the list: `verifyLicenceIndex` (each library is on the licences screen, and its own POM names
that licence) and `verifySbom` (each library that names itself in the APK, as AndroidX does, is in the list with that
version). `verifySbom` also reads the versions of SQLite and LibTomCrypt from every `libsqlcipher.so` of the APK, and fails
for a native library that nobody has looked into. Releases up to 0.4.0 have no such file.

libunwind and libc++abi come with the compiler, clang 14.0.7 of NDK r25: the library has no symbols for them, but their own
error messages ("libunwind: ...", "__cxa_guard_acquire detected recursive initialization") on all four processors, and the
compiler's version in its section `.comment`. `verifySbom` looks for these texts in every native library; no other has them.
Their licence, Apache-2.0 WITH LLVM-exception, asks for no notice for what a compiler put into a compiled program, so the
licences screen names them without a text of their own.

### What is attested

`release.yml` builds the published APK, so GitHub can say, signed, which workflow built it from which commit. The job
`attest` does that for the APK and the SBOM after the release is published. It is the only job that may sign such a
statement, and it runs nothing of this repository. GitHub attests for a private repository only in its Enterprise plan, so
the job is skipped in a private copy. It has not run yet: releases up to 0.4.0 have no attestation. For a later one anybody
can check a download:

```
gh attestation verify pock8s-1.0.0.apk --repo johnnycube/pock8s \
  --signer-workflow johnnycube/pock8s/.github/workflows/release.yml --source-ref refs/tags/v1.0.0
```

`--source-ref` belongs to it: whoever can write to the repository could change the workflow on a branch and let it attest any file,
but only the maintainer can make the tag. The check that counts stays the certificate of the signature ("Verify"). The
statement says where the APK was built, not that it holds what the source gives; for that see "Reproduce a release".

### Verify

With `$ANDROID_HOME/build-tools/37.0.0/` on the path:

```
sha256sum -c pock8s-0.1.0.apk.sha256
apksigner verify --verbose --print-certs pock8s-0.1.0.apk
apksigner verify --verbose --min-sdk-version 24 pock8s-0.1.0.apk
aapt2 dump badging pock8s-0.1.0.apk | head -1
```

- `apksigner`: "Verifies", v1 false, v3 true, one signer, and the signer's "certificate SHA-256 digest" equal to the
  fingerprint above (apksigner prints it in lower case without colons:
  `eaca207a7af7b71d027974807c2c44ac3463b66c8b4d6f983b1b14d5336005e7`). The first command reports v2 as false because
  it only checks what Android 11 and newer read, and they read v3; the second one, for older platforms, shows that
  the v2 signature is there and valid.
- `aapt2`: `package: name='io.github.johnnycube.pock8s' versionCode='1' versionName='0.1.0'`.
- Install it on a real device, unlock, import a cluster and browse it. The emulator is not enough: release builds
  refuse its software-only Keystore, so the app stops at the lock screen there ("Unlock failed"). "The minified check"
  runs the same code on an emulator; the real device is the part only it can answer.

### The minified check

R8 removes what the code does not call and renames the rest. Code that something finds by name at run time, a
serializer, a class that a library loads through `ServiceLoader`, breaks only when it runs, past the lock screen, which
the release APK never passes on an emulator. `app-android/proguard-rules.pro` says which libraries bring their own
rules and why the app needs none of its own beside them.

The build type `minified` is the release build for an emulator: the same sources, R8 run and rules, but its own
application id (`io.github.johnnycube.pock8s.minified`, "pock8s minified" in the launcher), the debug signature, and
`android:debuggable`, so the vault accepts the emulator's software Keystore and says so on the lock screen. The build
type itself is not debuggable, since R8 leaves its optimizations out of a debuggable one; the flag comes from
`app-android/src/minified/AndroidManifest.xml`. The build refuses to configure if the build type loses its application
id suffix or the debug signature, becomes debuggable or stops shrinking.

`verifyMinifiedIsRelease` builds both APKs and fails unless the minified one holds the files of the release APK byte for
byte: dex, native libraries, resource files and assets; all but the manifest, the resource table with the app's name, and
the signature. For those two it checks their source instead: `app-android/src/minified` may hold its manifest with the
debuggable flag and `res/values/strings.xml` with the app's name, and nothing else; `app-android/src/release` may hold
nothing outside `src/release/kotlin`, the code the minified build compiles as well, since a manifest or a resource there
would reach the release APK alone; and the two build types must have the same manifest placeholders and generated
resource values, from the DSL or a variant callback. It compares only the APKs that `output-metadata.json` names, those
of the last build: an unsigned release APK from an earlier `./gradlew build` may still lie beside the signed one of
`releaseApk`. It is part of `./gradlew build`, so CI runs it, and no minified APK is assembled without it. R8 for the
minified build waits for R8 for release, so the two never share the build's memory, and a build whose R8 tasks that
order does not cover (a name AGP changed, a third R8 run) stops before its first task (`SerialR8`). Measured on 23 December
2026 with CI's settings but a 3 GB daemon (Kotlin in the daemon, two workers, the daemon exits when out of memory), in a
cgroup held at 7 GB: the two R8 runs took 194 and 181 s one after the other, the build's anonymous memory stayed at or
below 6.25 GiB while they ran, without swap, and its peak, 6.91 GiB with 0.61 GiB swapped, came later, in the tests. A CI
run on GitHub's runner is still to be done. The minified build has no demo clusters, so it needs a throwaway cluster and a kubeconfig that holds nothing else
(`CONTRIBUTING.md`, "Live tests").

```
./gradlew :app-android:verifyMinifiedIsRelease
adb install -r app-android/build/outputs/apk/minified/app-android-minified.apk
adb push <throwaway kubeconfig> /sdcard/Download/throwaway-kubeconfig.yaml
adb logcat -c
```

Then set up the lock, import the kubeconfig and walk the app: Home, a list, a detail with its YAML, logs, events, the
palette, Settings and Licences, a write on the throwaway cluster, a lock and an unlock, and a process death (`adb shell am
kill io.github.johnnycube.pock8s.minified` while the app is in the background) that must bring back the same screen.
`adb logcat` must show no crash. Afterwards:

```
adb uninstall io.github.johnnycube.pock8s.minified
adb shell rm /sdcard/Download/throwaway-kubeconfig.yaml
```

Not run yet on an emulator: the build type and `verifyMinifiedIsRelease` exist since the release after 0.4.0, and the
first walk belongs to that release.

### Reproduce a release

Anyone can build the APK of a release from its source and compare it with the published
one, byte for byte, all but the signature. The build needs no key. What it needs:

| What | Version | Pinned in |
| --- | --- | --- |
| JDK | Eclipse Temurin 27.0.1.1+4 | `mise.toml`, with its checksum in `mise.lock`; CI takes the same |
| Android SDK | platform `android-37.2`, build tools `37.0.0` | `gradle/libs.versions.toml` |
| Gradle, plugins, libraries | as the source says | the wrapper's checksum and `gradle/verification-metadata.xml` |
| kube-kmp | the tag in `.github/kube-kmp-ref`, checked out beside pock8s | the tagged commit of pock8s |

```
V=1.0.0
git clone --branch "v$V" https://github.com/johnnycube/pock8s
git clone --branch "$(cat pock8s/.github/kube-kmp-ref)" https://github.com/johnnycube/kube-kmp
cd pock8s
./gradlew --no-build-cache :app-android:assembleRelease
tools/compare-apks.py "<the downloaded>/pock8s-$V.apk" .
```

The last line must print `IDENTICAL apart from the signature`. `tools/compare-apks.py` (Python 3, nothing else) takes two
APKs, or a checkout with one release APK built in it, and otherwise names each file that differs: in content,
compression, time, mode, order or alignment. It leaves out the signing block, the zeros that align it and the offset it
moves, and refuses a signing block that holds anything but signatures. It does not check who signed: that is
`apksigner verify` under "Verify". Compare the unsigned APK as the build wrote it: `apksigner sign` aligns every file
anew, unless `--alignment-preserved true` is given, as the workflow does.

What must be the same, beside the source of both repositories:

- **The build of the JDK that runs Gradle, not only its version.** The Android Gradle plugin compresses with the JDK's zlib.
  Temurin brings the classic one; Homebrew's and others take the system's, often zlib-ng, which packs the same bytes another
  way. `JAVA_HOME` must be the Temurin of the table: `mise exec -- ./gradlew ...` sees to it.
- The packages of the Android SDK in the table, which Gradle does not check.

With another zlib `compare-apks.py` names `assets/dexopt/baseline.prof` and `.profm` as different in content, as they are
compressed inside, and other files as compressed differently, which can move the alignment of those behind them. The code and
the resources are the same then, but the APK is not.

Nothing else of the machine may enter the APK. The Android Gradle plugin used to write the commit into
`META-INF/version-control-info.textproto`, or an error in a git worktree or a source archive; the build leaves that file
out after 0.4.0.

Tried on 20 December 2026, on one computer, with the code after 0.4.0: two checkouts in different folders, built without the
build cache, gave the same unsigned APK byte for byte, and the same SBOM. With Homebrew's JDK 27.0.1.1, which has zlib-ng, 52 of
the 499 files differed from a build with Temurin: 50 in their compression and the two profiles. Unpacked all 52 are equal, and
Temurin's content packed again with the other zlib gives the other APK's bytes. Not tried: a second computer, and a published
APK against one built from its tag.

`.github/workflows/verify-release.yml` does the same on a runner, started by hand with the name of a tag: it builds the
unsigned APK with the JDK of the tag's `mise.toml` and without any cache, downloads the APK of the GitHub Release, checks
its checksum and that the release key alone signed it, and compares the two, and then the published SBOM with the one it
writes. It may only read, signs nothing and publishes nothing. It has not run yet. Releases up to 0.4.0 were built with the
Temurin 27 that `setup-java` chose that day and have no SBOM; whether they can be matched was not tried.

### Fallback: build and publish locally

If CI cannot release, the machine of whoever holds the key can, once `tools/check-release.py --tagged` passes for the tag, with
both repositories checked out side by side, the app at its tag
and kube-kmp at the tag in `.github/kube-kmp-ref`, the JDK of `mise.toml` and the Android SDK (platform 37.2, build tools 37.0.0).
Such a release has no attestation, as no workflow built it; say so in its notes:

```
git checkout --detach v0.1.0
git -C ../kube-kmp checkout --detach "$(cat .github/kube-kmp-ref)"
./gradlew clean build :app-android:releaseApk
cd app-android/build/outputs/release    # then run the commands of "Verify"
gh release create v0.1.0 --repo johnnycube/pock8s --title "pock8s 0.1.0" --verify-tag \
  --notes-file ../../../../docs/releases/v0.1.0.md pock8s-0.1.0.apk pock8s-0.1.0.apk.sha256 pock8s-0.1.0.cdx.json
```

`POCK8S_RELEASE_KEYSTORE` names the key, and its password file lies beside it or is named by
`POCK8S_RELEASE_KEYSTORE_PASSWORD_FILE`; without them `releaseApk` stops before its first task. Name the task in full, as above:
`build` alone signs nothing, and an abbreviation of `releaseApk` is refused.

## Versions

`versionName` and `versionCode` are set in `app-android/build.gradle.kts`. `versionName` follows semantic versioning
and equals the tag without the `v`. `versionCode` starts at 1 for 0.1.0 and grows by one with every published
release; a code is never reused, because Android refuses to install a lower one over a higher one.

0.4.1 was never tagged (a check on an emulator found faults in its build, and its fixes come with the next
release). 0.4.0, with `versionCode` 9, is the last release. The build still carries 0.4.1 and 10 from that preparation;
the next release sets its own version, and code 10 may be used for it, since no APK with it was published.

## CI

`.github/workflows/ci.yml` runs `./gradlew build detektCheck` on Linux for every push to `main`, every pull request and on
demand, and in a job of its own the hooks of `.pre-commit-config.yaml` and a search of the history for secrets. It never signs: the release APK it builds is unsigned. It checks out this repository and johnnycube/kube-kmp
side by side, because the app includes the library from `../kube-kmp`. The library ref is `main` unless the manual
run's `kube-kmp-ref` input names a branch, tag or commit; the job summary records the library commit.

The checkout of kube-kmp uses the read-only deploy key `KUBE_KMP_DEPLOY_KEY` where it is set, and the workflow's own token
where it is not ("Secrets"). Pull requests from forks and from Dependabot get no Actions secret, so their CI needs a public
kube-kmp.

Only a push to `main` writes CI's caches, from the commit and the kube-kmp that `main` has. Pull requests and runs by hand
read them.

`vulnerabilities.yml` looks up what the app ships and what its build uses, on pull requests and each week
(`CONTRIBUTING.md`, "Dependencies"). `codeql.yml` reads the workflows and scripts; it is skipped in a private copy.

All workflows run on Linux only. Their permissions are `contents: read`; the release's publish job alone gets
`contents: write`, its sign job none, its attest job the two of an attestation, and CodeQL the one to write its results. Every action is pinned to a commit with its release in a comment, checkouts do not persist
credentials, and `setup-gradle` validates both wrapper jars. Gradle checks every dependency against
`gradle/verification-metadata.xml` (see `CONTRIBUTING.md`,
"Dependencies"). On failure, test reports, lint reports and the screenshot
differences are uploaded as the `reports` artifact.
