---
title: App lock and vault
weight: 8
---

pock8s keeps every credential in a vault and locks itself whenever you might not be the one holding the phone.

## The vault

- Tokens, client certificate keys and OIDC tokens live only in the vault, never in the database and never in logs.
- The vault is encrypted with AES-256-GCM. Its key sits in the Android Keystore, in StrongBox when the phone has it,
  and can only be used after you authenticate with strong biometrics or the device credential (PIN, pattern or
  password).
- The local database holds settings, not credentials. It is encrypted with SQLCipher.
- Android backup and device transfer are off for all app data.

## When the app locks

pock8s starts locked and asks for your fingerprint, for face unlock where the phone rates it as strong (Android's
class 3), or for the device credential. It locks again:

- after a time in the background that you choose: immediately, 30 seconds, 60 seconds (the default) or 5 minutes,
- at once when the screen turns off,
- at once when the device locks.

The time counts from the moment pock8s leaves the screen, also while the phone sleeps. Rotating the phone or
resizing the window does not count as leaving.

## Choose the lock time

Open [Settings](../settings/) (tap the settings button (gear) before **Manage** on Home, or type `settings` in the command palette) and
pick a time under **App lock**. There is no "never".

- A shorter time is saved at once.
- A longer time asks for your fingerprint, face unlock or screen lock first, because it leaves pock8s open longer
  for whoever holds the phone. If you cancel, nothing changes.
- With **Immediately**, pock8s also locks when you leave it for a moment, for example to pick a kubeconfig file or
  to open Android's settings; you unlock when you come back.

Every change of the time is written to pock8s's local security log, with the old and the new value.

The lock screen shows nothing about your clusters.

## What a lock does

Locking ends every cluster session and closes the vault. Running requests, watches and log streams are cancelled,
and no session opens again until you unlock. A connection that is idle at that moment is not closed by the lock: it
stays in the connection pool until it times out, after five minutes at most. After you unlock, the screens you had
open come back by themselves; you do not need to retry.

In version {{< version >}} a lock does not clear the clipboard. What you copy in pock8s, such as a name, a command or
a log line, stays on the clipboard after the lock.

## Logins and the lock

An OIDC login runs in your browser, which puts pock8s in the background. While a login waits for the browser or for
your return to pock8s, the lock time does not run, for up to the login's own 5 minutes, whichever time you chose,
Immediately included; it counts from the end of the login. Turning the screen off or locking the device still locks pock8s at once. The login then waits: pock8s completes
it, and stores the tokens, only after you unlock pock8s. If the 5 minutes run out first, the login screen says "The app
locked before the login finished. Log in again."

## When your screen lock or biometrics change

Android invalidates the vault key when you remove the screen lock or change the enrolled biometrics. pock8s then
says that the stored credentials can no longer be decrypted and offers **Reset vault**. Your clusters stay; add their
credentials again.

## Overlays

If another app draws over pock8s, the unlock button does not react and pock8s says so. Close the other app to unlock.
