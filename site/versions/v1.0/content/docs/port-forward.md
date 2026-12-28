---
title: Port-forward
description: "Forward a port on the phone to a port of a pod or service with pock8s: the permissions, the confirmation, and what keeps it running."
weight: 7
---

pock8s forwards a port on the phone to a port of a pod, so a browser or another app on the phone can reach a service
in the cluster that is not exposed. A forward lets every app on the phone reach the pod with your credentials, so
pock8s treats it as a write: it passes the same checks as every other change.

## Start a forward

- With **Port-forward** on the detail of a pod.
- With **Port-forward** on the detail of a service. pock8s picks one pod the service selects, as `kubectl
  port-forward svc/…` does: among the ready pods the oldest. The forward stays with that pod; when the pod goes away,
  the forward fails, and you start it again from the service. A service that selects no ready pod has nothing to forward to, and pock8s says so.

The start screen lists the pod's ports, with their names and containers: for a pod, the ports its containers declare;
for a service, the pod's port that each port of the service leads to, under the name of the pod it picked. A service's
own port number is not shown where it differs: port 80 that leads to the pod's port 8080 is listed as 8080. Pick one,
or **Another port** to type a port the pod does not declare. Port-forward carries TCP only, so UDP and SCTP ports are
shown but cannot be picked.

**Local port** is the port on the phone, 1024 to 65535; leave it empty and pock8s picks a free one. When the port is
taken, pock8s says so and you pick another. A forward listens on `127.0.0.1` only, the phone's own address: apps on
the phone reach it, other devices on your network do not.

A forward needs the permissions `get pods/portforward` and `create pods/portforward` on that pod (every cluster asks
for the first, Kubernetes 1.35 and newer for the second as well). When pock8s knows that you lack one, **Port-forward**
on a pod's detail and **Start forward** are shown disabled with that permission, and **Copy check** copies a line for
your cluster admin (see [Asking for a permission](../browse/#asking-for-a-permission)).

{{< screenshot src="feature-portforward/portforward-choose/compact-dark.png" alt="Port-forward to the pod api-7d9f8c6b5-x2kqp in namespace shop: the ports 8080 http and 9090 metrics, 53 dns shown as UDP only, Another port, and the local port field" caption="Choosing the port" >}}

## What a forward asks of you

How much a forward asks depends on the cluster ([Write window](../write-safety/)):

- On a production cluster a forward always needs an open write window, and pock8s asks you to type the pod's port
  before it starts. The setting **Exec and port-forward count as writes** does not change this on production.
- On any other cluster behind a write window, which today is every cluster (no setting changes that yet), it is the
  same: an open window, and you type the pod's port.
- On a Lab, Development or Staging cluster where exec and port-forward do not count as writes (in the cluster's
  settings), the forward starts when you tap **Start forward**.

Every forward you start is recorded in the [action log](../write-safety/#the-action-log): when, on which cluster,
which pod and port, and whether it started. The traffic through it is never recorded.

{{< screenshot src="feature-portforward/portforward-confirm/compact-dark.png" alt="Forward port 8080 of the pod on the production cluster PRD, with a field to type the port" caption="A forward on a production cluster" >}}

## While it runs

When the forward runs, the start screen shows its address: `127.0.0.1` and the local port, after `http://`, or
`https://` for a port named `https` or a usual TLS port such as 443 or 8443. **Copy address** copies it, **Open**
opens it in the browser, and **Stop** ends the forward. If no app on the phone can open the address, pock8s says so and
you can copy it instead.

In the [demo cluster](../demo/) the page comes from pock8s itself: a fixed page that says so.

**Activity**, at the bottom of the screen while a forward runs (in the rail on a tablet), lists every forward on every
cluster, newest first: the cluster's code and colour, the namespace and pod, the service it came through, the ports,
the state and how many connections are open, how long it has run and how long it may still run, and the last failed
connection, for example when nothing listens on that port in the pod. Stopped and failed forwards stay in the list
with the reason until you dismiss them.

{{< screenshot src="feature-portforward/activity-forwards/compact-dark.png" alt="Activity with four forwards: an active one on LAB with one open connection, one connecting on PRD, one stopped when the app locked, and one that failed because the pod is not running" caption="Every forward in Activity" >}}

## In the background

A forward keeps running when you switch to another app, so that app can use it. Android shows a notification as long
as any forward runs: both ports first, then the cluster, the namespace and pod, how long it has run, and **Stop**
(**Stop all** when several run). Tapping the notification opens pock8s, behind the app lock as always.

pock8s asks for permission to show notifications after your first forward starts, and shows the notification as soon as
you allow it. Without it Android would hide the
notification, and nothing would show that a pod is reachable from the phone, so pock8s then stops every forward when
it leaves the screen, and Activity says so with **Allow notifications**, or **Open settings** once Android no longer
asks. The same happens when you turn notifications off for pock8s or its Port-forwards channel, or swipe the
notification away, while pock8s is in the background. On the lock screen the notification shows only how many forwards
run, not where they go.

## When a forward ends

A forward ends:

- when you tap **Stop** in pock8s or in the notification;
- when pock8s locks, on every cluster, or when it has been in the background as long as your lock timeout, even if
  the phone was asleep meanwhile; so also when the screen turns off. While a browser login is pending, the lock timeout
  waits until the login ends, for at most the [login's own time](../sign-in/#how-long-a-login-has), for the forward as
  for the lock itself;
- after 30 minutes, the longest a forward runs;
- when you remove its cluster, or the connection to the cluster closes, for example after a new login;
- when you work in another cluster and have not opened a screen of the forward's cluster for five minutes, or when you
  open more than three clusters;
- when the pod goes away or stops running, or the cluster refuses the forward;
- when a connection is not the request you confirmed, for example another port. That is a fault of pock8s, never of
  the cluster: Activity says **A connection of this forward was not opened: it was not the request you confirmed.
  Nothing of it was sent, and the forward ended.**

A write window only lets a forward start. Once it runs, it keeps running when the window closes or runs out, also
when the window closes because you switched to another app, so a forward on a production cluster works from your
browser until pock8s locks.

One connection of a forward is closed, and the forward goes on, when the program on your phone leaves more than 1 MB
of its data unread.

At most five forwards run at the same time. pock8s never restarts a forward by itself; only your tap starts one.
