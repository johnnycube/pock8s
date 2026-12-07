---
title: Guide
weight: 1
sidebar:
  open: true
---

This guide covers pock8s {{< version >}}. pock8s is a Kubernetes admin app for Android. In this version it only
reads: you can browse every kind, read YAML, events and logs, but nothing you do in the app changes a cluster.

1. [Install and verify](install/): get the APK and check its signature.
2. [Add a cluster](add-cluster/): import a kubeconfig, review it, and pin the server's CA.
3. [Sign in](sign-in/): tokens, client certificates and OIDC.
4. [Navigate](navigate/): the context dock, the rail and the command palette.
5. [Browse resources](browse/): lists, filters, detail, YAML and events.
6. [Logs](logs/): of a container, a pod or a whole workload.
7. [App lock and vault](app-lock/): when the app locks and what that does.
8. [Android 17 local network access](local-network/): clusters on your LAN.
9. [Troubleshooting and FAQ](troubleshooting/).
10. [Roadmap](roadmap/): what comes next and what is not planned.

The security model is on its own page: [Security](/security/).
