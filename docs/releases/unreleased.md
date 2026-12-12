<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## Open a cluster from another app

- Another app can now ask pock8s to open one of your clusters by the address of its Kubernetes API server. poctos 0.5
  does this with **Open in pock8s**. When the request brings a locked pock8s to the front, one matching cluster opens
  after your unlock and a bar says that another app asked; several give you the choice, and none says so and does
  nothing else. Every other request asks first, and so does every request while an edit, a manifest, a shell, a
  port-forward, a cluster's settings, a sign-in or adding a cluster is open. Nothing opens while pock8s is not on the
  screen. Addresses of the phone itself (`localhost`, `127.0.0.1`, `::1`) are not read. The guide's page "Open from
  another app" says how.
- **Security:** this adds a third exported component, `OpenClusterActivity`. It needs no permission, takes no web links,
  reads one list of `https://` addresses and nothing else, sets no result, and keeps the request in memory for at most
  a minute; a lock drops it. It reads the addresses with a class loader that loads nothing, so no object of the other
  app is built in pock8s. It can do no more than the launcher: bring pock8s to the front behind its lock. The release
  manifest check now also refuses links (`BROWSABLE`) on any component but the sign-in link.
- Not yet tried on a device or together with poctos.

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
- **The object changed, or appeared, since your preview**: nothing is sent, and **Preview again** shows the new diff.
- Every object's status stays in the list (new, changes, no change, applied, conflict, failed, unknown), each with a
  sign and a word. The manifest is never stored: after Android ended pock8s, the screen says so and points at the action log.
- Checked against a real cluster (k3s 1.37): the dry run and the apply send the same bytes, conflicts, stale and new
  objects, a namespace and a CRD before what they hold, production's window, and every kind of refusal below.
- A missing permission names the one the server checked: `create` for an object that does not exist yet, `escalate`
  for a role that grants more than you hold, `bind` on the role a binding names. A namespace that does not exist, and
  that no object of the manifest makes, is named as such instead of "The object does not exist".
- Not yet: a Secret's values cannot be applied from a manifest. The screen has not been seen on a device yet.

## Refusals by admission

- When an admission webhook or a policy refuses a write, every screen says so as one refusal with its name and its
  words, whatever status it answered with: a webhook's 403 is no longer shown as a missing permission, and its 409 no
  longer as a change by someone else, so nothing offers to rebase or to take fields over. Edit YAML now says whether
  the dry run or the save was refused, and a refusal that names no field no longer leaves the editor without a word.
- A 403 is a missing permission only in RBAC's own words, or without any. Pod Security, a resource quota, a limit
  range, a namespace being deleted or a proxy are shown as "The cluster refused it" with their words, on every write;
  only a webhook or a policy is called admission control.
- A webhook that refuses with 401 is shown as its refusal, no longer as "The cluster rejected the credentials". With an
  OIDC sign-in the client library still renews the sign-in on that 401 and may send the write once more.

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
- If pock8s locks while a picked file is still being read, for a kubeconfig or a manifest, what was read is dropped
  instead of being handed over behind the lock screen. **Add a cluster** says "Reading" while the file arrives, and a
  file that has not arrived after 30 seconds counts as unreadable instead of holding the screen.
- The import's review shows each context's server in full, on as many lines as it takes; a long address was cut
  short before.
- Once you allow the camera, an earlier refusal is forgotten: if you take the permission back later, or a one-time
  permission runs out, a refusal counts as a first one again.
- **Security:** no new permission, component or flag. The scanner, which was already there and not exported, now has a
  secure window set by itself, closes when it stops, and opens only while the import waits and the app is unlocked.
- Not yet tried with a camera: the sizes that read were measured on rendered pictures, not on a phone.
