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

Only the latest release receives security fixes. The app is at 0.x: there are no long-term support branches.

## Verifying a release

Release APKs are attached to the GitHub Releases of this repository with their SHA-256 and the list of what they are built
from (SBOM). The release workflow (`.github/workflows/release.yml`) builds each one from a tag signed with the maintainer's SSH
key. The key that signs the APK is in a protected environment of GitHub: a job gets it only for a version tag and after the
maintainer's approval, and the job that signs runs no code of this repository. This is so after 0.4.0. Older releases have no
SBOM and no attestation, and not all of them were built by the workflow.

There are three ways to check a download. The first is the certificate. Every release is signed with the same key; its
certificate's SHA-256 fingerprint is

```
EA:CA:20:7A:7A:F7:B7:1D:02:79:74:80:7C:2C:44:AC:34:63:B6:6C:8B:4D:6F:98:3B:1B:14:D5:33:60:05:E7
```

Check it with `apksigner verify --print-certs pock8s-<version>.apk` before installing. An APK signed with
another key is not from this project.

This is the check that counts; the other two add to it. The second is GitHub's signed statement that the workflow made the
file in this repository, from the tag of that version:

```
gh attestation verify pock8s-<version>.apk --repo johnnycube/pock8s \
  --signer-workflow johnnycube/pock8s/.github/workflows/release.yml --source-ref refs/tags/v<version>
```

Without `--source-ref` it would also accept a file that the workflow made on some branch.
A release that had to be published without the workflow has no such statement, and its notes say so.

The third is a build of your own: [docs/RELEASING.md](docs/RELEASING.md), "Reproduce a release", says how to build the APK
from its tag and compare the two, byte for byte but the signature.

## Scope

In scope: everything in this repository, including the vault and app lock, the import of kubeconfig files and QR
codes, TLS trust and pinning decisions, the OIDC login, the handling of untrusted text from clusters, the release
signing and the build's supply chain (Gradle wrapper, dependency verification, CI and release workflows).

Out of scope: vulnerabilities in Android, Kubernetes, OIDC providers or third-party dependencies themselves.
Report those upstream, but do tell us if pock8s uses a dependency in a way that makes it exploitable. Attacks
that need root access to the device or a debuggable build are out of scope too.

## Warranty

pock8s is provided as is, without warranty. It is developed with the best intentions and with security in mind, but
no guarantees are given.
