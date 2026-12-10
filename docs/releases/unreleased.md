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

## Under the hood

- Only the confirmation sheet can make a confirmation, and the compiler now proves it: code outside the design
  system's sheet that tried to make a held, typed or accepted confirmation, to skip the hold or the typing, no longer
  compiles, and a build check compiles such attempts in a feature and requires the compiler to refuse each one.
- The architecture checks now refuse a suppressed compiler warning whose name is not written in capitals, which the
  compiler matched anyway without the error the build expected, and platform-specific type aliases outside the core,
  which could have stood in for a confirmation. A build check's forgery that forgets to name its expected error now
  fails instead of passing as a control.
