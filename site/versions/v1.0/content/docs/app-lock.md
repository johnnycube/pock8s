---
title: App lock and vault
description: How pock8s stores credentials in an encrypted vault, when the app locks, what a lock ends, and what happens to copied text on the clipboard.
weight: 8
---

pock8s keeps every credential in a vault and locks itself whenever you might not be the one holding the phone.

## The vault

- Tokens, client certificate keys and OIDC tokens live only in the vault, never in the database and never in logs.
- After each unlock pock8s deletes logins and credentials that no cluster uses, such as those an interrupted import left.
- The vault is encrypted with AES-256-GCM. Its key sits in the Android Keystore, in StrongBox when the phone has it,
  and can only be used after you authenticate with strong biometrics or the screen lock (PIN, pattern or
  password).
- The local database holds settings, not credentials. It is encrypted with SQLCipher.
- Android backup and device transfer are off for all app data.

## When the app locks

pock8s starts locked and asks for your fingerprint, for face unlock where the phone rates it as strong (Android's
class 3), or for the screen lock. It locks again:

- after a time in the background that you choose: immediately, 30 seconds, 60 seconds (the default) or 5 minutes,
- when the screen turns off,
- when the device locks.

The time counts from the moment pock8s leaves the screen, also while the phone sleeps. Rotating the phone or
resizing the window does not count as leaving.

## When Android pauses pock8s

On Android 14 and newer, Android pauses (freezes) an app a short while after you leave it. On the Android 17
emulator that took about 10 seconds after switching to another app, and a little over a minute after going to the
home screen. A paused app runs nothing, so pock8s cannot lock while it is paused. The lock for a screen that turned off,
and the lock at the end of the time you chose, take effect when you return to pock8s:

- If the time you chose has passed, pock8s locks before it shows anything.
- If the phone went to sleep while you were away, pock8s locks before it shows anything, also within the time you
  chose.
- If the phone stayed awake while the screen was off, because it was off only briefly or because another app kept the
  phone awake (music playing, for example), pock8s locks a fraction of a second after you return, and the screen you
  left may show for that moment.

Until pock8s locks, the vault's key and your clusters' credentials stay in the paused app's memory. Reading them there
takes full (root) access to the phone or a debugger, and release builds of pock8s do not accept a debugger.

**Immediately** avoids all of this: pock8s locks as it leaves the screen, before Android can pause it. The exception
is a login in your browser: while it waits, the lock time does not run, not even with Immediately (see
[Logins and the lock](#logins-and-the-lock)).

## Choose the lock time

Open [Settings](../settings/) (tap the settings button (gear) before **Manage** on Home, or type `settings` in the
command palette) and pick a time under **App lock**. There is no "never".

- A shorter time is saved at once.
- A longer time asks for your fingerprint, face unlock or screen lock first, because it leaves pock8s open longer
  for whoever holds the phone. If you cancel, nothing changes.
- With **Immediately**, pock8s also locks when you leave it for a moment, for example to pick a kubeconfig file or
  to open Android's settings; you unlock when you come back.

Every change of the time is written to pock8s's local security log, with the old and the new value.

The lock screen shows nothing about your clusters.

## What a lock does

Locking ends every cluster session and closes the vault. Running requests, watches and log streams are cancelled,
and no session opens again until you unlock. The lock also closes the connections that pock8s keeps open between
requests, to your clusters and to your identity providers: each connection is closed as soon as its last call ends,
which for your screens' requests is at once. After you unlock, pock8s connects anew, and the screens you had open come
back by themselves; you do not need to retry.

If the lock comes while pock8s renews an OIDC login in the background, no other renewal starts from that moment. When
pock8s locks with the screen on, after the time you chose in the background or immediately, the vault waits up to 3
seconds for the renewal already sent, so a new refresh token from your identity provider is stored. The lock screen is
there at once; the wait happens behind it, and if you unlock right away, the prompt comes when the wait is over. When
the screen turns off or the phone locks, the vault locks at once without waiting, because the phone may go to sleep
right away; so does the lock when you return after the phone slept. A renewal that answers too late, or after the
screen turned off, is kept in memory and stored after the unlock. Only if Android closed pock8s in the meantime, and
your identity provider issues a new refresh token on every renewal, do you log in again after the unlock.

## The clipboard

pock8s copies in two ways. When Android refuses a copy, pock8s says so and does not call the text copied.

- **Names and commands**, such as **Copy name**, **Copy kubectl command** and **Copy check for admin**, are copied as
  plain text and stay on the clipboard.
- **Text that may hold a secret** is copied as sensitive: the YAML of an object (Secret values are masked there, but a
  ConfigMap or the environment of a pod may hold a password), log lines (**Copy**, **Copy line**, **Copy JSON**), and
  any text you select and copy yourself, for example in the line sheet or in a text field, and a Secret's value you
  show and copy with its own **Copy** ([Show a Secret's value](../secret-values/)). Every copy but a Secret's value
  leaves out control characters; a value is copied exactly. On Android 13 and newer the
  clipboard preview hides it, and keyboards that honour the flag keep it out of their clipboard history.

pock8s clears a sensitive copy from the clipboard after 60 seconds and when it locks, but only if the clipboard still
holds it: whatever you copied since, in pock8s or in another app, stays. Android lets pock8s look at the clipboard
only while pock8s is in front, and pock8s clears only its own copy. If you turn the screen off while pock8s's
window has the focus, with none of its menus or dialogs and no screen saver over it, it clears the copy right then
without looking: until that moment Android told it of every change of the clipboard. Otherwise, as when one of its
menus, another app or the system's unlock prompt was in front, or the screen went off while you were elsewhere,
pock8s clears the copy the moment you are back in it, before anything else, also while pock8s is
still locked: the unlock prompt comes only after that, and when the prompt closes, pock8s tries once more. So in
split screen or a freeform window, a locked pock8s shows its unlock prompt only once you tap its window. Until then
the copy stays on the clipboard; on Android 13 and newer it stays hidden from previews. pock8s cannot promise more than
that: if another window takes the front before pock8s could look, for example the notification shade pulled down the
moment you return, and you leave pock8s again without coming back to it, the copy stays until you next open pock8s. A
keyboard that keeps its own clipboard history is outside its reach.
If Android ends pock8s in the meantime, or you swipe it away, the next start clears the copy, or lets the rest of its
60 seconds run out. After copying YAML the detail says "Copied. pock8s clears it from the clipboard after 60 seconds."
That notice, and the one after copying a Secret's value, goes once the copy is off the clipboard, cleared or
replaced, and when pock8s locks. In split screen, while another app has the focus, the notice stays until you tap
pock8s's window again: only then can pock8s look at the clipboard.
Android 13 and newer also clear the clipboard by themselves after an hour.

A log line can carry terminal control codes, such as the escape sequences that colour or hide text. pock8s leaves
them out of every copy, plain or sensitive: tabs and line breaks stay, a Windows line end becomes a line break, and a
carriage return on its own becomes a space, so the words on either side stay apart. So when you paste into a terminal,
a hidden sequence or a carriage return cannot act there. Text you select copies such a character as the `‹U+001B›`
marker the screen shows, and without the invisible marks pock8s draws around a value.

When you select text, the menu offers **Copy** and **Select all**, in a text field also **Cut** and **Paste**. It does
not offer Translate or other apps that process text, nor the actions Android suggests for a selection, such as opening
an address: they would hand the text to another app without the sensitive flag. For the same reason Android's smart
selection is off, so a long press does not send the text to the system's text classifier; it selects the word under
your finger.

## Logins and the lock

An OIDC login runs in your browser, which puts pock8s in the background. While a login waits for the browser or for
your return to pock8s, the lock time does not run, for up to the login's own 5 minutes (up to 8 when you set a longer
[time to take action](../sign-in/#how-long-a-login-has) in Android), whichever time you chose, Immediately included; it
counts from the end of the login, at the latest from the end of that time, also when
Android had paused pock8s meanwhile. Turning the screen off or locking the device still locks
pock8s, at the latest when you return to it ([when Android pauses pock8s](#when-android-pauses-pock8s)). The login
then waits: pock8s completes it, and stores the tokens, only after you unlock pock8s. If its time runs out first,
the login screen says "The app locked before the login finished. Log in again."

## When you remove the screen lock

The vault key belongs to your screen lock. Android destroys it when you remove the screen lock, and in rare cases when
Android loses its stored keys. pock8s then says that the stored credentials can no longer be decrypted and offers
**Reset vault**. Your clusters stay; [add their credentials again](#add-a-credential-again).

## When the local data does not open

After the unlock pock8s opens its local database, which holds your clusters, their settings and the action log (no
credentials; those stay in the vault). If it does not open, a screen says so before anything else shows, and **Try
again** is its first button. When Android's keystore or the storage gave no answer, nothing was deleted, and the next
try or the next unlock often works. If it was the keystore, lock the phone and unlock it with PIN, pattern, password
or fingerprint, then try again.

When the database is damaged, was written by a newer version of pock8s, or did not open three times in a row (for the
keystore, only when you also locked the phone in between), pock8s also offers **Reset local data**, below **Try
again**. It asks first. A reset removes every cluster from the phone, with its stored credentials, consents and the
logs of your actions; pock8s keeps the old database file aside, still encrypted, until the next reset, but does not
read it, and makes a new key for the new database. The app then locks, and after the unlock you start with an empty
list.

When the database key was lost for good, as when you remove the screen lock, pock8s cannot read the old cluster list.
It then moves the old file aside, starts an empty list and says **Your cluster list is gone** once before it shows it.
Add your clusters again with **Add cluster**.

## When the vault does not open

**Unlock** stays the first button whatever went wrong, because many failures pass: Android's keystore may not answer
for a moment, or the vault file may not be readable just then. Try again first. When Android's keystore does not give
the key, lock the phone and unlock it with PIN, pattern, password or fingerprint, then try again: some phones with
Android 12 to 14 need that after a face unlock.

When the vault cannot open again, pock8s also offers **Reset vault**, below **Unlock**: after the vault key was lost
(above), when the vault file is damaged, when the vault file could not be read three times in a row, when the keystore
still did not give the key after you locked the phone twice, and when unlocking keeps failing for another reason. Hold
**Reset vault** for a second, then let go; a tap does nothing. A reset deletes the stored credentials, the client
certificate keys and the vault key, and asks you to unlock, which starts an empty vault. Your clusters stay; [add
their credentials again](#add-a-credential-again). A reset that did not finish says so, and you can hold **Reset
vault** again.

pock8s offers no reset after you cancelled the prompt, after Android stopped taking tries because of too many wrong
fingers, when the prompt ran out of time, when the phone has no screen lock, when the vault file could only not be
read just now, or when the keystore did not give the key the first times. None of these says anything about the vault,
and anyone holding your phone could bring the first ones about.

On a device that keeps keys in software only, such as the Android emulator, pock8s says that it cannot run there and why.
That screen has no button: neither another try nor a reset would change it.

### Add a credential again

After a reset, open the cluster. pock8s says "This phone no longer holds this cluster's credential" and offers **Add
credential**. Open a file, paste or scan a kubeconfig that has the same server address, or type the token in for a
cluster that uses one. pock8s takes only the credential from it. If the cluster was not added from a context of that
kubeconfig, pock8s asks which context to use: check that it is the user you want. A cluster with an OIDC login asks
you to log in.

### Changing the screen lock

Changing your PIN, pattern or password keeps the key, and so does adding or removing a fingerprint or face. Adding a
fingerprint needs your PIN, pattern or password, which unlock pock8s anyway.

## Overlays

If another app draws over pock8s, the unlock button does not react and pock8s says so. The same holds for the buttons
that change or reveal something: a confirmation, opening a write window, showing a Secret's value or a Helm release's
values, trusting a server or a login server, using a descriptor, answering another app's request to open a cluster,
pasting into a shell, and every action that runs at once. You can still scroll with a finger on them. They say **Another
app is drawing over pock8s. Close it, then try again.** A screen dimmer counts as such an app, and so does a video or a
map in a small window (picture-in-picture): close it first.

A password manager is not offered the tokens and keys you type into pock8s, and does not ask to save them.
