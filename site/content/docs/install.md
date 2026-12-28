---
title: Install and verify
description: Install pock8s on Android 11 or newer from GitHub Releases, with Obtainium or from Google Play, and check the signing certificate of the APK from GitHub first.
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

Google builds the APKs for your phone from the project's bundle and signs them with a key that Google generates. The
project's release key is never given to Google.

## Changing between GitHub and Google Play

An install from Google Play and an install from GitHub or Obtainium are signed with different keys. Android refuses an
update that is signed with another key, so one cannot update the other.

To change, uninstall pock8s and install it from the other place. Uninstalling deletes the vault and your clusters, and
there is no export yet: you add your clusters again.

## Verify the APK

This is for the APK from GitHub. An app from Google Play does not carry this fingerprint, because Google signs it.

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

## After the install

Open pock8s. It starts locked: unlock it with your fingerprint, with face unlock where the phone rates it as
strong, or with the screen lock. Then
[add a cluster](../add-cluster/), or look around in the [demo cluster](../demo/) first.
