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
object. These checks only spare you a refusal: the cluster decides.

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

A screen reader confirms a hold with its long press; a keyboard confirms by holding Enter or Space.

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
  kubectl keeps in an annotation is neither shown nor changed here.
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

## Not in this release

Drain and actions on several objects at once come later ([roadmap](../roadmap/)). The command palette
recognises `scale`, `restart` and `delete` but does not run them yet; start them from a row or the detail.
