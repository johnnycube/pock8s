<!--
  Draft for 1.0.0, the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

pock8s is an Android app for people who run Kubernetes clusters and know `kubectl` and k9s. You look after your clusters with it from
a phone or a tablet, and change them inside a write window. The source is public, and anyone can download the APK.

**pock8s can change and delete things in real clusters. You are responsible for what you do with it.** Try it on a non-production
cluster first, and use read-only credentials unless you need more. pock8s is provided as is, without warranty. It is developed with the
best intentions and with security in mind, but no guarantees are given. It is an unofficial app, not affiliated with or endorsed by the
Kubernetes project.

## What it does

- **A demo cluster** inside the app, to look around without a cluster of your own. It is made up, needs no credential and no network, and
  comes only when you tap **Try the demo cluster**.
- **Import clusters** from a kubeconfig file, pasted text, a QR code or by hand, and review them before anything is stored. Sign in with
  a token, a client certificate or OIDC.
- **Home** lists what needs attention in all your clusters.
- **Every kind,** custom resources included: lists with filters, details, events and YAML, and a command palette (`deploy kube-system`).
- **Logs** of a container, a pod or a whole workload, followed as they are written.
- **Changes** inside a write window of 10 minutes that your fingerprint or screen lock opens: scale, restart, undo a rollout, cordon, run
  a CronJob now, edit labels, delete, edit YAML and apply a manifest, the last two with the server's dry run as a diff before you confirm.
- **A shell** in a container, and **port-forward** to the phone itself. They count as changes; outside production you can let those of a
  cluster start without the window.
- **Packs** for Flux, Argo CD, cert-manager, CloudNativePG and Cilium, and descriptor files of your own.
- **Helm releases,** read-only, and **CPU and memory** from metrics-server and a Prometheus in the cluster.

## How it keeps your clusters safe

- Credentials lie in an encrypted vault that opens with your fingerprint, face or screen lock. The app starts locked, and locks again when
  the screen goes off and after a time in the background.
- For a cluster that verifies TLS, you compare the fingerprint of its CA before it is trusted. A changed CA blocks the connection.
- It talks only to your clusters and login providers. No account, no analytics, no crash upload. Screenshots are blocked.

## What it does not do

- No cloud logins (EKS, GKE, AKS) and no exec plugins but kubelogin's `oidc-login`, which pock8s replaces.
- No drain, no attach, no Helm rollback and no new Secret values in **Edit YAML**.
- No iOS, desktop or web app yet. They are planned, but there is no date for them, and no promise of one.
- Not on F-Droid. It is to follow later, without a date.

Everything new since 0.4.0 is in the [notes of 0.9.0](https://github.com/johnnycube/pock8s/releases/tag/v0.9.0), the release before this
one. "Known problems" is near the end, "Install and verify" is last.

## New since 0.9.0

### The demo cluster

- **Add it** with **Try the demo cluster**: on Home while you have no cluster, on the empty Clusters screen, or at the end of the first step
  of **Add a cluster**. The word Demo stands beside its name or code, and a line above its screens says that nothing leaves the phone.
  The name `demo` and the code `DEMO` are the demo's alone: another cluster cannot get them, and the import review and the form say so
  at the field.
- **What works on it:** lists, details, events, logs, CPU and memory, two Helm releases, cert-manager with **Renew**, the standard actions of
  a Deployment, deleting a pod, a shell that is a script, and a port-forward that pock8s answers itself. Changes ask what a production
  cluster asks.
- **What it does not have:** **Apply**, **Edit YAML**, Prometheus charts, Secrets to open, field descriptions and other kinds.
- **What you change** on it lasts until Android ends the app's process, and is not written to the action log. The
  [guide](https://pock8s.johanneskueber.com/docs/demo/) has the details.

### Google Play

- **pock8s goes to Google Play too.** The release workflow builds a bundle beside the APK, from the same tag and in the same run. Google
  makes its APKs from that bundle and signs them with a key that Google generates; the release key stays with the maintainer. The version
  appears on Google Play once Google has approved it, which can be later than this release on GitHub.
- **An install from Google Play and one from GitHub cannot update each other,** because they are signed with different keys. To change from
  one to the other, uninstall pock8s first. That deletes its vault and your clusters.

### Settings and camera

- **Privacy policy.** **Settings**, **About** has a row that opens the privacy policy of pock8s in the browser.
- **The camera is optional.** The app now declares it so, and a store can offer it for devices without one. There,
  **Scan a QR code** says that no camera is available; a file and pasted text work as before.

### Fixes

- **The outcome of an action** no longer covers the buttons of the next confirmation or the last rows of a list or detail.
- **A deleted object.** The header of its page says **Deleted** in place of its last health, and offers no actions any more.
- **Lists opened by a link,** such as the pods of a Deployment, start without the text filter you last typed for that kind.
- **Rows.** A time or a count is no longer cut in its middle: it is shown whole or left out, and restarts without their time before that. On Home, long names wrap at large font sizes.
- **Previous logs.** A container that has not restarted has no previous log. pock8s showed that as a failure with **Retry** when other
  containers of the pod had one. It is now a plain note.
- **Helm.** **Roll back to this revision** only ever copied a command. It is now called **Rollback command**, and the newest revision, to
  which there is nothing to roll back, does not have it.
- **The YAML tab after a change.** After a save in **Edit YAML**, an action or a change by someone else, the YAML tab of
  the detail kept the old text and `resourceVersion` until you closed the detail and opened it again. It now shows the
  new text. The editor was not affected: it always read the object anew.
- **A device without secure hardware.** A release build refuses a device that keeps keys in software only, such as an
  emulator. It said "Unlock failed" and offered **Reset vault**, which cannot help there. It now says that pock8s cannot
  run on this device and why, and offers no reset.

## Known problems

- **The clipboard, when another window comes first.** pock8s clears its copy only once it has looked at the clipboard,
  which Android allows only while pock8s is in front. If another window takes the front before pock8s could look, for
  example the notification shade pulled down the moment you come back, and you leave pock8s again without returning to
  it, the copy stays until you next open pock8s.
- **The "Copied" notice in split screen.** While the other app has the focus, the notice stays, also after that app
  copied something of its own; it goes when you tap pock8s's window, since only then can pock8s look at the clipboard.
- **Apply, Sealed values at the largest font size.** The opened list is a small area of its own, about 100 dp high, in
  which a password's **Show** and the token row need a scroll, and the editor keeps about two lines beside it. The
  line under the list that says how many values are shown and when they hide again ("1 value shown", "Hidden in
  m:ss") was not visible at that size on the emulator.
- **Apply, a character typed directly beside a sealed value's chip.** As in 0.4.0, it is not taken out. The chip is
  refused at its line as a marker that does not belong to this text, and its value leaves **Sealed values** until you
  undo. No value is shown.
- **Open from another app.** As in 0.4.0, after a request from poctos that opened its one matching cluster, Back goes
  to pock8s's Home first, not straight back to poctos.
- **Edit YAML at the largest font size on a small phone.** On a screen of 320 by 718 dp the header, the notice about
  the last-applied configuration, the search and **Review changes** take the whole height, and no line of the editor
  is left (found in the emulator check of the 0.4.1 build).
- **The YAML tab's place across a rotation.** Turning the phone switches between the detail of one pane and of two,
  and each keeps its own place and search on the YAML tab: your place is not lost, but not carried across the turn.
- **A word typed twice in the terminal.** In the emulator check of the 0.4.1 build, after Ctrl+C from the key row,
  `echo s11ok` reached the shell as `echechos11ok` (1 of 3 lines). The doubled part came from a keyboard that opened a
  word over text the old hidden field no longer held, and the terminal's own input connection, new in 0.9.0, is made to
  prevent that. Why the space was missing is not known, and a check with Gboard on a device is still to be made. Until
  then, look at what the shell echoes before you press Enter, above all on a production cluster.
- **A paste in the terminal that printed nothing.** In the emulator check of the 0.4.1 build, a line pasted with
  **Actions > Paste** printed nothing after Enter (1 run). Tests of the ViewModel and of the field, with Enter as a key
  and as a typed line break, with and without the shell's bracketed paste, all run the line, so the cause is not known.
  It may have come from the word typed twice above, which left the keyboard and the old hidden field out of step. If a pasted
  command does not run, press Enter again or retype it, and look at what the shell echoes before you run it on a
  production cluster.
- **What was tried, and what not.** The maintainer walked through the app on a phone and found nothing to fix: TalkBack
  through the core flows (Home, lists, the detail, logs, **Edit YAML** or **Apply**, a write window, the terminal), large font
  sizes, split screen and rotation, and Voice Access. It was no formal audit. The maintainer also checked the app on a tablet.
  Which build was on the phone is not recorded. What was checked on an emulator was checked there with debug builds, on
  Android 17 (API level 37); the notes of 0.9.0 say for each point what was tried. No check on a device is recorded for the
  release build, a hardware keyboard, freeform windows and the return from an OIDC sign-in. The demo cluster is newer than that walk
  and was not part of it.

## Install and verify

pock8s needs Android 11 or newer, a screen lock, and a Keystore in secure hardware. Install `pock8s-1.0.0.apk` from this release, or let
[Obtainium](https://github.com/ImranR98/Obtainium) follow the releases of this repository. It is signed with the same key as
the releases before it, so it installs over them and keeps your clusters. Before you install, check the signing certificate on a computer:

```
apksigner verify --print-certs pock8s-1.0.0.apk
```

The certificate SHA-256 digest must be `eaca207a7af7b71d027974807c2c44ac3463b66c8b4d6f983b1b14d5336005e7`
(EA:CA:20:7A:7A:F7:B7:1D:02:79:74:80:7C:2C:44:AC:34:63:B6:6C:8B:4D:6F:98:3B:1B:14:D5:33:60:05:E7), the same as every earlier release.
`pock8s-1.0.0.apk.sha256` holds the checksum of the file, and `pock8s-1.0.0.cdx.json` lists what the app is built from, with versions and
licences, in the format CycloneDX. On Google Play the app is signed by Google, with another certificate. The [installation guide](https://pock8s.johanneskueber.com/docs/install/) has every step.

You can also build the APK yourself and compare it: `docs/RELEASING.md`, "Reproduce a release". Report security problems privately, see
[SECURITY.md](https://github.com/johnnycube/pock8s/blob/main/SECURITY.md).
