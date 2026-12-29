---
title: Install and verify
description: Install pock8s on Android 11 or newer from GitHub Releases, with Obtainium or from Google Play, and check the signing certificate of each.
weight: 1
---

Each release of pock8s is one signed APK on the project's GitHub Releases page, and from 1.0.0 the same version goes to
Google Play. Choose one of the two and stay with it: an install from one [cannot update the
other](#changing-between-github-and-google-play). pock8s is not on F-Droid.

## Requirements

- Android 11 (API 30) or newer.
- A screen lock (PIN, pattern or password). The vault refuses to work without one.
- A Keystore in secure hardware. Release builds refuse devices whose Keystore is software only, and that includes
  the Android emulator.

## Download from GitHub Releases

Open [github.com/johnnycube/pock8s/releases](https://github.com/johnnycube/pock8s/releases) and download
`pock8s-<version>.apk` from the latest release. Each release also has `pock8s-<version>.apk.sha256`, the
checksum of the file.

A new version installs over the old one and keeps your clusters.

## Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium) installs apps from their release pages and keeps them up to date.
Add pock8s with this source URL:

```
https://github.com/johnnycube/pock8s
```

Each release has exactly one APK, so Obtainium needs no filter. Releases are never marked as prereleases.

## Google Play

From 1.0.0 the same version goes to Google Play, built from the same tag as the APK on GitHub. It appears there once
Google has approved it, which can be later than the release on GitHub.

Google builds the APKs for your phone from the project's bundle and signs them with keys that Google generated for
pock8s. The project's release key is never given to Google. To 1.0.0 Google also added code of its own, for a licence
check; the setting that does this was switched off before 1.0.1. To check such an install, see [Verify an install from
Google Play](#verify-an-install-from-google-play).

## Changing between GitHub and Google Play

An install from Google Play and an install from GitHub or Obtainium are signed with different keys. Android refuses an
update that is signed with another key, so one cannot update the other.

To change, uninstall pock8s and install it from the other place. Uninstalling deletes the vault and your clusters, and
there is no export yet: you add your clusters again.

## Verify the APK

This is for the APK from GitHub, which the project signs with its release key. An app from Google Play does not carry
this fingerprint, because Google signs it: see [below](#verify-an-install-from-google-play).

Check the signature before you install. Every APK on GitHub is signed with the same key. The SHA-256 fingerprint
of its certificate is:

```
eaca207a7af7b71d027974807c2c44ac3463b66c8b4d6f983b1b14d5336005e7
```

With colons, as some tools print it:

```
EA:CA:20:7A:7A:F7:B7:1D:02:79:74:80:7C:2C:44:AC:34:63:B6:6C:8B:4D:6F:98:3B:1B:14:D5:33:60:05:E7
```

`apksigner` is part of the Android SDK build tools. Run:

```
apksigner verify --print-certs pock8s-{{< version >}}.apk
```

The line with `certificate SHA-256 digest:` must show the fingerprint above. Older build tools start that line with
`Signer #1`, build tools 37 with the signature scheme, for example `V3.0 Signer:`. An APK from GitHub that is
signed with another key is not from this project. Do not install it.

To check that the download is complete, compare it with the checksum file:

```
sha256sum -c pock8s-{{< version >}}.apk.sha256
```

## Verify an install from Google Play

Google signs these installs. It has three app signing certificates for pock8s, and their SHA-256 fingerprints are, as
`apksigner` prints them:

```
c4d70baba31150f891629685a2dfe73c617ede611f0b1dde6817833b1fe57f43
b67f93dcba32049745e6c4d4cba0f86b80a3b957772c3dededc7aafd245d8012
3e25cd34b066ff148fb89516dddae1c01153f9bd6b9135d5485b11fe89c5f343
```

With colons, as some tools print them:

```
C4:D7:0B:AB:A3:11:50:F8:91:62:96:85:A2:DF:E7:3C:61:7E:DE:61:1F:0B:1D:DE:68:17:83:3B:1F:E5:7F:43
B6:7F:93:DC:BA:32:04:97:45:E6:C4:D4:CB:A0:F8:6B:80:A3:B9:57:77:2C:3D:ED:ED:C7:AA:FD:24:5D:80:12
3E:25:CD:34:B0:66:FF:14:8F:B8:95:16:DD:DA:E1:C0:11:53:F9:BD:6B:91:35:D5:48:5B:11:FE:89:C5:F3:43
```

The first two are for Android 17 and newer. The first of them is a classical certificate. The second belongs to a
post-quantum key, which Google calls "PQC": its signature is made to hold against quantum computers too, and Android 17 is
the first version that can read it. The third is the one that Android 16 and older see. `apksigner` may show one of them
or all three.

Google Play has no APK to download, so you check the app after the install, on a computer with `adb` and `apksigner`, and
with USB debugging allowed on the phone:

```
adb shell pm path io.github.johnnycube.pock8s | sed 's/^package://' | tr -d '\r' |
  while read -r apk; do adb pull "$apk" . < /dev/null; done
apksigner verify --print-certs base.apk
```

Each signer's `certificate SHA-256 digest:` must be one of these three; build tools older than 37 show the third
only. A line that begins with `Source Stamp Signer` does not count: it is Google's mark of where the file came from.

If it shows the fingerprint under [Verify the APK](#verify-the-apk) instead, your install is the one from GitHub. If it
shows any other, the app is not from this project: uninstall it.

The project signs only what it uploads to Google with a key of its own, the upload key. No installed app carries that one.

## After the install

Open pock8s. It starts locked: unlock it with your fingerprint, with face unlock where the phone rates it as
strong, or with the screen lock. Then
[add a cluster](../add-cluster/), or look around in the [demo cluster](../demo/) first.
