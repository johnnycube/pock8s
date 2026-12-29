# Security policy

pock8s holds cluster credentials, OIDC tokens and TLS trust decisions on a phone, so security reports are
welcome and taken seriously.

## Reporting a vulnerability

Please report vulnerabilities privately through GitHub's private vulnerability reporting:
open the repository's **Security** tab and choose **Report a vulnerability**
(<https://github.com/johnnycube/pock8s/security/advisories/new>).

Do not open a public issue, pull request or discussion for a vulnerability.

A useful report contains:

- the app version or commit, the Android version and the device,
- what an attacker controls (for example a kubeconfig or QR code, an API server response, an OIDC provider,
  another app on the device, or physical access to an unlocked or locked device),
- the impact, and steps or a test that reproduce it.

I answer as soon as I can. Fixes are developed in a private fork of the advisory and
published together with the advisory once a fixed release is available. Reporters are credited unless they
prefer otherwise.

Problems in the Kubernetes client library belong to [kube-kmp](https://github.com/johnnycube/kube-kmp) and its own
security policy. If you are unsure where a problem lives, report it here.

## Supported versions

Only the latest release receives security fixes. There are no long-term support branches. A release can appear on Google Play later
than on GitHub, because Google reviews it first.

## Verifying a release

Release APKs are attached to the GitHub Releases of this repository with their SHA-256 and the list of what they are built
from (SBOM). The release workflow (`.github/workflows/release.yml`) builds each one from a tag signed with the maintainer's SSH
key. The maintainer signs the APK that it built on their own computer and publishes it: the published APK is the built one plus a
signature. The key that signs the APK is not on GitHub, so whoever took over the account or a workflow there could not sign an update
that installs over the app. They could still try to have the maintainer sign it. Against that the maintainer's computer keeps its own list
of the keys it trusts, outside the repository, and signs only for a tag, and with a script from a commit, that one of them signed. This
rests on the maintainer checking that commit before running the script, and on building the tag themselves to compare, as GitHub's
statement below does not say which runner built the APK ([docs/RELEASING.md](docs/RELEASING.md), "Sign and publish").

The maintainer's script (`scripts/release.sh`) fetches the signing keys from a secret store of the maintainer's when it needs them, one at
a time, and keeps each in the clear only in a folder in memory, for the user alone, until the step that signs is over. The script leaves
no key on the disk. What stays there is the login to the store: a token in a file of the home folder. Until it expires or is revoked, a
program that runs as the maintainer, or a copy of the disk, is enough to fetch the keys and the service account as the script does. So the
token should be short-lived, be allowed to read these entries alone, and be revoked after a release. Keystores that the maintainer keeps
for the case that the store cannot be reached belong on a medium that is not connected; one that stays on the computer undoes all of this. A
computer that is taken over during a release still means a signing key that is taken.

The bundle for Google Play is GitHub's build too, signed with another key, the upload key. If the maintainer has set up a service account
of Google's, the script uploads with it. That account is in the same secret store and never on GitHub, and it is on the maintainer's
computer only during the upload, in memory. With it somebody could change the texts and pictures of the listing and the releases on
testing tracks and, if it has the right that `--production` needs, on production. They could not bring a changed app to anybody without the
upload key as well, and in no case an update for the installs from GitHub, which need the release key. The upload runs fastlane and its
libraries, pinned by checksum, after both signing keys are gone ([docs/RELEASING.md](docs/RELEASING.md), "The keys come from OpenBao" and "Upload
with a service account").

This is so after 0.4.0. Older releases have no SBOM and no attestation, not all of them were built by the
workflow, and the workflow signed some of them with a key kept in GitHub's secrets. They were made before the source was public; GitHub
shows only 0.4.0 of them.

There are two ways to check the APK from GitHub. The first is the certificate. Every APK on GitHub is signed with the same key, the
release key; its certificate's SHA-256 fingerprint is

```
EA:CA:20:7A:7A:F7:B7:1D:02:79:74:80:7C:2C:44:AC:34:63:B6:6C:8B:4D:6F:98:3B:1B:14:D5:33:60:05:E7
```

Check it with `apksigner verify --print-certs pock8s-<version>.apk` before installing. An APK from GitHub that
is signed with another key is not from this project.

This is the check that counts. The second adds to it, a build of your own: [docs/RELEASING.md](docs/RELEASING.md), "Reproduce a
release", says how to build the APK from its tag and compare the two, byte for byte but the signature.

GitHub also states, signed, that the workflow made the unsigned APK, the unsigned bundle and the SBOM in this repository from the tag of
that version. The maintainer's tool signs no APK without that statement. The published APK has another checksum, because of its signature,
so you can ask for the statement for the SBOM only:

```
gh attestation verify pock8s-<version>.cdx.json --repo johnnycube/pock8s \
  --signer-workflow johnnycube/pock8s/.github/workflows/release.yml --source-ref refs/tags/v<version>
```

Without `--source-ref` it would also accept a file that the workflow made on some branch.

An install from Google Play is signed by Google, with app signing keys that Google generated for pock8s and keeps, not with the release key.
So it shows another certificate, and it cannot update an install from GitHub or be updated by one. Google signs pock8s with
three keys. The first two certificates are for Android 17 and newer: a classical one, and one of a post-quantum key, which Google calls
"PQC". The third is the one that Android 16 and older see:

```
C4:D7:0B:AB:A3:11:50:F8:91:62:96:85:A2:DF:E7:3C:61:7E:DE:61:1F:0B:1D:DE:68:17:83:3B:1F:E5:7F:43
B6:7F:93:DC:BA:32:04:97:45:E6:C4:D4:CB:A0:F8:6B:80:A3:B9:57:77:2C:3D:ED:ED:C7:AA:FD:24:5D:80:12
3E:25:CD:34:B0:66:FF:14:8F:B8:95:16:DD:DA:E1:C0:11:53:F9:BD:6B:91:35:D5:48:5B:11:FE:89:C5:F3:43
```

Which of the three you see depends on the version of Android and on the tool. An install that says it is from Google Play and shows none
of them is not from this project. Google builds the app from the bundle of the same workflow run. That
bundle is signed for the upload with the upload key, which goes no further than Google: no installed app carries it.
[docs/RELEASING.md](docs/RELEASING.md), "Verify a Play build", says how to compare the code of a Play install with the APK on GitHub.
That does not work for 1.0.0: Google added code of its own to that build, for a licence check. The setting in the Play Console that does
this was switched off before 1.0.1, and Google's build of 1.0.1 has the same code, native libraries and assets as the APK on GitHub.

## Scope

In scope: everything in this repository, including the vault and app lock, the import of kubeconfig files and QR
codes, TLS trust and pinning decisions, the OIDC login, the handling of untrusted text from clusters, the release
signing and the build's supply chain (Gradle wrapper, dependency verification, CI and release workflows).

Out of scope: vulnerabilities in Android, Kubernetes, OIDC providers or third-party dependencies themselves.
Report those upstream, but do tell the project if pock8s uses a dependency in a way that makes it exploitable. Attacks
that need root access to the device or a debuggable build are out of scope too.

## Warranty

pock8s is provided as is, without warranty. It is developed with the best intentions and with security in mind, but
no guarantees are given.
