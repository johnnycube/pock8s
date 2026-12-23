# Roadmap to 1.0

The order in which pock8s grows from the read-only browser of 0.1 into version 1.0. The versions are a sequence,
not dates: a version ships when its backlog rows pass their acceptance tests. `docs/spec.md` says what each feature
is; the maintainer's task list holds the rows named here with their acceptance tests and status. Where this file and the spec
disagree about when something ships, this file is right and the spec is corrected.

Every minor version is a signed tag, release notes in `docs/releases/` and the website with the guide for that
version. `docs/RELEASING.md` has the steps for the tag and the release.

## Versions

| Version | Theme | Backlog rows | What ships | Needs first |
| --- | --- | --- | --- | --- |
| 0.1 | Read-only browser | M0 to M3, M5-1 | Released. Import, vault and app lock, OIDC, the shell and the palette, every kind with detail, events and YAML, logs. 0.1.4 also ships most of 0.2: the RBAC states and My Access, Home across clusters without pinned objects, field descriptions and the lock timeout. 0.1.5 adds the OIDC login through the app link. 0.4.0 is the current release, see the next rows | |
| 0.2 | Finish the browser | M4-3, M7-1, M3-5 (field descriptions from OpenAPI), M2-4 (app link, opt-in per cluster), M2-2 (configurable lock timeout) | RBAC states: forbidden kinds behind the counter row, forbidden actions disabled with the missing verb, My Access. The cross-cluster home with health and warnings. Field descriptions from OpenAPI in the detail. An app link as OIDC redirect, opt-in per cluster. A lock timeout to choose | kube-kmp: `AppLinkRedirects`, the app link redirect of the OIDC login, released in kube-kmp 0.2.0 |
| 0.3 | Write safely | M4-4, M4-1, M4-2, M1-6 | Released: 0.2.0 has the write window, risk tiers and standard actions (M4-4, M4-2, with the write wrapper M4-5), 0.3.0 the YAML editor (M4-1) with kube-kmp 0.4.0 (M1-6). Create or apply from a manifest (M4-8), first planned here, moved to 0.4. The production profile: read-only by default, the write window, risk tiers. YAML edit with server-side dry run, diff, apply and the conflict view. The standard actions | kube-kmp: server-side apply and dry run (M1-6) |
| 0.4 | Apply a manifest | M4-8, M4-12, M7-6, M2-11 | Released in 0.4.0, with kube-kmp 0.5.0, which sends a write once. The fixes of what the emulator checks of 0.4.0 found were prepared as 0.4.1, which was never tagged (its build failed the check S11); they come with the next release. Create or apply from a pasted or opened manifest with server-side apply: one object at a time, through the dry run, diff, receipt and confirmation of the YAML editor; `force` only as its own T3 step after a field-manager conflict; Secrets in a manifest sealed at entry. Showing a Secret's value after a fresh verification, one Secret and one value at a time, for two minutes (M4-12). Open a cluster from another app by its API server's address, the receiving side of poctos's "Open in pock8s" (M7-6). The import's scanner and pickers brought up to poctos's (M2-11). The row's former theme, "Into the pod" (M5-2 to M5-4: the exec session, the terminal, port-forward), was released early in 0.2.0 with kube-kmp 0.3.1 | kube-kmp: server-side apply and dry run (M1-6), released in kube-kmp 0.4.0 |
| 0.5 | CRDs with comfort | M6-1, M6-2, M6-3, M6-4 | The descriptor engine in the UI: columns, health, relations and actions, with the generic view as fallback. The packs for Flux, Argo CD, CloudNativePG, cert-manager and Cilium; each action one call, those that need more are dropped; Cilium checked against fixtures only and Argo CD live only in part (owner, on the 0.5 and 0.6 plan, questions 2 and 5). User descriptors from a file, view-only | |
| 0.6 | More clusters, more signal | M7-2, M7-3, M7-4, M7-5 | Cross-cluster search. metrics-server top with sparklines. Prometheus charts. Helm releases, read-only | |
| 0.7 | Keep your setup | M8-4, and what is left of the M0 to M3 rows whose status is "Partly" | Encrypted export and import of the configuration. The open ends of the earlier milestones | |
| 1.0 | Release | M9-1, M9-2, M9-3 without its Play listing, M9-4, M9-8 | The accessibility, large font and tablet pass. The startup and list performance budget. The reproducible build. The complete user and contributor documentation | kube-kmp 1.0 (proposed). The gate below |

Which Kubernetes versions the app can talk to follows the library: see `../kube-kmp/docs/COMPATIBILITY.md`.

### 0.2

Decided by the owner on 7 December 2026:

- **OIDC redirect (M2-4).** The loopback redirect stays the default. An app link is opt-in per cluster, at
  `https://pock8s.johanneskueber.com/oidc/callback`. Built: kube-kmp's `AppLinkRedirects` takes the callback the app
  hands in, and the cluster's settings turn it on.
- **Lock timeout (M2-2).** The choices are immediately, 30 seconds, 60 seconds and 5 minutes. 60 seconds is the
  default. There is no "never".
- ~~The repositories become public with 0.2.0.~~ Superseded on 8 December 2026: pock8s and kube-kmp stay private, and the notes "while the repository is private" in the
  README and on the website stay.

Not placed in a version yet:

- The open rest of M5-1 (regex filter, share as file, Logs disabled ahead of time from RBAC). M5-1 is outside
  M0 to M3, so 0.7 does not cover it as written.
- What M2-2 and M2-4 leave open besides their 0.2 parts: the prompt port for features (M2-2), and the login against
  a mock identity provider in the app (M2-4; it is tested in the library).
- Actions of user descriptors. 0.5 shows user descriptors view-only, as the spec has it until version 1; the
  acceptance test of M6-4 ("Imported action shows its API call before first run") is about an action that runs.
- The spike M0-7 is "Open", not "Partly". It was due before M5-4, which builds on it and shipped in 0.2.0. M0-6, the terminal core
  M5-3 builds on, is done (decision 0004).
  M0-5 is recorded in kube-kmp's decision 0002; its backlog status is stale.
- M4-5, the structural write wrapper, from the M4-4 security review. The owner confirmed it on 8 December 2026 as
  the answer to the bypasses that source scans keep missing: it is next in line after
  the steps in progress, and due before the security review of the gate for 1.0. M4-6, risk tiers for bulk patches,
  comes with the first bulk write.
- M5-5, an investigation: whether a shell on a lab cluster may outlive a short trip to the background, for a password
  manager or a 2FA app. The owner kept "background or lock closes every shell" for now.

The statuses of the library rows are stale: M0-5, M1-2, M1-5 and M1-8 and the introduction of the backlog describe
kube-kmp before its Ktor client, its informer and its YAML module existed. They get refreshed after the branches of
0.2 are merged, and before 0.7 is scoped, because 0.7 takes what those rows leave open.

## After 1.0

The spec planned these for version 1. The owner moved them behind 1.0:

| Backlog row | What |
| --- | --- |
| M8-1 | EKS, GKE and AKS logins with cluster discovery |
| M8-2 | Opt-in background alerts |
| M8-3 | The home screen health widget |
| M8-5 | Opt-in snapshots |
| M7-1, its pinned objects only | Pinned objects on Home with their live status. The owner placed them after 1.0 on the 0.5 and 0.6 plan (question 8); how they work is decided (spec, "Open questions") |
| M9-3, its Play listing only | Google Play. Not part of 1.0 by the owner's decision of 7 December 2026; it can follow later, see "Distribution and signing" |

Until then a kubeconfig user with a cloud login or an unknown exec plugin is imported without a credential, as today.

The spec's Scope table already kept these out of version 1, and that stands: the iOS, desktop and web apps, SSH
tunnels and proxies, drain, debug containers, cp and attach, native Helm rollback, further descriptor packs,
descriptors loaded from a ConfigMap, session recording, custom dashboards, fully merged multi-cluster lists, a push
relay and any sync backend.

## After the repositories go public

Decided by the owner on 9 December 2026. The repositories stay private for now. They go public once the major
functionality is stable; that change needs the owner's explicit approval at the time. Until then the apps say that
they are licensed under the Apache License 2.0 and that the source will be published once the main features are stable,
and never that they are open source.

| Backlog row | What |
| --- | --- |
| M9-7 | F-Droid metadata and onboarding. Not part of 1.0; it waits for the repositories to go public |

## Distribution and signing

Decided by the owner on 7 December 2026.

| Channel | When | Signed with |
| --- | --- | --- |
| GitHub Releases, followed by Obtainium | Today | The owner's release key (`docs/RELEASING.md`) |
| F-Droid | After the repositories go public (M9-7). Not part of 1.0 | The same release key. The build is reproducible, so F-Droid can build the app from source and ship the APK that carries the owner's signature |
| Google Play | Not part of 1.0. It can follow later | A key of its own: Play App Signing with an app signing key that Google generates, and a separate upload key |

GitHub Releases with Obtainium are the first-class channel today, and F-Droid joins it once the repositories are public. Both carry the owner's signature.

Google Play is not part of 1.0. If it follows, it gets its own signing key; the release key is never handed to
Google, and the upload key is used for uploads to Play and for nothing else. The package name is the same as on the
other channels, without a suffix. So there are no updates across Play and the other channels.

What follows once there is a Play listing:

- An install from Play and an install from GitHub, Obtainium or F-Droid (once it exists) cannot update each other. Android refuses an
  update that is signed with another certificate.
- Switching the channel means uninstalling the app, and that deletes the vault and every imported cluster. Export
  first (M8-4), install from the other channel, import. Credentials are in the export only if the user chooses so,
  and client certificate keys held by the Keystore cannot be exported: those certificates are imported again.
- The app link of the OIDC login (M2-4) verifies only for certificates that `assetlinks.json` lists. It lists the
  release certificate from 0.2 on, and the Play app signing certificate as soon as a listing exists. The upload
  key's certificate does not belong there; no installed app carries it.
- `SECURITY.md` and the Security and install pages of the website say today that every release is signed with the
  same key. With a Play listing they name both certificates and which channel uses which, and so does
  `docs/RELEASING.md`.
- Play takes an app bundle, and Google builds and signs the APKs from it. The check of M9-3, two independent builds
  giving identical APKs, is about the APK on GitHub and, later, on F-Droid.

Android developer verification: the owner registers both package names, pock8s's and poctos's, before 1 March 2027.

Imprint: one imprint page on johanneskueber.com serves the websites of pock8s and poctos. The footer of both sites
links to it.

## The gate for 1.0

### The owner's rule

It holds for pock8s, poctos, kube-kmp and talos-kmp.

- Every implementation step gets an independent review.
- Before `v1.0.0` the app gets a security review, a UX/UI review and an architecture review.
- The results are shown to the owner. There is no `v1.0.0` before all three are in and the owner has decided.

The reviews of the first scaffold were reviews of the plan and the scaffold; they do not stand in for the three
reviews of the built app.

### Exit criteria (proposed with the roadmap)

- The acceptance test of every 1.0 row is green in CI. "Every 1.0 row" means every backlog row of the versions
  above, 0.2 to 1.0, not the rows under "After 1.0".
- The release build is verified on a real phone and on a tablet.
- TalkBack, large fonts, split screen and rotation are checked (M9-1).
- Cold start takes less than 1.5 seconds and a 5,000-row list scrolls at 60 fps on a mid-range phone (M9-2).
- Two independent builds give identical APKs (M9-3).
- Every finding of the reviews is decided by the owner: fixed, or accepted with a reason.
- The guide covers every feature (M9-4).
- kube-kmp is at 1.0 with a frozen API before the app's 1.0 (`../kube-kmp/docs/ROADMAP.md`). How kube-kmp is
  versioned is open: today it carries the app's tag, and a 1.0 of its own needs its own version numbers.
