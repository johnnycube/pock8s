---
title: Open from another app
description: How another Android app, such as poctos, asks pock8s to open a cluster by its API server address, what pock8s asks you, and the intent to send.
weight: 10
---

Another app on your phone can ask pock8s to open one of your clusters by the address of its Kubernetes API server.
poctos, the Talos app of the same developer, does this with **Open in pock8s**; any app can use the same way in. Only
the address crosses: no credential, no kubeconfig, and pock8s never answers the app that asked.

poctos checks who signed pock8s before it asks. From 1.1.2 on it accepts a pock8s from GitHub and one from Google Play, whose
[certificates](../install/#verify-an-install-from-google-play) differ. poctos 1.1.1 accepts the one from Google Play only on
Android 17 and newer, and 1.1.0 accepts only the APK from GitHub.

## What happens

pock8s comes to the front as when you tap its icon, behind its lock. After you unlock it, it looks for your clusters
that use that address:

- **One cluster** opens, as a tap on it on [Home](../home/) does, when the request brought a locked pock8s to the front
  and you unlocked it for the request. A bar at the bottom says that it opened because another app asked, and which
  cluster it is, until you dismiss it. If you leave pock8s without unlocking and come back within the time a
  request waits (see [Limits](#limits)), it asks first. In every other case pock8s asks first (below).
- **Several clusters**, for example a [read-only and an admin registration](../registrations/) of the same server, or
  a cluster whose server has a path after the address: pock8s asks which one to open, with each cluster's environment,
  code, name, server and how it signs in. It never picks one for you.
- **None**: pock8s says that none of your clusters uses the address and shows it. Nothing else happens. pock8s never
  adds a cluster because another app asked; to add one, use **Add cluster** on Home.

{{< screenshot src="feature-shell/shell-open-cluster-opened/compact-dark.png" alt="A list of deployments with a bar above the context dock: Opened because another app asked, PRA prod-eu-1 admin (break glass) for the payments team, and Dismiss" caption="Opened after your unlock: the bar says why" >}}

{{< screenshot src="feature-shell/shell-open-cluster-chooser/compact-dark.png" alt="A sheet titled Choose a cluster over Home: another app asked pock8s to open the cluster at the address of prod-eu-1.example.com, port 6443; two Production clusters use it, PRD prod-eu-1 with a client certificate and PRA prod-eu-1 admin (break glass) with an OIDC login; below them Stay here" caption="Two registrations of one server: you choose" >}}

## When you are working in pock8s

A request does not take you away from what you are doing without asking. pock8s asks first, naming the cluster, when
the request comes while pock8s is unlocked, on the screen or in the background before its lock time ran out, or while
pock8s is on the screen behind its lock. A request that comes after pock8s's lock time in the background ran out brings
pock8s back to its lock, and the one matching cluster opens after your unlock, as above. It also asks whenever a screen with your input is open: an edit, a manifest you apply, a shell, a
port-forward, a cluster's settings, its sign-in or server trust, or adding a cluster. Opening a cluster closes them, and
what you typed and did not save is lost. **Open** opens the cluster; **Stay here**, Back, Esc or a tap outside leaves
everything as it was. The buttons take a tap only after the question has been on the screen for half a second, so a
newer request that replaces it cannot catch a tap meant for the old one.

Nothing opens while pock8s is not on the screen, for example while the QR scanner or a sign-in page is open over it:
the request waits until you are back in pock8s, within the time under [Limits](#limits).

{{< screenshot src="feature-shell/shell-open-cluster-question/compact-dark.png" alt="A sheet titled Open this cluster? over a screen of deployments: another app asked pock8s to open this cluster; Staging STG staging, its server staging.example.com on port 6443, Token; opening a cluster closes what you have open here, such as an edit, a manifest, a shell, a port-forward, a sign-in or adding a cluster, and what you typed and did not save is lost; Stay here and Open" caption="Asked first while you work in pock8s" >}}

## Limits

- A request waits for your unlock for one minute, or up to two when you set a longer **Time to take action** in
  Android's accessibility settings. A newer request replaces it. When pock8s locks after the request
  came, for example because the screen turned off, the request is dropped; a lock that was already due when the
  request brought pock8s back, because pock8s had been in the background longer than your lock time, waits for your
  unlock instead. A lock also closes the question, the choice or the notice.
- The address must be `https://` followed by a host name or an IP address and an optional port, with at most one `/`
  after it, at most 255 characters. Anything else, such as `http://`, a user name, a path or characters outside ASCII,
  is not read, and pock8s only comes to the front. So is an address of the phone itself (`localhost`, `127.0.0.1`,
  `::1`) and no address (`0.0.0.0`, `::`). A missing port means 443, as kubectl reads it, and pock8s shows such an
  address without the port.
- Clusters that use plain `http://` never match, and neither does the [demo cluster](../demo/).
- pock8s keeps the request in memory only. If Android ends pock8s before you unlock it, the request is gone.

## For app developers

Start an activity of the package `io.github.johnnycube.pock8s` with the action
`io.github.johnnycube.pock8s.action.OPEN_CLUSTER` and a string array extra `io.github.johnnycube.pock8s.extra.SERVERS`
of at most eight addresses, each `https://` followed by a host and an optional port, at most 255 characters. pock8s reads nothing else of the intent
and sets no result. It cannot be started from a web page. If your app checks who signed pock8s first, accept the
certificate of the APK from GitHub and the three of Google Play; the [install page](../install/#verify-the-apk) has all
four.
