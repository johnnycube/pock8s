---
title: Privacy policy
description: "The privacy policy of pock8s and this website: the app collects nothing about you, the website's server keeps a shortened IP address for 30 days."
---

This is the privacy policy of the Android app pock8s and of this website. pock8s is made by Johannes Küber. For
questions about it, use the contact on the [imprint page](https://johanneskueber.com/imprint/).

## The app

pock8s collects nothing about you and sends nothing to the project.

- There is no account, no analytics, no telemetry and no crash upload, and the app itself talks to no server of the
  project. Android, not the app, fetches one file from this website when you install or update pock8s: see [Logins
  through the pock8s link](#logins-through-the-pock8s-link).
- The app connects only to the Kubernetes API servers and the OIDC identity providers that you configure. Connections are
  encrypted with TLS, and the server's certificate is checked. There are two exceptions, both only outside production and
  only when you choose them for a cluster: a cluster can skip the check of the certificate, or be reached over plain
  `http://`, which is not encrypted. pock8s sends no credentials over plain `http://`.
- The [demo cluster](/docs/demo/) is made up and answers inside the app. It has no credential, and nothing leaves your device for it.
  A port-forward on it listens on `127.0.0.1` on your device, where other apps on it can reach it. pock8s answers
  with a fixed page, connects to nothing and keeps nothing of the request.
- An OIDC login opens your browser in a Custom Tab. Your browser handles that page under its own privacy policy.
- **Privacy policy** in Settings opens this page. Only when you tap it, pock8s hands the address to your browser.
- Unless you turn [Prometheus charts](/docs/prometheus/) off for a cluster, opening the overview of a node, a pod or a
  workload asks that cluster's API server for Services that are labelled as a Prometheus. When there is exactly one, or you
  entered one, pock8s sends it a test query that names nothing, and then the queries of the charts, all through the API
  server. Those name the node, or the namespace and the pod or workload, that you look at. Before it lists or reads, it asks
  the API server whether your account may list Services in all namespaces, and what it may do in the namespace it reads.
  Off sends none of this.
- Another app can ask pock8s to open a cluster by its server's address ([Open from another
  app](/docs/open-from-another-app/)). pock8s answers nothing, so that app does not learn which clusters you have. The
  request is held in memory only and waits for one minute, or up to two when you set a longer **Time to take action** in
  Android's accessibility settings.

### What stays on your phone

- **Credentials** (tokens, client certificate keys, OIDC tokens, the client secret of an OIDC login) live in the
  encrypted vault on the device. They never leave it, except as the credential your cluster or identity provider
  receives.
- **Settings** live in an encrypted database on the device: your clusters with their server, CA and pin, the issuer,
  client ID and scopes of OIDC logins, the servers you allowed, favourites, recent values, palette history, sort and
  filters, the descriptor files you imported, for each cluster where its Prometheus charts come from (automatic, the Service
  you entered, or off) and which warning about them you hid, and the last answer Home got from each cluster: the time, the Kubernetes version and the counts, no object names. Plain files of the app hold
  the theme, the size of rows and keys, the lock time and whether you once refused a permission (camera, local network,
  notifications).
- **Two logs** are in the same database. The [action log](/docs/write-safety/#the-action-log) says which change you
  sent to which object of which cluster, when, as whom, and what came of it; it keeps the newest 5,000 lines, and a
  write that was sent takes two. It leaves the phone only when you export it as CSV to a place you choose. The
  [security log](/docs/write-safety/#the-security-log) has events such as imports, removals, pinned CAs and shown
  Secrets. pock8s does not show or export it. The lines of both logs stay when you remove a cluster.
- **The demo cluster,** while you have it, is one of your clusters in the same database, with what you chose on it, such as
  the namespace, favourites and sort. Removing it deletes that. What you change on it is held in memory until Android ends
  the app's process. The action log has nothing of it. The security log keeps a line when you show the values of one of its
  Helm releases, when you change one of its settings so that it protects less, and when you remove it.
- **Cluster data** (lists, objects, YAML, events, logs, CPU and memory, Prometheus charts, Helm releases, the output
  of a shell) is held in memory while you look at it and is not written to disk.
- **A Secret's value you show** after a fresh verification is never written to disk or logged. pock8s drops it when the
  reveal ends, at the latest two minutes after the verification and at once when the app goes to the background; the
  copies that Android's text drawing holds in memory are not under its control. The security log on the device records
  that values of a Secret were shown, with its namespace and name only.
- **A Secret's values in a manifest** you paste or open, or paste into the editor, are held sealed in memory, never in
  the editor's text or its undo, on disk or in a log, and only go into what the dry run and the apply send to your
  cluster. pock8s drops them, with any review that held them, when the app locks, when you replace or discard the text
  and when you leave the screen. A value you type into a Secret is not sealed: it stands in the editor and its undo, in
  memory, for about half a second, until the next reading of the text takes it out again. A value you also wrote
  outside its Secret stays there as you wrote it; pock8s points it out. A pasted text stays on Android's clipboard until something replaces it: pock8s offers to clear it once, until
  the clipboard changes or pock8s goes to the background, and never clears it without asking.
- **What a cluster's API looks like** is kept in the same encrypted database, so it is not downloaded every time:
  the list of kinds the cluster serves, and the schemas of the API groups in which you opened a field description.
  This describes kinds and fields, CRDs included, and holds no object and no Secret. It is only a copy: beyond a
  fixed size the app drops what was used least and downloads it again when it is needed, and removing a cluster
  deletes it.
- Android backup and device transfer are off, so none of this goes into a cloud backup.

### Retention and deletion

What pock8s stores is on your phone alone, and you decide how long it stays:

- Removing a cluster deletes its settings and its credentials from the phone. The lines about it in the two logs stay.
- The action log and the security log each keep their newest 5,000 lines and drop older ones.
- **Reset vault**, which pock8s offers when its vault cannot be opened, deletes the stored credentials. Your clusters stay.
- **Reset local data**, which pock8s offers only when its database does not open, starts new logs and keeps the old file
  aside, encrypted, until the next reset.
- Uninstalling pock8s, or clearing its storage in Android's settings, deletes everything.

The project has none of this data, so it has nothing to hand out or delete. What the server of this website keeps, and for
how long, is under [This website](#this-website).

### Permissions

| Permission | Used for |
| --- | --- |
| Internet | Connecting to your clusters and identity providers |
| Local network access (Android 17) | Reaching clusters on your LAN; asked only when you tap **Grant access** |
| Network state | Seeing whether a VPN carries a LAN address |
| Camera | Scanning a kubeconfig QR code; asked only when you choose that source, never when the app starts. Frames are read on the phone and never saved |
| Hide overlay windows | Hiding other apps' overlays while pock8s is in front |
| Biometrics and fingerprint | Unlocking the app and the vault |
| Foreground service | Keeping a [port-forward](/docs/port-forward/) open while you use another app, for 30 minutes at most |
| Notifications | Showing the notification of a running port-forward; asked after you start the first one |

Some tools also list a permission of pock8s's own, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. It gives pock8s no access to
anything; it keeps other apps from sending messages to parts of pock8s that are not meant for them.

The 1.0.0 from Google Play also has the permission `com.android.vending.CHECK_LICENSE`. Google added it to its build, with
code of its own for a licence check. The project switched that off in the Play Console, and the 1.0.1
from Google Play has neither.

## Downloads

The APKs are hosted on GitHub Releases. When you download a release, or when Obtainium checks for updates, GitHub
serves the files under [GitHub's own privacy statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement).

If you install pock8s from Google Play, Google handles the download, the updates and what it learns from them under [its own
privacy policy](https://policies.google.com/privacy). If you let Android share usage and diagnostics data, Google also
records crashes, freezes and similar measurements of apps and shows them to their developers in summary. pock8s adds
nothing to this: the app contains no analytics, no advertising and no crash reporting of its own.

## This website

- The server that delivers this site logs your IP address only in a shortened form: the last two of its four numbers
  are replaced by 0, so 203.0.113.44 is stored as 203.0.0.0. The log keeps it for 30 days. Nothing else about you is
  collected, except in the one case under [Logins through the pock8s link](#logins-through-the-pock8s-link).
- It sets no cookies.
- It has no analytics, no tracking, no comments and no embedded content from other sites.
- Fonts, scripts, images and the search index are served from this site. Nothing is loaded from another server.
- Search runs in your browser. What you type is not sent anywhere.
- Your choice of light or dark theme is kept in your browser's local storage and is never sent to the server.

### Logins through the pock8s link

The [pock8s link](/docs/sign-in/#sign-in-through-the-pock8s-link), `https://pock8s.johanneskueber.com/oidc/callback`,
is an address of this website that Android opens in pock8s. It is off for every cluster until you turn it on. By
default the browser hands an OIDC login back to pock8s on the phone itself, at `http://localhost:8000` or
`http://localhost:18000`, and this website gets nothing of the login.

Android checks that the link belongs to pock8s, whether you use it or not: when you install or update the app, Android
fetches `/.well-known/assetlinks.json` from this website, itself or through Google. That request is logged like any
other request to this site. It says nothing about your clusters or logins.

With the link on, the browser normally hands the address to pock8s and nothing of the login reaches this website.
Sometimes the browser loads the page itself: when pock8s is no longer installed, when Android has not verified the
link for it, or when the browser does not hand such links to apps. Then the request reaches this website's server with
everything your identity provider put into the address: the login's code, its `state` and, with some providers, the
provider's own address and a session ID. The whole address stands in the server's log line, beside the shortened IP
address, and is kept for 30 days like the rest of the log.

What else protects the login:

- If your identity provider checks PKCE, as current ones do, the code alone logs nobody in: the provider also asks for
  a secret that pock8s made up for this one login. That secret is never in the address; pock8s keeps it in memory only
  and sends it only to your identity provider. pock8s refuses a provider that says it cannot do this (method S256),
  but it cannot tell with a provider that says nothing about it.
- pock8s takes an answer only while it waits for a login, for 5 minutes at most (8 when you set
  Android's longest time to take action), only with the `state` of that login,
  and only once. A code is meant to work once and for a short time; your identity provider enforces that, not pock8s.
- The page itself sends nothing anywhere and loads nothing from another server. It says that pock8s did not open. Its
  one script copies the login's answer from the address into the **Return to pock8s** link, in your browser.

If you do not want this, leave the setting off.

### Links

Links to other sites, such as GitHub, take you to sites with their own policies.

## Changes to this policy

This policy is about pock8s {{< version >}} and about this website as it is now. When either changes what it does with
data, this page changes with it. Its earlier texts are in the history of the project's public repository.
