---
title: Standard actions
description: Scale, restart, undo a rollout, cordon a node, run a CronJob, edit labels or delete an object in pock8s, and what each action asks you first.
weight: 9
---

The standard actions change one object: scale it, restart or undo a rollout, cordon a node, run a CronJob now, edit
labels and annotations, or delete it. Every action asks before it changes the cluster, and on a cluster behind a
[write window](../write-safety/), which today is every cluster, it first needs the window open.

## Where they are

Long-press a row (or right-click it) for its actions, or open the object's detail: its Overview lists the same actions
below the read actions. Delete is always last.

| Action | On |
| --- | --- |
| **Scale** | Deployments, StatefulSets, ReplicaSets and every kind with a `scale` subresource |
| **Restart** | Deployments, StatefulSets and DaemonSets |
| **Pause rollout**, **Resume rollout** | Deployments |
| **Undo rollout** | Deployments |
| **Cordon**, **Uncordon** | Nodes |
| **Suspend**, **Resume** | CronJobs |
| **Run now** | CronJobs |
| **Edit labels**, **Edit annotations** | Every kind |
| **Delete** | Every kind |

pock8s reads the object when the actions open, so a running rollout offers **Pause rollout** and a paused one
**Resume rollout**; a node offers **Cordon** or **Uncordon**, a CronJob **Suspend** or **Resume**.

**Edit YAML** opens the object in the [YAML editor](../edit/), with a dry run and a diff before anything is saved.

{{< screenshot src="feature-resources/list-sheet/compact-dark.png" alt="The actions of a deployment on a phone: Details, Pods, Logs, YAML, Events and the copy actions, then Scale, Restart, Pause rollout, Undo rollout, Edit labels and Edit annotations" caption="The actions of a deployment" >}}

## When you may not

While pock8s asks the cluster what you may do, the actions are listed but disabled. An action your permissions do not allow stays in the list, disabled, with the permission it needs, for example
`No permission: needs patch on deployments.apps in namespace shop`, and a button that copies the `kubectl auth can-i`
check for your admin ([Access and permissions](../browse/#access-and-permissions)). Scale asks for `patch` on the
`scale` subresource, Run now for `create` on jobs, Delete for `delete`, and every other action for `patch` on the
object. These checks only spare you a refusal: the cluster decides. In an object's detail, a tap on a greyed-out action
opens the same reason below the actions, with **Copy check** and **Close**. A screen reader says **Not available** and
the reason for such an action, and a double tap opens the hint. The hint closes by itself once the cluster allows the
action.

## Before anything is sent

Every action reads the object again before it asks you, so what it sends fits the object as the cluster holds it now.
If the object is gone, or already in the state you asked for, pock8s says so and sends nothing.

If the cluster is read-only, pock8s says so and offers **Open write window**. Once you confirmed with your
fingerprint or device credential, the action goes on where it was.

Then pock8s asks you to confirm. The sheet names the cluster with its colour and code, the namespace, the object and
what will happen, and its button says what it does, for example **Scale to 5** or **Delete web**:

- **Scale of a Deployment, StatefulSet or ReplicaSet, restart, pause and resume a rollout, cordon and uncordon,
  suspend and resume:** hold the button for one second.
- **Undo rollout, run now, a scale of any other kind** (a custom resource's replicas can be a database's instances),
  **and labels and annotations** of a pod, Deployment, Service, ConfigMap or other common kind: hold the button for one
  second as well.
- **Delete** of a pod that a ReplicaSet, StatefulSet or DaemonSet recreates, of a Job or of an Event, each without
  finalizers: hold the button for one second.
- **A scale to 0, every other delete** (a Deployment, a namespace, a pod of a Job, a virtual machine or an operator,
  a pod nobody recreates, any object with finalizers), **and labels and annotations of a custom kind:** pock8s first
  asks the server for a dry run of the exact request. Only when the server accepts it does the field open, and you type
  the object's name to confirm. If the server does not answer the dry run, pock8s says so and offers **Dry run** to ask
  again.

To confirm a hold, keep the button pressed until it says **Let go to confirm**, then let go: letting go confirms, not
the second. Letting go earlier, sliding off the button, scrolling, a second finger on it, another key, or pock8s going to
the background confirms nothing, and you start again. A screen reader confirms a hold with its long press. A keyboard
holds Enter or Space the same way and confirms when you let go; a key held down since before the button had the focus
confirms nothing, and neither does a key you keep down after its hold ended: let it go and press it again.

A delete then waits five seconds in a snackbar, **Deleting web**, in which **Cancel** stops it. Nothing has been sent
until the five seconds are over.

{{< screenshot src="feature-resources/list-sheet-narrow-role/medium-dark.png" alt="The actions of a deployment on a tablet for a role that may scale only: Scale enabled; Restart, Pause rollout, Undo rollout and Edit labels disabled, each with No permission: needs patch on deployments.apps in namespace shop and Copy check" caption="A role that may only scale" >}}

## What each one asks for

- **Scale** starts at the number of replicas the object runs now. Type a whole number from 0 to 10,000.
- **Undo rollout** lists the deployment's revisions, newest first, with their images and change cause. The running one
  cannot be chosen. A paused rollout must be resumed first. When the request goes out, pock8s reads the deployment and
  the chosen revision again: if the deployment is paused now, or the revision no longer belongs to it or no longer has
  that number, nothing is sent. As kubectl, the undo also brings back the revision's annotations, such as its change
  cause.
- **Restart** of a paused Deployment is refused, as kubectl refuses it: resume the rollout first.
- **Run now** creates a Job from the CronJob's template, named `<cronjob>-manual-` and five characters, as
  `kubectl create job --from=cronjob/…` does. The CronJob owns the Job.
- **Edit labels** and **Edit annotations** take one change per line, as kubectl spells them: `key=value` sets a key,
  `key-` removes it. The current keys are shown above the field. A line that is not a change, a key that is not a
  valid name, a label value longer than 63 characters or with other characters than letters, digits, `-`, `_` and
  `.`, or the same key twice is named with its line number, and nothing is sent. The last-applied configuration that
  kubectl keeps in an annotation is neither shown nor changed here. The keyboard is asked not to learn from the lines
  and to show no suggestions, since an annotation can hold a host or a token ([what that asks](../edit/#the-editor)).
- **Delete** asks what happens to the objects it owns: **Background** (the default, as kubectl does) deletes the
  object now and what it owns after it, **Foreground** deletes what it owns first, **Orphan** leaves what it owns
  without an owner. pock8s deletes the object only if it is still the one it read: one recreated under the same name in
  the meantime is not deleted, and one that got finalizers or another owner since is not deleted either.

## The outcome

- **Done** says what changed, for example `web scaled to 5.` or `Job nightly-manual-x7k2q created.` A delete that waits
  for finalizers says so.
- **Failed** names the reason, and nothing was changed.
- **Outcome unknown: check this object before trying again.** The request went out, but its answer did not come back.
  The cluster may have applied it or not, so pock8s offers **Check**, which shows the object as the cluster has it now,
  and never sends it again by itself ([Outcome unknown](../write-safety/#outcome-unknown)). After **Run now** it names
  the Job that may have been created, and **Check** opens that Job.

A success with **Undo** stays at least eight seconds, longer if your phone's accessibility settings ask for more time.
A failure and an unknown outcome stay until you dismiss them. Once a request has gone out, starting another action does
not stop it, and its outcome shows when the one on screen is dismissed.

Every write you confirmed and every dry run is recorded in the [action log](../write-safety/#the-action-log), with how it ended.

## Actions of a pack

A kind with a built-in descriptor, such as Flux's Kustomization, can bring actions of its own, for example **Suspend**
or **Resume**. They are listed in the object's detail under **From the Flux pack**, below the standard actions. pock8s
lists an action only when the object is in the state it is for (a suspended Kustomization offers **Resume**, not
**Suspend**). One the cluster does not let you make, or whose permission it could not check, is greyed out: tap it to
read why, with the verb, resource and namespace its call needs and **Copy check** for your admin. It never runs from
there; one that could not be checked is not tried on the chance. Actions of a descriptor you imported are never listed: they never run
([descriptors](../descriptors/)). Pack actions are not in a row's menu yet; that comes after 1.0.

The Cilium pack has no actions: its kinds are for reading only.

A cert-manager Certificate offers **Renew**, as `cmctl renew` does it: pock8s sets the certificate's Issuing condition,
and cert-manager issues it again with a new certificate request. After a failed issuance cert-manager waits, up to 32
hours, before it tries again; **Renew** then makes it try at once. While a certificate is being issued, **Renew** is
not offered.

A CloudNativePG cluster offers **Backup now**, as `kubectl cnpg backup` does it: pock8s creates one Backup named after
the cluster and the time in UTC, for example `db-20261222223000`, by the backup method the cluster is set up for (its
object store, the Barman Cloud plugin or volume snapshots; a cluster set up for two methods offers one button for each).
Which instance it is taken from is left to the cluster's backup settings. **Restart** restarts the cluster's instances,
**Hibernate** stops its pods and keeps its volumes, and **End hibernation** starts them again; while it hibernates,
nothing else is offered. A switchover to another instance is not an action: it needs you to choose the instance, and
pock8s offers only actions that are one call.

An Argo CD application offers **Refresh** and **Hard refresh**, which set the annotation Argo CD's own refresh sets:
Argo CD compares the application with git again (a hard refresh also renders the manifests anew) and removes the
annotation. **Sync** asks Argo CD to sync the application to its target revision, as `argocd app sync` without options
does: pock8s sets the application's operation, started by `pock8s`, and Argo CD runs it with the application's own sync
options. While an operation is set, **Sync** is not offered, and a **Sync** sent after the application changed is
refused: when Argo CD starts a sync of its own while you confirm, or just updates the application's status, pock8s
says the object changed, and you tap **Sync** again. A rollback to an earlier revision is not an action: it
needs you to choose the revision.

Every pack action is one call to the cluster. An action that would need two calls or a choice from you is not offered:
besides the switchover, Flux's reconcile together with its source and Argo CD's rollback to a history entry. For a
Helm release pock8s gives you the `helm rollback` command to copy and sends no rollback itself ([Helm releases](../helm/)).

{{< screenshot src="feature-detail/detail-pack-action-denied/compact-light.png" alt="The detail of a widget: under From the Flux pack, Suspend and Reconcile greyed out and Resume enabled; below, the hint Suspend from the Flux pack is not allowed, No permission: needs patch on widgets.example.com in namespace shop, with Copy check and Close" caption="A pack action you may not run, after a tap" >}}

When you tap one, pock8s reads the object again, builds the call once and shows it in the **Call** block of the
confirmation: the verb, the kind with its group, the object, the namespace or **cluster-wide**, a subresource, the
content type and the body exactly as it will be sent, including the object's uid, so the call reaches only this object
and not one created again under its name. The server then tries the call as a dry run. The button stays disabled until
the server accepted it; a refused dry run says why, and nothing is sent. Flux's **Reconcile**, **Suspend** and **Resume**
confirm with the button on the sheet, which you hold for a second on a production cluster or one behind a write window,
like a patch of a common kind. pock8s checks the call byte for byte against the one that was reviewed for each of them;
a call that differs in anything asks you to type the object's name. Other packs' actions ask as their call does: a patch
of a custom kind asks for the typed name, and so does **Renew** of the cert-manager pack, which changes a certificate's
status, and so do **Restart** and the hibernation of the CloudNativePG pack, which change the cluster, and the
refreshes and **Sync** of the Argo CD pack, which change the application. **Backup now**
creates one Backup in the cluster's namespace and confirms on the dry run's diff, as other creates of one ordinary
object do.

If the app locked, went to the background or more than 10 minutes passed since the dry run, pock8s sends nothing and
says that the dry run is no longer valid, with **Dry run again**. An action that is not offered for this object says
why, for example that its call would act on another object, and nothing is sent.

{{< screenshot src="ui-kit/pack-action-flux/compact-dark.png" alt="The confirmation of Suspend from the Flux pack: the cluster, then the Call block with PATCH, Kustomization.kustomize.toolkit.fluxcd.io, the object web, the namespace shop, application/merge-patch+json and the body with the uid, the dry run accepted, and the Suspend button" caption="Suspend from the Flux pack" >}}

The action log records a pack's action with its origin: the pack, the descriptor, the action and the SHA-256 of the
pack's text, for example `flux pack: flux-kustomization/suspend sha256:3f…`. pock8s has no screen that lists the log's
entries yet; the origin is the last column of the exported CSV. An action whose body is too long to show whole in the
confirmation is never offered for sending.

## Not in this release

Drain and actions on several objects at once come later ([roadmap](../roadmap/)). The command palette
recognises `scale`, `restart` and `delete` but does not run them yet; start them from a row or the detail.
