---
title: Install and verify
description: Install pock8s on Android 11 or newer from GitHub Releases or with Obtainium, and check the SHA-256 fingerprint of the APK's signing certificate first.
weight: 1
---

pock8s is not in the Play Store or on F-Droid yet. Each release is one signed APK on the project's GitHub Releases page.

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

{{< callout type="info" >}}
While the repository is private, Obtainium needs a GitHub token that can read it.
{{< /callout >}}

## Verify the APK

Check the signature before you install. Every pock8s release is signed with the same key. The SHA-256 fingerprint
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
`Signer #1`, build tools 37 with the signature scheme, for example `V3.0 Signer:`. An APK signed with another key is
not from this project. Do not install it.

To check that the download is complete, compare it with the checksum file:

```
sha256sum -c pock8s-{{< version >}}.apk.sha256
```

## After the install

Open pock8s. It starts locked: unlock it with your fingerprint, with face unlock where the phone rates it as
strong, or with the device credential. Then
[add a cluster](../add-cluster/).
