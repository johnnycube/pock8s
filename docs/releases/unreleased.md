<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## Changed

- **A typed label selector is the list's label filter, the same as a tapped label.** `-l app=web` in a list's filter
  field, `pods -l app=web` or `/-l app=web` in the palette now show as a chip you can tap to remove, and the first
  Back removes it. It belongs to the list, not to the kind: it stays while you go deeper and come back, and survives
  a rotation or the app being closed in the background, but a list of the same kind opened later starts without it.
  Before, the selector was kept per kind.
- **Typed selectors are checked before they are sent.** The whole `kubectl -l` grammar works (`env in (prod,staging)`,
  `!canary`, `replicas>2`, free text beside `-l`); a selector the server would refuse is not sent, and the field or
  the palette says why.
- **The palette's `/text` filters the list on screen where it is.** The list keeps the filter it was opened with
  from a workload and its place in the back stack, and the text shows in the list's filter field.

## Fixed

- **The first OIDC login works on a phone.** The first login of a cluster failed with "Login rejected. The server
  cannot be reached" (or "did not answer in time" for a provider addressed by IP), although the identity provider
  had accepted it, while a second attempt worked. Android blocks the network of an app in the background a few seconds after the browser covers it,
  so pock8s could not complete a login that took longer than that in the browser; the second attempt was fast because
  the provider remembered the session. pock8s now completes the login when you return to it after the browser says
  "Login received", within the login's 5 minutes, and a login interrupted by the screen lock completes after the
  unlock. If the browser keeps loading after you sign in (Android pauses pock8s after about a minute in the
  background), returning to pock8s completes the login too. A failed login says where it stopped and what to do.
