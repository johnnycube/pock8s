---
title: Security
description: The security model of pock8s and how to report a vulnerability.
toc: true
---

pock8s holds cluster credentials, OIDC tokens and TLS trust decisions on a phone. This page says what pock8s does
to keep a lost or borrowed phone from giving access to a cluster, and where that ends. Every protection below is on from
the first launch; you do not have to turn anything on.

## Credentials

- Credentials live only in the vault: never in the database, never in logs.
- The vault is encrypted with AES-256-GCM. Its key sits in the Android Keystore, in StrongBox when the phone has it,
  and can only be used after you authenticate with strong biometrics or the screen lock.
- The private key of a client certificate is imported as a non-exportable Keystore key that signs only within 15
  minutes of your last authentication.
- Release builds refuse a Keystore that lives in software only.
- The local database is encrypted with SQLCipher. It holds settings, no credentials.
- Android backup and device transfer are off for all app data.

## App lock

pock8s starts locked and locks again after a time in the background that you choose (immediately, 30 seconds, 60
seconds by default, or 5 minutes; a longer time needs your fingerprint or screen lock), when the screen turns off and
when the device locks. On Android 14 and newer Android may pause pock8s in the background; a lock that falls due then
takes effect when you return, before anything is shown if the phone slept or the time passed. Locking ends every cluster session, cancels its running requests, closes the connections pock8s
keeps open between requests and closes the vault. Details: [App lock and vault](/docs/app-lock/).

## Other apps

pock8s has three entry points that other apps can start: its icon, the [sign-in link](/docs/sign-in/), and
[Open from another app](/docs/open-from-another-app/), which asks pock8s to open a cluster by its server's address.
That last one needs no permission, so any app on your phone can use it, and it can do no more than the icon: bring
pock8s to the front behind its lock. After you unlock, it opens one of your own clusters only when it brought the
locked pock8s to the front, and says so; otherwise it asks first. It opens nothing while pock8s is not on the screen and
never adds a cluster. It reads one list of addresses and nothing else, answers nothing, so the
app cannot learn which clusters you have, and no web page can start it.

## Server trust

- TLS is always verified by default. A CA from your kubeconfig is trusted for its own cluster only.
- CAs installed by you or a device administrator are never trusted, so a profile with its own CA cannot intercept
  pock8s's traffic to clusters and identity providers. The login page itself opens in your browser, which has its own
  rules for such CAs.
- For a cluster that verifies TLS, the CA is pinned only after you compare its fingerprint on the server review, or
  when you typed it while adding the cluster. pock8s never pins a CA by itself and sends no credential before. A changed CA blocks the connection until you accept it with your
  fingerprint or screen lock. A cluster that skips TLS verification or uses plain http has nothing to pin.
- Skipping TLS verification and plain http are opt-ins per cluster for a homelab, with a permanent badge. They are
  refused for production clusters, and credentials are never sent over plain http.

## OIDC

- Login uses the authorization code flow with PKCE (S256) in the browser; `state` and the ID token are checked.
- The redirect listener binds the phone's loopback address only, on port 8000 or 18000.
- A cluster can instead [sign in through the pock8s link](/docs/sign-in/#sign-in-through-the-pock8s-link), an Android
  app link that Android opens only in a build whose signing certificate this website names, off until you turn it on.
  pock8s takes a login from it only while it waits for one, and only with that login's `state` and issuer.
- Before a login is sent to a server for the first time, pock8s asks you to allow that server.

## Clusters are read-only until you open a window

Each cluster has an environment: Production, Staging, Development or Lab. A production cluster is marked with a
constant colour band, always verifies TLS, and moving a cluster to a less protected environment asks for your
fingerprint or screen lock. A name pock8s does not recognise is suggested as Production.

Every cluster starts behind a write window and is treated like a production cluster: it stays read-only, marked with a
lock, until you open a window for it with your fingerprint or screen lock. The window lasts 10 minutes, lives
only in memory, and closes when pock8s locks, has been in the background for about a second or the cluster is removed.
Every write, shell and port-forward goes through one gate that checks the window and your confirmation again right
before it sends, and into a local, append-only [action log](/docs/write-safety/#the-action-log) you can export. The
[demo cluster](#the-demo-cluster) passes the same gate, but is not in the log. The command palette runs no
writes. See [Write window and action log](/docs/write-safety/).

## The demo cluster

The [demo cluster](/docs/demo/) is in every build and comes only when you tap **Try the demo cluster**.

- One fixed ID chooses it, never a name or an address, and no imported cluster gets that ID. So a real cluster is never
  answered by the demo, and the demo never reaches a server.
- It has no credential and cannot read the vault. It is behind the same app lock.
- A change on it needs the write window and your confirmation, like any other. It changes only the app's memory and is
  not written to the action log.
- Its only socket is the listener of a port-forward, on `127.0.0.1`. pock8s answers there itself, with a fixed page.

## On the screen

- Every window sets `FLAG_SECURE`: screenshots, screen recording, casting to insecure displays and the preview in
  the recent apps are blocked.
- On Android 12 and newer, overlays of other apps are hidden while pock8s is in front. A tap on the unlock button
  through another app's overlay is rejected.
- A manifest's Secret values are sealed when the text comes in, by Paste, Open file or a paste into the editor, before
  the editor shows it: the editor and its undo, its diff, the review and the action log hold a locked chip, and the
  values go back only into what the dry run and the apply send, each only into the Secret it was sealed in. A paste
  into the editor of a text that may hold a Secret (the word `secret` standing alone, in any case, or a backslash)
  never enters the editor's text or its undo. The lock drops them and every review that held them; they are never
  typed back. A value cannot be typed: a typed character stands in the editor and its undo for about half a second,
  until the next reading of the text takes it out. Only `kind: Secret` is sealed, also in the items of any list; a
  Secret embedded in another kind is not, and a SealedSecret or a ConfigMap stands as written while the text can be
  read. See
  [A Secret in the manifest](/docs/apply/#a-secret-in-the-manifest).
- Secret values are masked in lists, the detail, the YAML viewer, the editor and its diff. A value is shown only on a
  Secret's overview, after a fresh verification with your fingerprint, face or screen lock for that one Secret,
  each value by its own tap, and hidden again at Hide, the lock, the background, leaving the Secret and two minutes
  after the prompt. The same holds on production and lab clusters. pock8s's local security log keeps one line per
  reveal with the Secret's namespace and name, never a key or a value. A value read before the Secret changed is
  hidden as soon as the page shows the change. A shown value is marked as a password and as sensitive data: on Android
  14 and later only accessibility tools such as TalkBack get its text while it is shown, below that every
  accessibility service you allowed does, as it reads the screen; announcements never say it. It is not selectable,
  and **Copy** copies it exactly, as a sensitive copy, up to 256 Ki characters. See [Show a Secret's
  value](/docs/secret-values/).
- Copied YAML and log lines, and text you select and copy yourself, are flagged as sensitive: on Android 13 and newer
  the clipboard preview hides them, and keyboards that honour the flag keep them out of their history. pock8s clears
  them from the clipboard after 60 seconds and on lock if they are still there. Android lets pock8s look at the
  clipboard only while pock8s is in front, and pock8s clears only its own copy, so a clear that falls due while you
  are away happens when you come back to pock8s, also after pock8s was ended. A screen turned off while pock8s's own
  window has the focus, with none of its menus or dialogs and no screen saver over it, clears the copy at once. A
  keyboard's own clipboard history is outside pock8s's reach. Names and commands are copied as plain text. Every copy
  but a Secret's value leaves out terminal control codes, so pasting a log line into a terminal cannot run an escape
  sequence; a Secret's value is copied exactly, and its row says first when it holds such codes. The menu of
  selected text offers no other app (Translate and the like) and no smart selection, so selected text stays in pock8s
  unless you copy it. See
  [The clipboard](/docs/app-lock/#the-clipboard).
- Text from a cluster is shown as text, never as markup. Invisible and direction-changing characters are made
  visible, so a name cannot pretend to be another one.

## No backend

No account, no analytics, no crash upload, no relay server. The app talks only to the clusters and identity
providers you configure. The demo cluster answers inside the app. Release builds strip the app's log calls. See
[Privacy](/privacy/).

## Releases and supply chain

- Releases after 0.4.0 are built from their tag by a workflow on GitHub, and the maintainer signs that very APK on their own
  computer. The signing key is not on GitHub. Every APK on GitHub is signed with the same key; [check its
  fingerprint](/docs/install/#verify-the-apk) before you install.
- The version for Google Play comes from the bundle of the same workflow run. Google builds its APKs from it and signs
  them with keys that Google generated for pock8s; the project's release key is never given to Google. It uses
  three: a classical and a post-quantum one for Android 17 and newer, and one that Android 16 and older see. [The install
  page](/docs/install/#verify-an-install-from-google-play) names the certificates of all three. The key that signs the
  upload to Google is another one, and no installed app carries it. To 1.0.0 Google also added code of its own, for a
  licence check. The setting that does this was switched off before 1.0.1, and Google's build of 1.0.1 has the same
  code as the APK on GitHub.
- Every dependency of the build is checked against pinned SHA-256 sums, and the CI actions are pinned by commit.
- The app exports three components: its launcher activity; the activity behind the pock8s link, which takes only the
  address `https://pock8s.johanneskueber.com/oidc/callback` and shows nothing; and the entry through which [another
  app opens a cluster](/docs/open-from-another-app/), which reads one list of addresses, takes no links and answers
  nothing. One more, a receiver from an Android library that installs compilation profiles, is open only to the system
  and its developer tools (it is guarded by the `DUMP` permission). The release build fails if any other component is
  exported or takes links.

## Report a vulnerability

Please report vulnerabilities privately, through the contact on the [imprint
page](https://johanneskueber.com/imprint/). Say in the first message that it is a security report and keep the details
to the reply.
{{% source-public %}}
You can also use GitHub's private vulnerability reporting: open the repository's **Security** tab and choose **Report
a vulnerability**
([github.com/johnnycube/pock8s/security/advisories/new](https://github.com/johnnycube/pock8s/security/advisories/new)).
The full policy is in [SECURITY.md](https://github.com/johnnycube/pock8s/blob/main/SECURITY.md).
{{% /source-public %}}

Do not open a public issue, pull request or discussion for a vulnerability.

A useful report contains:

- the app version or commit, the Android version and the device,
- what an attacker controls, for example a kubeconfig or QR code, an API server response, an OIDC provider,
  another app on the device, or physical access to an unlocked or locked device,
- the impact, and steps or a test that reproduce it.

I answer as soon as I can. Fixes are developed in private and published once a fixed release is available. Reporters
are credited unless they prefer otherwise.

Problems in the Kubernetes client library, kube-kmp, belong to its own security policy{{% source-public %}}
([kube-kmp](https://github.com/johnnycube/kube-kmp)){{% /source-public %}}. If you are unsure where a problem lives, report it to pock8s.

### Supported versions

Only the latest release receives security fixes. There are no long-term support branches. A release can appear on
Google Play later than on GitHub, because Google reviews it first.

### Scope

In scope: everything in the pock8s repository, including the vault and app lock, the import of kubeconfig files and
QR codes, TLS trust and pinning decisions, the OIDC login, the handling of untrusted text from clusters, the release
signing and the build's supply chain.

Out of scope: vulnerabilities in Android, Kubernetes, OIDC providers or third-party dependencies themselves. Report
those upstream, but do tell the project if pock8s uses a dependency in a way that makes it exploitable. Attacks that
need root access to the device or a debuggable build are out of scope too.

## Warranty

pock8s is provided as is, without warranty. It is developed with the best intentions and with security in mind, but
no guarantees are given.
