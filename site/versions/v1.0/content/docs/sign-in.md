---
title: Sign in
description: Sign in to a cluster with a bearer token, a client certificate or OIDC. pock8s works with an existing kubelogin client and its redirect URIs.
weight: 3
---

pock8s supports three kinds of credentials. All of them live in the [vault](../app-lock/), never in the database.

## Bearer tokens

A token from your kubeconfig or entered by hand, for example a service account token. pock8s sends it as a bearer
token, as `kubectl` does.

## Client certificates

A client certificate and its private key, from the kubeconfig or pasted as PEM. The private key is imported into the
Android Keystore as a non-exportable key, so it cannot be copied off the phone.

The key can be used for 15 minutes after you unlock pock8s or the phone. In a longer session pock8s shows **Confirm it
is you** before it opens a new connection. Tap it and answer the phone's prompt; the cluster then connects again.

## OIDC

pock8s logs in with the authorization code flow and PKCE in a Custom Tab of your browser. The API server receives the
ID token as a bearer token, as `kubectl` does, and pock8s refreshes it before it expires.

### kubelogin `oidc-login`

A kubeconfig user that runs `kubectl oidc-login` (kubelogin) is imported as an OIDC login. pock8s reads the issuer,
client ID, client secret and scopes from it and runs the login itself.

The redirect works as in kubelogin. pock8s listens on the phone's loopback address and uses the redirect URI

```
http://localhost:8000
```

or, when port 8000 is taken by another app,

```
http://localhost:18000
```

A client registration made for kubelogin therefore works unchanged. If you register a new client for pock8s, allow
both redirect URIs. If both ports are in use, the login fails and says so.

### Sign in through the pock8s link

Instead of the loopback address, a cluster can send the login back through the pock8s link:

```
https://pock8s.johanneskueber.com/oidc/callback
```

Android opens this address in pock8s directly, so pock8s comes back to the front by itself when the login in the
browser is done, and no port on the phone is used. It is off for every cluster until you turn it on. Android opens the
link in pock8s only when the app's signing certificate is one that this website names. It names the certificate of the APK
from GitHub and [the three of Google Play](../install/#verify-an-install-from-google-play). Android does not verify the link
for other builds, such as one you built yourself. On such a build you can allow it by hand in Android's settings: **Apps**, pock8s, **Open by default**, **Add link**, and tick `pock8s.johanneskueber.com`.

1. Allow the redirect URI at your identity provider, for the client this cluster logs in with. The loopback
   addresses can stay allowed beside it.
2. In pock8s, open the cluster's **Settings** and turn on **Sign in through the pock8s link** under **Login**. The
   setting holds for this cluster only.
3. Log in. The screen says that the pock8s link opens pock8s again; finish the login in the browser.

In Keycloak, open the realm, then **Clients**, the client of the cluster, **Settings**, and add the address to
**Valid redirect URIs**. Save. Other providers call the field "redirect URIs", "callback URLs" or "sign-in redirect
URIs".

If the browser shows the page **pock8s did not open** after you signed in, tap **Return to pock8s**. That happens when
the browser kept the link instead of handing it to the app, for example when the provider signed you in without asking
anything. The page sends the address nowhere. The browser's request for the page did reach this website's server,
though, and its log keeps the address with the login's code for 30 days. If your identity provider checks PKCE, as
current ones do, that code alone logs nobody in; [Privacy](/privacy/#logins-through-the-pock8s-link) says more. If
tapping does nothing, switch back to pock8s; the login then ends when its [time](#how-long-a-login-has) is up.

If the provider does not allow the address, it shows its own error page in the browser, usually "Invalid parameter:
redirect_uri", and pock8s says when the login's time is up, after 5 minutes unless you set a longer one, that it was not opened
through the link. Allow the address, or turn
the setting off, and log in again.

pock8s takes a login from the link only while it waits for one, and only when the link carries that login's state,
once. A link that another app or page opens with anything else does nothing: it neither ends your login nor brings
pock8s to the front over the browser. Every change of the setting is written to pock8s's local security log, with the
old and the new value.

### Entering an OIDC login by hand

Under **Enter by hand**, choose **OIDC** and enter the issuer URL (it must be `https://`), the client ID, a client
secret if your provider needs one, and the scopes.

### Allow the server, then log in

Before the first login is sent to a server, pock8s asks: **Allow this server?** It names the identity provider and the
server that will receive your login. Allow it only if you trust that server with your identity. Clusters that share
one login each ask once, and the login screen says how many other clusters use the login.

Clusters with the same issuer, client ID and scopes always share one login. You log in once for all of them.

If your identity provider is on your LAN, Android 17 needs [local network access](../local-network/) for the login
too: tap **Grant access** on the login screen.

Tap **Log in**. The browser opens at your identity provider. While pock8s waits it shows "Waiting for the browser"
with **Cancel**. Finish the login in the browser until it says "Login received", then return to pock8s: close the
browser tab, or switch back to the app. pock8s completes the login once you are back, because Android does not let an
app in the background reach the network. A login through a session your provider still has can come back within a
moment, before pock8s counts as left; it then completes at once. Return soon after "Login received",
because many identity providers accept the login for only a minute or so.

### How long a login has

The whole login, until you are back in pock8s, has 5 minutes. If you need longer, set **Time to take action** in
Android's accessibility settings: pock8s gives a login four times that, up to 8 minutes with the longest choice, 2
minutes. Choices of a minute or less change nothing. The setting counts for logins you start after the change.

### When Android pauses pock8s

If the login in the browser took longer than about a minute, Android has paused pock8s in the meantime. The browser
then keeps loading after you sign in instead of showing "Login received". Return to pock8s anyway: it receives the
login when you are back and completes it.

### When the login fails

The login screen says "Login failed", where the login stopped, and what to do:

| The screen says | What to do |
| --- | --- |
| The client secret of this login is missing | Remove the cluster and import it again. An earlier version of pock8s could lose the secret when an import failed. |
| pock8s could not reach the identity provider, or its configuration is not valid | The browser did not open. Check the network and the issuer URL. |
| Ports 8000 and 18000 are both in use | Close the app that uses them, then log in again. |
| The browser did not hand the login back within 5 minutes (or the longer time your login had) | Log in again and finish the login in the browser. |
| The browser handed back an answer that does not belong to this login | Log in again. Nothing was stored. |
| The identity provider refused the login | Check your account and the client settings at the provider. The provider's error code is shown in brackets. |
| pock8s was not opened again within 5 minutes (or longer) | Log in again, and return to pock8s when the browser says "Login received". |
| pock8s was not opened through the pock8s link within 5 minutes (or longer) | Allow the link at the identity provider, or turn it off in the cluster's settings, then log in again. See [Sign in through the pock8s link](#sign-in-through-the-pock8s-link). |
| pock8s could not reach the identity provider to complete it | Check the network, then log in again. |
| The identity provider refused to complete the login | Log in again. Usually pock8s was opened again too late: many providers accept the login for only a minute or so. |
| The identity provider's answer failed a security check | Log in again. If it keeps failing, check the client settings at the provider. Nothing was stored. |

If you were still logged in, the old session keeps working and the screen shows it, and under it "The new login
failed:" with the same reason.

## When the login expires

When a cluster needs a new login, for example after the refresh token expired, the login screen opens by itself
from the screen that needed it. After the login you return to that screen and it loads. If you go back without
logging in, the screen offers **Log in** instead of a retry.

Turning the screen off or locking the device also locks pock8s during a login, at the latest when you return to it
(see the [app lock](../app-lock/#when-android-pauses-pock8s)). A login that was in the browser then completes after
you unlock pock8s, if that is within its [time](#how-long-a-login-has); otherwise the login screen says "The app locked before the login
finished. Log in again."

If Android ends pock8s while the browser is open, for example when memory runs low, the login is lost. When you return
to pock8s, the cluster's login screen says "The login was interrupted because Android closed pock8s while the browser
was open. Log in again." If you were still logged in, it shows that session and says under it that a login may not have
finished.

## Not supported yet

- Cloud logins for EKS, GKE and AKS.
- Kubeconfig exec plugins other than kubelogin's `oidc-login`.
- Username and password (basic auth).

Such contexts are imported without a credential and marked as not supported.
