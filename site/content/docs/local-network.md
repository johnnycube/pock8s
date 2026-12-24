---
title: Android 17 local network access
description: Why Android 17 asks for local network access before pock8s reaches a cluster on your LAN, which addresses count as local, and how to allow it.
linkTitle: Local network (Android 17)
weight: 12
---

Android 17 asks apps for **local network access** before they may reach addresses on your LAN. Homelab clusters
usually live there. Nothing changes on Android 16 and older, and pock8s asks nothing there.

## What counts as local

A cluster is on the local network when its address is:

- a private address: `10.x`, `172.16.x` to `172.31.x`, `192.168.x`,
- a link-local address (`169.254.x`, `fe80::`), a CGNAT address (`100.64.x` to `100.127.x`), or an IPv6 unique
  local address (`fc00::/7`),
- a `.local` name, or a name that resolves to one of the addresses above.

An OIDC identity provider at such an address needs the access as well, for the login and for renewing it while you use
the cluster.

Loopback is never local network, so the OIDC login redirect to `localhost` keeps working. An address that a VPN
carries through a subnet route, for example a WireGuard or Tailscale route, is not gated either.

## What you see

Without the permission, Android does not refuse the connection; it lets it time out, which would look like a dead
cluster. pock8s checks first, sends no request, and explains instead:

> pock8s needs local network access to reach clusters on your LAN.

with a **Grant access** button. The system dialog appears only after you tap it. Android shows the permission under
**Nearby devices**, with wording about finding and connecting to nearby devices; that is the same permission.

- After a denial, the text says so and the button asks again.
- After a second denial Android no longer asks. The button then reads **Open settings** and opens the app's settings
  page, where you allow it under Nearby devices. pock8s checks again when you come back.

Once access is granted, the screens reconnect by themselves.

The lists, the detail, the logs, the server trust screen and the login screen show the button. Home and the context
pickers show the text only.
