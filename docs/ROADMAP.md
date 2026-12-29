# Roadmap

How pock8s grew from the read-only browser of 0.1 into version 1.0, and what may come after it. The versions are a sequence,
not dates. `docs/spec.md` says what each feature is and why. Where this file and the spec disagree about when something
ships, this file is right and the spec is corrected.

Every minor version is a signed tag and release notes in `docs/releases/`. From 1.0 on its tag also deploys the website
with the guide for that version. `docs/RELEASING.md` has the steps for the tag and the release.

## Versions

| Version | Theme | What ships | State |
| --- | --- | --- | --- |
| 0.1 | Read-only browser | Import, vault and app lock, OIDC, the shell and the palette, every kind with detail, events and YAML, logs | Released |
| 0.2 | Finish the browser | RBAC states: forbidden kinds behind the counter row, forbidden actions disabled with the missing verb, My Access. The cross-cluster home with health and warnings. Field descriptions from OpenAPI in the detail. An app link as OIDC redirect, opt-in per cluster; the loopback redirect stays the default. A lock timeout to choose: immediately, 30 seconds, 60 seconds (the default) or 5 minutes, and no "never" | Released, most of it in 0.1.4, the app link in 0.1.5 |
| 0.3 | Write safely | The production profile: read-only by default, the write window, risk tiers. The standard actions. YAML edit with server-side dry run, diff, apply and the conflict view | Released: the write window, the risk tiers and the standard actions in 0.2.0, the YAML editor in 0.3.0 |
| 0.4 | Apply a manifest | Create or apply from a pasted or opened manifest with server-side apply: one object at a time, through the dry run, diff, receipt and confirmation of the YAML editor; `force` only as its own step, confirmed by the typed name, after a field-manager conflict; Secrets in a manifest sealed at entry. Showing a Secret's value after a fresh verification, one Secret and one value at a time, for two minutes. Open a cluster from another app by its API server's address, the receiving side of poctos's "Open in pock8s". The import's scanner and pickers brought up to poctos's | Released in 0.4.0. The terminal and port-forward, first planned here, came early in 0.2.0. The fixes of what the checks of 0.4.0 found came with 0.9.0; a 0.4.1 was prepared and never tagged |
| 0.5 | CRDs with comfort | Descriptors in the UI: columns, health, relations and actions, with the generic view as fallback. The packs for Flux, Argo CD, CloudNativePG, cert-manager and Cilium; each action is one call, those that need more are left out. Cilium is checked against fixtures only and Argo CD live only in part. User descriptors from a file, view-only | Released in 0.9.0 |
| 0.6 | More clusters, more signal | Cross-cluster search. metrics-server top with sparklines. Prometheus charts. Helm releases, read-only | Released in 0.9.0 |
| 1.0 | Release | The accessibility, large font and tablet pass, with TalkBack, split screen and rotation: done by the maintainer on a phone, with a check on a tablet. A cold start under 1.5 seconds and a 5,000-row list that scrolls at 60 fps, both measured by the maintainer; the device is not recorded. The reproducible build: two independent builds give identical APKs. The complete user and contributor documentation, with a guide that covers every feature. The demo cluster: one made-up cluster inside the app, added only on request, that sends nothing. A bundle for Google Play, from the same tag and the same build as the APK on GitHub. kube-kmp at 1.0 with a frozen API before the app's 1.0, and taken from Maven Central | Released in 1.0.0. No check of the release build on a phone or a tablet is recorded |

Releases are numbered for what they add, not by these rows. `docs/releases/` says what each release holds.

**Also open**, without a version:

- Logs: a filter by regular expression, sharing a log as a file, and Logs disabled ahead of time from RBAC.
- The prompt for a re-authentication as a port that every feature can use.
- The OIDC login against a mock identity provider in the app's own tests. It is tested in the library.
- Port-forward run against the oldest and the newest supported Kubernetes version.
- Risk tiers for bulk patches. They come with the first bulk write.
- Whether a shell on a lab cluster may outlive a short trip to the background, for a password manager or a 2FA app. Today the
  background and the lock close every shell. See the spec's "Open questions".
- Actions of user descriptors. A descriptor you import is view-only in version 1.

Which Kubernetes versions the app can talk to follows the library: see
[its compatibility table](https://github.com/johnnycube/kube-kmp/blob/main/docs/COMPATIBILITY.md).

## After 1.0

None of these is part of 1.0. The first six were planned for version 1 at first:

| What | Note |
| --- | --- |
| Encrypted export and import | Clusters, identities, favourites, descriptors and settings in one file, each cluster's settings document as it is. Credentials only if the user chooses so. It was to be 0.7 |
| EKS, GKE and AKS logins with cluster discovery | Until then a kubeconfig user with a cloud login or an unknown exec plugin is imported without a credential |
| Background alerts | Opt-in |
| The home screen health widget | |
| Snapshots | Opt-in |
| Pinned objects on Home with their live status | The spec's "Home across clusters" says how they will work |
| Field editing and action forms | Editing one value from the detail, and forms for the image tag, environment and resources. Until then the YAML editor does this. Scale and the labels have their own actions |
| Port-forward presets | Saved per cluster |
| Attach | Attaching to a running container, as `kubectl attach` does. No date |
| F-Droid | Later, without a date. See "Distribution and signing" |
| iOS, desktop and web apps | Planned. There is no date for them, and no promise of one |

Not part of version 1 either, as the spec's "Scope" says: SSH
tunnels and proxies, drain, debug containers, cp, native Helm rollback, further descriptor packs,
descriptors loaded from a ConfigMap, session recording, custom dashboards, fully merged multi-cluster lists, a push
relay and any sync backend.

## Distribution and signing

| Channel | When | Signed with |
| --- | --- | --- |
| GitHub Releases, followed by Obtainium | Every release | pock8s's release key (`docs/RELEASING.md`) |
| Google Play | From 1.0.0 | Keys of its own: Play App Signing with app signing keys that Google generated, and a separate upload key (`docs/RELEASING.md`, "The keys of Google Play") |
| F-Droid | Later, without a date | The same release key. With a reproducible build (`docs/RELEASING.md`, "Reproduce a release") F-Droid can build the app from source and ship the APK that carries the same signature |

GitHub Releases with Obtainium are the first-class channel. From 1.0.0 the same version also goes to Google Play, from the same tag and
the same build. A release on GitHub does not wait for Google's review, so a version can be on GitHub before it is on Google Play. F-Droid
is to join later, without a date, with the signature of the releases on GitHub.

Google Play has signing keys of its own; the release key is never handed to
Google, and the upload key is used for uploads to Play and for nothing else. The package name is the same as on the
other channels, without a suffix. So there are no updates across Play and the other channels.

What follows from the different keys:

- An install from Play and an install from GitHub, Obtainium or F-Droid (once it exists) cannot update each other. Android refuses an
  update that is signed with another certificate.
- Switching the channel means uninstalling the app, and that deletes the vault and every imported cluster. Until there is an
  export (planned after 1.0), the clusters are added again. With it: export, install from the other channel, import. Credentials are in
  the export only if the user chooses so, and client certificate keys held by the Keystore cannot be exported: those certificates are
  imported again.
- The app link of the OIDC login verifies only for certificates that `assetlinks.json` lists. It lists the
  release certificate and the three app signing certificates of Google Play: the classical and the post-quantum one for Android 17 and
  newer, and the one that Android 16 and older see. So it is made for an install from either place. The upload key's
  certificate does not belong there; no installed app carries it.
- `SECURITY.md`, the install page of the website and `docs/RELEASING.md` say which channel is signed with which key, and
  name the fingerprints of the release certificate and of Google Play's three.
- An app that checks who signed pock8s has to know Google Play's certificates too. poctos 1.1.0 knows the release certificate alone, so its
  "Open in pock8s" does not accept a pock8s from Google Play. 1.1.1 also knows the two for Android 17 and newer, and 1.1.2 all four.
- Play takes an app bundle, and Google builds and signs the APKs from it. The check that two independent builds
  give identical APKs is about the APK on GitHub and, later, on F-Droid.

Imprint: one imprint page on johanneskueber.com serves the websites of pock8s and poctos. The footer of both sites
links to it.

## The reviews before 1.0

- Every step of the implementation got a review of its own.
- Before 1.0 the app got a security review, a UX/UI review and an architecture review of what was built. Every finding was decided:
  fixed, or left for later with a reason.
