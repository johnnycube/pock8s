<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## Fixed

- **A lock keeps a login that renewed itself meanwhile.** When pock8s locked while it renewed an OIDC login, the
  vault closed under the renewal, and with an identity provider that issues a new refresh token on every renewal you
  had to log in again after the unlock. Now no renewal starts once the lock began. A lock with the screen on, after
  the background time or immediately, waits up to 3 seconds for a renewal already sent, so the new token is stored;
  the lock screen is there at once, the wait is behind it, and an unlock you ask for meanwhile prompts when it is
  over. A lock when the screen turns off or the phone locks does not wait, because the phone may go to sleep at once.
  A renewal that answers later is kept in memory and stored after the unlock; you log in again only if Android
  closed pock8s in the meantime.
