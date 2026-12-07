<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## Fixed

- **The first OIDC login works on a phone.** The first login of a cluster failed with "Login rejected. The server
  cannot be reached" (or "did not answer in time" for a provider addressed by IP), although the identity provider
  had accepted it, while a second attempt worked. Android blocks the network of an app in the background a few seconds after the browser covers it,
  so pock8s could not complete a login that took longer than that in the browser; the second attempt was fast because
  the provider remembered the session. pock8s now completes the login when you return to it after the browser says
  "Login received", within the login's 5 minutes, and a login interrupted by the screen lock completes after the
  unlock. If the browser keeps loading after you sign in (Android pauses pock8s after about a minute in the
  background), returning to pock8s completes the login too. A failed login says where it stopped and what to do.
