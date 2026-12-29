<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="branding/pock8s-lockup-dark.svg">
    <img src="branding/pock8s-lockup.svg" alt="pock8s" width="360">
  </picture>
</p>

# pock8s

A Kubernetes admin app for people who love k9s and want the same speed on a phone.
Android first. Kotlin Multiplatform, Compose Multiplatform.

Website and user guide: <https://pock8s.johanneskueber.com>

> [!WARNING]
> pock8s can change and delete things in real clusters. You are responsible for what you do with it. Try it on a
> non-production cluster first, and use read-only credentials unless you need more. pock8s is provided as is,
> without warranty. It is developed with the best intentions and with security in mind, but no guarantees are
> given.

pock8s is an unofficial app. It is not affiliated with or endorsed by the Kubernetes project.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="feature-shell/screenshots/home-mixed/compact-dark.png">
    <img src="feature-shell/screenshots/home-mixed/compact-light.png" width="250" alt="Home on a phone: what needs attention in all clusters in one list, and below it the clusters PRD, STG and LAB with health, version and ready nodes">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="feature-detail/screenshots/detail-deployment/compact-dark.png">
    <img src="feature-detail/screenshots/detail-deployment/compact-light.png" width="250" alt="The deployment api on a phone: its actions, metadata, conditions and labels">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="feature-resources/screenshots/list-pods/compact-dark.png">
    <img src="feature-resources/screenshots/list-pods/compact-light.png" width="250" alt="A list of pods on a phone: each with its status as a glyph and a word, its restarts and its age, above it a filter">
  </picture>
</p>

## Status: 1.0.2

1.0.2 is the thirteenth release and the latest. On a tablet the command palette, the pickers and the questions before a
change end above the keyboard. A shell takes your keys without a tap, and the soft keyboard comes up with it. On a phone
held sideways the filter of a log and its newest line stay in sight above the keyboard, and a request of another app to
open a cluster always shows. 1.0.1 kept the last rows of lists, YAML texts and logs clear of the keyboard and of a
tablet's floating taskbar. 1.0.0 brought a demo cluster inside the app, to look around without a cluster of your
own, and was the first version for Google Play (see "Install"). pock8s changes a cluster inside a write window: with
standard actions, which you confirm by holding a button or, for the riskiest, by typing the name after a dry run; with
YAML editing and applying a manifest, both with a dry run and a diff; and with a shell in a container and port-forward,
which outside production you can let start without the window. What changed is in `docs/releases/`; the notes of 1.0.2
and 1.0.0 name the known problems.

The app was checked on an Android emulator, the demo cluster too. The maintainer has walked through it on a phone, with
TalkBack, Voice Access, large font sizes, split screen and rotation, and found nothing to fix, and has also checked it
on a tablet. Which build was on the phone is not recorded. Of the release build one check on a device is recorded:
with 1.0.1 on a tablet, nothing lies under the taskbar.
The demo cluster is newer than that walk and was not part of it.

What it does:

- **Import clusters** from a kubeconfig file, pasted text, a QR code or manual entry. A review screen shows
  every context, its findings and what is kept before anything is saved or any network call is made. The
  server's certificate is pinned only after you compared its fingerprint; a changed CA blocks the connection.
- **Demo cluster:** a made-up cluster inside the app, to look at pock8s without a cluster of your own. It needs no
  credential and no network. It comes only when you tap **Try the demo cluster**, and its screens say that it is the
  demo. What you change on it changes the app's memory only and is not written to the action log.
- **Credentials:** bearer tokens, client certificates (the private key becomes a non-exportable Keystore key)
  and OIDC login with PKCE through a Custom Tab and a loopback redirect or, opt-in per cluster, an app link, with
  refresh.
- **Vault and app lock:** credentials live in an AES-256-GCM vault whose Keystore key needs strong biometrics
  or the screen lock. The local database is encrypted with SQLCipher. The app starts locked and locks
  again after a time in the background that you choose (immediately, 30 seconds, 60 seconds by default, or 5
  minutes), on screen off and on device lock. Copied YAML, log lines and Secret values leave the clipboard after 60
  seconds and on lock, or when you return to pock8s if it was in the background then.
- **Home across clusters:** what needs attention in every cluster in one list, and one row per cluster with its
  health, version, ready nodes and latency. A cluster that does not answer holds up no other.
- **Adaptive shell:** a context dock on phones, a rail and breadcrumb on tablets and large windows; cluster,
  namespace and kind are two taps away.
- **Command palette:** k9s-style commands such as `po`, `deploy kube-system` or a CRD short name, with completion
  of the namespace after the kind.
- **Browse every kind,** CRDs included: live lists from the server's Table data with sort and filters, object
  detail with conditions, owners and containers, events per cluster, namespace and object, and a YAML viewer
  with highlighting, folding and search. Secret values are masked until you show one: **Show** on a Secret's
  overview asks for your fingerprint, face or screen lock again and then shows one value per tap, for two minutes.
  Every field of the detail opens its description
  from the cluster's OpenAPI schema. A tapped label or a typed `-l` selector filters a list.
- **RBAC shown, never hidden:** kinds you may not list behind a counter row, actions you may not run disabled with
  the missing permission and a check to copy for your admin, and My Access, what you may do in a namespace.
- **Logs** of a container, a pod or a whole workload, merged across its pods and followed live, with previous
  container logs, a filter and a JSON view of single lines.
- **Write window:** every cluster is read-only until you open a 10-minute write window for it with your fingerprint
  or screen lock. Every write is confirmed, checked once more right before it leaves, and recorded in an action log
  on the phone, which you can export as CSV. One exception, off by default: a cluster outside production can be set so
  that a shell or a port-forward starts without the window and without a confirmation; it is recorded all the same. A
  write whose answer never came back is shown as an unknown outcome, without a retry.
- **Standard actions:** scale, restart, pause, resume and undo a rollout, cordon and uncordon a node, suspend,
  resume and run a CronJob now, edit labels and annotations, and delete, each disabled with the missing permission
  when your role may not run it.
- **Edit YAML:** change an object in an editor that opens large objects block by block, see the server's dry run
  of exactly your change as a diff before you confirm the save, and resolve a change someone else made meanwhile in
  a conflict view. A Secret's values stay masked: they can be kept or deleted, never shown or changed. The draft
  lives in memory only.
- **Apply a manifest:** paste or open the YAML you would hand to `kubectl apply -f` and apply its objects one at a
  time with server-side apply, each through the dry run, its diff and your confirmation. A field another manager owns
  is left to its owner or taken over as a step of its own. A Secret's values in a manifest are sealed when the text
  comes in. The manifest is never stored.
- **Open from another app:** another app, such as poctos, can ask pock8s to open one of your clusters by the address
  of its API server. Nothing opens before your unlock.
- **Terminal and port-forward:** a shell in a container with a key row for Esc, Tab, Ctrl, Alt and the arrows, and
  port-forward from a pod or a service to `127.0.0.1` on the phone, kept running behind a notification until you
  stop it, pock8s locks or 30 minutes pass. Both count as writes, unless you turn that off for a cluster outside
  production.
- **Packs** for Flux, Argo CD, cert-manager, CloudNativePG and Cilium: columns, health, relations and, except for
  Cilium, actions, each one call that is tried as a dry run first. A descriptor file of your own can add columns,
  health and relations to any kind; its actions never run.
- **Helm releases,** read-only: status, history, the manifest of each revision, the diff between two, and the values
  after you verify again.
- **CPU and memory** from metrics-server in lists, which sort by them, and details, and an hour of charts from the
  Prometheus in the cluster, found automatically, set by you, or off.
- **Search across clusters** by name in the command palette.
- **Settings:** for the app, the theme (follow the system, dark, light or true black), the size of rows and keys, the
  lock time, the action log, your descriptors and the licences of everything in the app. For each cluster, its name,
  code and environment, whether exec and port-forward count as writes (in production they always do), whether a write
  that asks you to hold its button asks for the typed name instead, and where its Prometheus charts come from, or that
  it has none.
- **Secure by default:** no account, no analytics, no crash upload, no user-installed CAs, screenshots and screen
  recording blocked. Plain `http://` only for a homelab cluster you opt in at import, never for production and never
  with credentials.

What it does not do yet:

- No new Secret values in Edit YAML, no "apply all" for a manifest of several objects, no drain, and no write verbs
  in the command palette.
- No attach.
- No export and import of your clusters and settings. It is planned after 1.0.
- No cloud logins (EKS, GKE, AKS) and no kubeconfig exec plugins; such users are imported as unsupported. The
  exception is kubelogin's `oidc-login`, whose OIDC login pock8s does itself.
- No iOS, desktop or web app yet. They are planned, but there is no date for them, and no promise of one. The shared modules
  are Kotlin Multiplatform and also compile for iOS, but there is no app for it.
- No F-Droid listing. It is to follow later, without a date.

The road to 1.0, version by version, and what may come after it are in [docs/ROADMAP.md](docs/ROADMAP.md).
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) says on one page how the app is put together, and [docs/spec.md](docs/spec.md)
holds the design in full.

## Requirements

Android 11 (API 30) or newer, with a screen lock set: the vault refuses to work without one. Release builds also
refuse devices whose Keystore is software only, which includes the Android emulator; use a debug build there.

## Install

**GitHub.** Download `pock8s-<version>.apk` from the [GitHub Releases](https://github.com/johnnycube/pock8s/releases) and
check its signature before installing it; the certificate fingerprint is in [SECURITY.md](SECURITY.md). Obtainium can
follow the releases and install updates; each release has exactly one APK.

**Google Play.** From 1.0.0 the same version goes to Google Play as well. It appears there once Google has approved it,
which can be later than the release on GitHub. Google signs that build with keys of its own; SECURITY.md names their
certificates too.

The two are signed with different keys, so Android does not let one update the other. To change from one to the other,
uninstall pock8s first. That deletes its vault and your clusters, and there is no export yet.

## Build

The app takes [kube-kmp](https://github.com/johnnycube/kube-kmp), the Kubernetes client library, from Maven Central. On
Linux, with JDK 27 and the Android SDK:

```
./gradlew build                          tests, screenshot comparison, lint, debug and unsigned release APKs
./gradlew :app-android:assembleDebug     debug APK
```

[CONTRIBUTING.md](CONTRIBUTING.md) says how to build against a checkout of the library instead.
[docs/RELEASING.md](docs/RELEASING.md) says how a release is built, signed and checked, and how to check that a published APK was
built from this source.

## Contributing

[CONTRIBUTING.md](CONTRIBUTING.md) says how to build and test the app, how to send a change and which rules the code follows. Bugs and
ideas go to the [issues](https://github.com/johnnycube/pock8s/issues), vulnerabilities do not (see "Security").

pock8s was developed with the help of AI: Anthropic's Claude Fable and Claude Opus.

## Security

Report vulnerabilities privately, see [SECURITY.md](SECURITY.md).

## License

Copyright 2026 Johannes Küber. Apache License 2.0, see [LICENSE](LICENSE) and [NOTICE](NOTICE).

pock8s is provided as is, without warranty. It is developed with the best intentions and with security in mind, but no guarantees
are given.

## Trademarks

Kubernetes® is a registered trademark of The Linux Foundation in the United States and/or other countries. The names of the other
projects and products belong to their owners. They are used here only to say what pock8s works with.
