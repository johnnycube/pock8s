<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## Writes are sent once

- **Security:** a confirmed write, shell or port-forward connection could be sent to the cluster a second time after
  certain answers: after a 401 with an OIDC sign-in (the client library renewed the sign-in and sent it again), after a
  429 (it waited and sent it again), and after a 503 that asked for no wait (`Retry-After: 0`). pock8s 0.2.0 and 0.3.0
  have this. Now each confirmation sends it once. pock8s is built with kube-kmp 0.5.0, which never sends a write again
  after an answer, and pock8s itself refuses any second attempt before it leaves the phone.
- What you see: a cluster that could not be reached says **Not sent: the cluster could not be reached. Nothing was
  changed; confirm again to send.** A cluster that refuses an OIDC sign-in says that nothing was changed or sent twice
  and that the sign-in is renewed, so you confirm again. A busy API server (429) says that it changed nothing, with
  the wait it asked for when that is at most an hour; a busy server on a read screen says only that it is busy. A
  shell the cluster refuses to open as such says that nothing started; one answered with a server error such as 502,
  503 or 504 says only that the shell did not open, and one that cannot reach the cluster says **Not opened: the
  cluster could not be reached. Nothing started; open it again.** A shell whose connection breaks before it opens is
  logged as unknown in the action log, since the cluster may have started it. A port-forward keeps running when one of
  its connections cannot reach the cluster. A failed action says "Nothing was changed" once, not twice.

## Open a cluster from another app

- Another app can now ask pock8s to open one of your clusters by the address of its Kubernetes API server. poctos does
  this from its version 0.5, released together with this version, with **Open in pock8s**. When the request brings a
  locked pock8s to the front (also one whose lock time ran out while it was in the background), one matching cluster
  opens after your unlock and a bar says that another app asked; several give you the choice, and none says so and
  does nothing else. If you leave pock8s without unlocking, the request asks first when you come back and unlock.
  Every other request asks first, and so does every request while an edit, a manifest, a shell, a port-forward, a
  cluster's settings, a sign-in or adding a cluster is open. Nothing opens while pock8s is not on the screen.
  Addresses of the phone itself (`localhost`, `127.0.0.1`, `::1`) are refused. The guide's page "Open from another
  app" says how.
- **Security:** this adds a third exported component, `OpenClusterActivity`. It needs no permission, takes no web
  links, reads one list of `https://` addresses and nothing else, sets no result, and keeps the request in memory for
  at most a minute; a lock that begins after it arrived drops it. It reads the addresses with a class loader that
  loads nothing, so pock8s builds no object of the other app itself; that Android builds none before pock8s reads the
  intent is still to be confirmed on a device. It can do nothing without your unlock: it brings pock8s to the front
  behind its lock, and after the unlock it can open a cluster you registered, without a question only when it brought
  the locked pock8s to the front, never while pock8s is off the screen. The release manifest check now also refuses
  links (`BROWSABLE`) on any component but the sign-in link.
- Not yet tried on a device or together with poctos.

## Show a Secret's value

- On a Secret's overview, **Show** beside a value shows it after you verify again with your fingerprint, face or
  screen lock. One verification opens that one Secret for two minutes; each value is shown by its own tap, inline
  below its key. **Hide all**, Esc, the lock, the background, leaving the Secret and the end of the two minutes hide
  every value, and a countdown shows how long is left. The same on production and lab clusters.
- **Copy** copies the whole value exactly, control and invisible characters included (the row says so first:
  zero-width characters and characters that change the direction of text count too), only when you tap it, marked
  sensitive and cleared after 60 seconds and on lock (see "The clipboard" below for what cannot be promised). A value
  over 256 Ki characters says "Too large to copy". The
  page draws at most 16,384 characters of a value and says so. When the page shows a newer version of the Secret, the
  values shown before it are hidden and their rows say to show them again.
- **Security:** the security log records one line per reveal with the Secret's namespace and name, never a key or a
  value. A value is never written to disk, saved state or a log. A shown value is marked as a password and as sensitive
  data: on Android 14 and later only accessibility tools such as TalkBack get its text while it is shown, below that
  every accessibility service you allowed does; announcements never say it. It is
  not selectable. The YAML viewer, the editor, the diff and the apply keep every value masked. The reveal adds no
  permission, network destination or exported component. A copy the system refuses (too large) no longer ends the app.
- Not yet tried on a device: the system's prompt, the blocked screenshots while a value is shown, the clipboard's
  sensitive flag and TalkBack.

## The clipboard

- **Security:** a sensitive copy could stay on the clipboard after you came back to pock8s. If its 60 seconds ran out,
  or pock8s locked, while you were in another app, pock8s was to clear it when you came back; that clear did not always
  run. On an emulator, a Secret's value was copied and pock8s left for 30 seconds: the value was still there 102
  seconds after the copy, and after a lock and an unlock. pock8s 0.1.4 to 0.3.0 have this for copied YAML, log lines
  and selected text.
- Now pock8s clears such a copy the moment its window is in front again, before anything else, also while pock8s is
  still locked. The 60 seconds count while Android holds pock8s frozen in the background and while the phone sleeps.
- What cannot be promised: Android lets pock8s look at the clipboard only while pock8s is in front, and pock8s clears
  only its own copy, so a clear that falls due while you are away happens when you come back. Until then the copy
  stays. A keyboard that keeps its own clipboard history is outside pock8s's reach. The notice after **Copy** on a
  Secret's value now says when the value is cleared.
- Only pock8s's own copy is cleared: what you copied since, in pock8s or in another app, stays.
- **Screen off.** A copy, then the power key while pock8s is in front: the copy stayed until pock8s was in front again,
  also when you unlocked the phone into another app, since Android does not let pock8s look at the clipboard once the
  screen is off. Now pock8s clears it as the screen goes off, without looking: until that moment Android told it of
  every change of the clipboard. If pock8s was not in front when the screen went off, or one of its menus or dialogs or a
  screen saver was over it, the copy still waits for your return.
- Checked on an emulator: a copy left for another app is cleared within 2 seconds of the return, another app's copy
  stays. Not yet tried on an emulator or a device: the clear at screen-off.

## Apply a manifest

- **Apply a manifest** takes the YAML you would hand to `kubectl apply -f`, pasted, opened from a file or typed, and
  lists its objects with their problems at their lines. Open it from a list's **+**, a namespace's **Apply YAML here**
  or `apply` in the command palette.
- **One object at a time.** **Review** (or Ctrl+Enter) asks the server for a dry run of a server-side apply of the
  object on screen and shows what it would store: a new object line by line, an existing one as its changes with their
  owners, the server's warnings, and for kinds that control the cluster (webhooks, admission policies, APIServices,
  CRDs, cluster-wide grants) what they control. You confirm exactly that diff: a tap for the common namespaced kinds,
  held on production, and the object's name typed for every other kind.
- **Fields other managers own** are never taken by surprise. A conflict lists each field and its manager, and offers to
  leave them to their owners (they go out of the text, undo brings them back) or to take them over, as its own dry run
  that asks for the object's name.
- A conflict in which the server names a manager but not its field offers no take-over, since it would take a field
  you were not shown.
- **The object changed, or appeared, since your preview**: nothing is sent, and **Preview again** shows the new diff.
- Every object's status stays in the list (new, changes, no change, applied, conflict, failed, unknown), each with a
  sign and a word. The manifest is never stored: after Android ended pock8s, the screen says so and points at the
  action log.
- Checked against a real cluster (k3s 1.37): the dry run and the apply send the same bytes, conflicts, stale and new
  objects, a namespace and a CRD before what they hold, production's window, and every kind of refusal below.
- A missing permission names the one the server checked: `create` for an object that does not exist yet, `escalate`
  for a role that grants more than you hold, `bind` on the role a binding names. A namespace that does not exist, and
  that no object of the manifest makes, is named as such instead of "The object does not exist".
- **A Secret in the manifest.** Its values are sealed the moment the text is pasted or opened, or pasted into the
  editor: the editor shows a locked chip in each place (drawn in full for now; a short chip is still to come), and the
  values go back only into what the dry run and the apply send, each only into its own Secret. A paste never enters
  the editor's text or its undo; the diff, the review, the action log and what the screen keeps never hold a value,
  and the action log keeps no hash for a Secret. Secrets in any list are sealed too. **Sealed values** under the
  object lists each key with its length; **Show** asks for your fingerprint, face or screen lock for this manifest's
  Secret and shows one value per tap, as on a Secret's overview, reading nothing from the cluster; its **Copy** says
  when the clipboard clears the value, as there; leaving the screen by any way hides it. **Sealed values** takes at most
  a third of the height beside the editor (a quarter with twice the font size) and starts folded to its title with the
  keyboard open or with large text, so the editor keeps its lines; a value you show is scrolled into view with its
  name. The lock drops the values and any review that held them, and the screen says to paste or open the manifest again. After a paste that held values, or one not taken, pock8s offers once to clear the clipboard,
  until the clipboard changes. A value cannot be typed: a character typed into one stands in the editor and its undo
  for about half a second, until the next reading takes it out again. A value that also stands outside its Secret, or
  as its own key or the Secret's name, is pointed out where it stands. A text that may hold a Secret (the word
  `secret` standing alone, in any case, or a backslash; `secretKeyRef` or `db-secret` do not count) in which a value
  cannot be sealed for sure (not YAML, anchors, aliases, tags) is not taken, and the screen says why at the line.
  After a Secret is renamed, its chips name the Secret they belong to. Only `kind: Secret` is sealed: a ConfigMap, a
  SealedSecret or a custom resource that carries secrets stands in the editor as written while the text can be read.
  While a picked file arrives, the screen says "Reading the file".
- **Security:** a warning over a Secret that exists is now hidden whole, and a refusal of a write to one keeps the
  field paths only in the API server's own answers (`Secret "<name>" is invalid: `, `Apply failed with `), since a
  policy or webhook can quote a stored value in either.
- Checked on an emulator: manifests reviewed and applied end to end. Not yet tried on an emulator or a device: the
  folding **Sealed values** panel.

## Refusals by admission

- When an admission webhook or a policy refuses a write, every screen says so as one refusal with its name and its
  words, whatever status it answered with: a webhook's 403 is no longer shown as a missing permission, and its 409 no
  longer as a change by someone else, so nothing offers to rebase or to take fields over. Edit YAML now says whether
  the dry run or the save was refused, and a refusal that names no field no longer leaves the editor without a word.
- A 403 is a missing permission only in RBAC's own words, or without any. Pod Security, a resource quota, a limit
  range, a namespace being deleted or a proxy are shown as "The cluster refused it" with their words, on every write;
  only a webhook or a policy is called admission control.
- A webhook that refuses with 401 is shown as its refusal, no longer as "The cluster rejected the credentials". The
  write went out once, also with an OIDC sign-in: a webhook's 401 does not renew the sign-in.
- "Nothing was changed" after such a refusal speaks for the object, which the cluster did not store. A webhook may
  also act on a system of its own before it refuses; pock8s cannot see that, and the guide now says so.

## Scanning a kubeconfig and picking a file

- **Scan a QR code** now asks the camera for larger pictures (1920x1080), so a kubeconfig with a client certificate,
  up to about 2.9 KB in one code, can be read; before, the camera's small default picture was likely too coarse for
  it. A code of a series is refused as too large, a code without a kubeconfig as such, without showing what it holds.
- The scanner closes when you leave pock8s or turn the screen off, and when pock8s locks. A code read in the moment
  of the lock is dropped. The review of a scanned kubeconfig begins with **Scanned. Close the QR code now.**
- The camera is still asked for only when you tap **Scan a QR code**. After you refused it twice, Android no longer
  asks: the screen now says so and offers **Open settings**, instead of telling you to choose again.
- A kubeconfig file picked while pock8s was locked, for example with the lock time **Immediately**, is now read after
  you unlock, not behind the lock screen.
- A quick second tap on a source no longer opens a second picker or scanner.
- If pock8s locks while a picked file is still being read, for a kubeconfig or a manifest, the read ends at once and
  what was read is dropped instead of being handed over behind the lock screen; after you unlock, the screen says so.
  **Add a cluster** says "Reading" while the file arrives. A file that has not arrived after 30 seconds is given up, and
  the screen says that it did not arrive instead of holding the screen.
- pock8s waits for at most two files at once. If two files opened earlier never arrive, because the app that holds
  them does not answer, pock8s opens no more until they do and says so. Paste the text instead, or close pock8s
  completely: stop a running port-forward, then swipe pock8s away from the recent apps.
- An app that holds a file and fails while pock8s reads it no longer crashes pock8s: the file counts as unreadable.
- The bytes of a picked file, and the characters pock8s decodes them into, are overwritten in memory once it is read,
  also when the file is refused or the read is cut off. Not overwritten: the text of a file once decoded, whether it is
  accepted or refused afterwards by the kubeconfig's or the manifest's rules, and for a manifest the copy of that text
  pock8s encodes to count its bytes. They stay in memory until the system reuses it.
- The import's review shows each context's server in full, on as many lines as it takes, and a line may end after a
  dot of the host; a long address was cut short before.
- Once you allow the camera, an earlier refusal is forgotten: if you take the permission back later, or a one-time
  permission runs out, a refusal counts as a first one again.
- **Security:** the scanner and the pickers add no permission, component or flag. The scanner, which was already there
  and not exported, now has a secure window set by itself, closes when it stops, and opens only while the import waits
  and the app is unlocked.
- Not yet tried with a camera: the sizes that read were measured on rendered pictures, not on a phone. The file
  reads were tested against simulated providers that hang, throw or deliver late, not yet against a real one.

## Smaller changes

- The command palette no longer says that shells and port-forwards come in a later release, or that write verbs are
  not available in this release: `sh`, `pf` with a port, `scale`, `restart`, `cordon`, `uncordon` and `delete` say
  that they do not run from the palette and where to start them; `suspend` and `resume` say that only a CronJob's row
  and detail offer them, and where a Deployment's **Resume rollout** is; `reconcile` says that it is not available
  yet, also without their argument or with a wrong one (`scale` alone said "Not a kind or command"). `pf` alone still
  opens your port-forwards.
- A manifest that is not taken says "Not taken." the same way whatever the reason.
