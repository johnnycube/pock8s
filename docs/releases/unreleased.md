<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

## New

- **Terminal.** **Shell** on a pod or on one of its containers opens a shell in the container, with a key row for
  `ESC`, `TAB`, `CTRL`, `ALT`, the arrows, `|`, `/`, `-`, `~`, `HOME`, `END`, `PGUP` and `PGDN`. Ctrl and Alt hold for
  the next key. The terminal follows the size of the screen, keeps 5,000 lines to scroll back, changes its text size
  with a pinch, and runs `vi`, `less` and `top`. Copy takes the lines on screen as a possibly secret copy; Paste is a
  button, text the keyboard inserts at once with a line break or a control character counts as a paste, and text with
  several lines is shown first, its first six lines with "First 6 of N lines" when there are more, and sent only when you say so. A shell is a write: on a cluster
  behind a write window, and on every production cluster, it needs the window and the container's name typed (`api`, not the pod's generated name), and every shell opened is in the action log,
  never what was typed. The shell ends when you leave the terminal, when pock8s locks or goes to the background, and
  when the window closes; it never reconnects by itself, and only a tap opens one. See "Terminal" in the guide.
- **Port-forward.** **Port-forward** on a pod or a service forwards a port on the phone to a port of the pod, so a
  browser or another app on the phone reaches it at `127.0.0.1`, never from another device. Pick one of the ports the
  pod declares or type another, and a local port or none for a free one; a service goes to its oldest ready pod. A
  forward is a write: on production it always needs the write window to start, also on a cluster set to write
  without one, and the pod's port typed, and every forward started is in the action log, never its traffic. The
  window only lets it start: it keeps running when you switch to another app and when the window closes, behind a
  notification with **Stop**; it ends when pock8s locks (also when the phone slept past the lock timeout), after 30
  minutes at the latest, and when you stop it. **Activity** lists every forward with its address, **Copy address**, **Open**
  and **Stop**, how many connections are open and why one ended. At most five run at once. Without permission for
  notifications a forward stops when pock8s leaves the screen. See "Port-forward" in the guide.
- **Licences in the app.** **Licences** in the About section of Settings lists pock8s, its fonts and the libraries, each with its licence, and shows the full
  text of each, with the notices of pock8s and kube-kmp. The texts are part of the app; nothing is loaded from the network.
  On a tablet the text opens beside the list. The build checks the list against the libraries of the release, so a
  library cannot ship without an entry. See "Licences in the app" in the guide.
- **Write window for every cluster.** A cluster stays read-only until you open a write window for it: tap the cluster
  chip, then **Open write window**, and confirm with your fingerprint or device credential. Every cluster you add
  starts behind a window and is treated as production, and a context name pock8s does not recognise is now suggested
  as Production instead of Lab; pick Lab or Development for a homelab cluster that skips TLS verification. The window lasts 10 minutes, its time left shows in the cluster chip, and it closes
  early from the same picker, when pock8s has been in the background for about a second, on every lock and on every
  new start. The standard actions need it, and so will the YAML editing of 0.3.
- **Standard actions.** A row's actions and the object's detail now change the cluster: **Scale**, **Restart**,
  **Pause rollout** and **Resume rollout**, **Undo rollout** to an earlier revision, **Cordon** and **Uncordon** a node,
  **Suspend**, **Resume** and **Run now** for a CronJob, **Edit labels** and **Edit annotations** (`key=value` sets,
  `key-` removes), and **Delete** with the choice of what happens to the objects it owns. Each one reads the object
  first, asks before it sends, and stays disabled with the missing permission when your role may not run it. Deleting
  a Deployment, a namespace or anything a controller does not recreate first asks the server for a dry run and then
  for the object's name, and so does a scale to 0 on production. A pod counts as recreated only when a ReplicaSet,
  StatefulSet or DaemonSet controls it. A delete sends only if the object is still the one pock8s read, with no new
  finalizers, and an undo only if the deployment is not paused and the revision still belongs to it. See "Standard actions" in the guide. Drain and the YAML editor come
  later; the command palette does not run write verbs yet.
- **Exec and port-forward count as writes**, per cluster, in the cluster's settings. Turning it off asks for your
  fingerprint or device PIN and is recorded in the security log. It does not apply to a production cluster: there
  they always count as writes.
- **Action log.** Every confirmed write and dry run will be recorded on the phone with time, cluster, identity, verb,
  object and result, never with what was sent. A write that goes out is recorded as started before it leaves, so a
  write cut off by a crash still shows. A write whose answer never comes back is not called a failure: pock8s says
  "Outcome unknown: check this object before trying again" and offers no retry, because the cluster may have applied it.
  Settings shows how many entries it holds and exports them as a CSV file where you choose.

## Under the hood

- A shell opens only through the write gate: the exec port takes nothing but a single-use ticket, the gateway claims
  it before anything else, and an open shell is bound to it, so a lock, the background or a closed window ends it.
  The architecture tests now also prove that only the exec use case reaches the exec port.
- A port-forward starts only through the write gate in the same way: the port-forward port takes a single-use ticket,
  the gateway claims it, asks it once more right before it listens and binds `127.0.0.1` only, and the architecture
  tests prove that only the port-forward use case reaches the port. The app gains three Android permissions for it:
  `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_SPECIAL_USE` for the service that keeps forwards running, and
  `POST_NOTIFICATIONS` for its notification. The service is not exported.
- One gate for every write: a write reaches a cluster only with a single-use ticket from the guard, checked once
  more right before each request leaves, also after the reads some actions make first, so a lock or a closed window
  in between stops it, and every delete waits five
  seconds in which it can be cancelled. The confirmation sheet, hold to confirm (timed, so animations off cannot
  shorten it, and also by holding Enter or Space), typed confirmation, dry-run preview and the delete and undo
  snackbars are ready for the screens that write. Names of the cluster on their buttons, in their titles and in what a
  screen reader hears show hidden and direction-changing characters as their code points, and a write that names a
  blank object is refused, so a typed confirmation can never be answered by an empty field.
- One write authority: every write ticket names the guard that minted it, and the gateway sends only tickets of the
  app's one guard, which reads each cluster's protection from its own settings, never from the caller. Write tickets
  and their kin can no longer be built outside the core, also not through a type alias, and a build test compiles the
  forgeries a review found and checks that the compiler refuses each one.
- One write channel: every write, shell and port-forward now leaves through one module, built once with the app's one
  guard. Before a request goes out it checks that the guard issued the ticket, and that the server the app's connection
  code reports for the session has the address, TLS server name and trust (the CA, or verification off) you confirmed.
  A cluster whose server or trust changed after you confirmed sends nothing and tells you: "The write would have gone
  to another server than the one you confirmed. Open the cluster and confirm again."
- Writes go out through kube-kmp 0.3.1's writer, the only part of the library that can send one, and only the write
  channel can compile against it. The library asks pock8s right before each attempt leaves, after every wait and before
  every shell and every connection of a port-forward, and pock8s says yes only while the ticket holds and the request
  is exactly the one you confirmed, to the server you confirmed. A lock during a wait or a retry sends nothing more, and
  a port-forward's next connection after a lock or after its 30 minutes is refused at once.
- A write stopped that way says why: "Not sent: the app locked or went to the background, the write window closed, or
  the confirmation ran out before it went out. Nothing was sent." The action log records it as refused with `LAPSED`,
  apart from a refused confirmation (`TICKET_REFUSED`).
- The trust pock8s compares before a write is now the one the connection really uses: kube-kmp 0.3.1 reports the
  certificates its TLS stack read from the cluster's CA bundle, and pock8s compares them with the ones it reads itself.
  A CA bundle with blocks that only the TLS stack reads (`X509 CERTIFICATE`, `TRUSTED CERTIFICATE`, PKCS #7) is now
  refused for writes as "The write would have gone to another server than the one you confirmed", where kube-kmp 0.3.0
  could let the write go. Reads are not affected, nor is a bundle of plain `CERTIFICATE` blocks only.
- A write gets the strictest protection of every cluster entry of the same server, so a second entry marked Lab cannot
  be a weaker way to write to a production cluster. See "Read-only and admin registrations" in the guide.
- The compiler now rejects any suppression of its visibility errors, and the architecture tests read through string
  templates, backticks and aliases, so a write or a ticket cannot be hidden from them that way.
- The architecture tests now read every Kotlin file outside the tests and the build logic, so a source folder added by a
  build file cannot hide code from them, and a build file may no longer add one. The reflection rule also catches
  `.classes` and `nestedClasses`.
  `check` now also asks Gradle which folders main code is built from and fails for one the tests skip, such as a source
  set named like a test.
  The reflection rule also refuses the `Class` and `KClass` types, `ServiceLoader` and service files.
- The database moves to schema 4 (the action log and the exec setting); existing clusters keep exec counted as a
  write.

## Fixed

- **Copies leave out terminal control codes.** A log line can hold escape sequences that colour, retitle or hide
  text, and a carriage return that lets the rest of a line overwrite its start. pock8s 0.1.5 and earlier copied them
  as they were, so pasting a line into a terminal could act on them. Now every copy, from a Copy button or of text you
  select, leaves out the control characters other than tabs and line breaks; a carriage return on its own becomes a
  space. Text you select is also copied without the invisible marks pock8s draws around a value.
- **Selected text stays in pock8s.** The menu of selected text offered Translate and other apps that process text, and
  Android's smart selection sent long-pressed text to the system's text classifier. Both handed cluster data to
  another app, without the sensitive flag. The menu now offers **Copy** and **Select all**, in a text field also
  **Cut** and **Paste**, and smart selection is off.
