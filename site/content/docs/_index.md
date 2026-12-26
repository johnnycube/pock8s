---
title: Guide
description: "The guide to pock8s, the Kubernetes admin app for Android: install it, add clusters, sign in, browse, read logs, edit YAML and open a shell."
weight: 1
sidebar:
  open: true
---

This guide covers pock8s {{< version >}}. pock8s is a Kubernetes admin app for Android. You can browse every kind,
read YAML, events and logs, and inside a write window run the standard actions, edit YAML, apply a manifest, open a
shell in a container and forward a port; every cluster stays read-only until you open its window.

1. [Install and verify](install/): get the APK and check its signature.
2. [Add a cluster](add-cluster/): import a kubeconfig, review it, and pin the server's CA.
3. [Sign in](sign-in/): tokens, client certificates and OIDC.
4. [Navigate](navigate/): the context dock, the rail, the command palette and the search across clusters.
5. [Home](home/): what needs attention in all your clusters, and their health.
6. [Browse resources](browse/): lists, filters, detail, YAML and events.
7. [Packs](packs/): what pock8s adds for Flux, Argo CD, cert-manager, CloudNativePG and Cilium.
8. [Your own descriptors](descriptors/): columns, health and relations for a kind of your choice, from a file.
9. [Logs](logs/): of a container, a pod or a whole workload.
10. [CPU and memory](usage/): of nodes, pods and workloads, from metrics-server.
11. [Prometheus charts](prometheus/): an hour of CPU, memory and restarts, and how to set them up or turn them off.
12. [Helm releases](helm/): their status, history, manifests and values, to read.
13. [Show a Secret's value](secret-values/): one value at a time, after you verify again.
14. [App lock and vault](app-lock/): when the app locks and what that does.
15. [Write window](write-safety/): why every cluster is read-only until you open one, and the action log.
16. [Standard actions](actions/): scale, restart, roll back, cordon, relabel and delete, and the actions of a pack.
17. [Edit YAML](edit/): change an object with a dry run, a diff and a conflict view before anything is saved.
18. [Apply a manifest](apply/): paste or open a manifest and apply its objects one at a time, each after a dry run and a diff.
19. [Terminal](terminal/): a shell in a running container.
20. [Port-forward](port-forward/): reach a pod or a service from the phone.
21. [Read-only and admin registrations](registrations/): one cluster twice, a reader to browse and an admin to change.
22. [Open from another app](open-from-another-app/): another app, such as poctos, asks pock8s to open a cluster.
23. [Settings](settings/): the theme, the size of rows and keys, the lock time, the action log's export, your
    descriptors and the licences.
24. [Licences in the app](app-licences/): the fonts and libraries inside pock8s, and their licence texts.
25. [Android 17 local network access](local-network/): clusters on your LAN.
26. [Troubleshooting and FAQ](troubleshooting/): what the messages mean and what to do.
27. [Roadmap](roadmap/): what comes next and what is not planned.

The security model is on its own page: [Security](/security/).
