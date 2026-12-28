---
title: Prometheus charts
description: "An hour of CPU, memory and restarts in pock8s from the Prometheus in your cluster: how pock8s finds it, how to set it up or turn it off, and what it reads."
weight: 8
---

pock8s can chart an hour of CPU, memory and restarts of a node, a pod or a workload from a Prometheus that runs in the
cluster. It is on for every cluster until you turn it off. It reads only, with queries built into the app; you cannot type a
query, and pock8s never connects to Prometheus directly.

## Choose where the charts come from

A cluster's settings have the section **Prometheus charts** with three choices:

- **Automatic**, where every cluster starts: pock8s looks for a Prometheus as described below.
- **Custom:** pock8s reads the Service you enter, and looks for no other.
- **Off:** no charts, no warning, and pock8s sends nothing for them.

pock8s asks for no fingerprint here: reading charts changes nothing in the cluster. Below the choices it says what it found,
or why there are no charts. Opening the settings sends nothing; **Look again** does, for example after you installed a
Prometheus or got a permission.

{{< screenshot src="feature-clusters/cluster-settings-prometheus-custom/compact-dark.png" alt="Cluster settings with the section Prometheus charts: Custom is chosen, the status says that Prometheus does not answer because the Service has no such port, and below are the fields Namespace, Service, Port and Path prefix, the port marked as wrong" caption="A Service of your own, and what pock8s says when it does not answer" >}}

## How pock8s finds Prometheus

When you first open the overview of a node, a pod or a workload, pock8s lists the cluster's Services that carry one of these
labels, and nothing else:

- `app=kube-prometheus-stack-prometheus`, kube-prometheus-stack's own Service
- `operated-prometheus=true`, the Service the Prometheus Operator creates
- `app.kubernetes.io/name=prometheus`, as the prometheus-community chart, kube-prometheus and many others set it
- `app.kubernetes.io/name=vmsingle`, VictoriaMetrics' single server as its operator installs it

Of each Service it takes the port named `web`, `http-web` or `http`, else port 9090 (8429 or 8428 for VictoriaMetrics), else
the only port it has. kube-prometheus-stack and kube-prometheus have a Service of their own beside the operator's
`prometheus-operated`. Where both select the same pods, they lead to the same Prometheus, and pock8s takes their own.

- **Exactly one found:** pock8s asks it a query that names nothing of your cluster (`vector(1)`). If it answers as Prometheus
  does, the charts are there, and the line above them names the Service.
- **Several found:** pock8s reads none of them. The cluster's settings list them; **Use this** takes one, as **Custom**. The
  Bitnami chart, for example, can count as several, as it labels the Services of its other parts too.
- **None found:** a warning says so.

pock8s remembers a Prometheus it found until the app locks, or you look again. When there was none, several, or you were not
allowed to read it, pock8s looks again when you open such an overview ten minutes later or more. An error code 401 or 403 in
place of Prometheus's answer is also kept for ten minutes, and then asked again while you look.

Two things to know about Automatic:

- **Anyone who may create a Service in any namespace can give it these labels**, and every query names the namespace and the
  pod, workload or node you are looking at. If the only Service with such a label is not your Prometheus, it learns what you
  open and can answer with made-up values. On a cluster where others may create Services, choose **Custom**. Automatic takes
  no Service that points somewhere by hand, that is one of type `ExternalName` or without a selector.
- **The charts assume a Prometheus that holds this cluster only.** One that collects several clusters adds up the series of
  pods and nodes with the same name. The same holds for the operator's `prometheus-operated`, which stands in front of every
  Prometheus in its namespace: choose **Custom** there if the namespace has several.

If you may not list Services in all namespaces, pock8s looks in the namespace set for the cluster in its kubeconfig, if there
is one, and in no other. Otherwise enter the Service yourself.

## Enter a Service yourself

Choose **Custom** and fill in:

- **Namespace** and **Service**, by their names in the cluster. pock8s takes no address or URL.
- **Port:** the port's name or number, as the Service has it, for example `web` or `9090`.
- **Path prefix**, only when Prometheus's API is not at the top of the Service. For example `/select/0/prometheus` for
  VictoriaMetrics' cluster version, on the Service `vmselect-…` and port 8481.

**Save and check** stores it, asks the Service at once and shows the answer above the fields. Until a Service is entered,
Custom reads nothing and says so. Prometheus's answer HTTP 404 usually means that the path prefix is wrong. Custom reads whatever that Service points at, also an outside
address, so enter only one you trust. pock8s talks http to it, as the API server does by default; a Prometheus that only
speaks https cannot be read.

## What it reads

Everything goes through the API server's service proxy (`/api/v1/namespaces/<namespace>/services/<service>:<port>/proxy/`),
with the same sign-in and the same trust as every other read of the cluster. Prometheus needs no Ingress, no port-forward
and no address of its own. pock8s sends GETs to Prometheus's `/api/v1/query_range` and `/api/v1/query` only, behind your path
prefix if you set one.

The overview of a node, a pod or a workload (Deployment, StatefulSet, DaemonSet, ReplicaSet, Job) has a **Prometheus**
section under **Usage**:

- **CPU** and **Memory** over the last hour, a point a minute, with the latest, lowest and highest value as text. The width
  is always the whole hour: a line that starts late or has a gap shows when Prometheus had no value. CPU is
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

A warning in the place of the charts says why:

- **No Prometheus found.** No Service carries one of the labels above. If yours has another name, enter it.
- **pock8s may not look for Prometheus.** Finding it needs `list` on `services` in all namespaces. If you know the Service,
  enter it; Custom does not list.
- **Reading Prometheus is not allowed.** Your account may not read through the Service's proxy. The warning names the
  permission, `get` on `services/proxy` for that Service and port, with the `kubectl auth can-i` line to copy for your admin.
- **Prometheus does not answer.** The Service is gone or has no such port, no pod behind it is ready, the API server could
  not reach it (it is down, or a network policy keeps the API server out), or it did not answer in time. Or something
  answered, but with an error code or not as Prometheus does: check the port and the path prefix. pock8s asks again while
  you look, after a code 401 or 403 only every ten minutes.
- **Several Prometheus Services found.** Choose one in the cluster's settings.

**Set up** opens the cluster's settings at the charts. **Don't show again** hides the warning on this cluster. It hides only
this reason: another one is still shown, and so is a Prometheus that stops answering after it showed charts. pock8s keeps
looking, as described above, so the charts appear when there is a Prometheus. After
charts the settings offer no box to hide it either, until the app locks. With **Custom** the warning always shows;
choose **Off** if you do not want it. To see the warning again, tick **Warn me when there are no charts** in the cluster's
settings.

Under a single chart:

- **No data:** Prometheus has no series for that query, for example a cluster without kube-state-metrics
  has no restart count.
- **Prometheus refused the query**, with its HTTP code (Prometheus answers a query it cannot run with 400, 422 or 503),
  or with its error type, such as `timeout`, when it says so in its answer. A proxy in front of Prometheus, such as
  kube-rbac-proxy or oauth-proxy, answers 401 or 403 because the API server does not pass your sign-in on; pock8s
  shows that code here too, as it says nothing about your sign-in or your permissions in Kubernetes. Such a Prometheus
  cannot be read through the service proxy.
- **Prometheus's answer could not be read:** the answer was not what Prometheus's query API sends, had
  too many series or points, or was larger than 1 MiB. The other charts stay.
- A value that is not a number (`NaN`) is left out and counted under the chart, never drawn as zero.

## Permissions

`get` on `services/proxy` reaches every path of every Service in that namespace, with the API server's network position,
not only Prometheus. Grant it for the Prometheus Service by name (`resourceNames`) where you can. pock8s itself sends only
the two query paths above, and only to the Service it found or you entered: as said under "How pock8s finds Prometheus", a
Service with a Prometheus label is not necessarily your Prometheus.

A Role in Prometheus's namespace that allows the charts for kube-prometheus-stack's Service, for example:

```yaml
- apiGroups: [""]
  resources: ["services/proxy"]
  resourceNames: ["kube-prometheus-stack-prometheus:http-web"]
  verbs: ["get"]
```

Kubernetes matches `resourceNames` against the name as the proxy request carries it, `<service>:<port>`, so a rule for
`<service>` alone does not cover it. pock8s checks and names the permission the same way. Finding Prometheus needs `list` on `services` cluster-wide; with
**Custom**, pock8s does not list.
