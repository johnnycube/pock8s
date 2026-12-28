---
title: CPU and memory
description: "See how much CPU and memory nodes and pods use in pock8s, as kubectl top shows it, read from metrics-server: in the lists and in the details."
weight: 8
---

pock8s shows how much CPU and memory nodes and pods use, as `kubectl top` does. It reads the values from metrics-server,
which k3s and most managed clusters install. It reads only; it sends nothing to the cluster. The
[demo cluster](../demo/) shows usage too, with made-up numbers.

## In the lists

The **Nodes** and **Pods** lists show each row's usage after its other details, for example `120m CPU · 384Mi`. On a
wide screen the table has a **CPU** and a **Memory** column. A pod without a value yet, for example one that just
started, shows none.

To see what uses most, tap **CPU** or **Memory** in the table's header, or choose it in the sort menu above the list on a
narrower screen. The largest comes first, and the list shows its top; a second tap turns the order round. Rows without a value stay at the end. The rows
follow each new read, about every 20 seconds, but not while your finger rests on the list. pock8s keeps the order for this
kind and cluster, as with every other sort.

{{< screenshot src="feature-resources/list-pods-usage/expanded-dark.png" alt="The pod list on a tablet with the columns Health, Name, Ready, Restarts, Age, Node, CPU and Memory; one pod shows 37m CPU and 122Mi memory, and a pod that is being created shows neither" caption="CPU and memory in the pod list on a tablet" >}}

## In the details

The overview of a node, a pod or a workload (Deployment, StatefulSet, DaemonSet, ReplicaSet, Job) has a **Usage** section:

- CPU and memory. For a workload, the sum of its pods, and how many pods that is.
- Their share of what the object asks for, where it is set: a pod's requests and limits (limits only when every container
  has one), a workload's for all its pods, a node's allocatable. More than 100% of a request is normal; a limit is where
  the kernel throttles CPU or ends the container for memory.
- A small line of the last reads, oldest on the left. A screen reader reads it as lowest, highest and current value.

The values are written the way `kubectl top` writes them: CPU in millicores (`250m` is a quarter of a core), memory in MiB.

## How often

pock8s reads usage every 20 seconds, and only while a list or an overview that shows it is on screen. Another tab, another
screen, the background and the lock stop the reads. It keeps the last 30 reads of each object in memory for the line, and
forgets them at the lock. Nothing is saved.

If a read fails, or its answer cannot be read, the last values stay with their age and the reason, for example "Read 1m
ago. The last read failed: The cluster did not answer in time." pock8s keeps reading every 20 seconds, so when
metrics-server is back, for example after a restart, fresh values replace them without leaving the screen.

If metrics-server reports a value pock8s cannot read, pock8s says so rather than showing zero. A workload with such a pod
shows no sum at all, since a sum without that pod would be too low. A workload whose pods have no values yet shows none
either.

## When there is no usage

When pock8s could not use your credential, for example because the vault no longer has it, the section says that
instead; see [Troubleshooting](../troubleshooting/).

**Metrics unavailable** means the cluster does not answer for metrics, and says why:

- metrics-server is not installed (the cluster does not serve `metrics.k8s.io`),
- its APIService is registered but not available, for example because metrics-server is not running,
- the API server could not list the group, or metrics-server did not answer,
- the answer could not be read (after values were shown, they stay instead, marked as above),
- the server does not allow the read (405 Method Not Allowed): pock8s then stops asking until you open the screen again.

Where the cluster gives the APIService's reason, pock8s shows it, also when metrics-server is installed but has never
worked, which can look like it is not installed. Check it yourself with the command it offers to copy:

```
kubectl get apiservice v1beta1.metrics.k8s.io
```

Unavailable is never shown as zero.

## Permissions

Usage needs `list` on `nodes` or `pods` of the group `metrics.k8s.io` (`get` for one node or pod). Without it, the section
names the permission it needs, with a `kubectl auth can-i` command to copy for whoever manages your access, as for
anything else you may not see. Nodes are cluster-wide, so their usage needs a ClusterRole; for pods a Role of the namespace
is enough. The rule:

```yaml
- apiGroups: ["metrics.k8s.io"]
  resources: ["nodes", "pods"]
  verbs: ["get", "list"]
```

For an hour of history from a Prometheus in the cluster, see [Prometheus charts](../prometheus/).
