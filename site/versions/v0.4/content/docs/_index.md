---
title: Guide
description: "The guide to pock8s, the Kubernetes admin app for Android: install it, add clusters, sign in, browse, read logs, edit YAML and open a shell."
weight: 1
sidebar:
  open: true
---

This guide covers pock8s {{< version >}}. pock8s is a Kubernetes admin app for Android. You can browse every kind,
read YAML, events and logs, and inside a write window run the standard actions, edit YAML, apply a manifest and open
a shell in a container; every cluster stays read-only until you open its window.

1. [Install and verify](install/): get the APK and check its signature.
2. [Add a cluster](add-cluster/): import a kubeconfig, review it, and pin the server's CA.
3. [Sign in](sign-in/): tokens, client certificates and OIDC.
4. [Navigate](navigate/): the context dock, the rail and the command palette.
5. [Home](home/): what needs attention in all your clusters, and their health.
6. [Browse resources](browse/): lists, filters, detail, YAML and events.
7. [Logs](logs/): of a container, a pod or a whole workload.
8. [App lock and vault](app-lock/): when the app locks and what that does.
9. [Write window](write-safety/): why every cluster is read-only until you open one, and the action log.
10. [Edit YAML](edit/): change an object with a dry run, a diff and a conflict view before anything is saved.
11. [Apply a manifest](apply/): paste or open a manifest and apply its objects one at a time, each after a dry run and a diff.
12. [Read-only and admin registrations](registrations/): one cluster twice, a reader to browse and an admin to change.
13. [Open from another app](open-from-another-app/): another app, such as poctos, asks pock8s to open a cluster.
14. [Settings](settings/): the theme and the lock time.
15. [Licences in the app](app-licences/): the fonts and libraries inside pock8s, and their licence texts.
16. [Android 17 local network access](local-network/): clusters on your LAN.
17. [Troubleshooting and FAQ](troubleshooting/).
18. [Roadmap](roadmap/): what comes next and what is not planned.

The security model is on its own page: [Security](/security/).
