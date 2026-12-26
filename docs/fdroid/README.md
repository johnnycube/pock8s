# F-Droid

[io.github.johnnycube.pock8s.yml](io.github.johnnycube.pock8s.yml) is the draft of pock8s's file for F-Droid's
[fdroiddata](https://gitlab.com/fdroid/fdroiddata), where it becomes `metadata/io.github.johnnycube.pock8s.yml`. Nothing in this
repository reads it. The listing that F-Droid shows, with its texts and pictures, is in `fastlane/metadata/android/en-US` and is read
from the tagged commit.

F-Droid builds the unsigned release APK from the tag (`gradle: yes` runs `assembleRelease` in `app-android`) and compares it with the
APK of the GitHub release (`Binaries`). Only if the two are the same, all but the signature, does it publish ours, with the signature of
the release key (`AllowedAPKSigningKeys`). It must stay that way: the login through the pock8s link works only in an app with this
certificate, which `site/static/.well-known/assetlinks.json` names.

## Before it is sent

All of this must be true first:

- [ ] The project has been public for some months. In December 2026 F-Droid found the sibling app poctos too new.
- [ ] The repository is public: F-Droid clones it and downloads the APK without an account.
- [ ] The signed tag `v1.0.0` exists, and its commit has `versionName` 1.0.0, `versionCode` 10 and the listing. With another code, the
      file `changelogs/10.txt` and the draft change with it.
- [ ] The GitHub release v1.0.0 has `pock8s-1.0.0.apk`, signed with the release key. Its certificate's SHA-256 fingerprint in
      [SECURITY.md](../../SECURITY.md) and in `assetlinks.json` is the one in `AllowedAPKSigningKeys`, there in lower case and without
      colons.
- [ ] F-Droid's build server, in its container image, has built the tagged commit once with Debian's OpenJDK 25 as the draft says, and
      its APK is the one of the release but for the signature. This has not been tried for pock8s. The known risk is the JDK: the
      release is built with Temurin, and a JDK with another zlib compresses files differently
      ([RELEASING.md](../RELEASING.md), "Reproduce a release"). `tools/compare-apks.py` names the files that differ. If it is the
      zlib, let the draft install the Temurin of `mise.toml`, with its checksum, in place of Debian's JDK. Leaving out `Binaries`
      is no way out: F-Droid would then sign with its own key, and the login through the pock8s link would not work.
- [ ] The listing says what the app of the tag can do. It names no TalkBack, large fonts, keyboard or mouse, because the accessibility
      pass was still open when it was written. The maintainer has since walked through the app on a phone: add a line for what that
      covered, TalkBack, large fonts and Voice Access. No check of a hardware keyboard or a mouse on a device is recorded.
- [ ] `fdroid lint` and `fdroid rewritemeta` accept the file. Neither has been run on it.

kube-kmp needs nothing here: the build takes it from Maven Central, one of the repositories F-Droid allows, so the draft has no `srclibs`
and names no second repository.

Then drop the comments, the one behind `AllowedAPKSigningKeys` included, put the full commit hash of the tag into `commit`, and open the
merge request.

## What the draft removes before the build

F-Droid's scanner refuses some files that the app does not need, so `rm` takes them away:

- `site/_vendor`: the website's theme has a `package.json` without a lock file.
- The six `.json.gz` files in `data-kube/src/jvmTest/resources/openapi`: recorded OpenAPI documents that only tests read. If they become
  plain JSON, their six lines go.

## The listing

F-Droid's limits are 80 characters for the short description, 4000 for the full one and 500 for a changelog. Each release needs a
`changelogs/<versionCode>.txt`.

The phone pictures are copies of the screenshot tests' `compact-light.png`; copy them again when those change:

| Picture | From |
| --- | --- |
| 1 | `feature-logs/screenshots/logs-workload` |
| 2 | `feature-detail/screenshots/detail-yaml` |
| 3 | `feature-detail/screenshots/detail-events-pod` |
| 4 | `feature-helm/screenshots/helm-history` |
| 5 | `feature-terminal/screenshots/terminal-confirm` |
| 6 | `feature-clusters/screenshots/trust-first-use` |

`images/icon.png` is `branding/png/pock8s-icon-512.png` without its metadata (`exiftool -all=`), which fdroiddata's checks refuse.

Google Play asks for more than F-Droid: pictures whose long side is at most twice the short one (these are 400 x 860), and an icon with
8 bits per channel (this one has 16).
