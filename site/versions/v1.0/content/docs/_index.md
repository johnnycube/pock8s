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

1. [Install and verify](install/): get pock8s and check its signature.
2. [Add a cluster](add-cluster/): import a kubeconfig, review it, and pin the server's CA.
3. [Demo cluster](demo/): a made-up cluster inside the app, to look around without a cluster of your own.
4. [Sign in](sign-in/): tokens, client certificates and OIDC.
5. [Navigate](navigate/): the context dock, the rail, the command palette and the search across clusters.
6. [Home](home/): what needs attention in all your clusters, and their health.
7. [Browse resources](browse/): lists, filters, detail, YAML and events.
8. [Packs](packs/): what pock8s adds for Flux, Argo CD, cert-manager, CloudNativePG and Cilium.
9. [Your own descriptors](descriptors/): columns, health and relations for a kind of your choice, from a file.
10. [Logs](logs/): of a container, a pod or a whole workload.
11. [CPU and memory](usage/): of nodes, pods and workloads, from metrics-server.
12. [Prometheus charts](prometheus/): an hour of CPU, memory and restarts, and how to set them up or turn them off.
13. [Helm releases](helm/): their status, history, manifests and values, to read.
14. [Show a Secret's value](secret-values/): one value at a time, after you verify again.
15. [App lock and vault](app-lock/): when the app locks and what that does.
16. [Write window](write-safety/): why every cluster is read-only until you open one, and the action log.
17. [Standard actions](actions/): scale, restart, roll back, cordon, relabel and delete, and the actions of a pack.
18. [Edit YAML](edit/): change an object with a dry run, a diff and a conflict view before anything is saved.
19. [Apply a manifest](apply/): paste or open a manifest and apply its objects one at a time, each after a dry run and a diff.
20. [Terminal](terminal/): a shell in a running container.
21. [Port-forward](port-forward/): reach a pod or a service from the phone.
22. [Read-only and admin registrations](registrations/): one cluster twice, a reader to browse and an admin to change.
23. [Open from another app](open-from-another-app/): another app, such as poctos, asks pock8s to open a cluster.
24. [Settings](settings/): the theme, the size of rows and keys, the lock time, the action log's export, your
    descriptors and the licences.
25. [Licences in the app](app-licences/): the fonts and libraries inside pock8s, and their licence texts.
26. [Android 17 local network access](local-network/): clusters on your LAN.
27. [Troubleshooting and FAQ](troubleshooting/): what the messages mean and what to do.
28. [Roadmap](roadmap/): what each version added, and what comes after 1.0.

The security model is on its own page: [Security](/security/).
