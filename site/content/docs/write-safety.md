---
title: Write window and action log
description: Every cluster in pock8s is read-only until you open a write window of 10 minutes. How to open one, what closes it, and what the action log keeps.
linkTitle: Write window
weight: 9
---

Every cluster you add is read-only in pock8s until you open a write window for it. This page describes the window,
the setting for exec and port-forward, and the action log.

The [standard actions](../actions/), the [terminal](../terminal/) and the [YAML editor](../edit/) change a cluster
and need the window. For more safety than the window, register a cluster twice, once
with a read-only identity: see [Read-only and admin registrations](../registrations/).

## Read-only until you open a window

Every cluster starts behind a write window when you add it, whatever its name and its environment, and no setting
changes that yet. pock8s treats such a cluster as a production cluster: until you say otherwise, it assumes a
mistake there would hurt. Its cluster chip shows a lock next to the code.

To open a write window:

1. Make the cluster the active one and tap the cluster chip.
2. Tap **Open write window on PRD** (with your cluster's code) at the top of the picker; on a tablet it stands under the
   list of clusters.
3. Confirm with your fingerprint or screen lock, as when you unlock pock8s. The prompt names the cluster by its name
   and code, or by its code alone when the name is long, and says the 10 minutes.

If pock8s locks or goes to the background before the window is open, it stays closed; open it again. A lock while the
prompt is showing also closes the prompt.

The window is open for 10 minutes. The cluster chip shows the time left instead of the lock, for example `9:41`.

{{< screenshot src="feature-shell/shell-picker-cluster/compact-dark.png" alt="The cluster picker on a phone: at the top the row Open write window on PRD, Authenticate again, 10 minutes, then Add a cluster and the list of clusters" caption="The cluster picker of a production cluster" >}}

The window closes:

- when its 10 minutes are up,
- when you tap **Close write window on PRD** in the cluster picker,
- when pock8s has been in the background for about a second, even if it comes back right after and even while you log
  in in the browser,
- when pock8s locks,
- when you remove the cluster: a write you confirmed that has not been sent yet is then refused,
- when pock8s is closed or Android ends it. A new start never has a window open.

A window belongs to one cluster. Opening it for one cluster leaves every other one read-only.

## Applying a manifest

[Apply a manifest](../apply/) applies one object at a time, each with its own dry run and confirmation, tiered like an
edit of the same kind: the diff with a button for a Deployment, StatefulSet, DaemonSet, ReplicaSet, Job, CronJob, Pod,
Service or ConfigMap (held for a second on production and behind a window); the name typed below the diff for every
other kind, every cluster-wide kind, Secrets, ServiceAccounts, Roles and RoleBindings. Kinds that control the cluster
(admission webhooks and policies, APIServices, a change of a CRD, ClusterRoles and their bindings) need the typed name
too, and their review says what they control. Taking fields over from other field managers (`force`) is only offered
after the server named those fields in a conflict, as its own dry run, and always asks for the typed name.

## Hold or type

On a production cluster, and behind a write window, many writes ask you to hold their button for a second. In the
[cluster's settings](../add-cluster/#cluster-settings), under **Confirming a write**, you choose what such a write asks for:

- **Hold the button**, the default.
- **Type the name**: you type the object's name, or the number of objects when there are several, and tap the button.

Typing is not the weaker way, so the change asks for no fingerprint and applies at once. A write that asks for the typed
name anyway, such as deleting a namespace, keeps asking for it. If pock8s cannot read the saved choice, it asks for the
name.

## Exec and port-forward

A shell in a container and a port-forward can change a cluster as much as an edit can, so pock8s counts them as
writes: on a cluster behind a write window, which today is every cluster, they need an open window like any other
write. On a production cluster they always need an open window to start, whatever the setting below says. A shell
there also asks you to type the container's name, and it ends when the window closes or runs out
([Terminal](../terminal/#what-a-shell-asks-of-you)). A port-forward on a production cluster asks you to type the pod's
port. The window only lets the forward start: once it runs, it keeps running after the window closes, until pock8s
locks, you stop it or its 30 minutes are up ([Port-forward](../port-forward/#when-a-forward-ends)).

You can change this per cluster in its settings, under Environment: **Exec and port-forward count as writes**.
Turning it off lowers the protection, so pock8s asks for your fingerprint or screen lock first and writes the change
to its local security log. Turning it back on does not ask. The setting does not apply to a production cluster: there
exec and port-forward always count as writes, whatever the switch shows, and pock8s keeps your choice for the day you
change the cluster's environment.

## The action log

pock8s records every confirmed write and every dry run in a log on the phone: the time, the cluster, who the server
says you are, what was done, to which object, and how it ended (succeeded, pending, failed, unknown, cancelled or
refused, with a short reason such as `SERVER_409`). It never records what was sent, a message from the server or a
credential. A confirmation that pock8s turns down at once, for example because the write window had just closed, sends
nothing and gets no entry. If the log cannot be written, pock8s does not send the write. What you do on the [demo
cluster](../demo/) is not recorded: it changes nothing outside the app.

A write that goes out gets two entries with the same attempt: **started**, written before the request leaves, and
then how it ended. A started entry without a second one means pock8s stopped while the request was on its way, for
example because Android ended it: the write may have reached the cluster, so check the object.

Right before a write, a shell or a port-forward goes out, pock8s checks that the connection it is about to use is to
the server you confirmed: the same address, TLS server name and certificate authority. If the cluster's server or trust
changed since you confirmed, nothing is sent, and the log records it as **refused** with `SERVER_CHANGED`. pock8s says
for example **Scale of web was not sent: it would have gone to another server than the one you confirmed. Open the
cluster and confirm again.** For a shell it says "The shell would have gone…", for a port-forward "The forward would
have gone…", and when you edit or apply YAML **The cluster now answers from another server. Nothing was sent. Your
draft is kept; review it again.** The certificate authority is compared certificate by certificate, as the connection
reads the cluster's CA bundle and as pock8s reads it: a bundle whose blocks the two read differently, such as
`X509 CERTIFICATE`, `TRUSTED CERTIFICATE` or PKCS #7 blocks next to the plain `CERTIFICATE` ones, refuses every write
this way. Reads still work.

pock8s also checks, right before a write goes out, that your confirmation still holds. If pock8s locked or went to the
background, the write window closed, or the confirmation ran out while pock8s prepared the write, nothing is sent, and
the log records it as **refused** with `LAPSED`. pock8s says for example **Scale of web was not sent: the app locked or
went to the background, the write window closed, or the cluster answered too slowly.** When you edit or apply YAML it
says **Not sent: the confirmation lapsed before it went out. Nothing was sent. Confirm again.** A shell or a
port-forward that does not start for that reason says that the confirmation ran out before it opened, and the log
records `LAPSED` too. When the first try of a write could not connect and the confirmation ran out before the second
try, pock8s says that the write was not sent again, as that first try had already been handed on, and the log records
`LAPSED_AFTER_ATTEMPT`. Confirm again to send it.

## Outcome unknown

Sometimes a write goes out and its answer never comes back, or comes back in a way that does not say whether it
worked: the connection breaks while pock8s waits, the cluster takes too long to answer, the cluster says it timed out
or answers with a server error such as 500 or 503, the answer cannot be read, or the app locks while the request is
out. The
cluster may have applied the write or not. pock8s does not call that a failure. It says for example
**Delete: outcome unknown. Check this object before trying again.**, offers **Check** to open the object, and has no retry button, because a second delete
or create could do the same thing twice. The log records it as **unknown** with the reason, for example
`READ_TIMEOUT`, `SERVER_TIMEOUT`, `SERVER_ERROR`, `CONNECTION_LOST`, `SESSION_CLOSED`, or `NO_ANSWER` when nothing came
back within three minutes.

A write that never left the phone is a plain failure: no connection, a connect timeout, or a cluster session that
closed before the request was sent. When the cluster could not be reached, pock8s says **Not sent: the cluster could
not be reached. Nothing was changed; confirm again to send.**

Each confirmation sends a write, a shell or a port-forward connection once, never twice. If the first try could not
connect, nothing left the phone, and pock8s does not try again on its own: you confirm again. When the cluster answers
that it is busy (429), nothing was changed: pock8s says so, with the wait the cluster asked for when it gave one, and
you try again later. When the cluster refuses an OIDC sign-in, pock8s renews the sign-in but does not send the write
again: it says **The cluster refused the sign-in, so nothing was changed and nothing was sent twice. The sign-in is
renewed now: confirm again to send.** A shell that the cluster refuses to open as such (for example with 501) says
that nothing started. One answered with a server error such as 502, 503 or 504 says only **The shell did not open**,
since a proxy may have passed it on, and the log records it as **unknown**. A shell that cannot reach the cluster
says **Not opened: the cluster could not be reached. Nothing started; open it again.** A port-forward keeps running
when one of its connections cannot reach the cluster.

Entries are never changed. pock8s keeps the newest 5,000 lines and drops older ones; none of the newest 5,000 can be
deleted. A write that was sent takes two lines: one when it is sent and one with its outcome. The entries of a cluster
stay when you remove the cluster.

The log stays on the phone. To take a copy, open [Settings](../settings/), go to **Action log** and tap **Export as
CSV**. Android asks where to save the file. If pock8s locks meanwhile, it writes the file after you unlock it.

The columns `cluster` and `code` hold the cluster's name and code as they were at the time of the action, also when
you renamed or removed the cluster since. The last column, `cluster_id`, is the id pock8s gave the cluster. It tells
two clusters apart that had the same name, for example one you removed and added again.

Every value stands in quotes. Where a spreadsheet could run a value, or the part of it after a semicolon, a tab or a
line break, as a formula, a `'` stands before it, so the spreadsheet shows it as text. This is checked with
LibreOffice, with comma, semicolon and tab as separator, and not with Excel. If you choose another separator in the
import dialog, such as a space, a colon or a pipe, a value can still be split so that a part starts like a formula.

{{< screenshot src="feature-settings/settings-action-log/expanded-dark.png" alt="Settings on a tablet: Appearance and App lock side by side, below them Action log with Actions recorded: 42, what is recorded, the button Export as CSV and the message The action log is saved" caption="The action log in the settings, on a tablet" >}}

## The security log

pock8s also keeps a security log, for events such as an import, a removed cluster, a pinned CA, a changed setting or a
shown Secret. It stays on the phone, and pock8s does not show or export it.
