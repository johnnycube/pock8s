---
title: Roadmap
description: What comes next in pock8s up to 1.0, version by version, what is not planned before 1.0, and which Kubernetes versions its client library covers.
weight: 14
---

pock8s {{< version >}} browses every kind and, inside a write window, runs the standard actions, edits YAML, applies
a manifest, opens a shell and runs port-forward. This page says what comes next, in which order, and what is not
planned before 1.0. The versions are an order, not dates, and nothing on this page is in the app until the
[release notes](/releases/) say so.

## What comes next

| Version | What it adds |
| --- | --- |
| 0.2 | **Finish the browser.** What your RBAC allows, shown everywhere: kinds you cannot list behind a visible counter row, actions you may not run disabled with the missing permission, and a view of your own access. An overview of all clusters with their health and warnings. Field descriptions in the detail. OIDC login through an app link, as an option per cluster; the loopback redirect stays the default. A lock timeout you choose: immediately, 30 seconds, 60 seconds or 5 minutes. 0.2.0 has all of this |
| 0.3 | **Write safely.** Production clusters stay read-only until you open a time-limited write window with your fingerprint or screen lock. Edit YAML with a dry run on the server, a diff and a conflict view before anything is applied. The standard actions: scale, restart, undo, pause and resume, cordon and uncordon, delete, trigger a CronJob. 0.2.0 has the write window and the standard actions, 0.3.0 the [YAML editor](../edit/) |
| 0.4 | **Apply a manifest.** Create or apply objects from a manifest you paste or open, one object at a time, each with the server's dry run, a diff and the same confirmation as an edit. Showing a Secret's value after you verify again with your fingerprint or screen lock, one value at a time, for two minutes. Another app, such as poctos, can ask pock8s to open a cluster by its address. 0.4.0 has all of this; the fixes of what the checks of 0.4.0 found came with 0.9.0. The terminal and port-forward, first planned here, came early in 0.2.0 |
| 0.5 | **Better views for common CRDs.** Every CRD already gets a generic view. Descriptors, small files that describe a kind, add tailored columns, health, relations and actions for Flux, Argo CD, CloudNativePG, cert-manager and Cilium. You can load your own descriptors from a file; those only change what is shown and run no actions. 0.9.0 has all of this |
| 0.6 | **More clusters, more signal.** Search across clusters, CPU and memory from metrics-server, Prometheus charts, Helm releases to read. 0.9.0 has all of this |
| 1.0 | **Release.** An accessibility pass on a phone and a check on a tablet, both done by the maintainer, a performance budget, a reproducible build, and a guide that covers every feature |

1.0 is released only after a security review, a usability review and an architecture review of what is built, with every finding fixed or accepted with a reason.

Which Kubernetes versions pock8s can talk to follows its client library,
[kube-kmp](https://github.com/johnnycube/kube-kmp). The library aims at the four newest Kubernetes minors, 1.34 to 1.37
as of 24 December 2026, and counts a minor as tested only where a live run against a cluster of that minor is recorded.
kube-kmp 1.0.0 has such a run for all four ([its compatibility
table](https://github.com/johnnycube/kube-kmp/blob/main/docs/COMPATIBILITY.md)). That is a test of the library, not of
the app. Older minors work on a best-effort basis down to the features the library needs; nothing is promised for them.

## Not planned before 1.0

These come after 1.0:

- An encrypted export and import of your clusters and settings.
- Cloud logins for EKS, GKE and AKS. Until then a kubeconfig user who logs in through a cloud provider is imported
  without a credential; OIDC, tokens and client certificates work.
- Background alerts. They will be opt-in and off by default.
- A widget for the phone's home screen.
- Snapshots of a cluster for reading offline.
- Pinned objects on Home, with their live status. Today you pin clusters and kinds.
- Attach, that is attaching to a running container as `kubectl attach` does. There is no date for it.
- A demo mode with sample clusters, to try pock8s without a real cluster.
- Google Play, once there is a demo mode. See "Where to get it".
- F-Droid, later and without a date. See "Where to get it".

Apps for iOS, desktop and web are planned too. There is no date for them, and no promise of one.

Not planned: SSH tunnels and proxies, drain, debug containers, `cp`, a native Helm rollback, pack
actions that need more than one call, an account, a sync service and a push relay.

## Where to get it

Today each release is one signed APK on GitHub Releases, which [Obtainium](../install/#obtainium) can follow.
Google Play is planned after 1.0, once there is a demo mode. F-Droid is to follow later, without a date, with the same
signature as on GitHub, the project's own.

A Google Play version will be signed with a different key: the project's release key is not handed to Google. Android
does not let an app signed with one key update an app signed with another, so an install from Play and an install from GitHub or F-Droid could not update each other. Moving from
one to the other would mean uninstalling pock8s, which deletes its vault and your clusters. Until there is an export and
import, which is planned after 1.0, you would add your clusters again. Credentials will be in the export only if you choose so, and
client certificate keys held by the Keystore cannot be exported: you import those certificates again.
