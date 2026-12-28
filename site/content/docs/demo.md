---
title: Demo cluster
description: "The demo cluster in pock8s, a made-up cluster inside the app: how to add it, what works on it, what does not, what it stores and how to remove it."
weight: 2
---

The demo cluster is a made-up cluster inside pock8s. It lets you look around without a cluster of your own. It needs no
credential and no network, and nothing leaves your device.

## Add it

Tap **Try the demo cluster**. The button is on Home while you have no cluster, on the empty **Clusters** screen, and at
the end of the first step of [Add a cluster](../add-cluster/). pock8s then shows the demo's Deployments in the namespace
`shop`.

There is one demo at most, and nothing adds it but your tap. While it is there, the button is not offered.

pock8s needs the same for the demo as for any cluster: a screen lock and a Keystore in secure hardware
([Requirements](../install/#requirements)). The demo is behind the [app lock](../app-lock/) too.

{{< screenshot src="feature-clusters/cluster-list-demo/compact-dark.png" alt="The list of clusters on a phone: DEMO demo with the word Demo and Production, below it DEV dev-frankfurt with its server, and the button Add cluster" caption="The demo in the list of clusters" >}}

## How you know it is the demo

- The word **Demo** stands beside the cluster's code or name, for example in the dock, the rail, the pickers, on Home and
  in the list of clusters. In the dock of a narrow phone it gives way when there is no room; the line above the screen says it.
- Above its screens stands **Demo: a made-up cluster. Nothing leaves this device.** A phone held sideways has no
  room for this line; the word stays in the dock.

Its name is `demo` and its code `DEMO`. Neither can be changed, and no other cluster can get them.

## What is in it

Three nodes with Kubernetes 1.36, and the namespaces `default`, `kube-system` and `shop`. In `shop` run a web front, an
api and a worker. One pod of the api is in `CrashLoopBackOff`, so Home has something to show. Its log says why: the cache
of this one pod is damaged. Delete the pod, and the one that takes its place runs.

The kinds are Namespaces, Nodes, Pods, Deployments, ReplicaSets, Services, ConfigMaps and Events, cert-manager's
Certificates, CertificateRequests, Issuers and ClusterIssuers, and the metrics of nodes and pods.

## What works

| Feature | In the demo |
| --- | --- |
| [Browse](../browse/) | Lists, filters, details, YAML, events and My Access |
| [Home](../home/) and [the palette](../navigate/#command-palette) | As with any cluster, but for `apply` in the palette. The search across clusters finds the demo's objects |
| [Logs](../logs/) | Followed live, with the previous log of the container that crashes |
| [CPU and memory](../usage/) | In lists and details, with made-up numbers |
| [Helm releases](../helm/) | `shop` with three revisions and `cluster-dns` with one: history, manifests, the diff, and the values after you verify again |
| [cert-manager](../packs/#cert-manager) | Two certificates and their issuers, with **Renew** |
| [Standard actions](../actions/) | On Deployments: Scale, Restart, Pause, Resume, Undo rollout, and labels and annotations. On pods: Delete. Pods then come and go as in a real cluster. **Undo rollout** takes `web` back to the version before its last update; another Deployment needs a restart first |
| [Terminal](../terminal/) | A script inside pock8s. `help` lists its few commands, such as `ls`, `cat` and `env`, and `vi` opens a small editor to try the key row. Nothing runs |
| [Port-forward](../port-forward/) | pock8s answers itself, see below |

The demo starts as a production cluster, so you see pock8s at its most careful: it is read-only until you open the [write
window](../write-safety/) with your fingerprint or screen lock, and every change asks for your confirmation.

A **port-forward** listens on `127.0.0.1` on the phone, like any other. Forward the Service `web` in `shop` and open the
address in the phone's browser: a fixed page says that it comes from the demo cluster. Other apps on the phone can open it
too while the forward runs. The pods of `cluster-dns` answer nothing.

## What does not work

- **Apply a manifest.** pock8s says "The demo cluster does not apply manifests."
- **Edit YAML,** and every action not named above, such as **Cordon** or the deletion of a Deployment. They are shown
  disabled with the missing permission, as on a cluster where your role is narrow, but without **Copy check**. So are the
  Secrets a certificate names under its relations.
- **Prometheus charts.** The demo has no Prometheus.
- **Secrets.** There is none to open. The values of a Helm release are the only hidden values you can show.
- **Field descriptions.** The demo has no schema.
- **Other kinds,** such as StatefulSets, CronJobs or CRDs of your own.
- **Sign-in and server trust.** The demo has no server, so there is no login and no certificate to compare.
- **[Open from another app](../open-from-another-app/)** never opens the demo.

## What it stores

The demo is one of your clusters in pock8s's encrypted database, with its settings and what you chose on it, such as the
namespace, favourites and sort. Nothing of it is in the vault.

What you change on the demo is in the app's memory until Android ends the app's process. Locking pock8s does not reset it,
and neither does removing the demo and adding it again.

Nothing you do on it is written to the [action log](../write-safety/#the-action-log), and **Settings** says so under
**Action log** while the demo is there. The questions before a shell and a port-forward are the same as on any cluster, so
the one before a forward speaks of your credentials. On the demo there is none.

The [security log](../write-safety/#the-security-log) keeps a line when you show the values of a Helm release, when you
change one of its settings so that it protects less, and when you remove it. See also [Privacy](/privacy/).

## Settings and removal

On Home tap **Manage**, then the demo. Its settings hold the environment, whether exec and port-forward count as writes,
**Confirming a write** and **Remove cluster**.

Removing the demo deletes its entry, its settings and what you chose on it from the phone. You can add it again
under **Add a cluster**. What you changed on it stays until Android ends pock8s, and is there if you add the demo again
before that.

{{< screenshot src="feature-clusters/cluster-settings-demo-remove/compact-dark.png" alt="The question Remove demo? over the demo's settings: it removes the demo cluster from this device, you can add it again under Add a cluster, and what you changed on it stays until Android ends pock8s; Keep and Remove demo" caption="Removing the demo" >}}
