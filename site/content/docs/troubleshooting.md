---
title: Troubleshooting and FAQ
linkTitle: Troubleshooting
weight: 13
---

## "The server's CA changed"

The server presents a different CA than the one pinned for this cluster, so pock8s blocks the cluster. The server
review opens from the screen that hit it and shows both fingerprints.

If you expected a new CA, for example after the cluster's CA was rotated, compare the new fingerprint with your
cluster admin's and tap **Accept the new CA**. It asks for your fingerprint or device PIN. If you did not expect it,
keep the cluster blocked: someone may be intercepting the connection.

## "The login expired. Sign in again."

The OIDC session ended, for example because the refresh token expired or was revoked. pock8s opens the login by
itself; log in and the screen comes back. If you went back instead, tap **Log in**. See [Sign in](../sign-in/).

## "Login failed"

The OIDC login stopped. The rest of the line says where and what to do, see
[When the login fails](../sign-in/#when-the-login-fails). The most common one: the browser says "Login received", but
pock8s completes the login only once you return to it. Close the browser tab or switch back to pock8s within 5
minutes, sooner if your provider accepts a login for only a minute. If the browser keeps loading after you signed in,
return to pock8s as well; see [Sign in](../sign-in/#allow-the-server-then-log-in).

## "pock8s needs local network access to reach clusters on your LAN"

You are on Android 17 and the cluster is on your local network. Tap **Grant access**, or **Open settings** if you
denied it twice. See [Local network access](../local-network/).

## "No permission to list pods"

Your credentials do not allow this. The screen names the missing permission; that line is what to ask your cluster
admin for. **Copy check for admin** copies a line for the admin that checks your access, see
[Asking for a permission](../browse/#asking-for-a-permission). Kinds you cannot list are counted in the last row of
the kind picker.

## "No permission to read these logs"

Reading logs needs `get pods/log` in the namespace.

## An apply says "No permission: create …", "escalate …" or "bind …"

The server checked a permission other than the one the screen's verb suggests. A server-side apply of an object that
does not exist yet needs `create` on its kind, beside `patch`. A Role or ClusterRole that grants rights you do not hold
needs `escalate` on it; a RoleBinding or ClusterRoleBinding to a role whose rights you do not all hold needs `bind` on
that role. Ask your cluster admin for that line, or apply a role within your own rights.

## "The cluster's admission control refused it (401)"

An admission webhook refused the object and answered with 401. That is its refusal, not your sign-in: your
credentials work. Its words say why. With an OIDC sign-in, the client library renews the sign-in on any 401 and may
send the object once more before pock8s sees the answer; the webhook refuses it again.

## "Previous log not available yet"

You asked for the previous log of a container that crashed moments ago. Right after a crash, for about as long as
the container's restart back-off, at most about a minute and a half, the node cannot hand out that log. pock8s asks
again by itself for 2 minutes while the log screen is open; after that, tap **Retry** or return to the screen later.
Until the container restarts, **Show the current log** shows what the crashed container wrote. A container that
keeps crashing opens this window after every crash, so the previous log is readable between them. See
[When there is nothing to show](../logs/#when-there-is-nothing-to-show).

## A permission was granted, but the app still shows it as missing

pock8s believes a denial for one minute and then asks the cluster again. To ask at once, tap **Refresh** in
[My access](../browse/#my-access). A kind with a lock also asks when you open it.

## The app stops at "Unlock failed" on the emulator

Release builds refuse a Keystore that lives in software instead of secure hardware, and the Android emulator only
has such a Keystore. Use a real device. Builds from source in debug mode accept the emulator and warn about it on
the lock screen.

## pock8s does not work without a screen lock

The vault key needs a screen lock (PIN, pattern or password). Set one in Android's settings, then open pock8s.

## "The stored credentials can no longer be decrypted"

Android no longer has the vault key, usually because the screen lock was removed. Tap **Reset vault** and add the
credentials again; your clusters stay.

## A cluster from my kubeconfig was left out

The import review says why. Common reasons: the context reads a token or certificate from a file, it uses a proxy,
or it sends credentials over plain http. Contexts with exec plugins or cloud logins are added without a credential.
See [Add a cluster](../add-cluster/#review-the-import).

## "Ports 8000 and 18000 are both in use by another app"

The OIDC login needs one of these ports on the phone for the redirect. Close the app that uses them and log in again.

## Can I change anything on a cluster?

Yes, inside a [write window](../write-safety/): the [standard actions](../actions/) from a row's actions or an
object's detail, [Edit YAML](../edit/), [Apply a manifest](../apply/), and a [shell in a container](../terminal/). The
command palette does not run write actions yet; its `apply` opens the apply screen.

## Does pock8s send data anywhere?

Only to the clusters and identity providers you configure. See [Privacy](/privacy/).
