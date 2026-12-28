---
title: Packs
description: "What pock8s adds for Flux, Argo CD, cert-manager, CloudNativePG and Cilium: columns, health, relations and actions, and the versions they were checked with."
weight: 8
---

Every kind works in pock8s without extra code. A **pack** makes some kinds more comfortable. It is a set of
[descriptors](../browse/#descriptor-columns) inside the app: they add columns to the list, decide the status, add
sections and relations to the detail and, for some kinds, actions. There is nothing to turn on: a pack is at work when
the cluster serves its kinds.

You reach these kinds like any other, by the kind picker or the palette. The palette also takes the short names in the
tables below. When a cluster gives such a name to a kind of its own, the palette asks which one you mean.

| Pack | Checked against | Actions |
| --- | --- | --- |
| [Flux](#flux) | Flux 2.8.8 | Reconcile, Suspend, Resume |
| [Argo CD](#argo-cd) | Argo CD 3.6.7 | Refresh, Hard refresh, Sync |
| [cert-manager](#cert-manager) | cert-manager 1.22.0 | Renew |
| [CloudNativePG](#cloudnativepg) | CloudNativePG 1.31.0, Barman Cloud plugin 0.16.0 | Backup now, Restart, Hibernate, End hibernation |
| [Cilium](#cilium) | The kinds of Cilium 1.20.6, not a running Cilium | None |

Other versions were not tried. If a cluster serves a kind only in versions that a descriptor was not written for, the
descriptor is not used: the list says so, and you see the generic view.

A pack's actions stand in the object's detail, not in a row's menu. They need an open [write
window](../write-safety/), and pock8s shows the exact call and the server's dry run before you confirm; see [Actions
of a pack](../actions/#actions-of-a-pack). You can replace a pack's descriptor for a kind with [one of your
own](../descriptors/); its actions are then off for that kind.

## Flux

| Kind | Short name | Columns | Relations |
| --- | --- | --- | --- |
| Kustomization | `ks` | Ready, Revision, Suspended | Source, Inventory |
| HelmRelease | `hr` | Ready, Chart, Version, Last release, Suspended | Source, Chart source |
| GitRepository | `gitrepo` | Ready, URL, Revision, Suspended | None |

All three offer **Reconcile**, **Suspend** and **Resume**. **Reconcile** asks Flux to look at the object now instead
of at its next interval. It does not reconcile the source first: for new commits, reconcile the GitRepository, then
the Kustomization. A suspended object offers **Resume**, any other **Suspend**.

A suspended object is **Suspended**. It is **Failed** when its Ready condition is False or, for a Kustomization and a
HelmRelease, when Flux says that it is stalled; the last two are **Progressing** while Flux reconciles them.

## Argo CD

| Kind | Short name | Columns |
| --- | --- | --- |
| Application | `app` | Sync, Health, Target, Revision, Destination, Project |
| ApplicationSet | `appset` | Up to date, Health, Applications |
| AppProject | `appproj` | Description |

An Argo CD application follows Argo CD's health and sync status: **Failed** when degraded, when Argo CD cannot compare
it with git (a path that does not exist, a destination its project does not allow; Argo CD itself may still say
Healthy then, so read **First condition** in the detail), or when its last sync failed and it is still not in sync;
**Progressing** while it rolls out or a sync runs or waits to retry; **Warning** when out of sync, when its resources
are missing or its health is unknown; **Suspended** when a workload of it is paused, even if it is out of sync, but
**Failed** when it is paused and its comparison or its sync failed as above (Argo CD itself still says Suspended
then).

An Argo CD application links to its project, its destination namespace, the application set that generated it and the
resources Argo CD lists for it; an application set links to its applications and its project. The namespace and the
resources are looked up in the cluster you are on: for an application that deploys to another cluster they read **Not
found**, or find an unrelated object of the same name.

An Argo CD application offers **Refresh** and **Hard refresh**, which set the annotation Argo CD's own refresh sets:
Argo CD compares the application with git again (a hard refresh also renders the manifests anew) and removes the
annotation. **Sync** asks Argo CD to sync the application to its target revision, as `argocd app sync` without options
does: pock8s sets the application's operation, started by `pock8s`, and Argo CD runs it with the application's own
sync options. While an operation is set, **Sync** is not offered, and a **Sync** sent after the application changed is
refused: when Argo CD starts a sync of its own while you confirm, or just updates the application's status, pock8s
says the object changed, and you tap **Sync** again. A rollback to an earlier revision is not an action: it needs you
to choose the revision.

## cert-manager

| Kind | Columns |
| --- | --- |
| Certificate | Ready, Expires, Renews, Revision |
| CertificateRequest | Revision |
| Issuer, ClusterIssuer | CA secret |

A cert-manager certificate is **Warning** once it is past the renewal time cert-manager set for it, as cert-manager
renews it then, and **Failed** once it has expired, or when it is not ready and is not being issued. A certificate
without a renewal time is **Warning** within 15 days of its end. pock8s compares these times with your device's clock
when it reads the row; a list that stays open does not read an unchanged certificate again as time passes. A
certificate that is being issued is **Progressing** until 15 days before its end, also when its issuer is broken and
the issuance never ends. From then on the rules above count. Open it and read **Ready reason** and **Ready message**
under **Issuance**, which say why.

A certificate links to its issuer and its Secret, and a certificate request to its certificate. A certificate does not
link to its requests: open **Certificate requests** and filter by the name.

A cert-manager Certificate offers **Renew**, as `cmctl renew` does it: pock8s sets the certificate's Issuing
condition, and cert-manager issues it again with a new certificate request. After a failed issuance cert-manager
waits, up to 32 hours, before it tries again; **Renew** then makes it try at once. While a certificate is being
issued, **Renew** is not offered. The [demo cluster](../demo/) has two certificates to try it on.

## CloudNativePG

| Kind | Short name | Columns |
| --- | --- | --- |
| Cluster | `pg` | Ready, Instances, Primary, Phase, PostgreSQL |
| Backup | | Phase, Started, Stopped |
| ScheduledBackup | | Schedule, Suspended, Next backup |
| Pooler | | Phase, Instances |

A CloudNativePG cluster follows its operator's phase: **Progressing** during a switchover, a restart or an upgrade,
**Failed** when the operator waits for you (an unknown plugin, an invalid definition), **Warning** while it fails
over, after a failed backup or while WAL archiving fails, and **Suspended** while it hibernates.

A CloudNativePG cluster links to its primary pod, its three services and its app and superuser Secrets, by the names
the operator gives them; the superuser Secret exists only when the cluster allows superuser access, so it may read
**Not found**. A backup links to its cluster and to the scheduled backup that made it, through the
`cnpg.io/scheduled-backup` label the operator puts on every backup a schedule makes, whoever owns the backup. A pooler
links to its cluster, and to its deployment and service by the pooler's name only: a pooler named like one of its
cluster's services (`<cluster>-rw`, `-ro` or `-r`) gets no service of its own, so its **Service** reads **Found** and
opens the cluster's service, which does not go through PgBouncer. Such a pooler shows **Failed** only if the operator
had already marked it inactive for another reason. Otherwise the operator writes no status for it: the list shows it as
**Unknown** when another pooler there has a health such as Ready or Failed, and without a health when none has; its
detail shows no health. The service's overview says whose it is: a pooler's own service belongs to the pooler, not to
the cluster.

A scheduled backup does not link to its backups: open **Backups** and filter by the name.

A CloudNativePG cluster offers **Backup now**, as `kubectl cnpg backup` does it: pock8s creates one Backup named after
the cluster and the time in UTC, for example `db-20261222223000`, by the backup method the cluster is set up for (its
object store, the Barman Cloud plugin or volume snapshots). The buttons read **Backup now**, **Backup now (plugin)**
and **Backup now (snapshot)**; a cluster set up for two methods offers one for each. Which instance it is taken from
is left to the cluster's backup settings. **Restart** restarts the cluster's instances, **Hibernate** stops its pods
and keeps its volumes, and **End hibernation** starts them again; while it hibernates, nothing else is offered. A
switchover to another instance is not an action: it needs you to choose the instance, and pock8s offers only actions
that are one call.

## Cilium

| Kind | Columns |
| --- | --- |
| CiliumNetworkPolicy, CiliumClusterwideNetworkPolicy | Valid, Description |
| CiliumEndpoint | State, Identity, IPv4, IPv6, Node IP |
| CiliumNode | Internal IP, Cilium IP, Pod CIDR |
| CiliumIdentity | Namespace, App, Service account |
| CiliumLoadBalancerIPPool | Disabled, Conflicting, Available, Used |

The Cilium pack has no actions: its kinds are for reading only. It was written from the definitions of these kinds and
was not checked on a cluster that runs Cilium.

A Cilium endpoint follows the state its agent writes: **Ready** when ready, **Progressing** while it is created or
waits for its identity, **Failed** when not ready (its last regeneration failed), and **Warning** while Envoy rejects
its policy (read **Last problem** in the detail). A Cilium network policy is **Ready** or **Failed** as Cilium's
operator checked it (its **Message** says what is wrong) and shows no health before the check. A Cilium node is
**Failed** when the operator could not give it pod addresses, a load balancer IP pool **Failed** when its addresses
overlap another pool's, **Warning** when none are left and **Suspended** when it is disabled. A pool's address counts
show every digit and sort by value, also an IPv6 pool's, which can be larger than 64 bits hold.

A Cilium endpoint links to its pod, its identity and its service account, a Cilium node to its node, and an identity
to its namespace. The identity link only finds something where Cilium keeps identities as CiliumIdentity objects
(identity allocation mode `crd`, the default): with the `kvstore` mode, for an identity of another cluster in a
cluster mesh and for Cilium's reserved identities (numbers below 256, such as `init` while an endpoint starts) it
reads **Not found**, which is how the install works, not a fault. An endpoint's **Node IP** column is the address of
its node, not the node's name. A Cilium network policy, namespaced or clusterwide, shows the first label value of the
endpoints it selects and the first entry of each of its rule lists as text (the first peer, CIDR, port, HTTP or DNS
rule, the first deny rule and whether default deny is on); a policy written as several rules shows only whether it is
valid, and the rules are in its YAML. pock8s never shows a policy's header matches or TLS settings there, which may
name secrets.
