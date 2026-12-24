---
title: Prometheus charts
description: "Chart an hour of CPU, memory and restarts of a node, a pod or a workload in pock8s from the Prometheus in your cluster: how to turn it on, and what it reads."
weight: 8
---

pock8s can chart an hour of CPU, memory and restarts of a node, a pod or a workload from a Prometheus that runs in the
cluster. It is off for every cluster until you turn it on. It reads only, with queries built into the app; you cannot
type a query, and pock8s never connects to Prometheus directly.

## Turn it on

Open the cluster's settings and tick **Show Prometheus charts** under **Prometheus charts**. pock8s asks nothing more:
reading charts changes nothing in the cluster. Untick it to turn the charts off again; pock8s then forgets which
Prometheus it read.

## How pock8s finds Prometheus

pock8s lists the cluster's Services that carry one of these labels, and nothing else:

- `app.kubernetes.io/name=prometheus`, as the prometheus-community chart and many others set it
- `operated-prometheus=true`, the Service the Prometheus Operator creates
- `app=kube-prometheus-stack-prometheus`, kube-prometheus-stack's own Service

Of each Service it takes the port named `web`, `http-web` or `http`, else port 9090, else the only port it has.
kube-prometheus-stack has two Services in front of the same Prometheus, its own and the operator's
`prometheus-operated`; pock8s offers only its own.

- **One or several found:** the detail lists them; tap the one to read. pock8s reads nothing before you tap, even when
  it found only one, and then remembers your choice for this cluster. **Choose again** in the cluster's settings forgets
  it.
- **None found:** the detail says so and names the labels it looked for.

Choose only a Service you know is your Prometheus. Anyone who may create a Service in any namespace can give it these
labels, and every query names the namespace and the pod, workload or node you are looking at. A Service that is not
your Prometheus would learn what you open and could answer with made-up values.

## What it reads

Everything goes through the API server's service proxy (`/api/v1/namespaces/<namespace>/services/<service>:<port>/proxy/`),
with the same sign-in and the same trust as every other read of the cluster. Prometheus needs no Ingress, no port-forward
and no address of its own. pock8s sends GETs to Prometheus's `/api/v1/query_range` and `/api/v1/query` only.

The overview of a node, a pod or a workload (Deployment, StatefulSet, DaemonSet, ReplicaSet, Job) has a **Prometheus**
section under **Usage**:

- **CPU** and **Memory** over the last hour, a point a minute, with the latest, lowest and highest value as text. CPU is
  written in millicores and memory in MiB, as `kubectl top` writes them. A screen reader reads each line as lowest,
  highest and current value.
- **Restarts in the last hour**, for a workload.

{{< screenshot src="ui-kit/prometheus-charts/compact-dark.png" alt="Two Prometheus sections: one with a CPU line at 180m, lowest 120m, highest 362m, a memory line at 330Mi and 3 restarts in the last hour; below it one whose CPU query was refused, whose memory answer could not be read and which has no restart count" caption="Charts of a workload; below them, what pock8s says when a query fails" >}}

The queries read cAdvisor's container metrics (`container_cpu_usage_seconds_total`, `container_memory_working_set_bytes`),
which every Prometheus that scrapes the kubelets has, and kube-state-metrics's `kube_pod_container_status_restarts_total`
for restarts. A node's values are its own cgroup in cAdvisor, matched by its `node` or `instance` label. Where
Prometheus has no such series, as with kube-prometheus-stack, which drops them by default, pock8s reads node-exporter
instead: CPU is the time not idle, not waiting for disk and not stolen, memory is total less available memory, which is
close to but not the same as the working set. node-exporter's series are matched by a `node` label, else by the
node-exporter pod that kube-state-metrics places on the node, else by `node_uname_info`. The last one works only where
the node's name is its host's name; a node that a kubelet registered under another name (an FQDN, or a name set with
`--hostname-override` or k3s's `--node-name`) needs kube-state-metrics for its charts.

A workload's pods are matched by the names their controller gives them: a Deployment's `<name>-<hash>-<suffix>`, a
StatefulSet's `<name>-<ordinal>`, an Indexed Job's `<name>-<index>-<suffix>`, the others' `<name>-<suffix>`. Kubernetes
cuts such a name to 58 characters before the suffix, and pock8s matches that form too. A pod of another owner whose name
happens to fit is counted too.

pock8s reads the charts once a minute, only while the overview is on screen, and keeps nothing: the next visit asks
Prometheus again. It reads at most 1 MiB of each answer and refuses an answer with more than 16 series or 1,000 points.

## When there are no charts

- **Prometheus charts are off for this cluster.** Turn them on in the cluster's settings; **Cluster settings** takes you
  there.
- **Prometheus charts need get on services/proxy.** Your account may not read through the Service's proxy. The permission
  (for the Service and port, such as `services/prometheus:web`) is shown with the `kubectl auth can-i` line to copy for your admin. Finding Prometheus needs `list` on `services` in
  all namespaces as well; once a Service is chosen, pock8s no longer lists.
- **Prometheus unreachable.** The API server could not hand the request to Prometheus: the Service is gone or has no
  such port (tap **Choose again** in the cluster's settings to look for Prometheus again), no Prometheus pod behind it
  is ready, the API server could not reach it (it is down, or a network policy keeps the API server out), or it did not
  answer within 20 seconds. pock8s keeps asking once a minute while you look.
- **No data** under a chart: Prometheus has no series for that query, for example a cluster without kube-state-metrics
  has no restart count.
- **Prometheus refused the query**, with its HTTP code (Prometheus answers a query it cannot run with 400, 422 or 503),
  or with its error type, such as `timeout`, when it says so in its answer. A proxy in front of Prometheus, such as
  kube-rbac-proxy or oauth-proxy, answers 401 or 403 because the API server does not pass your sign-in on; pock8s
  shows that code here too, as it says nothing about your sign-in or your permissions in Kubernetes. Such a Prometheus
  cannot be read through the service proxy.
- **Prometheus's answer could not be read** under a chart: the answer was not what Prometheus's query API sends, had
  too many series or points, or was larger than 1 MiB. The other charts stay.
- A value that is not a number (`NaN`) is left out and counted under the chart, never drawn as zero.

## Permissions

`get` on `services/proxy` reaches every path of every Service in that namespace, with the API server's network position,
not only Prometheus. Grant it for the Prometheus Service by name (`resourceNames`) where you can. pock8s itself sends only
the two query paths above, and only to the Service you chose: as said under "How pock8s finds Prometheus", a Service
with a Prometheus label is not necessarily your Prometheus.

A Role in Prometheus's namespace that allows the charts for kube-prometheus-stack's Service, for example:

```yaml
- apiGroups: [""]
  resources: ["services/proxy"]
  resourceNames: ["kube-prometheus-stack-prometheus:http-web"]
  verbs: ["get"]
```

Kubernetes matches `resourceNames` against the name as the proxy request carries it, `<service>:<port>`, so a rule for
`<service>` alone does not cover it. pock8s checks and names the permission the same way. Finding Prometheus needs `list` on `services` cluster-wide; once
you chose a Service, pock8s does not list again.
