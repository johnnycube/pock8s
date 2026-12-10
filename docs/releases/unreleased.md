<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## Changed

- **An empty list says why it is empty and what helps.** A kind with no objects, a list filtered to nothing, a
  namespace without events or without warnings, and a log without lines, an empty log, a workload without pods, every
  source hidden or a filter that matches no line each show an icon, a short title and one sentence, with the button
  that helps where there is one: **Clear filters**, **Show all events**, **Clear the filter** or **Sources**. A screen
  reader reads the title and the sentence together. A list you may not read still says so with the missing
  permission.
- **On a tablet the space beside a list says what opens there** until you tap a row's info icon, or that there is
  nothing to open beside a list with no row or one that could not be read.

## Fixed

- **A lock keeps a login that renewed itself meanwhile.** When pock8s locked while it renewed an OIDC login, the
  vault closed under the renewal, and with an identity provider that issues a new refresh token on every renewal you
  had to log in again after the unlock. Now no renewal starts once the lock began. A lock with the screen on, after
  the background time or immediately, waits up to 3 seconds for a renewal already sent, so the new token is stored;
  the lock screen is there at once, the wait is behind it, and an unlock you ask for meanwhile prompts when it is
  over. A lock when the screen turns off or the phone locks does not wait, because the phone may go to sleep at once.
  A renewal that answers later is kept in memory and stored after the unlock; you log in again only if Android
  closed pock8s in the meantime.
- **pock8s locks before it shows anything when the phone slept while you were away.** On Android 14 and newer,
  Android pauses an app a short while after you leave it, and a paused app learns that the screen turned off only
  when you return. If you unlocked the phone and opened pock8s again within the lock time, it could show the screen you
  left for a fraction of a second before it locked. Now pock8s locks before it shows anything if the phone went to
  sleep in the meantime. If the phone stayed awake while the screen was off, because it was off only briefly or
  because another app kept it awake (music playing, for example), the lock still comes that fraction of a second late.
  The settings and the guide now say when a lock takes effect while Android has paused pock8s.

## Under the hood

- Only the confirmation sheet can make a confirmation, and the compiler now proves it: code outside the design
  system's sheet that tried to make a held, typed or accepted confirmation, to skip the hold or the typing, no longer
  compiles, and a build check compiles such attempts in a feature and requires the compiler to refuse each one.
- The architecture checks now refuse a suppressed compiler warning whose name is not written in capitals, which the
  compiler matched anyway without the error the build expected, and platform-specific declarations outside the core,
  such as a type alias that could have stood in for a confirmation, whatever annotations or comments stand around
  them. A build check's forgery that forgets to name its expected error now fails instead of passing as a control.
- The build's write-safety checks no longer fail now and then on a busy machine: they read what the build is made of
  before any task runs, instead of while other tasks change it.
