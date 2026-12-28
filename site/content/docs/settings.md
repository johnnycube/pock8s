---
title: Settings and appearance
description: "The settings of pock8s: the themes System, Dark, Light and True black, the size of rows and keys, the time until the app locks in the background, and the action log."
linkTitle: Settings
weight: 11
---

The app's settings hold three choices: the theme, the size of rows and keys, and how soon pock8s locks in the background. All apply at once and are
kept on the phone. Below them are the [action log](../write-safety/#the-action-log) with its export, [your
descriptors](../descriptors/), the licences and the privacy policy. They belong to the app, not to a cluster; a cluster's own settings are
described under [Add a cluster](../add-cluster/#cluster-settings).

## Open the settings

- On Home, tap the settings button (gear) just before **Manage**. Before you have added a cluster, it sits
  at the top right of Home, so you can choose the theme and the lock time first. It is there on a phone and on a
  tablet.
- In a wide window, the same button also sits at the bottom of the rail.
- Or open the command palette and type `settings`.

{{< screenshot src="feature-settings/settings/compact-dark.png" alt="Settings: Appearance with the themes System, Dark, Light and True black and with Rows and keys, Compact or Large, and App lock with Immediately, 30 seconds, 60 seconds and 5 minutes" caption="The settings on a phone" >}}

## Theme

| Theme | What you get |
| --- | --- |
| System | Dark or light, as Android's dark theme is set. The default |
| Dark | Dark grey background |
| Light | Light background, for daylight |
| True black | Black background, for OLED screens |

The theme changes as soon as you tap it, with no restart. The lock screen and every screen of the app use it, and
the status bar and navigation bar icons follow it. With System, pock8s switches when Android switches between light
and dark.

The splash screen Android shows while pock8s starts follows the theme on Android 12 and later. On Android 11 it
follows Android's dark theme setting instead, so with Dark, Light or True black against that setting the start can
flash in the other theme for a moment before the lock screen appears.

The QR code scanner shows the camera picture and is the same in every theme.

## Rows and keys

| Choice | What you get |
| --- | --- |
| Compact | More lines on the screen. The default |
| Large | Every row and key you can tap is at least 48 dp high |

Large is for the rows of text you can tap, which are close together otherwise: the fields and conditions of a detail, the YAML
lines that fold, and the lines of a log. The keys of the [terminal](../terminal/#the-terminal) become 48 dp wide too and
take a second line. Other buttons and rows are at least 48 dp high with either choice.

## App lock

Choose how long pock8s may stay in the background before it locks: immediately, 30 seconds, 60 seconds or 5
minutes. 60 seconds is the default. There is no "never". Turning the screen off or locking the phone also locks
pock8s, whatever you choose. If Android has paused pock8s in the background, a lock that falls due meanwhile takes
effect when you return; see [When Android pauses pock8s](../app-lock/#when-android-pauses-pock8s).

A shorter time is saved at once. A longer time leaves pock8s open longer for whoever holds your phone, so pock8s asks
for your fingerprint, face unlock (where the phone rates it as strong) or screen lock first. If you cancel, the time
stays as it was and pock8s says so. See [App lock and vault](../app-lock/) for what a lock does.

## Accessibility

Each choice is a radio button that a screen reader speaks with its meaning, for example "5 minutes, Locks 5 minutes
after you leave pock8s". Every row is at least 48 dp high and grows with the font size.

{{< screenshot src="feature-settings/settings/large-font-light.png" alt="The settings at twice the font size on a narrow phone: every line wraps between words" caption="Twice the font size on a 320 dp wide phone" >}}

## Descriptors

**Your descriptors** lists the descriptor files you imported and lets you import, confirm and remove them. See
[Your own descriptors](../descriptors/).

## Licences

Under **About**, **Licences** opens the list of the fonts and libraries inside pock8s with their licences. It is described
on its own page, [Licences in the app](../app-licences/).

## Privacy policy

Under **About**, **Privacy policy** opens the [privacy policy](/privacy/) of pock8s in your browser. The row says the
address it opens. pock8s hands the browser that address and nothing else, and only when you tap the row. If no app
on the phone can open it, a note under the row says so.

## Where the settings are kept

The three choices sit in a small file in the app's private storage, outside the vault and the database, because the
lock screen needs the theme and the lock needs its time before you unlock. None is a secret. Like all app data,
the file is excluded from Android backup and device transfer, and uninstalling pock8s deletes it.

If the phone cannot save a choice, for example because its storage is full, pock8s says so under the setting and
keeps the choice it had. If the file is damaged, pock8s locks immediately until you choose a lock time again; the
theme falls back to System, and rows and keys to Compact.
