---
title: Privacy
description: What pock8s and this website collect. In short, nothing.
---

## The app

pock8s collects nothing about you and sends nothing to the project.

- There is no account, no analytics, no telemetry, no crash upload and no server of the project that the app talks
  to.
- The app connects only to the Kubernetes API servers and the OIDC identity providers that you configure.
- An OIDC login opens your browser in a Custom Tab. Your browser handles that page under its own privacy policy.

- Another app can ask pock8s to open a cluster by its server's address ([Open from another app](/docs/open-from-another-app/)).
  pock8s answers nothing, so that app does not learn which clusters you have. The request stays in memory for at most
  a minute.

### What stays on your phone

- **Credentials** (tokens, client certificate keys, OIDC tokens) live in the encrypted vault on the device. They
  never leave it, except as the credential your cluster or identity provider receives.
- **Settings** live in an encrypted database on the device: your clusters with their server, CA and pin, the issuer,
  client ID and scopes of OIDC logins, the servers you allowed, favourites, recent values, palette history, sort and
  filters, and a log of security events such as imports, removals and pinned CAs.
- **Cluster data** (lists, objects, YAML, events, logs) is held in memory while you look at it and is not written to
  disk.
- **A Secret's value you show** after a fresh verification is never written to disk or logged. pock8s drops it when the
  reveal ends, at the latest two minutes after the verification and at once when the app goes to the background; the
  copies that Android's text drawing holds in memory are not under its control. The security log on the device records
  that values of a Secret were shown, with its namespace and name only.
- **A Secret's values in a manifest** you paste or open, or paste into the editor, are held sealed in memory, never in
  the editor's text or its undo, on disk or in a log, and only go into what the dry run and the apply send to your
  cluster. pock8s drops them, with any review that held them, when the app locks, when you replace or discard the text
  and when you leave the screen. A value you type into a Secret is not sealed: it stands in the editor and its undo, in
  memory, for about half a second, until the next reading of the text takes it out again. A value you also wrote
  outside its Secret stays there as you wrote it; pock8s points it out. A pasted text stays on Android's clipboard until something replaces it: pock8s offers to clear it once, until
  the clipboard changes or pock8s goes to the background, and never clears it without asking.
- **What a cluster's API looks like** is kept in the same encrypted database, so it is not downloaded every time:
  the list of kinds the cluster serves, and the schemas of the API groups in which you opened a field description.
  This describes kinds and fields, CRDs included, and holds no object and no Secret. It is only a copy: beyond a
  fixed size the app drops what was used least and downloads it again when it is needed, and removing a cluster
  deletes it.
- Android backup and device transfer are off, so none of this goes into a cloud backup.

Removing a cluster deletes its settings and its credentials from the device. Uninstalling the app deletes
everything.

### Permissions

| Permission | Used for |
| --- | --- |
| Internet | Connecting to your clusters and identity providers |
| Local network access (Android 17) | Reaching clusters on your LAN; asked only when you tap **Grant access** |
| Network state | Seeing whether a VPN carries a LAN address |
| Camera | Scanning a kubeconfig QR code; asked only when you choose that source, never when the app starts. Frames are read on the phone and never saved |
| Hide overlay windows | Hiding other apps' overlays while pock8s is in front |
| Biometrics | Unlocking the app and the vault |

## Downloads

The APKs are hosted on GitHub Releases. When you download a release, or when Obtainium checks for updates, GitHub
serves the files under [GitHub's own privacy statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement).

## This website

- It sets no cookies.
- It has no analytics, no tracking, no comments and no embedded content from other sites.
- Fonts, scripts, images and the search index are served from this site. Nothing is loaded from another server.
- Search runs in your browser. What you type is not sent anywhere.
- Your choice of light or dark theme is kept in your browser's local storage and is never sent to the server.

Links to other sites, such as GitHub, take you to sites with their own policies.
