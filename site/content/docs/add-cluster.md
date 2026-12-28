---
title: Add a cluster
description: Add a Kubernetes cluster to pock8s from a kubeconfig file, pasted text, a QR code or by hand, review every context, and pin the server's CA.
weight: 2
---

You add clusters from a kubeconfig or by hand. Open **Add a cluster** from Home, from the cluster picker, or type
`import` in the [command palette](../navigate/#command-palette). No cluster at hand? The same screen offers **Try the
demo cluster**: see [Demo cluster](../demo/).

## Four sources

| Source | What happens |
| --- | --- |
| **Open a kubeconfig file** | You choose the file in the system picker. pock8s reads it once and keeps no copy. Files larger than 512 KB are refused. A file picked while the app is locked is read after you unlock, not before. |
| **Paste a kubeconfig** | The pasted text stays hidden and is never saved. Paste the whole file, including users and clusters. For a long text the field says only how many characters were pasted, with a button that clears it. Of a text over 512 KB nothing is kept, and the field says so. |
| **Scan a QR code** | The camera is asked for when you choose this source and is used only for this scan. See [Scan a QR code](#scan-a-qr-code). |
| **Enter by hand** | One cluster: server URL, CA or fingerprint, and a token, a client certificate or an OIDC login. |

A kubeconfig with several contexts becomes several clusters in one step. Credentials go straight into the
[vault](../app-lock/). In the fields you fill in by hand, here and in a cluster's settings, the keyboard is asked not to
learn from what you type and to show no suggestions: a server's address and a cluster's name are not words for other
apps ([what that asks](../edit/#the-editor)). A token or
a key goes into a password field. A token, a key or a certificate over 64 KB is refused, not cut: the field says so and keeps nothing. If something in the form of **Enter by hand** is missing or wrong, **Add cluster** brings
the first such field into view.

The file picker is another app. While it is open, pock8s may lock, with the lock time **Immediately** as soon as the
picker comes up. pock8s then keeps only which file you picked, and reads it once you have unlocked. If you leave
**Add a cluster** before you unlock, the file is not read at all. If pock8s locks while a file is still being read,
for example from a slow cloud drive, what was read is dropped, and after you unlock the screen says so: open the file
again. While the file is read, the screen says so; a file that has not arrived after 30 seconds is given up, and the
screen says that it did not arrive. pock8s waits for at most two files at once: if two files opened earlier never
arrived, it opens no more until they do, and says so. Paste the text instead, or close pock8s completely: stop a running
port-forward, then swipe pock8s away from the recent apps, and open it again.

{{< screenshot src="feature-clusters/add-choose/compact-dark.png" alt="Add a cluster: the four sources Open a kubeconfig file, Paste a kubeconfig, Scan a QR code and Enter by hand, and below them the card No cluster at hand? with the button Try the demo cluster" caption="The four sources, and the demo cluster" >}}

## Scan a QR code

A QR code of a kubeconfig is its credentials in another form: a token, or a client certificate with its private key.
Anyone who takes a picture of it can use them until they expire or are revoked.

- Put only a kubeconfig with few rights in a QR code, for example of a service account that may only read.
- Show the code in a terminal on your own computer, without writing an image file:
  `qrencode -t ansiutf8 -r pock8s-kubeconfig`. Make the terminal large enough to show the code whole.
- Show it only where nobody else can see it: not during a screen share, a video call or a remote desktop session,
  and not where a camera or another person can see your screen.
- Do not save it as an image, print it, or send it in a chat.
- Scan it with pock8s only. The camera app, Google Lens and other scanners may keep the picture or send it to a
  server.
- Close the code as soon as pock8s has read it. Delete `pock8s-kubeconfig` from your computer if you made it only
  for the phone.
- If someone may have seen the code, revoke the token or the certificate.

A QR code holds about 2.9 KB at most. A kubeconfig with one cluster and a token fits, and so does one with a client
certificate and an EC key; one with an RSA key or several clusters does not: import that one as a file. pock8s reads
one QR code with the kubeconfig as plain text: a kubeconfig split over several codes, or compressed first, is refused
with that reason. Fill the picture with the code, then move slowly closer. After 15 seconds without a result the scanner
says what helps: make the code larger on the screen, or go back and open the file. **Close** or Back ends the scan.

Tap **Scan a QR code**. The first time, Android asks whether pock8s may use the camera. Fill the picture with the code;
pock8s reads it on the phone, without a network, and closes the camera at once. No picture is saved, and the
scanner window shows blank in screenshots and in the preview of the recent apps, like every pock8s window. The
review then begins with **Scanned. Close the QR code now.** Check the server of each context there: it is shown in
full, never shortened, a long one on several lines (a line may end after a dot), and it is where the scanned credentials will
be sent. From there the import is the same as for a file.

If you refuse the camera once, the screen says so; choose **Scan a QR code** again to be asked once more. After the
second refusal Android no longer asks: the screen then offers **Open settings**, where you can allow the camera for
pock8s under its permissions. The other sources work without the camera. Leaving pock8s or turning the screen off
closes the scanner and lets go of the camera at once; a code read in the moment pock8s locks is dropped, so scan it
again after the unlock.

A QR code that holds no kubeconfig, such as a link or a Wi-Fi code, is refused without showing what it holds.

{{< screenshot src="feature-clusters/add-choose-camera-settings/compact-dark.png" alt="Add a cluster with the notice: Android no longer asks for camera access for pock8s. Allow the camera in the app's settings, or use another source. Below it Open settings, beside it Dismiss. The four sources follow, then the card No cluster at hand?, cut off at the edge" caption="After the second refusal" >}}

## Review the import

Before anything is saved and before any network call, a review screen shows every context of the file:

- the server, the credential type and how TLS is checked,
- findings, for example a proxy, a file reference or a credential that cannot be used,
- a name, a code of 2 to 4 letters or digits for the dock, and an environment: Production, Staging, Development or
  Lab. pock8s suggests one from the context name: `prod`, `prd` or `live` as a part of the name is Production,
  `staging`, `stg` or `uat` Staging, `dev` or `test` Development. Any other name is suggested as Production, so a
  cluster is never less protected by accident.

If you already have a cluster of the same name and the file renews it, remove the old one first (Home, **Manage**), or
give the new one another name.

Choose the contexts you want. The screen says what is kept and what is dropped:

- **Added:** each chosen context's server, its CA, its credential (into the vault), and the name and environment
  you choose.
- **Dropped:** file references, exec and cloud plugins, proxies, impersonation, and every context you do not choose.

A context that reads a token or certificate from a file on your computer is left out: pock8s never reads such files.
Exec plugins cannot run on a phone, and cloud logins (EKS, GKE, AKS) are not supported yet; such contexts are added
without a credential. kubelogin's `oidc-login` is the exception: pock8s runs that OIDC login itself, see
[Sign in](../sign-in/).

Clusters with the same OIDC issuer, client ID and scopes use one login. The review says so, with **Uses the same login
as …** and the name of the other context, or **Uses a login pock8s already has**. Tick **Allow this server for that
login now**, or leave it off: pock8s then asks before the login is first sent to this server.

Write the issuer exactly as your provider does, with or without the slash at the end. If pock8s already has the login
with the issuer written another way, it refuses the new cluster and shows the one it has. It also refuses a context
that brings another client secret for the same login. Remove the clusters with the wrong login first.

{{< screenshot src="feature-clusters/add-review/compact-dark.png" alt="Review the kubeconfig: 4 of 6 contexts will be added, with what is added and dropped, and a context card with name, code and environment" caption="The import review" >}}

## Server trust and CA pinning

pock8s pins the certificate authority of every cluster with verified TLS. After the import, **Check the server**
contacts the server without credentials and shows:

- the CA fingerprint, the SHA-256 of its public key,
- the server version, if the server shows it to anonymous requests,
- the name the certificate is checked for, if the kubeconfig sets `tls-server-name`. The import review shows it too.

Compare the fingerprint with the one from your cluster admin or your own records. Tap **Pin this CA** only if they
match. If you enter a fingerprint by hand when you add the cluster, the CA is pinned at once, in the same step that
stores the cluster: if that fails, neither the cluster nor its pin is kept.

pock8s never pins a CA by itself. If you open a cluster you have not pinned yet, it sends nothing and shows
**First connection** with the fingerprint instead; after **Pin this CA**, pock8s takes you back to the cluster screen
you came from and the cluster connects. Apply does the same when you paste a manifest: a manifest already in the
editor is checked again by itself, and a paste that was not taken has to be pasted again, since nothing of it was kept. Home and the search say **Not trusted yet** for such a cluster and do not contact it.

From then on, a server that presents another CA is blocked. The app opens the server review and shows the pinned and
the presented fingerprint. If nobody told you about a new CA, someone may be intercepting the connection: keep the
cluster blocked and ask the cluster admin. **Accept the new CA** asks for your fingerprint or screen lock.

A CA that you gave when you added the cluster, in a kubeconfig or pasted into the form, cannot be replaced in the app. If
the cluster got a new one, the server review says that the certificate does not verify: remove the cluster and add it
again with the new CA or kubeconfig. If nobody announced a new CA, ask the cluster admin first.

{{< screenshot src="feature-clusters/trust-first-use/compact-dark.png" alt="Server trust screen with the server, its version and the CA fingerprint, and the Pin this CA button" caption="First connection: compare, then pin" >}}

## TLS choices

- **Verify TLS** is the default. A CA from the kubeconfig replaces the system CAs for that cluster only. CAs that
  you or a device administrator installed on the phone are never trusted.
- **Skip verification** is for a homelab only. You confirm a warning, and the cluster keeps an insecure badge. It
  cannot be combined with an OIDC login.
- **Plain http** is for a homelab cluster too, and only for a cluster without credentials, such as `kubectl proxy`
  or an anonymous read-only endpoint. pock8s never sends credentials over plain http.

Production clusters always verify TLS. Both homelab choices are refused for them. A homelab context whose name
pock8s does not recognise is suggested as Production, so set its environment to Lab or Development first; then the
choice becomes available.

## Cluster settings

In a cluster's settings you can rename it, change its code and environment, choose whether exec and port-forward count
as writes ([Write window](../write-safety/#exec-and-port-forward)), check the server again, open its login, and remove
it. Moving a cluster to a less protected environment asks for your fingerprint or screen lock. A cluster with an OIDC
login can also [sign in through the pock8s link](../sign-in/#sign-in-through-the-pock8s-link) instead of the loopback
address. **Confirming a write** says whether a write that asks you to hold its button asks for the
[typed name](../write-safety/#hold-or-type) instead. **Prometheus charts** says where the [Prometheus charts](../prometheus/) of the cluster come from, and turns them
off. To keep a read-only and an admin identity for one cluster, add it twice: see [Read-only and admin registrations](../registrations/).

The [demo cluster](../demo/) keeps its name and code, and has no server, login or charts to set.

Removing a cluster closes its [write window](../write-safety/) and deletes its settings and its credentials from this
device. A write that has not been sent yet is refused. The lines about it in the [action
log](../write-safety/#the-action-log) and the security log stay. Nothing changes on the cluster itself.
