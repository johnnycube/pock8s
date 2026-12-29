# Releasing pock8s

A release is a `v<version>` tag in this repository, signed by the maintainer. Pushing it starts `.github/workflows/release.yml`, which
checks the tag, tests and builds the APK and the bundle for Google Play, and leaves both unsigned in a draft release. The maintainer signs
those very files on their own computer and publishes them, both with `scripts/release.sh` ("The release script"). So the published APK is
the one GitHub built plus a signature, and no signing key is on GitHub ([decision 0008](decisions/0008-releases-signed-locally.md),
[decision 0009](decisions/0009-one-release-script.md)). Obtainium follows the public releases. From 1.0.0 the bundle
goes to Google Play ("Publish on Google Play").

kube-kmp has its own versions. Releases after 0.4.0 take it from Maven Central, at the version in `gradle/libs.versions.toml`, and
Gradle checks its files against the sums in `gradle/verification-metadata.xml`. So a kube-kmp release that the app needs is on Maven
Central first. Releases up to 0.4.0 built it from `../kube-kmp`, at the tag named in `.github/kube-kmp-ref` of their commit: up to
0.1.4 the tag of the same name, for 0.1.5 `v0.2.0`, for 0.2.0 `v0.3.1`, for 0.3.0 `v0.4.0` and for 0.4.0 `v0.5.0`.

Google Play gets the bundle from 1.0.0 on, signed with an upload key of its own ("The upload key", "Publish on Google Play"). Google builds
the APKs from it and signs them with keys that Google generates ("The keys of Google Play"); the release key below is never uploaded to
Google. F-Droid is to follow later, without a date, and then carries the same signature as the GitHub releases, through reproducible builds
(`docs/ROADMAP.md`, "Distribution and signing"). `docs/fdroid/` holds the draft of the app's file for fdroiddata,
`fastlane/metadata/android/en-US` the listing for the stores.

A fork signs with keys of its own and has to change the application id, the certificate in `ReleaseSigning` (`RELEASE_CERTIFICATE` in
`build-logic`), `tools/sign-release.py`, the certificates of Google Play in `tools/check-release.py` and of the upload key in
`tools/sign-bundle.py`, the application id in `scripts/lib/play.sh`, `verify-release.yml`, `SECURITY.md`, the website with its
`assetlinks.json` and this document, the repository in `tools/sign-release.py`, the keys in `.github/allowed_signers`, and the name.

## The release key

| What | Where |
| --- | --- |
| Keystore | PKCS12 with an EC P-384 key, alias `pock8s`, kept outside the repository by whoever releases |
| Password | the same password protects store and key; kept in a file of mode 0600 beside the keystore, or wherever `POCK8S_RELEASE_KEYSTORE_PASSWORD_FILE` says |
| On GitHub | nothing ("No secret") |
| Certificate SHA-256 | `EA:CA:20:7A:7A:F7:B7:1D:02:79:74:80:7C:2C:44:AC:34:63:B6:6C:8B:4D:6F:98:3B:1B:14:D5:33:60:05:E7` |

The build has no place of its own to look for a key. Each setting is a Gradle property (`-P` or
`~/.gradle/gradle.properties`) or an environment variable of the same name. `tools/sign-release.py`, which signs what is published, goes
by the same names, but reads environment variables only and takes the password from a file only:

| Setting | Meaning |
| --- | --- |
| `POCK8S_RELEASE_KEYSTORE` | The path of the keystore, outside the repository. Needed to sign |
| `POCK8S_RELEASE_KEYSTORE_PASSWORD_FILE` | A file with the password; without this setting the keystore's path plus `.password` |
| `POCK8S_RELEASE_KEYSTORE_PASSWORD` | The password itself; wins over the file. Prefer the file: a value on the command line ends up in the shell history and the process list. For a Gradle build only: `tools/sign-release.py` refuses to run while it is set |
| `POCK8S_RELEASE_KEY_ALIAS` | The alias; `pock8s` without this setting |

What Gradle signs is not published: a release is signed by `tools/sign-release.py` ("Sign and publish"). What a Gradle build does with the
settings (`ReleaseSigning` in `build-logic`, wired in `app-android/build.gradle.kts`):

- **Only `releaseApk` signs with the release key, and only an APK. Only `playBundle` signs with the upload key, and only a bundle** ("The
  upload key"); that one is a trial and no release. An invocation reads the release key when its command line names the task `releaseApk`
  or `:app-android:releaseApk`, in full. The release APK is then signed with APK Signature Scheme v2 and v3. v1 (JAR signing) is off,
  because every Android version since 7 verifies v2 or v3 instead and minSdk is 30; v4 is off, it only serves incremental installs from a
  computer.
- **Before the first task** the build stops, and nothing is signed, when
  - the keystore's certificate is not the one above: `releaseApk` takes no other key, the upload key included;
  - the key was read and `:app-android:releaseApk` is not among the tasks it is about to run. The build goes by the words of the
    command line, and a word can name the task without running it, as in `help --task releaseApk`. On the machine with the key
    that includes `help --task releaseApk` itself;
  - a task that makes a bundle is among them, as in `releaseApk bundleRelease`: the Android Gradle plugin would sign the bundle with
    the release key too;
  - the command line names `releaseApk` and `playBundle`: one key per build;
  - a Gradle property `android.injected.signing.*` is set, whatever the build is asked for. The plugin puts such a key in the place
    of every other. Android Studio's "Generate Signed App Bundle or APK" sets them, so it does not work here.
- **Every other invocation** (`build`, `check`, `assemble`, `assembleRelease`, `bundleRelease`) builds the unsigned APK,
  `app-android-release-unsigned.apk`, or an unsigned bundle, and reads neither the settings nor the key files: on the machine that
  holds the keys as in `ci.yml` and for every contributor. A build of some working tree never leaves a file with the
  release signature behind. An abbreviated task name such as `relApk` does not count either: Gradle runs
  `releaseApk`, and its `requireReleaseKey` fails.
- **`releaseApk` without any setting:** `requireReleaseKey` fails with the reason.
- **`releaseApk` with a setting that cannot sign** (a missing keystore, one that is no PKCS12 keystore or has no such alias, no
  password, a wrong one, a password file that is empty or cannot be read): `packageRelease` fails in `checkReleaseSigning` with the
  reason and the path. The build never falls back to an unsigned APK when signing was asked for.

An init script or a changed build file can still do anything: these rules guard against a mistake, not against whoever holds the key.
The same goes for `-x`: Gradle leaves out a check that the command line excludes, as in `releaseApk -x verifySbom`, and `releaseApk` and
`playBundle` still sign. Such a bundle is not uploaded.

`releaseApk` copies the signed APK to `app-android/build/outputs/release/pock8s-<version>.apk` and writes
`pock8s-<version>.apk.sha256` beside it, and the list of what the app is built from, `pock8s-<version>.cdx.json` ("The SBOM"). It
runs `verifyReleaseManifest` first. This is a signed build of one's own: the published APK is the one that GitHub built.

The password is read at configuration time of an invocation that names `releaseApk`, and handed to the Android
Gradle plugin. It is never printed, never put into `BuildConfig` or resources, and `ReleaseSigning.Key.toString()`
leaves it out. After a signed build of 0.1.0 it was found nowhere in `build/`, `.gradle/` or the build log. The
configuration cache is off in this repository; if it is ever turned on, Gradle keeps the password in its encrypted
cache under `.gradle/configuration-cache`. Keystores and password files are git-ignored (`*.jks`, `*.keystore`,
`*.p12`, `*.pfx`, `*.password`) as a second line; they belong outside the repository anyway.

### Backup

Losing the key means no update can ever be installed over an existing installation: every user would have to
uninstall, which deletes the vault and all imported clusters. A leaked key lets anyone ship an "update". So:

- Keep two offline copies of `release.jks` (for example an encrypted USB stick and a second one stored elsewhere)
  and keep the password apart from them, in a password manager. Never put either into a cloud drive, a repository,
  a chat or a secret of a workflow.
- After making a backup, check it: `keytool -list -v -storetype PKCS12 -keystore <backup>/release.jks` must show the
  alias `pock8s` and the certificate SHA-256 above.
- If the key is ever leaked, stop releasing with it and rotate it with `apksigner rotate`: the
  signing lineage that the v3 scheme carries lets installed apps accept updates signed with the new key. A lost key
  cannot be recovered or rotated.

## The upload key

Google Play takes a bundle that is signed with an upload key. It shows Google who uploads and nothing else: Google checks it, builds the
APKs and signs them with the app signing key, which Google generates and keeps. No phone ever sees the upload key. It is an RSA key
(Google takes no EC key, so it could not be the release key even by mistake) in a PKCS12 keystore of its own, alias `pock8s-upload`,
one password for the store and the key. The maintainer makes it once, outside the repository. The first line makes a random password in a
file that only you can read, so it is neither typed nor in the shell history. The name in `-dname` is only a label; without it keytool
asks for one:

```
(umask 077; openssl rand -base64 33 > <keystore>.password)
keytool -genkeypair -storetype PKCS12 -keystore <keystore> -storepass:file <keystore>.password -alias pock8s-upload \
  -keyalg RSA -keysize 4096 -validity 10950 -dname "CN=pock8s upload"
```

`tools/sign-bundle.py` signs GitHub's bundle with it, and `playBundle` one that is built here. The settings are named like those of the
release key. For `playBundle` they are Gradle properties or environment variables too; the tool reads environment variables only, and
the password from a file only:

| Setting | Meaning |
| --- | --- |
| `POCK8S_PLAY_UPLOAD_KEYSTORE` | The path of the upload keystore, outside the repository. Needed to sign |
| `POCK8S_PLAY_UPLOAD_KEYSTORE_PASSWORD_FILE` | A file with the password; without this setting the keystore's path plus `.password` |
| `POCK8S_PLAY_UPLOAD_KEYSTORE_PASSWORD` | The password itself, as an environment variable, only where a file is impossible. Never with `-P`: a command line stays in the process list and the shell history |
| `POCK8S_PLAY_UPLOAD_KEY_ALIAS` | The alias; `pock8s-upload` without this setting |

Google Play has registered this key. The SHA-256 of its certificate stands in `UPLOAD_SIGNER_SHA256` in `tools/sign-bundle.py` and in no
other place, since nobody can meet it on a phone; the tool signs with no other key. After a reset of the key in the Play Console the new one
goes there. While the constant is empty, the tool shows the fingerprint of the key it was given and asks for a typed yes before it signs.

`./gradlew :app-android:playBundle`, the trial before the tag, builds the bundle and, beside it, the unsigned release APK for the checks.
It runs the checks of `releaseApk`, and `verifyBundleIsRelease`: every dex file, native library, asset, baseline profile and root file of
the APK is in the bundle, byte for byte, and no other. The manifest and the resources have another form in a bundle and are not compared.
Then it signs the bundle inside the build, with the JDK's `JarSigner`, as `app-android/build/outputs/play/pock8s-<version>.aab`, and
writes `pock8s-<version>.aab.sha256` beside it. The folder of `releaseApk`, `outputs/release`, stays as it is.

It stops before the first task when the key is missing or cannot be read, is not RSA of 2048 bits or more, or is the release key; when
the command line names `releaseApk` too, or `playBundle` abbreviated or, on the machine with the key, only as a word
(`help --task playBundle`). It refuses `-Pkubekmp.local`, as `releaseApk` does. The upload key is never handed to the Android Gradle
plugin, which would sign the APK with it as well. The task is not tracked by Gradle: the signed bundle does not enter the build cache, and neither key nor password is an input of it.
With the configuration cache turned on, Gradle discards the entry of a build with `playBundle`, so no later build signs from it. The
files it wrote until then stay under `.gradle/configuration-cache`, encrypted, and may hold the password: delete that folder afterwards.

**Backup, loss.** Keep a backup as for the release key, but losing this key harms no installation: the owner of the account asks Google in
the Play Console to reset it, and uploads go on with a new one. The same after a leak. Whoever has it also needs the Play account to upload
anything, or the service account, so these are what to guard.

## The keys of Google Play

Google generated the app signing keys of pock8s and keeps them. There are three. The certificates of the first two are those that the Play
Console showed (**App integrity**, app signing). The third was found in the universal APK that Google built of 1.0.0. All three were read
from that APK with `apksigner` on 29 December 2026. An install from Google Play carries these, and never the release key's:

| App signing certificate | Android that sees it | SHA-256 |
| --- | --- | --- |
| The classical one, `V3.2 Hybrid Classical Signer` in `apksigner` | 17 and newer | `C4:D7:0B:AB:A3:11:50:F8:91:62:96:85:A2:DF:E7:3C:61:7E:DE:61:1F:0B:1D:DE:68:17:83:3B:1F:E5:7F:43` |
| The post-quantum one, which the Console calls "PQC", `V3.2 Hybrid PQC Signer` | 17 and newer | `B6:7F:93:DC:BA:32:04:97:45:E6:C4:D4:CB:A0:F8:6B:80:A3:B9:57:77:2C:3D:ED:ED:C7:AA:FD:24:5D:80:12` |
| The one for older versions, `V3.0 Signer` | 16 and older | `3E:25:CD:34:B0:66:FF:14:8F:B8:95:16:DD:DA:E1:C0:11:53:F9:BD:6B:91:35:D5:48:5B:11:FE:89:C5:F3:43` |

The second belongs to a key with a signature that a quantum computer is not expected to forge. Android 17 knows a signature of an APK by
both keys at once (APK Signature Scheme v3.2). By its source it then takes the post-quantum certificate as the app's own, and the classical
one as an earlier one of the same app. Android 16 and older do not know that scheme. They read the v3 signature beside it, which is by the
third key, a classical one (RSA) too. So each of the three can be the one that a phone goes by, and every place that says who signs an
install from Google Play has to name them all. Which of the first two Android 17 asks `assetlinks.json` for has not been seen on a device.

They stand in `PLAY_SIGNERS_SHA256` in `tools/check-release.py`, which asks for them in `SECURITY.md`, this document, the website's install
page and its `assetlinks.json`. Without them there, the login link does not open an app from Google Play. If the Console or an APK from
Google shows another one some day, it goes into all of these in one commit, before the next tag, and the website is deployed. An app that
checks who signed pock8s, as poctos does, needs it too.

## Settings on GitHub

These settings keep anybody else from making a tag or a release here. The checks in the workflow do not: GitHub takes the workflow
from the tagged commit ("Who may sign a tag"). They are made before the first tag that this `release.yml` builds is pushed. GitHub
refuses some of them for a private repository on a free plan. What keeps anybody else from an update that installs over the app is the
key, and that is not there.

The nine releases up to 0.4.0 were made before the source was public. The repository has the tags of all of them, but shows only the
release 0.4.0. When the tags are pushed to a new repository or a mirror, switch Actions off there before the first push, and on again only
when all tags are there: a tag runs the workflows of its own commit. These tags hold an older `release.yml`, which would try to build, sign
and publish, and from 0.1.4 on an older workflow that deploys the website of that time.

- **Ruleset for `main`:** no deletion, no force push.
- **Ruleset for the tags `v*`:** only the maintainer may create one, nobody may move or delete one.
- **No environment and no secret:** delete the environment `release` if there is one, with its secrets ("No secret").
- **Actions, Runners:** no self-hosted runner. Nothing on the maintainer's computer checks which runner built the APK ("What is
  attested").
- **Actions, General:** only actions pinned to a full commit; approval for every run of an outside contributor; the workflow
  token reads only; Actions may not create or approve pull requests.
- **Security:** private vulnerability reporting, secret scanning and push protection on; CodeQL's default setup off, as
  `codeql.yml` does its work.

### No secret

The workflows of this repository need no secret. A workflow's own token reads what it needs.
Neither the release key nor the upload key is there, no workflow uploads to Google Play, and the service account for it is not on GitHub
either ("Upload with a service account").
Neither `RELEASE_KEYSTORE_BASE64` nor `RELEASE_KEYSTORE_PASSWORD`, which releases up to 0.4.0 used, may exist there again: the workflows
of the old tags still read them, and whoever can write to the repository could start one.

`ci.yml` and the job `check` of `release.yml` fail if they can read one of the two. They cannot see a secret of an environment.
Nor do they know a signing key under another name. `tools/sign-release.py` sees both, as it runs with the maintainer's login: it signs
nothing while the repository or any of its environments has a secret, whatever its name. If a workflow ever needs one, its name goes into
`ALLOWED_SECRETS` there. By hand:

```
gh secret list --repo johnnycube/pock8s
gh api repos/johnnycube/pock8s/environments --jq '.environments[].name'
```

### Who may sign a tag

`.github/allowed_signers` holds the public SSH keys whose signature on a tag is accepted. The check reads the file from `main`,
not from the tagged commit, so it accepts no tag by a key that was taken out of it. To change a key, change the file on
`main` first, and then the file on the maintainer's computer.

Whoever can push to `main` can also add a key to that file. So `tools/sign-release.py` asks for more: the tag must be signed by a key of a
second file too, which lies on the maintainer's computer and which no pull changes ("The keys your computer trusts").

The check holds for an honest tag only. GitHub runs the workflow as the tagged commit has it, and the workflow runs
`tools/check-release.py` of that commit. Whoever may push a tag `v*` can point it at a commit of their own whose check passes
always, or at an older commit of `main`, which has no such check. So it keeps the maintainer from building the wrong commit,
and stops nobody else. Three things do: the ruleset for the tags; `tools/sign-release.py`, which checks on the maintainer's computer that
the tag is signed by a key of both files and is the same tag on GitHub; and the release key, without which no APK installs over the app.

## The release script

`scripts/release.sh` makes a release for GitHub and for Google Play, from one tag and one build of GitHub's. "Release steps" says what comes
before it, and the sections after that what it does, and why.

```
git pull --ff-only --verify-signatures && git -c gpg.minTrustLevel=fully verify-commit HEAD && git fetch --tags &&
  scripts/release.sh v1.0.0            # checks, waits for the build, signs both, and stops
scripts/release.sh publish v1.0.0      # Google Play, then GitHub
```

On Google Play the bundle is then a draft on the internal test. `publish` with `--production` sends it to everybody instead ("Straight to
production").

Keep the `&&`: the script runs beside the keys and cannot vouch for itself, so the commit it comes from is checked first ("Sign and
publish"). With `--tag` it also makes and pushes the tag, after it showed the commit and got a typed yes. `--help` lists all options.

| Stage | What it does |
| --- | --- |
| `check` | Looks at the checkout, the tag and the secrets on GitHub, waits for the build, and holds the APK, the bundle and the SBOM of the draft against their checksums and GitHub's attestations. It needs no key |
| `sign` | Signs the APK (`tools/sign-release.py`) and then the bundle (`tools/sign-bundle.py`), and checks both. It changes nothing on GitHub or Google Play |
| `publish` | Checks that both are signed. Then the bundle goes to Google Play, and at last the release on GitHub becomes public. It needs neither signing key |

Without a stage it checks, signs and stops, so that the APK can be compared and tried on a phone ("Sign and publish"); `--publish` goes on at
once. `--only github` and `--only play` run one half. After an interruption run the same command again: a file that is signed already is
checked and kept, no key is loaded for it, and a bundle that was uploaded is not sent again (`build/play/v1.0.0/uploaded` notes it). A
second run beside one that is not over is refused. The script runs on Linux.

**The two halves go together, but not at the same moment.** They share the tag and GitHub's one build. Each of the two tools gets the
files of the draft and makes all checks again, by the same code, because each can be run alone and trusts no other run; a whole release
makes the checks several times, which costs time and nothing else. The two signatures come one after the other, so that the two keys are
never on the computer together, no tool of one half runs beside the key of the other, and it is clear which of them failed. They take
seconds; what takes long is the build, and that is one job. Publishing has an order of its own: Google can refuse an upload, and a public
release on GitHub cannot be taken back.

### The keys come from OpenBao

The script needs `bao` with a valid login (`bao login -method=oidc`). It reads entries of a KV version 2 mount:

| Entry | Fields it reads | Setting with another path |
| --- | --- | --- |
| `projects/pock8s/android`, the release key | `keystore_p12_base64`, `keystore_password`, `keystore_type`, `key_alias`, `certificate_sha256` | `POCK8S_BAO_RELEASE_PATH` |
| `projects/pock8s/play-upload-key`, the upload key | the same | `POCK8S_BAO_UPLOAD_PATH` |
| `projects/pock8s/play-service-account`, if there is one | `json` | `POCK8S_BAO_ACCOUNT_PATH` |

The mount is `kv`, or what `POCK8S_BAO_MOUNT` says. `BAO_ADDR` names the server, over https; this repository names none. These settings
come from the environment or from `~/.config/pock8s/release.env`, lines of `NAME=value`. No secret belongs in that file, and the script
refuses a line that it does not know. It also refuses to load anything while `BAO_SKIP_VERIFY`, `BAO_AGENT_ADDR` or one of their `VAULT_`
names is set: `bao` would then trust any server, or go to another address.

**The login is worth as much as the keys.** `bao login` writes its token to `~/.vault-token`. Until the token expires, whoever has that file,
also from a copy of the disk, can fetch both keys and the service account. So let the login's role give tokens that live an hour or
two and may read these entries alone, and end the login after a release:

```
bao token revoke -self
```

A secret is written into a folder of its own under `XDG_RUNTIME_DIR`, which is in memory and for you alone, and the folder is removed when
the step ends, fails or gets a signal. It is in no argument, no variable and no output. Before a key signs, its certificate must be the one
that the entry names and the one that this repository names. In memory a plain `rm` is enough, as nothing is left to overwrite. The script
refuses a folder on a disk unless `--allow-disk` is given; it then overwrites the files first, which an SSD may not honour. After
`kill -9` or a crash the folder stays until you log out: look for `pock8s-release.*` there. Memory can also be written to a swap file, so
encrypt that. The script turns core dumps off for itself and what it starts, so that a program that crashes beside a key does not leave
its memory in a file; a collector of the whole system may be set up to take one all the same.

`--local` takes the keystores that `POCK8S_RELEASE_KEYSTORE` and `POCK8S_PLAY_UPLOAD_KEYSTORE` name, for when the server cannot be
reached. These belong on a medium that is connected only then, such as the encrypted stick of the backup. Keystores that stay in the home
folder undo what loading them from OpenBao is for: once a release was signed with the keys from there, and the backup is checked
("Backup"), delete them from the computer.

## Release steps

1. **kube-kmp is on Maven Central first.** If the release needs a kube-kmp change, release kube-kmp (its `docs/RELEASING.md`) and wait
   until Maven Central serves it. Then put its version into `gradle/libs.versions.toml`, write the sums of its files into
   `gradle/verification-metadata.xml` (`CONTRIBUTING.md`, "Dependencies"), and run `tools/check-library-signatures.py` and
   `./gradlew build`. This is a commit of its own on `main`, with a green CI before the next step.

   Gradle takes the sums from what it downloaded and checks no signature. The tool does: it downloads each file of kube-kmp that has
   a sum there, and says no unless it has that sum and a good signature by kube-kmp's key
   `86E2D3362C4E133B43CD617B22F84D113BE538BB`, which kube-kmp's `SECURITY.md` names. The public key is `gradle/kube-kmp.asc`. A
   key that has expired still counts, so that old releases stay checkable: revoking a key withdraws it, not its expiry. If
   kube-kmp ever gets another key, change that file and the fingerprint in the tool, and only to what its `SECURITY.md` says.

2. **Prepare.** The checkout is on `main`, clean, and CI is green. On `main`:
   `versionName` and `versionCode` in `app-android/build.gradle.kts` are the new version (see "Versions"),
   `docs/releases/v<version>.md` holds the release notes, `README.md` says what the release
   contains, and `gradle/libs.versions.toml` names the kube-kmp release the app was tested against.
   `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` says in at most 500 characters what the release changes, for
   the stores. Their listing lies beside the changelogs: `title.txt`, `short_description.txt`, `full_description.txt` and
   `images/featureGraphic.png`, a picture of 1024 x 500 pixels that Google Play asks for. `branding/README.md`, "Regenerate", says how
   that picture and the icon are made. `tools/check-release.py` checks most of this, the listing too; the workflow refuses a tag that it refuses.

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
   number and date from the tag. `site/README.md`, "Versions", has the details. When `site/content` changes between
   the cut and the tag, `site/shared/versions.py cut 1.0.0 --docs` copies it again.

3. **Run the minified check** on an emulator, on the commit to be tagged and without `-Pkubekmp.local`: the walk counts for the
   library the release is built with (see "The minified check").

4. **Check the commit, then tag it,** signed, check the tag, and push it. `tools/check-release.py` reads the commit, not the
   working tree; what it checks stands at its top. `scripts/release.sh --tag v1.0.0` does this step and goes on with the next ones. By
   hand:

   ```
   V=1.0.0
   git fetch --tags && tools/check-release.py "v$V" && tools/check-library-signatures.py &&
     git tag -s "v$V" -m "pock8s $V" && tools/check-release.py --tagged "v$V" &&
     git push origin "v$V"
   ```

5. **Wait for the draft.** `scripts/release.sh` does, or `gh run watch`. The jobs of `release.yml`:
   - `check` runs `tools/check-release.py --tagged`: the tag is signed by a key of `.github/allowed_signers`, names itself and a
     commit of `main`, and that commit has the notes, the version and a new `versionCode`. It also looks that there is no
     release yet, that no signing secret is on GitHub and that the repository is public, and runs `tools/check-library-signatures.py`:
     the files of kube-kmp are signed by its key. Nothing is built before.
   - `build` checks out that commit and runs `./gradlew build detektCheck`, so tests, screenshots and lint gate the release. Gradle
     refuses a file of kube-kmp, or of any other library, that does not have its sum in the commit's
     `gradle/verification-metadata.xml`. The APK and the bundle it hands over are unsigned, and `verifyBundleIsRelease` holds the code
     of the one against the other.
   - `attest` lets GitHub attest the unsigned APK, the unsigned bundle and the SBOM ("What is attested").
   - `draft`, the only job with `contents: write`, checks that the files are the ones of `build` and that the tag still names the
     commit, and makes a draft release with the notes file. It holds `pock8s-<version>-unsigned.apk`,
     `pock8s-<version>-unsigned.aab`, the SBOM `pock8s-<version>.cdx.json`, and `pock8s-<version>-unsigned.sha256` with the checksums of the
     three.

   No job uses a cache or reads a secret. Only those who may write to the repository see a draft. **Do not publish it on the website of
   GitHub:** it holds an APK that no phone installs, and the next step makes it public.

6. **Sign, try and publish** on your own computer: `scripts/release.sh v1.0.0`, the comparison and the phone, then
   `scripts/release.sh publish v1.0.0`, with `--production` if Google Play is to show it to everybody. See below. Do it soon after
   the tag: the tag also deploys the website, which then names a version that is not there yet.

7. **Check the published release:** download the APK and run the commands of "Verify" below.

8. **Build it again and compare:** `gh workflow run verify-release.yml -f tag=v1.0.0` ("Reproduce a release").

9. **On Google Play:** after `--production` the bundle goes to everybody once Google has reviewed it. So check it while the review runs
   ("Verify a Play build"), and look under Publishing overview whether it waits for you. Without `--production` it is there as a draft on
   a testing track: send it to the testers, check it, and move it to production in the Play Console.

0.9.0 went this way on GitHub alone. 1.0.0 is the first release with a bundle, and no trial of the workflow without a version is
possible: it refuses a prerelease tag and a branch. What can be tried before is the bundle ("Try a bundle before the tag"). What to do if it
does not work the first time stands in "If a step fails". The case that costs a version is a fault in the workflow itself: it comes from the
tag, so it cannot be repaired for that tag ("A new version in the place of a tag").

### Sign and publish

This is the half on GitHub, as `scripts/release.sh` runs it; "Publish on Google Play" has the other one. By hand it needs only
`tools/sign-release.py`. That needs `git`, `gh` 2.67.0 or newer with the login of somebody who may write to the repository, a JDK, the build
tools 37.0.0 under `ANDROID_HOME`, `POCK8S_RELEASE_KEYSTORE` with the password file ("The release key"), and the file of the next
section. An older `gh` could report success where there was no attestation (CVE-2025-25204), so the script refuses it. No Gradle runs.

1. **Sign without publishing,** in a clean checkout of `main`. Keep the `&&`: the script runs beside the key, so nothing of it may run before
   the commit it comes from is checked.

   ```
   git pull --ff-only --verify-signatures && git -c gpg.minTrustLevel=fully verify-commit HEAD &&
     git fetch --tags && tools/sign-release.py --no-publish v1.0.0
   ```

   `git pull` refuses a new commit that no key of yours signed, and `git verify-commit` looks at the one that is there when nothing is new. If
   one of them says no, read what the commits changed before you go on. Both look at the last commit only: signing a commit on top of
   those of others vouches for them.

2. **Build the tag yourself and compare,** in a second clone as under "Reproduce a release", with the APK that was just signed:

   ```
   tools/compare-apks.py "<the first checkout>/build/signing/v1.0.0/pock8s-1.0.0.apk" .
   ```

   This is the only check before publication that does not rely on the runner that built the APK ("What is attested"). It speaks for the
   code of the bundle too, which `tools/sign-bundle.py` held against that APK.

3. **Try the APK** on a real device ("Verify"): a public release is never replaced, so a fault found later needs a new version.

4. **Publish:** `tools/sign-release.py --signed v1.0.0`. It repeats every check, needs no key, and publishes the very APK that was tried,
   which `build/signing/v1.0.0` has to have still. Without `--signed` it signs again if that is gone. The stage `publish` of the script
   sends the bundle to Google Play before.

What the script checks before it signs:

- The checkout has no changes and is a commit of `main`. That commit is signed by a key your computer trusts.
- The tag is signed by such a key that is in `.github/allowed_signers` of `main` as well, names a commit of `main` and is the same tag on
  GitHub.
- No secret is on GitHub, and there is one draft for the tag with only the files expected.
- The unsigned APK, the unsigned bundle and the SBOM have the workflow's checksums, and GitHub's attestation says that `release.yml` made them
  from this tag and commit.
- The key in the keystore has the certificate above.

Then it signs with `apksigner`, v2 and v3, and checks the result: the release key alone signed it, the APK is the unsigned one but for the
signature (`tools/compare-apks.py`), and it is `io.github.johnnycube.pock8s` with the tag's `versionName`. It uploads
`pock8s-<version>.apk` and `pock8s-<version>.apk.sha256`, downloads and compares them, and removes the unsigned APK, the unsigned bundle
and their checksums. As the last step it makes the release public, with the APK, its checksum and the SBOM: not a prerelease, because
Obtainium skips those by default, and with one `.apk` only. With `--no-publish` it stops after the checks of the signed APK and changes
nothing on GitHub. It prints neither the key nor the password, and does not read the password itself.

For a release that is public already it changes nothing, but checks the APK's checksum, signature, package and version and the
attestation of the SBOM. It compares the APK with the unsigned one only if `build/signing/v1.0.0` still has that, and says so.

### The keys your computer trusts

The script and `.github/allowed_signers` both come from GitHub's `main`. Whoever took over the account could change the script, or add a
key of their own and sign a tag with it. So the computer that holds the release key has a file of its own, outside the repository, with
the public key that you sign commits and tags with. Set it up once, from your own key and not from the file in the repository:

```
mkdir -p ~/.config/git
echo "maintainer namespaces=\"git\" $(cat ~/.ssh/id_ed25519.pub)" > ~/.config/git/allowed_signers
git config --global gpg.ssh.allowedSignersFile ~/.config/git/allowed_signers
```

`git pull --verify-signatures`, `git verify-commit` and the script use it; without it all three refuse. The script also refuses a file
inside the repository. A commit made on GitHub's website, the merge button included, is signed by GitHub or by nobody, and is refused
too: the last commit of `main` must be yours.

### If a step fails

| What happened | What to do |
| --- | --- |
| A job of `release.yml` failed for a reason outside the code, such as the network | "Re-run failed jobs", within 30 days, or `gh workflow run release.yml --ref v1.0.0`. `--ref` must be the tag: a run from a branch is refused |
| `draft` says that there is a draft already, or a draft lacks a file | `gh release delete v1.0.0` without `--cleanup-tag`, which would delete the tag; then run the job again. Look first that it is a draft and no public release |
| `tools/sign-release.py` was interrupted, or GitHub did not answer | Run it again. It looks at what the draft holds, repeats every check and goes on from there |
| It says that a file does not fit: another checksum, no attestation, a file that does not belong there, a signed APK of unknown origin | Do not sign by hand. Find out where the file comes from. Then delete the draft and let the workflow build again |
| It lacks the unsigned APK, which an earlier run on another computer removed | Go on where `build/signing/v1.0.0` is, or delete the draft and let the workflow build again |
| It says that HEAD has no good signature | Read what the commits changed, the script first. If they are what you want, put a signed commit of your own on top of `main` |
| The draft was published by hand, so the release is public without the signed APK, and the script says that it does not hold exactly its files | `gh release edit v1.0.0 --draft=true`, then run the script: it goes on with the draft. No phone installs the unsigned APK, so nobody has it on one |
| It says that something else is wrong with a public release, such as another signature or checksum | `gh release edit v1.0.0 --draft=true` first, so that nobody else gets it. Then find out where the file comes from. If anybody may have fetched it, say so in a new version and do not use this one again |
| It has a fault itself | Mend it on `main`. The script of a later commit of `main` signs an older tag too |
| `release.yml` has a fault itself | The tag is used up, as the workflow comes from it. Mend it on `main` and release a new version, see below |
| The code has a fault | Delete the draft and release a new version, see below; a tag is never moved |
| Google refuses the upload, or fastlane fails | Nothing is public on GitHub yet. Read what it says and look in the Play Console: all of an upload is taken, or nothing. "Only releases with status draft may be created on draft app." means that the app had no reviewed release yet: use `--track production` instead of `--production` ("Straight to production"). If the bundle is not there, run `scripts/release.sh publish v1.0.0` again, with `--production` if it had that. If it is, or to upload it yourself, add `--by-hand` and leave out `--production` |
| A version that was sent with `--production` has a fault | Look in the Play Console, under Publishing overview and on the track production, whether it can still be stopped. Then release a new version, see below |
| `tools/sign-bundle.py` says that the workflow run keeps its files no longer | The release has been public for more than 30 days, or its run was deleted. That version does not go to Google Play any more; the next one does |
| GitHub cannot build | Wait. An APK of a local Gradle build is not published in its place |

#### A new version in the place of a tag

A tag that led to no release stays where it is, and the next patch version takes its place, for example, with made-up
numbers, 2.0.1 with code 41 for 2.0.0. Delete the draft if there is one. In one signed commit on `main`, beside the repair:

- `git mv docs/releases/v2.0.0.md docs/releases/v2.0.1.md`, and change the version in it. 2.0.0 was never public, so its notes are those of
  2.0.1, and a sentence says that there is no 2.0.0.
- `git mv` the changelog for the stores to `41.txt`, and raise both numbers in `app-android/build.gradle.kts`.
- `site/shared/versions.py cut 2.0.1`, which changes the version the website shows and leaves the guide as it is. Without it the home page
  still links the notes of 2.0.0, and `site/check-offline.sh` fails.
- The other places that step 2 of "Release steps" names, and those that say in which version something came: `docs/ROADMAP.md` and
  `site/content/docs/roadmap.md` with its copy in `site/versions/v2.0`.

Then go on from step 2, with the push. The website goes on naming 2.0.0 until the new tag is pushed: its workflow deploys nothing older than the newest
tag, so there is no way back for the time between. A bundle of 2.0.0 that Google Play already has is not moved to production: it has another
version than anything on GitHub. If it was sent there with `--production`, stop it in the Play Console if that still goes; the next version
takes its place.

### Publish on Google Play

Google Play gets the same version from the same build: `release.yml` makes the bundle beside the APK. **One code has one bundle**
("Versions"), and Google takes it once, so keep `build/play/v1.0.0` until the release is on its way.

`tools/sign-bundle.py v1.0.0`, which the stage `sign` runs, makes the same checks of the checkout, the tag, the checksums and the
attestation as `tools/sign-release.py`, by the same code. It takes the bundle from the draft or, once the release is public, from the
artifact of the workflow run, which GitHub keeps for 30 days; the attestation is of the file, so it does not matter where it was. The
bundle must also hold the dex files, native libraries, assets, baseline profile and root files of the unsigned APK beside it, byte for
byte and no others; its manifest and resources have another form and rest on the attestation. Then it signs with `jarsigner` as
`playBundle` does (SHA-256, SHA256withRSA) and checks the result: the upload key alone signed it, it holds the files of the unsigned
bundle and one signature, bundletool finds it valid, and it is `io.github.johnnycube.pock8s` with the version name and code of the tag. It
leaves `pock8s-<version>.aab` with its checksum in `build/play/v1.0.0`, and uploads nothing. The signed bundle is never put on GitHub.

`jarsigner -verify` also warns that the certificate chain is invalid, that the certificate is self-signed and that there is no timestamp:
nobody but you vouches for an upload key, and Google Play asks for no more.

#### Upload by hand

**The first bundle of the app has to be uploaded by hand,** and so has any other as long as there is no service account. In the Play
Console the app is created and its forms are filled first (the privacy policy, the content rating, the data safety form, the audience). The
stage `publish` names the file, waits for a typed yes that Google Play took it, and only then makes the release on GitHub public.

- **The track** of an upload by hand is the internal test. The same bundle is moved to production when "Verify a Play build" is done and the
  app was tried on a phone ("Verify"). 1.0.0 did not go this way, but as a draft on production, through the service account.
- **Automatic protection is off,** at every release. It changes the code, and then no Play build can be compared. Turning it off counts for
  bundles that are uploaded afterwards. "Verify a Play build" says how to see it in an APK. It was on for 1.0.0 and off for 1.0.1.
- **App signing:** Google generates the key. Never choose to provide a key of your own; the release key stays here. The Console shows the
  SHA-256 of its certificates, up to three. It showed two for pock8s, and Google's APK has a third: "The keys of Google Play" says where
  they stand. Look before each release whether they are still the same, and at the APK after each upload ("Verify a Play build").

To see what Google makes of a bundle before anything is public on GitHub, run `scripts/release.sh publish v1.0.0 --only play`, install it
from the internal test, and then run `scripts/release.sh publish v1.0.0`.

#### Upload with a service account

**1.0.0 went to Google this way,** on 29 December 2026, as a draft on the track `production`. 1.0.1 followed on the same day as a full
release, with `--production`. Google takes a draft on a track also from an app that never had a reviewed release. It takes a full
release on production only once the app has had one ("Straight to production").

If OpenBao has the entry of a service account, the stage `publish` sends the bundle with `fastlane supply`, together with the listing of
the tag: the texts and pictures of `fastlane/metadata/android` and the changelog named by the version code. All of it is one edit, which
Google takes as a whole or not at all.

- The bundle arrives **as a draft** on the track `internal`, or the one that `--track` names. You send it on in the Play Console. For
  `--track production` the script asks for a typed yes, and that too is a draft. Only `--production` sends no draft, see below.
- A changed listing is no part of a draft: Google reviews it and may show it before the version is out.
- fastlane and every gem have their version and checksum in `scripts/fastlane/Gemfile.lock`, and the Ruby in `mise.lock` beside it. Run
  `mise trust scripts/fastlane` once. The gems go into `build/fastlane`.
- Both signing keys are gone from memory before fastlane is started, and the service account is fetched after its gems are
  installed and removed when it ends. fastlane gets a short list of environment variables and none that names a token, a key or the
  server. It could still read the file with the login's token, as any program of yours could: `--by-hand` does without it.

To set it up: create a service account in a Google Cloud project with the Google Play Android Developer API turned on, with no role in
that project. Invite its address in the Play Console, for this app alone, with the rights to see the app, to release to testing tracks and
to change the store listing. Leave out the right to release to production unless `--track production` or `--production` is wanted. An
account that serves another app too gets these rights for each app by itself. Make a JSON key, store it
as the field `json` of the entry, and delete the downloaded file. To take the rights away, remove the account in the Play Console.

#### Straight to production

```
scripts/release.sh publish v1.0.0 --production
```

The bundle goes to the track `production` as a full release, together with the listing and the notes. Google reviews it, and after the review
shows it to everybody. Nobody has to click in the Play Console, and there is no step on a testing track in which Google's build could be tried.
The script asks for a typed yes; on anything else nothing is published. Then the release on GitHub becomes public, without waiting for the review.

- **Not for the first release of an app.** While an app never had a reviewed release, Google refuses a full one: "Only releases with status
  draft may be created on draft app." The first release goes with `--track production` and without `--production`. It is a draft there, and you
  send it on in the Play Console. `--production` works from the second release on; 1.0.1 was the first that went this way.
- **It can still wait for you.** With managed publishing on in the Play Console, a reviewed release waits for a click under Publishing overview.
  After Google rejected a change, Google may take new ones only unsent: fastlane then hands them over that way without failing, and you send
  them to review there. So look at that page after the upload.
- **What else waits goes along.** The upload sends every change that waits in the Play Console to review, and one that is in review
  already starts again together with it.
- **It is for everybody at once.** fastlane sends the release with the status `completed` and no share of users; a share is only for a rollout
  in steps, which the script does not offer.
- **It needs the service account,** with the right to release to production, and goes with neither `--track`, `--by-hand`, `--local`,
  `--listing` nor `--only github`.
- **A bundle that was uploaded before stays where it is.** The script says so, sends nothing to Google Play, and goes on with GitHub. In the Play
  Console the release on the testing track has **Promote release** for that.

#### Send the listing alone

After a bundle that was uploaded by hand, or for a better text or picture, the listing can go alone. The first command names the
files of the tag that would go and sends nothing; the second one sends them after a typed yes:

```
scripts/release.sh v1.0.0 --listing
scripts/release.sh publish v1.0.0 --listing
```

It makes the same checks of the checkout and the tag as a release, needs the service account and no signing key, and sends the texts and
pictures of `fastlane/metadata/android` in one edit, which Google takes as a whole or not at all. No bundle goes with it, no release and no
track is changed, and the notes of the version stay as they are, since they belong to its release. Google takes it only while a bundle of
the tag is on the track that `--track` names, `internal` without it; after `--production` that is `--track production`. A listing is no
draft: Google reviews it, and may show it to everybody once it did. The same step sends to review whatever else waits in the Play Console under
Publishing overview.

#### What the Play Console says after an upload

Three notes beside a bundle are expected with every version, and none of them asks for a change:

- **The app may not be shown edge to edge for all users.** This is advice. The screens keep clear of the system bars and the camera cutout.
- **The app uses deprecated APIs for edge to edge.** The calls, `setStatusBarColor`, `setNavigationBarColor` and an old cutout mode, are in
  Google's own `androidx.activity`, behind `enableEdgeToEdge()`. The short class names in the note are those that R8 gave.
- **Debug symbols for native code are missing.** The native libraries, of SQLCipher, CameraX and AndroidX's graphics, arrive stripped from
  their publishers, so there are no symbols to send, and `ndk.debugSymbolLevel` would not make any.

The mapping file of R8 is in the bundle, as `BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map`, so the Console can show the
real names in a crash of Kotlin code. The first bundle of pock8s, built on 28 December 2026 without a key, was opened to see it: the file is
there, and its `pg_map_id` is the one that the code names. A note that this file is missing is not expected: then look into the signed bundle.

#### Try a bundle before the tag

`scripts/release.sh --head v1.0.0` builds a bundle of the current commit of `main` here, with `playBundle`, signs it and leaves it as
`build/play/rehearsal/pock8s-1.0.0-rehearsal-<commit>.aab`. It is **no release**. It shows whether the bundle builds and what bundletool
says of it.

If you upload it to a test, its version code is used up, and GitHub's bundle of that code can no longer follow. So raise `versionCode`
before the tag, rename the changelog to it, and change it under "Versions" and in `docs/fdroid/`. Then go on from step 2 of "Release
steps".

This was done once, for 1.0.0: a bundle with code 11 went to the internal test on 28 December 2026, by hand. It was the first bundle of the
app that Google Play got, and the Console has shown the certificates of "The keys of Google Play" since. 1.0.0 took code 12.

### Verify a Play build

Google builds the APKs from the bundle and signs them, so they are never the APK of GitHub byte for byte. As long as automatic
protection is off, the code, the native libraries and the assets are the same files, and they can be compared; the manifest and the resources
cannot, as they have another form. Compare with `tools/compare-apks.py --content`, which fails on a file that is changed, extra or missing in
those three, and says what it did not compare.

Before the release is public there is no APK to download: then take the signed one in `build/signing/v1.0.0`.

**The maintainer, after the upload,** and after `--production` while Google still reviews it: download the signed universal APK that the
Console offers for the bundle, then

```
tools/compare-apks.py --content "<the downloaded>/pock8s-1.0.0.apk" <the universal APK of Google>
apksigner verify --print-certs <the universal APK of Google>
```

Every signer's certificate SHA-256 must be one of the three under "The keys of Google Play"; apksigner prints them in lower case without colons.
Only the apksigner of build tools 37 or newer knows the signature by two keys and shows all three; an older one shows the third alone, the
one for Android 16 and older. With `--max-sdk-version 36` the new one shows what these versions see. A source stamp, if apksigner names one,
is Google's mark of where the APK came from and no signature of the app.

**Automatic protection** shows in the same comparison: `tools/compare-apks.py --content` says that `classes.dex` is different, and the APK of
Google has classes under `com/pairip`, which pock8s does not have. `dexdump` is in the build tools, beside `apksigner`:

```
dexdump <the universal APK of Google> | grep 'Class descriptor.*com/pairip'
```

No line is right. If there are some, turn the protection off in the Play Console. That changes no bundle that is there already: the next
one, with the next version code, is built without it. Google's build of 1.0.0 has these classes, so its code cannot be compared with the APK
on GitHub. Its build of 1.0.1 has none, and the comparison found the same dex files, native libraries and assets.

**On a phone** an installation from Google Play is several APKs: the base, one with the libraries of its processor, one with the pictures of its
screen, and one with texts of its language. Compare all of them together:

```
mkdir play && adb shell pm path io.github.johnnycube.pock8s | sed 's/^package://' | tr -d '\r' |
  while read -r apk; do adb pull "$apk" play/ < /dev/null; done
for apk in play/*.apk; do apksigner verify --print-certs "$apk" | grep 'certificate SHA-256'; done
tools/compare-apks.py --content "<the downloaded>/pock8s-1.0.0.apk" play/*.apk
```

It names the processors whose libraries are absent, since a phone gets only its own. Files in `META-INF` and other small files beside the code
are listed where they differ and fail nothing.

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

`release.yml` builds the APK, so GitHub can say, signed, which workflow built it from which commit. The job `attest` does that for the
unsigned APK, the unsigned bundle and the SBOM, before the draft is made. It is the only job that may sign such a statement, and it runs
nothing of this repository. GitHub attests for a private repository only in its Enterprise plan, so the workflow stops in a private copy
before it builds. Releases up to 0.4.0 have no attestation, and 0.9.0 has no bundle.

What it says is limited to the workflow, the tag, the commit, and that the job `attest` ran on a runner of GitHub's. The files come from the
job `build`, and the statement says nothing of the runner of that one: somebody with admin rights on the repository who got `build` onto a
runner of their own would get their file attested too. Against that stand the setting "no self-hosted runner", and your own build
of the tag before publication ("Sign and publish").

`tools/sign-release.py` signs only an APK with this attestation, and `tools/sign-bundle.py` only such a bundle. The published APK has
another checksum, because of its signature, so `gh attestation verify` does not know it. For the SBOM anybody can ask:

```
gh attestation verify pock8s-1.0.0.cdx.json --repo johnnycube/pock8s \
  --signer-workflow johnnycube/pock8s/.github/workflows/release.yml --source-ref refs/tags/v1.0.0
```

`--source-ref` belongs to it: whoever can write to the repository could change the workflow on a branch and let it attest any file,
but only the maintainer can make the tag. For the APK the check that counts is the certificate of the signature ("Verify"), and that it
holds what the source gives is shown by building it again ("Reproduce a release").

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
  refuse its software-only Keystore, so the app stops at the lock screen there ("pock8s cannot run on this device"). "The minified check"
  runs the same code on an emulator; the real device is the part only it can answer.

### The permissions

`verifyReleaseManifest`, part of `check` and of every release build, compares the merged release manifest with
`ReleasePermissions` in `build-logic`: the permissions it asks for, those it declares, and the other apps it wants to see
(`queries`). Both must be equal, so an update of a library that brings a permission stops the build, and so does an entry that
the manifest no longer has. The list holds the reason of each entry. In short:

| Permission | Why |
| --- | --- |
| `INTERNET` | the clusters and identity providers of the user |
| `ACCESS_LOCAL_NETWORK` | clusters on the LAN, from Android 17 on |
| `ACCESS_NETWORK_STATE` | whether a VPN carries a LAN address |
| `HIDE_OVERLAY_WINDOWS` | no window of another app over a confirmation |
| `CAMERA` | the scan of a kubeconfig QR code |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS` | a running port-forward and its notification |
| `USE_BIOMETRIC`, `USE_FINGERPRINT` | the unlock; from androidx.biometric |
| `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, the app's own | receivers closed to other apps; from androidx.core |

When the build names a new one, find the library that brings it in
`app-android/build/outputs/logs/manifest-merger-release-report.txt`. If the app does not need it, remove it in the app's manifest with
`tools:node="remove"`. If it does, the same commit adds it to the list, to this table, to "Permissions" in
`site/content/privacy.md` and to the listing in `fastlane/metadata/android/en-US/full_description.txt`.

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
debuggable flag and `res/values/strings.xml` with the app's name, and nothing else; `app-android/src/release` holds
nothing, or is not there, since the minified build does not read it and a manifest or a resource there would reach the
release APK alone; and the two build types must have the same manifest placeholders and generated
resource values, from the DSL or a variant callback. It compares only the APKs that `output-metadata.json` names, those
of the last build: an unsigned release APK from an earlier `./gradlew build` may still lie beside the signed one of
`releaseApk`. It is part of `./gradlew build`, so CI runs it, and no minified APK is assembled without it. R8 for the
minified build waits for R8 for release, so the two never share the build's memory, and a build whose R8 tasks that
order does not cover (a name AGP changed, a third R8 run) stops before its first task (`SerialR8`). Measured on 23 December
2026 with CI's settings but a 3 GB daemon (Kotlin in the daemon, two workers, the daemon exits when out of memory), in a
cgroup held at 7 GB: the two R8 runs took 194 and 181 s one after the other, the build's anonymous memory stayed at or
below 6.25 GiB while they ran, without swap, and its peak, 6.91 GiB with 0.61 GiB swapped, came later, in the tests. GitHub's
runner was not measured. The demo cluster does not use the client library, so this check needs a throwaway cluster and a
kubeconfig that holds nothing else (`CONTRIBUTING.md`, "Live tests").

```
./gradlew :app-android:verifyMinifiedIsRelease
adb install -r app-android/build/outputs/apk/minified/app-android-minified.apk
adb push <throwaway kubeconfig> /sdcard/Download/throwaway-kubeconfig.yaml
adb logcat -c
```

Then set up the lock, import the kubeconfig and walk the app: Home, a list, a detail with its YAML, logs, events, the
palette, Settings and Licences, a write on the throwaway cluster, a lock and an unlock, and a process death (`adb shell am
kill io.github.johnnycube.pock8s.minified` while the app is in the background) that must bring back the same screen.
Then the demo cluster, with the network off: add it with **Try the demo cluster**, scale and restart a Deployment through the write
window, open a shell, forward the Service `web` in `shop`, open its address in the browser, see the notification and stop the forward,
remove the demo and add it again.
`adb logcat` must show no crash. Afterwards:

```
adb uninstall io.github.johnnycube.pock8s.minified
adb shell rm /sdcard/Download/throwaway-kubeconfig.yaml
```

The build type and `verifyMinifiedIsRelease` exist since 0.9.0. The first walk was on 27 December 2026, with an earlier commit
of that release, on an emulator with API level 37 and a throwaway k3d cluster: every point passed, without a crash. It found
two faults in the app, which were fixed after it. So the walk is due again on the commit to be tagged, as "Release steps" says.

### Reproduce a release

Anyone can build the APK of a release from its source and compare it with the published
one, byte for byte, all but the signature. The build needs no key. What it needs:

| What | Version | Pinned in |
| --- | --- | --- |
| JDK | Eclipse Temurin 27.0.1.1+4 | `mise.toml`, with its checksum in `mise.lock`; CI takes the same |
| Android SDK | platform `android-37.2`, build tools `37.0.0` | `gradle/libs.versions.toml` |
| Gradle, plugins, libraries | as the source says | the wrapper's checksum and `gradle/verification-metadata.xml` |
| kube-kmp | the version in `gradle/libs.versions.toml`, from Maven Central | `gradle/verification-metadata.xml` |

```
V=1.0.0
git clone --branch "v$V" https://github.com/johnnycube/pock8s
cd pock8s
./gradlew --no-build-cache :app-android:assembleRelease
tools/compare-apks.py "<the downloaded>/pock8s-$V.apk" .
```

The last line must print `IDENTICAL apart from the signature`. `tools/compare-apks.py` (Python 3, nothing else) takes two
APKs, or a checkout with one release APK built in it, and otherwise names each file that differs: in content,
compression, time, mode, order or alignment. It leaves out the signing block, the zeros that align it and the offset it
moves, and refuses a signing block that holds anything but signatures. It does not check who signed: that is
`apksigner verify` under "Verify". Compare the unsigned APK as the build wrote it: `apksigner sign` aligns every file
anew, unless `--alignment-preserved true` is given, as `tools/sign-release.py` does.

What must be the same, beside the source:

- **The build of the JDK that runs Gradle, not only its version.** The Android Gradle plugin compresses with the JDK's zlib.
  Temurin brings the classic one; Homebrew's and others take the system's, often zlib-ng, which packs the same bytes another
  way. `JAVA_HOME` must be the Temurin of the table: `mise exec -- ./gradlew ...` sees to it.
- The packages of the Android SDK in the table, which Gradle does not check.
- No build cache. It can hold files that another JDK compressed on the same computer: on 25 December 2026 the sibling app poctos
  published an APK with such files, which a build of its tag does not give. Hence `--no-build-cache` above and in the workflows.

With another zlib `compare-apks.py` names `assets/dexopt/baseline.prof` and `.profm` as different in content, as they are
compressed inside, and other files as compressed differently, which can move the alignment of those behind them. The code and
the resources are the same then, but the APK is not.

Nothing else of the machine may enter the APK. The Android Gradle plugin used to write the commit into
`META-INF/version-control-info.textproto`, or an error in a git worktree or a source archive; the build leaves that file
out after 0.4.0.

Tried on 20 December 2026, on one computer, with the code after 0.4.0: two checkouts in different folders, built without the
build cache, gave the same unsigned APK byte for byte, and the same SBOM. With Homebrew's JDK 27.0.1.1, which has zlib-ng, 52 of
the 499 files differed from a build with Temurin: 50 in their compression and the two profiles. Unpacked all 52 are equal, and
Temurin's content packed again with the other zlib gives the other APK's bytes. The APK of 0.9.0 was the first published
one that was compared with builds of its tag, on the maintainer's computer and on GitHub's runner: identical apart from the signature.

`.github/workflows/verify-release.yml` does the same on a runner, started by hand with the name of a tag: it builds the
unsigned APK with the JDK of the tag's `mise.toml` and without any cache, downloads the APK of the GitHub Release, checks
its checksum and that the release key alone signed it, and compares the two, and then the published SBOM with the one it
writes. It may only read, signs nothing and publishes nothing. It does not see a draft, so it runs after the release is public; before that, compare by hand ("Sign and publish"). It
first ran for 0.9.0.

The workflow refuses releases up to 0.4.0: they were built with kube-kmp from a checkout beside pock8s. By hand they also need
that checkout, made after the first clone above and before `cd pock8s`:

```
git clone --branch "$(cat pock8s/.github/kube-kmp-ref)" https://github.com/johnnycube/kube-kmp     # 0.1.5 to 0.4.0
git clone --branch "v$V" https://github.com/johnnycube/kube-kmp                                    # 0.1.0 to 0.1.4
```

They were built with the Temurin 27 that `setup-java` chose that day and have no SBOM. They were also built before the source was public,
from commits that were made again for the public repository, so the tag of today does not name the very commit of that build. Whether
they can be matched was not tried.

## Versions

`versionName` and `versionCode` are set in `app-android/build.gradle.kts`. `versionName` follows semantic versioning
and equals the tag without the `v`. `versionCode` starts at 1 for 0.1.0 and grows; a code is never reused, because Android
refuses to install a lower one over a higher one. One tag has one code, the same on GitHub and for every store. Google Play takes a code
only once: one that was uploaded is used up, also on a test track and also when GitHub never saw it, so the next try has the next code and,
if the tag was pushed, a new version. A store may miss a version.

0.4.1 was never tagged (a check on an emulator found faults in its build, and its fixes came with 0.9.0). 0.4.0 has
`versionCode` 9 and 0.9.0 has 10. The build carried 10 from the preparation of 0.4.1 already, but no APK with it was
published before 0.9.0. 11 was the code of a trial: a bundle of 1.0.0 before its tag, which went to Google Play's internal test on
28 December 2026 and used the code up ("Try a bundle before the tag"). 1.0.0 has 12, 1.0.1 has 13, 1.0.2 has 14. The next release has 15.

## CI

`.github/workflows/ci.yml` runs `./gradlew build detektCheck` on Linux for every push to `main`, every pull request and on
demand, and in a job of its own the hooks of `.pre-commit-config.yaml` and a search of the history for secrets. It also runs
`verifyBundleIsRelease`, so that a bundle that does not build or is not the APK's code shows before the release day; `build` alone makes no
bundle. It never signs: the release APK and the bundle it builds are unsigned. It takes kube-kmp from Maven Central, at the version in
`gradle/libs.versions.toml`, as a release does, and never builds it from a checkout: `settings.gradle.kts` refuses
`kubekmp.local` there.

No job of `ci.yml` needs a secret, so a pull request from a fork or from a bot is built like any other.

Only a run on `main` writes the caches. Pull requests and other branches read them and write nothing, so code that `main` has not taken in cannot reach a later run on
`main` through a cache. `release.yml`, `verify-release.yml` and `vulnerabilities.yml` write no cache.

`vulnerabilities.yml` looks up what the app ships and what its build uses, on pull requests and each week
(`CONTRIBUTING.md`, "Dependencies"). `codeql.yml` reads the workflows and scripts; it is skipped in a private copy.

All workflows run on Linux only. Their permissions are `contents: read`; the release's draft job alone gets
`contents: write`, its attest job the two of an attestation, and CodeQL the one to write its results. Every action is pinned to a commit with its release in a comment, checkouts do not persist
credentials, and `setup-gradle` validates the wrapper jar. Gradle checks every dependency against
`gradle/verification-metadata.xml` (see `CONTRIBUTING.md`,
"Dependencies"). On failure, test reports, lint reports and the screenshot
differences are uploaded as the `reports` artifact.
