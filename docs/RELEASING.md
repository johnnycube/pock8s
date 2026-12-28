# Releasing pock8s

A release is a `v<version>` tag in this repository, signed by the maintainer. Pushing it starts `.github/workflows/release.yml`, which
checks the tag, tests and builds the APK and leaves it unsigned in a draft release. The maintainer signs that very file on their own
computer and makes the release public, both with `scripts/release.sh` ("The release script"). So the published APK is the one GitHub built
plus a signature, and the signing key is not on GitHub ([decision 0008](decisions/0008-releases-signed-locally.md), [decision
0009](decisions/0009-one-release-script.md)). Obtainium follows the public releases. Nothing is published to a store yet.

kube-kmp has its own versions. Releases after 0.4.0 take it from Maven Central, at the version in `gradle/libs.versions.toml`, and
Gradle checks its files against the sums in `gradle/verification-metadata.xml`. So a kube-kmp release that the app needs is on Maven
Central first. Releases up to 0.4.0 built it from `../kube-kmp`, at the tag named in `.github/kube-kmp-ref` of their commit: up to
0.1.4 the tag of the same name, for 0.1.5 `v0.2.0`, for 0.2.0 `v0.3.1`, for 0.3.0 `v0.4.0` and for 0.4.0 `v0.5.0`.

Google Play is planned after 1.0, once there is a demo mode. It gets its own key, Play App Signing with a key that Google generates plus a
separate upload key; the release key below is never uploaded to Google ("Google Play"). F-Droid is to follow later, without a date, and
then carries the same signature as the GitHub releases, through reproducible builds (`docs/ROADMAP.md`, "Distribution and signing").
`docs/fdroid/` holds the draft of the app's file for fdroiddata, `fastlane/metadata/android/en-US` the listing for the stores.

## The release key

| What | Where |
| --- | --- |
| Keystore | PKCS12, alias `pock8s`, kept outside the repository by whoever releases |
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

What Gradle signs is not published: a release is signed by `tools/sign-release.py` ("Sign and publish"). In a Gradle build only the
task `releaseApk` signs, and only when the command line names it in full, as `releaseApk` or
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
uninstall, which deletes the vault and all imported clusters. A leaked key lets anyone ship an "update". So:

- Keep two offline copies of `release.jks` (for example an encrypted USB stick and a second one stored elsewhere)
  and keep the password apart from them, in a password manager. Never put either into a cloud drive, a repository,
  a chat or a secret of a workflow.
- After making a backup, check it: `keytool -list -v -storetype PKCS12 -keystore <backup>/release.jks` must show the
  alias `pock8s` and the certificate SHA-256 above.
- If the key is ever leaked, stop releasing with it and rotate it with `apksigner rotate`: the
  signing lineage that the v3 scheme carries lets installed apps accept updates signed with the new key. A lost key
  cannot be recovered or rotated.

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

The workflows of this repository need no secret. A workflow's own token reads what it needs, and the release key is not on GitHub.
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

`scripts/release.sh` runs the maintainer's half of a release. "Release steps" says what comes before it, and "Sign and publish" what it does,
and why.

```
git pull --ff-only --verify-signatures && git -c gpg.minTrustLevel=fully verify-commit HEAD && git fetch --tags &&
  scripts/release.sh v1.0.0            # checks, waits for the build, signs, and stops
scripts/release.sh publish v1.0.0      # makes the release public
```

Keep the `&&`: the script runs beside the key and cannot vouch for itself, so the commit it comes from is checked first ("Sign and
publish"). With `--tag` it also makes and pushes the tag, after it showed the commit and got a typed yes. `--help` lists all options.

| Stage | What it does |
| --- | --- |
| `check` | Looks at the checkout, the tag and the secrets on GitHub, waits for the build, and holds the APK and the SBOM of the draft against their checksums and GitHub's attestations. It needs no key |
| `sign` | Signs the APK with `tools/sign-release.py` and checks it. It changes nothing on GitHub |
| `publish` | Checks the signed APK once more and makes the release public. It needs no key |

Without a stage it checks, signs and stops, so that the APK can be compared and tried on a phone ("Sign and publish"); `--publish` goes on
at once. After an interruption run the same command again: an APK that is signed already is checked and kept, and no key is loaded for it.
Each stage makes all checks again, which costs time and nothing else. A second run beside one that is not over is refused. The script
runs on Linux.

### The key comes from OpenBao

The script needs `bao` with a valid login (`bao login -method=oidc`). It reads the entry `projects/pock8s/android` of the KV version 2 mount
`kv`, and there the fields `keystore_p12_base64`, `keystore_password`, `keystore_type`, `key_alias` and `certificate_sha256`. The settings
`POCK8S_BAO_MOUNT` and `POCK8S_BAO_RELEASE_PATH` name another place. `BAO_ADDR` names the server, over https; this repository names none. These
settings come from the environment or from `~/.config/pock8s/release.env`, lines of `NAME=value`. No secret belongs in that file, and the
script refuses a line that it does not know. It also refuses to load anything while `BAO_SKIP_VERIFY`, `BAO_AGENT_ADDR` or one of their
`VAULT_` names is set: `bao` would then trust any server, or go to another address.

**The login is worth as much as the key.** `bao login` writes its token to `~/.vault-token`. Until the token expires, whoever has that file,
also from a copy of the disk, can fetch the key. So let the login's role give tokens that live an hour or two and may read this entry
alone, and end the login after a release:

```
bao token revoke -self
```

The key is written into a folder of its own under `XDG_RUNTIME_DIR`, which is in memory and for you alone, and the folder is removed when
the step ends, fails or gets a signal. It is in no argument, no variable and no output. Before it signs, its certificate must be the one that
the entry names and the one above. In memory a plain `rm` is enough, as nothing is left to overwrite. The script refuses a folder on a
disk unless `--allow-disk` is given; it then overwrites the files first, which an SSD may not honour. After `kill -9` or a crash the folder
stays until you log out: look for `pock8s-release.*` there. Memory can also be written to a swap file, so encrypt that. The script turns
core dumps off for itself and what it starts, so that a program that crashes beside the key does not leave its memory in a file; a
collector of the whole system may be set up to take one all the same.

`--local` takes the keystore that `POCK8S_RELEASE_KEYSTORE` names, for when the server cannot be reached. It belongs on a medium that is
connected only then, such as the encrypted stick of the backup. A keystore that stays in the home folder undoes what loading it from OpenBao
is for: once a release was signed with the key from there, and the backup is checked ("Backup"), delete it from the computer.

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
   `images/featureGraphic.png`, a picture of 1024 x 500 pixels that Google Play asks for. That picture is still to be made, and there
   is no tag without it. `tools/check-release.py` checks most of this, the listing too; the workflow refuses a tag that it refuses.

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
   number and date from the tag. `site/README.md`, "Versions", has the details. 0.9.0 needs none either: the website is not deployed for a
   `v0.*` tag, and goes on showing the guide of 0.4 until 1.0.0.

   For 1.0.0 the same commit also sets, on the website:

   - Before the cut, in `site/content`: `docs/roadmap.md` and its `description`, which speak of the way up to 1.0.
   - After the cut, the guide of 0.4 goes:
     1. Delete `site/versions/v0.4/` and its line in `site/versions/versions.json`, with the comma that is then left at the
        end of the line before.
     2. Run `site/shared/versions.py config`.
     3. Run `A11Y=require site/check-offline.sh`, then `git add site`.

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
     `gradle/verification-metadata.xml`. The APK it hands over is unsigned.
   - `attest` lets GitHub attest the unsigned APK and the SBOM ("What is attested").
   - `draft`, the only job with `contents: write`, checks that the files are the ones of `build` and that the tag still names the
     commit, and makes a draft release with the notes file. It holds `pock8s-<version>-unsigned.apk`, the SBOM
     `pock8s-<version>.cdx.json`, and `pock8s-<version>-unsigned.sha256` with the checksums of both.

   No job uses a cache or reads a secret. Only those who may write to the repository see a draft. **Do not publish it on the website of
   GitHub:** it holds an APK that no phone installs, and the next step makes it public.

6. **Sign, try and publish** on your own computer: `scripts/release.sh v1.0.0`, the comparison and the phone, then
   `scripts/release.sh publish v1.0.0`. See below. Do it soon after the tag: the tag also deploys the website, which then names a
   version that is not there yet.

7. **Check the published release:** download the APK and run the commands of "Verify" below.

8. **Build it again and compare:** `gh workflow run verify-release.yml -f tag=v1.0.0` ("Reproduce a release").

The workflow in this form has not run on GitHub yet, and neither `scripts/release.sh` nor `tools/sign-release.py` has made a release. As
the workflow comes from the tag, a fault in it cannot be repaired for that tag either. So let a smaller version go through all steps
before a tag that matters: 0.9.0 is that version, for 1.0.0.

### Sign and publish

This is what `scripts/release.sh` runs. By hand it needs only `tools/sign-release.py`. That needs `git`, `gh` 2.67.0 or newer with the
login of somebody who may write to the repository, a JDK, the build tools 37.0.0 under `ANDROID_HOME`, `POCK8S_RELEASE_KEYSTORE` with the
password file ("The release key"), and the file of the next section. An older `gh` could report success where there was no attestation
(CVE-2025-25204), so the script refuses it. No Gradle runs.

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

   This is the only check before publication that does not rely on the runner that built the APK ("What is attested").

3. **Try the APK** on a real device ("Verify"): a public release is never replaced, so a fault found later needs a new version.

4. **Publish:** `tools/sign-release.py --signed v1.0.0`. It repeats every check, needs no key, and publishes the very APK that was tried,
   which `build/signing/v1.0.0` has to have still. Without `--signed` it signs again if that is gone.

What the script checks before it signs:

- The checkout has no changes and is a commit of `main`. That commit is signed by a key your computer trusts.
- The tag is signed by such a key that is in `.github/allowed_signers` of `main` as well, names a commit of `main` and is the same tag on
  GitHub.
- No secret is on GitHub, and there is one draft for the tag with only the files expected.
- The unsigned APK and the SBOM have the workflow's checksums, and GitHub's attestation says that `release.yml` made them
  from this tag and commit.
- The key in the keystore has the certificate above.

Then it signs with `apksigner`, v2 and v3, and checks the result: the release key alone signed it, the APK is the unsigned one but for the
signature (`tools/compare-apks.py`), and it is `io.github.johnnycube.pock8s` with the tag's `versionName`. It uploads
`pock8s-<version>.apk` and `pock8s-<version>.apk.sha256`, downloads and compares them, and removes the unsigned APK and its
checksums. As the last step it makes the release public, with the APK, its checksum and the SBOM: not a prerelease, because Obtainium
skips those by default, and with one `.apk` only. With `--no-publish` it stops after the checks of the signed APK and changes nothing on
GitHub. It prints neither the key nor the password, and does not read the password itself.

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
| A job of `release.yml` failed for a reason outside the code, such as the network | "Re-run failed jobs", within 7 days, as the files of the run are kept no longer, or `gh workflow run release.yml --ref v1.0.0`. `--ref` must be the tag: a run from a branch is refused |
| `draft` says that there is a draft already, or a draft lacks a file | `gh release delete v1.0.0` without `--cleanup-tag`, which would delete the tag; then run the job again. Look first that it is a draft and no public release |
| `tools/sign-release.py` was interrupted, or GitHub did not answer | Run it again. It looks at what the draft holds, repeats every check and goes on from there |
| It says that a file does not fit: another checksum, no attestation, a file that does not belong there, a signed APK of unknown origin | Do not sign by hand. Find out where the file comes from. Then delete the draft and let the workflow build again |
| It lacks the unsigned APK, which an earlier run on another computer removed | Go on where `build/signing/v1.0.0` is, or delete the draft and let the workflow build again |
| It says that HEAD has no good signature | Read what the commits changed, the script first. If they are what you want, put a signed commit of your own on top of `main` |
| The draft was published by hand, so the release is public without the signed APK, and the script says that it does not hold exactly its files | `gh release edit v1.0.0 --draft=true`, then run the script: it goes on with the draft. No phone installs the unsigned APK, so nobody has it on one |
| It says that something else is wrong with a public release, such as another signature or checksum | `gh release edit v1.0.0 --draft=true` first, so that nobody else gets it. Then find out where the file comes from. If anybody may have fetched it, say so in a new version and do not use this one again |
| It has a fault itself | Mend it on `main`. The script of a later commit of `main` signs an older tag too |
| The code has a fault | Delete the draft and release a new version; a tag is never moved |
| GitHub cannot build | Wait. An APK of a local Gradle build is not published in its place |

### Google Play

**The Play bundle of pock8s comes after 1.0.0.** Until then `scripts/release.sh` says that it leaves Google Play out and makes the release on
GitHub alone; `--only play`, `--listing` and `--head` stop. The half for Google Play is there all the same, in `scripts/lib/play.sh`,
`scripts/fastlane` and `tools/sign-bundle.py`: these files are those of the sibling app poctos but for the names, and their tests run in CI.
What the script's `--help` and the last two parts of this section say of Google Play, and the headings that these files name and this
document lacks, are for that time. To turn it on, in one commit:

- the task `playBundle` with its checks in the build, and bundletool in `mise.toml`,
- the unsigned bundle in `release.yml`: built, checked, attested, and in the draft with its checksum, and kept with the run for 30 days,
- an empty `NO_PLAY_BUNDLE` in `tools/sign-release.py`. A test fails while it, the workflow and the build do not agree,
- the sections of poctos's `docs/RELEASING.md` on the upload key, on publishing on Google Play and on checking a Play build, and what its
  `SECURITY.md` says of the service account,
- `docs/ROADMAP.md`, "What follows once there is a Play listing".

The Play Console shows the SHA-256 of the certificates that Google signs with, up to three. Once there are any, they go into
`PLAY_SIGNERS_SHA256` in `tools/check-release.py` and, in the same commit, into `SECURITY.md`, this document, the website's install page and
its `assetlinks.json`. The check of a release refuses them in those places while the tool does not know them, and asks for them there once
it does.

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
the tag is on the track that `--track` names, `internal` without it. A listing is no draft: Google reviews it, and may show it to everybody
once it did. The same step sends to review whatever else waits in the Play Console under
Publishing overview.

#### What the Play Console says after an upload

Three notes beside a bundle are expected with every version, and none of them asks for a change:

- **The app may not be shown edge to edge for all users.** This is advice. The screens keep clear of the system bars and the camera cutout.
- **The app uses deprecated APIs for edge to edge.** The calls, `setStatusBarColor`, `setNavigationBarColor` and an old cutout mode, are in
  Google's own `androidx.activity`, behind `enableEdgeToEdge()`. The short class names in the note are those that R8 gave.
- **Debug symbols for native code are missing.** The native libraries, of SQLCipher, CameraX and AndroidX's graphics, arrive stripped from
  their publishers, so there are no symbols to send, and `ndk.debugSymbolLevel` would not make any.

The mapping file of R8 is in the bundle, as `BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map`, so the Console can show the
real names in a crash of Kotlin code. A note that this file is missing is not expected: then look into the signed bundle.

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
unsigned APK and the SBOM, before the draft is made. It is the only job that may sign such a statement, and it runs nothing of this
repository. GitHub attests for a private repository only in its Enterprise plan, so the workflow stops in a private copy before it
builds. It has not run yet: releases up to 0.4.0 have no attestation.

What it says is limited to the workflow, the tag, the commit, and that the job `attest` ran on a runner of GitHub's. The files come from the
job `build`, and the statement says nothing of the runner of that one: somebody with admin rights on the repository who got `build` onto a
runner of their own would get their file attested too. Against that stand the setting "no self-hosted runner", and your own build
of the tag before publication ("Sign and publish").

`tools/sign-release.py` signs only an APK with this attestation. The published APK has another checksum, because of its signature, so
`gh attestation verify` does not know it. For the SBOM anybody can ask:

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
  refuse its software-only Keystore, so the app stops at the lock screen there ("Unlock failed"). "The minified check"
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
Temurin's content packed again with the other zlib gives the other APK's bytes. Not tried: a second computer, and a published
APK against one built from its tag.

`.github/workflows/verify-release.yml` does the same on a runner, started by hand with the name of a tag: it builds the
unsigned APK with the JDK of the tag's `mise.toml` and without any cache, downloads the APK of the GitHub Release, checks
its checksum and that the release key alone signed it, and compares the two, and then the published SBOM with the one it
writes. It may only read, signs nothing and publishes nothing. It does not see a draft, so it runs after the release is public; before that, compare by hand ("Sign and publish"). It
has not run yet.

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
and equals the tag without the `v`. `versionCode` starts at 1 for 0.1.0 and grows by one with every published
release; a code is never reused, because Android refuses to install a lower one over a higher one.

0.4.1 was never tagged (a check on an emulator found faults in its build, and its fixes came with 0.9.0). 0.4.0 has
`versionCode` 9 and 0.9.0 has 10. The build carried 10 from the preparation of 0.4.1 already, but no APK with it was
published before 0.9.0. 1.0.0 gets 11.

## CI

`.github/workflows/ci.yml` runs `./gradlew build detektCheck` on Linux for every push to `main`, every pull request and on
demand, and in a job of its own the hooks of `.pre-commit-config.yaml` and a search of the history for secrets. It never signs: the release APK it builds is unsigned. It takes kube-kmp from Maven Central, at the version in
`gradle/libs.versions.toml`, as a release does, and never builds it from a checkout: `settings.gradle.kts` refuses
`kubekmp.local` there.

No job of `ci.yml` needs a secret, so a pull request from a fork or from a bot is built like any other.

Only a push to `main` writes CI's caches, from the commit that `main` has. Pull requests and runs by hand
read them.

`vulnerabilities.yml` looks up what the app ships and what its build uses, on pull requests and each week
(`CONTRIBUTING.md`, "Dependencies"). `codeql.yml` reads the workflows and scripts; it is skipped in a private copy.

All workflows run on Linux only. Their permissions are `contents: read`; the release's draft job alone gets
`contents: write`, its attest job the two of an attestation, and CodeQL the one to write its results. Every action is pinned to a commit with its release in a comment, checkouts do not persist
credentials, and `setup-gradle` validates the wrapper jar. Gradle checks every dependency against
`gradle/verification-metadata.xml` (see `CONTRIBUTING.md`,
"Dependencies"). On failure, test reports, lint reports and the screenshot
differences are uploaded as the `reports` artifact.
