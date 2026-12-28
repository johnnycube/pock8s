---
title: Home
description: Home in pock8s shows failing pods, workloads short of replicas and nodes that are not ready in all your clusters, and when it asks each one.
weight: 5
---

Home shows all your clusters on one screen: what needs attention in any of them, and one row per cluster with its
health. Open it with the house button in the dock or the rail, or type `home` in the palette. While you have no cluster, it
offers to add one or to look around in the [demo cluster](../demo/).

Next to the **Clusters** heading, **Manage** opens the list of clusters, **Add cluster** adds one, and the settings
button (gear) before them opens the app's [settings](../settings/): the theme, the size of rows and keys, and the lock time. With very
large text, Add cluster moves to its own line; the other two stay where they are.

{{< screenshot src="feature-shell/home-mixed/compact-dark.png" alt="Home on a phone: Needs attention with failing pods and a node of three clusters, one row in grey as of 14 minutes ago; below it the clusters PRD with 2 failed, STG unreachable with its last answer 14 minutes ago, and LAB with 1 failed" caption="Home on a phone, with one cluster out of reach" >}}

## When Home asks a cluster

Home does not connect to every cluster when the app starts.

- **Opening Home** asks the pinned clusters and the ones pock8s has an open connection to, all at the same time. A
  cluster that was asked less than a minute ago is not asked again. After a start of the app no connection is open yet,
  so Home then asks the pinned clusters only; the cluster marked **Active** shows its last answer and its age until you
  open a list on it, refresh, or check it.
- **Pull down** with a finger, or tap **Refresh** next to "Needs attention" to ask every cluster.
- The **refresh button** of a cluster row asks that one cluster.

Nothing is asked in the background, and nothing is asked while the app is locked. Leaving Home or switching to
another app stops the checks that are still running; a cluster that was cut short keeps what it showed before and is
asked again the next time Home opens. Turning the phone does not lose a refresh of every cluster: the clusters it had
not finished are asked again as soon as Home is back.

To **pin a cluster**, tap the star next to it in the cluster picker. Its row on Home shows the star.

## Needs attention

One list across all clusters, the worst first and then the newest. It shows:

- pods that fail, for example `CrashLoopBackOff`, `ImagePullBackOff`, or evicted pods,
- pods that warn, for example a pod that cannot be scheduled,
- Deployments, StatefulSets and DaemonSets with fewer ready replicas than desired,
- nodes that are not ready.

Each row has the status glyph and word, the kind and name, the reason, the namespace, how long it has been in that
state, and the cluster. Five rows show at first; **Show all** shows the rest, and **Show fewer** folds them again.

**Tap a row** to open the object. pock8s switches the cluster, the namespace and the kind for you, so the dock and
the palette are already where the object is. System back takes you back to Home, scrolled where you left it.

The numbers mean the same as in the lists: a pod counted as failed here is one the **Failing** chip shows.

- A pod of a completed Job is fine and not listed.
- An evicted pod is failed, and listed until it is deleted.
- A cordoned node that is ready counts as ready and is not listed.
- A Deployment that is rolling out shows as below desired until its new pods are ready.

## Cluster rows

Each row shows the cluster's code and name, its health in words, the Kubernetes version, the ready nodes, how long
the cluster took to answer and how long ago it answered. On a tablet these are columns of a table, or lines under
the name when the window or large text leaves the columns no room.

| Health | What it means |
| --- | --- |
| Healthy | Home read every list, and nothing in the cluster needs attention |
| 2 failed · 1 warning | counts of what needs attention |
| No problems found · partial | nothing needs attention in what Home could read; the line below says what it could not |
| No access | your account may read none of the lists Home needs; the line below names the missing permissions |
| Lists could not be read | the cluster answered, but none of the lists came back, for example because they took too long |
| Unreachable, No answer in time | the cluster did not answer; the row keeps its last answer, in grey, with its age |
| Login needed | your OIDC login expired; tap **Log in** |
| Confirmation needed | the key of your client certificate needs your confirmation again; tap **Confirm it is you** |
| Credential missing | the vault has no credential for this cluster; tap **Add credential** |
| Server certificate changed | the server shows another CA than the one you pinned; tap **Review server** |
| Server certificate not trusted | the server's certificate does not match the CA of this cluster; tap **Review server** |
| Not trusted yet | you have not confirmed this server's certificate yet, so Home did not contact it; tap **Review server** to compare its fingerprint and pin it on **First connection** |
| Local network access needed | Android 17 needs your permission first, see [Local network access](../local-network/) |
| Not checked | Home has not asked this cluster yet |

A cluster that does not answer never holds up the others: each one is given up after four seconds, and the others
show as soon as they answer.

pock8s never opens a browser to log in or accepts a new certificate by itself, and Home never trusts a server you have
not confirmed: it does not even contact it. **Log in** and **Review server** open the same screens as anywhere else in
the app, and only when you tap them.

{{< screenshot src="feature-shell/home-login/compact-dark.png" alt="Home on a phone: PRD needs a login and offers Log in, STG shows a changed server certificate and offers Review server, LAB is healthy" caption="A login and a changed certificate" >}}

{{< screenshot src="feature-shell/home-not-trusted-yet/compact-light.png" alt="Home on a phone: PRD and STG are healthy, LAB says Not trusted yet and offers Review server" caption="A cluster whose server you have not confirmed yet" >}}

### Partial answers

If your account may not read everything, the row says what is missing, for example:

- `needs list on nodes`: you may not list nodes, so the row shows no node count,
- `pods in shop only`: you may not list pods in every namespace, so Home read the namespace you last used,
- `first 500 of 20000 pods and the 12 not running`: Home reads one page of a large cluster, then the pods that are
  not running, such as pending, failed or evicted ones. A pod in a crash loop counts as running: beyond the first
  page it is missed, though its Deployment or StatefulSet shows as below desired.

## What Home costs and keeps

One check of a cluster sends six requests: the version, then one page (at most 500 objects) each of nodes, pods,
Deployments, StatefulSets and DaemonSets. Home opens no watch and does not take one of the three live sessions, so
it never closes a cluster you are working in. On a small cluster a check is about 25 KB; a page of 500 pods can be
a few MB.

Home keeps the last answer of each cluster on the device: the time, the version and the counts, nothing else. The
list of what needs attention, with object names, stays in memory and is gone when the app closes. Removing a
cluster removes its answer too.
