---
title: Troubleshooting and FAQ
description: "What the messages of pock8s mean and what to do: a changed server CA, an expired or failed login, missing permissions, and an unlock that fails."
linkTitle: Troubleshooting
weight: 13
---

## "The server's CA changed"

The server presents a different CA than the one pinned for this cluster, so pock8s blocks the cluster. The server
review opens from the screen that hit it and shows both fingerprints.

If you expected a new CA, for example after the cluster's CA was rotated, compare the new fingerprint with your
cluster admin's and tap **Accept the new CA**. It asks for your fingerprint or screen lock. If the cluster came with
its own CA in the kubeconfig, pock8s trusts only that one: remove the cluster and add it again with the new
kubeconfig. If you did not expect it, keep the cluster blocked: someone may be intercepting the connection.

## "The login expired. Sign in again."

The OIDC session ended, for example because the refresh token expired or was revoked. pock8s opens the login by
itself; log in and the screen comes back. If you went back instead, tap **Log in**. See [Sign in](../sign-in/).

## A list says "Unreachable", but the cluster is there

If you sign in with OIDC, your login may have run out while pock8s cannot reach the login provider, for example on a
poor connection. The list keeps its last rows and pock8s tries again by itself. You do not need to log in again unless
pock8s asks for it.

## "The cluster cannot be reached"

pock8s got no connection. Check the phone's Wi-Fi or VPN and that the API server is running.

## "The cluster rejected the credentials"

The token or certificate expired or was replaced. pock8s cannot replace a credential that is still stored. Remove the cluster in its settings and add it again with the
new one.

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
credentials work. Its words say why. The object went out once, also with an OIDC sign-in: a webhook's 401 never renews
your sign-in and nothing is sent again.

## "The cluster refused the sign-in, so nothing was changed and nothing was sent twice"

The cluster itself refused your OIDC sign-in, for example because the token was revoked. pock8s renewed the sign-in
but did not send the write again. Confirm again to send it with the new sign-in.

## "Not sent: the cluster could not be reached"

pock8s could not connect to the cluster, so the write never left the phone and nothing was changed. pock8s does not
try again on its own. Check the network or VPN, then confirm again. A shell says **Not opened: the cluster could not
be reached. Nothing started; open it again.** A port-forward keeps running when one of its connections cannot reach
the cluster; that connection fails and the next one is tried when your app connects again.

## "This kind cannot be watched" and other 405 answers

Some kinds can be listed but not watched for live updates: the metrics of pods and nodes (PodMetrics and NodeMetrics,
from metrics-server) and ComponentStatus. The cluster answers a watch of them with 405 Method Not Allowed. That is no
problem with your connection. pock8s sees it in the cluster's discovery and lists such a kind once, then every 30
seconds while its list is on screen, with the note **This kind cannot be watched; pock8s refreshes it every 30 s**. Tap
**Refresh** to list it again at once. Nothing is listed while the app is in the background or locked.

A kind the cluster does not list at all, such as TokenReview, says **The server does not allow listing TokenReview.**,
and pock8s asks nothing. Any other read the server answers with 405 says **The server does not allow …** with the
request and the kind, and pock8s does not try it again by itself; there is no Retry, since the cluster would give the
same answer. Leave the list and open it again once the cluster changed. If you expected it to work, your cluster admin can
check the kind's verbs with `kubectl api-resources -o wide`.

## "The API server is busy (429)"

The cluster's API server is throttling requests. A write it turned away changed nothing. Wait the time it names (up to
an hour), or a moment when it names none, and try again.

## "The shell did not open"

The cluster, or a proxy in front of it, answered the shell with a server error such as 502, 503 or 504. It may have
passed the request on, so pock8s does not claim that nothing started; it logs the outcome as unknown. pock8s only ever starts a shell,
never a command of yours. Open the shell again.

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

## "pock8s cannot run on this device"

pock8s protects your credentials with a key in the secure hardware of the phone, and this device keeps keys in software
only. A release of pock8s cannot run there. Neither another try nor a reset helps, so pock8s offers neither. Nothing was
deleted. Use another device.

The Android emulator is such a device. Builds from source in debug mode accept it and warn about it on the lock
screen.

## pock8s does not work without a screen lock

The vault key needs a screen lock (PIN, pattern or password). Set one in Android's settings, then open pock8s.

## "The stored credentials can no longer be decrypted"

Android no longer has the vault key, usually because the screen lock was removed. Hold **Reset vault** and [add the
credentials again](../app-lock/#add-a-credential-again); your clusters stay.

## "Android's keystore did not give the vault's key"

Nothing was deleted. Lock the phone and unlock it with PIN, pattern, password or fingerprint, then tap **Unlock**.
Some phones with Android 12 to 14 need this after a face unlock. If it still fails after you did that twice, **Reset
vault** appears below **Unlock**.

## "Confirm it is you"

The key of a client certificate works for 15 minutes after you unlock pock8s or the phone. After that a new connection
needs your confirmation. Tap **Confirm it is you** and answer the prompt; the cluster then connects again. Nothing is
wrong with the cluster. If it asks again right away, lock the phone and unlock it with PIN, pattern, password or
fingerprint.

## "This phone no longer holds this cluster's credential"

The vault was reset or lost the entry. The cluster and its settings are still there. Tap **Add credential** and open,
paste or scan a kubeconfig with the same server address, or enter the token. See [Add a credential
again](../app-lock/#add-a-credential-again).

## "The vault file is damaged"

The file that holds the encrypted credentials cannot be read as a vault, for example after a storage fault or after
going back to an older version of pock8s. What it held is lost. Hold **Reset vault** and [add the credentials
again](../app-lock/#add-a-credential-again); your clusters stay.

## "Too many tries"

Android takes no more fingerprints or faces for a while after too many wrong ones. Wait a minute, or lock the phone and
unlock it with your PIN, pattern or password, then tap **Unlock**. Nothing in pock8s was deleted.

## "The reset did not finish"

Something could not be deleted, for example the vault file after a storage fault. Hold **Reset vault** again; it goes
on where it stopped.

## "pock8s still cannot read its vault file"

The vault file gave no answer three times in a row. Try **Unlock** again first, and free some storage space. If it never
passes, **Reset vault** deletes the file and the stored credentials in it; your clusters stay.

## "Unlock failed. Try again."

Tap **Unlock** again. If it keeps failing, also after restarting the phone, holding **Reset vault** below **Unlock**
starts over with an empty vault; your clusters stay. See [When the vault does not
open](../app-lock/#when-the-vault-does-not-open).

## "The local data did not open"

pock8s could not open its local database after the unlock. Tap **Try again**; if Android's keystore or the storage
gave no answer, nothing was deleted. When the keystore did not give the key, lock the phone and unlock it with PIN,
pattern, password or fingerprint first. When the database is damaged, or it keeps failing, **Reset local data** starts
over with an empty cluster list after it asks. See [When the local data does not
open](../app-lock/#when-the-local-data-does-not-open).

## "pock8s could not save this on the phone"

The local database could not be read or written just then, for example because the phone's storage is full. Nothing
was changed on the cluster. When only a read failed, the message is "pock8s could not read what it keeps on the phone".
The app stays open; free some storage and try again. A step that is not the phone's storage, such as the login, the
question to the server or the logout when you remove a cluster, says which step stopped instead. "You are signed in, but the cluster could not connect again" means the login worked and only the new connection did not: open the cluster again. A first CA pin that failed this way is not kept: the trust screen still shows Pin. A changed CA that you accepted is not kept either: the old one stays, and the trust screen offers the change again. A change to a cluster's safety settings or an accepted CA that failed this way may still be in the security log.

## "Your cluster list is gone"

The key of the local database was lost, usually because the screen lock was removed, so the old cluster list cannot be
read any more. pock8s kept the old file aside and started an empty list. Add your clusters again.

## A cluster from my kubeconfig was left out

The import review says why. Common reasons: the context reads a token or certificate from a file, it uses a proxy,
or it sends credentials over plain http. Contexts with exec plugins or cloud logins are added without a credential.
See [Add a cluster](../add-cluster/#review-the-import).

## "Ports 8000 and 18000 are both in use by another app"

The OIDC login needs one of these ports on the phone for the redirect. Close the app that uses them and log in again.

## Can I change anything on a cluster?

Yes, inside a [write window](../write-safety/): the [standard actions](../actions/) from a row's actions or an
object's detail, [Edit YAML](../edit/), [Apply a manifest](../apply/), a [shell in a container](../terminal/) and a
[port-forward](../port-forward/). The command palette runs no write actions; its `apply` opens the apply screen.

## Can I try pock8s without a cluster?

Yes, with the [demo cluster](../demo/), a made-up cluster inside the app.

## Does pock8s send data anywhere?

The app sends data only to the clusters and identity providers you configure. This website's server keeps a log with a
shortened IP address. See [Privacy](/privacy/).
