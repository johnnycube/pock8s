---
title: Roadmap
weight: 12
---

pock8s {{< version >}} is a read-only browser. This page says what comes next, in which order, and what is not
planned before 1.0. The versions are an order, not dates, and nothing on this page is in the app until the
[release notes](/releases/) say so.

## What comes next

| Version | What it adds |
| --- | --- |
| 0.2 | **Finish the browser.** What your RBAC allows, shown everywhere: kinds you cannot list behind a visible counter row, actions you may not run disabled with the missing permission, and a view of your own access. An overview of all clusters with their health and warnings. Field descriptions in the detail. OIDC login through an app link, as an option per cluster; the loopback redirect stays the default. A lock timeout you choose: immediately, 30 seconds, 60 seconds or 5 minutes. 0.1.4 already has all of this except the login through an app link |
| 0.3 | **Write safely.** Production clusters stay read-only until you open a time-limited write window with your fingerprint or device credential. Edit YAML with a dry run on the server, a diff and a conflict view before anything is applied. The standard actions: scale, restart, undo, pause and resume, cordon and uncordon, delete, trigger a CronJob |
| 0.4 | **Into the pod.** A terminal in a container with an extra key row, and port-forward that keeps running behind a notification |
| 0.5 | **Better views for common CRDs.** Every CRD already gets a generic view. Descriptors, small files that describe a kind, add tailored columns, health, relations and actions for Flux, Argo CD, CloudNativePG, cert-manager and Cilium. You can load your own descriptors from a file; those only change what is shown and run no actions |
| 0.6 | **More clusters, more signal.** Search across clusters, CPU and memory from metrics-server, Prometheus charts, Helm releases to read |
| 0.7 | **Keep your setup.** Encrypted export and import of your clusters and settings |
| 1.0 | **Release.** A full accessibility and tablet pass, a performance budget, a reproducible build, F-Droid, and a guide that covers every feature |

1.0 is released only after independent security, usability and architecture reviews.

Which Kubernetes versions pock8s can talk to follows its client library, kube-kmp: see the library's
[compatibility matrix](https://github.com/johnnycube/kube-kmp/blob/main/docs/COMPATIBILITY.md).

## Not planned before 1.0

These come after 1.0:

- Cloud logins for EKS, GKE and AKS. Until then a kubeconfig user who logs in through a cloud provider is imported
  without a credential; OIDC, tokens and client certificates work.
- Background alerts. They will be opt-in and off by default.
- A widget for the phone's home screen.
- Snapshots of a cluster for reading offline.
- Google Play. See "Where to get it".

Not planned: apps for iOS, desktop and web, SSH tunnels and proxies, drain, debug containers, `cp` and attach, a
native Helm rollback, an account, a sync service and a push relay.

## Where to get it

Today each release is one signed APK on GitHub Releases, which [Obtainium](../install/#obtainium) can follow.
F-Droid is planned for 1.0. Both carry the same signature, the project's own.

Google Play is not part of 1.0; it can follow later. A Google Play version would be signed with a different key: the
project's release key is not handed to Google. Android does not let an app signed with one key update an app signed
with another, so an install from Play and an install from GitHub or F-Droid could not update each other. Moving from
one to the other would mean uninstalling pock8s, which deletes its vault and your clusters. The export and import of
0.7 carries your clusters and settings across. Credentials are in the export only if you choose so, and client
certificate keys held by the Keystore cannot be exported: you import those certificates again.

The plan in full is the repository's
[roadmap](https://github.com/johnnycube/pock8s/blob/main/docs/ROADMAP.md).

{{< callout type="info" >}}
While the repositories are private, the links to GitHub on this page need a GitHub account that can read them. They
become public with 0.2.0.
{{< /callout >}}
