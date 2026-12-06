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

### What stays on your phone

- **Credentials** (tokens, client certificate keys, OIDC tokens) live in the encrypted vault on the device. They
  never leave it, except as the credential your cluster or identity provider receives.
- **Settings** live in an encrypted database on the device: your clusters with their server, CA and pin, the issuer,
  client ID and scopes of OIDC logins, the servers you allowed, favourites, recent values, palette history, sort and
  filters, and a log of security events such as imports, removals and pinned CAs.
- **Cluster data** (lists, objects, YAML, events, logs) is held in memory while you look at it and is not written to
  disk.
- Android backup and device transfer are off, so none of this goes into a cloud backup.

Removing a cluster deletes its settings and its credentials from the device. Uninstalling the app deletes
everything.

### Permissions

| Permission | Used for |
| --- | --- |
| Internet | Connecting to your clusters and identity providers |
| Local network access (Android 17) | Reaching clusters on your LAN; asked only when you tap **Grant access** |
| Network state | Seeing whether a VPN carries a LAN address |
| Camera | Scanning a kubeconfig QR code; asked only when you choose that source |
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
