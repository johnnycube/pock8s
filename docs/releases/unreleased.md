<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## New

- **Sign in through the pock8s link.** A cluster with an OIDC login can send the login back to
  `https://pock8s.johanneskueber.com/oidc/callback` instead of `http://localhost:8000`. Android then opens pock8s by
  itself when the login in the browser is done, and no port on the phone is used. It is off for every cluster: allow
  the address as a redirect URI at your identity provider (in Keycloak: the client's **Valid redirect URIs**), then
  turn on **Sign in through the pock8s link** in the cluster's settings. Android opens the link in pock8s only for
  the release build, whose signing certificate the website names in `/.well-known/assetlinks.json`. If the browser
  keeps the link and shows "pock8s did not open", tap **Return to pock8s**. pock8s takes a login from the link only
  while it waits for one and only with that login's state; a link opened by another app or page with anything else
  neither ends your login nor brings pock8s to the front over the browser. A change of the setting goes to the local
  security log.

## Fixed

- **The previous log of a container that just crashed says that it is not available yet.** For up to about a minute
  and a half after a crash the node cannot hand out the previous log. pock8s 0.1.4 and earlier showed the node's
  "unable to retrieve container logs for ..." as if the container had written it. The log screen now says "Previous
  log not available yet", why, and asks again by itself every few seconds for 2 minutes while you look at it;
  **Retry** asks again after that. Until the container restarts, **Show the current log** shows what the crashed
  container wrote. If the node cannot hand out the current log, the screen says so and offers **Retry**.
- **Another app on the phone can no longer end a login that waits for the browser.** pock8s 0.1.4 and earlier ended
  the login on a malformed request to its loopback port, such as a parameter sent twice, before it checked the
  login's state, so you had to log in again. Now only an answer with the login's state ends it.

## What pock8s keeps and asks

The cluster table holds one more value per cluster, the redirect it signs in with. Existing clusters keep the
loopback redirect. pock8s has a second component that other apps can start: the activity behind the link, which
takes nothing but the link's address and shows nothing.

Built with kube-kmp at the commit that adds `AppLinkRedirects`, the app link redirect of the OIDC login, and ends a
login only on a callback that carries its state, for the loopback redirect too.
