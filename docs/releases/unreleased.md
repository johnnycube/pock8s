<!--
  Draft for 1.0.0, the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

pock8s is an Android app for people who run Kubernetes clusters and know `kubectl` and k9s. You look after your clusters with it from
a phone or a tablet, and change them only inside a write window. 1.0.0 is the first release made in public: the source is public,
and anyone can download the APK.

**pock8s can change and delete things in real clusters. You are responsible for what you do with it.** Try it on a non-production
cluster first, and use read-only credentials unless you need more. pock8s is provided as is, without warranty. It is developed with the
best intentions and with security in mind, but no guarantees are given. It is an unofficial app, not affiliated with or endorsed by the
Kubernetes project.

## What it does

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
- Not in the Play Store or on F-Droid. Google Play is planned after 1.0, F-Droid is to follow later.

The rest of these notes says what is new since 0.4.0, the release before. "Known problems" is near the end, "Install and verify" is last.

## Added

- **Descriptor columns in lists.** A kind with a descriptor, such as Flux's kinds, shows the descriptor's columns after
  the server's, sorted as numbers or ages where they are, with its name under the filter field. A broken descriptor,
  or one written for other versions, leaves the server's list under a row that names the problem. Descriptor aliases
  work in the palette. Not yet tried on an emulator or a device.
- **Descriptor sections and relations in the detail.** Flux's Kustomization and HelmRelease show their reconcile or
  release fields and their relations at the top of the overview: a Kustomization's source and its inventory, a
  HelmRelease's source. Each target says whether it was found, is missing, is forbidden to you (with the permission and
  its check to copy), could not be looked up or was not looked up and why; a found one opens its detail. pock8s reads
  only the names of the objects for this, never their content or annotations, at most 8 lists per detail and at most
  every few seconds. What a descriptor adds stands in a frame with its name. A broken descriptor shows a banner over
  the usual overview. Not yet tried on an emulator or a device.
- **Safer descriptor actions, ahead of their buttons.** Behind the scenes, a pack's action (such as Flux's Reconcile) is
  now read from the object as it is right then, rendered once, tried as a dry run and sent exactly as tried. A patch of
  an object's status and the creation of a cluster-wide object, of a Secret or of anything that runs pods always ask for
  the typed name. No action can create or change a role, a role binding, a service account, an admission webhook or
  policy, a flow schema, a priority class, a runtime class, an API service, a custom resource definition, a certificate
  request or a Secret. An action sends nothing once its
  object was deleted and created again under the same name, or after the app locked since its preview. Actions of descriptors you import never run.
- **Actions from the Flux pack.** An object's detail lists its pack's actions under **From the Flux pack**, only those
  for its current state. One the cluster does not allow, or whose permission it could not check, has a lock, and a
  tap says which permission its call needs, with **Copy check**; it never runs from there. A screen reader says
  **Not available** and the reason, and a double tap opens the same hint. A denied standard action of the detail
  answers a tap the same way. When the cluster allows the action later, the hint closes. The confirmation shows the call in a **Call**
  block: verb, kind, object, namespace, content type and the body exactly as sent. The button opens only after the
  server accepted the call as a dry run; after a lock, the background or 10 minutes pock8s asks for the dry run again.
  Flux's Reconcile, Suspend and Resume confirm on the sheet's button, held for a second on production or behind a write
  window, when the call is exactly the one reviewed for it; anything else asks for the typed name. The action log and its CSV export name the pack and action of each
  entry, with the SHA-256 of the pack, in a new column `origin`. Not yet tried on an emulator or a device.
- **The cert-manager pack.** Certificates, certificate requests, issuers and cluster issuers get columns, health,
  sections and relations: a certificate's expiry and renewal time, its revision, why its last issuance failed, its
  issuer and its Secret; a request's certificate, revision and issuer; an issuer's CA Secret. A certificate past the
  renewal time cert-manager set for it shows **Warning** (one without a renewal time, within 15 days of its end), an
  expired one **Failed**. **Renew** issues a
  certificate again as `cmctl renew` does, also right after a failed issuance; it changes the certificate's status, so
  it asks for the typed name. Checked against cert-manager 1.22. Not yet tried on an emulator or a device.
- **The CloudNativePG pack.** Clusters, backups, scheduled backups and poolers get columns, health, sections and
  relations: a cluster's ready and total instances, primary, phase and PostgreSQL version, its last backups and WAL
  archiving, its primary pod, services and Secrets (by name only); a backup's phase, method and error, its cluster and
  the scheduled backup that made it (by the operator's label, whoever owns the backup); a pooler's phase, cluster,
  deployment and service (by name only, so a pooler named like its cluster's service links to that service, and its health need not show the clash). A cluster in a switchover or a
  restart shows **Progressing**, one failing over, with a failed backup or failing WAL archiving **Warning**, one the
  operator cannot go on with **Failed**, and a hibernated one **Suspended**. **Backup now** creates a backup named after
  the cluster and the time, by the cluster's backup method, and confirms on the dry run's diff; **Restart**, **Hibernate** and
  **End hibernation** ask for the typed name. Checked against CloudNativePG 1.31 and its Barman Cloud plugin 0.16. Not
  yet tried on an emulator or a device.
- **The Argo CD pack.** Applications, application sets and projects get columns, health, sections and relations: an
  application's sync and health status, target and synced revision, destination and project, its source or sources,
  sync policy, last operation and first condition; its project, destination namespace, the application set that made
  it and its resources. An application that is degraded, cannot be compared with git or whose sync failed shows
  **Failed**, one rolling out or syncing **Progressing**, one out of sync or with missing resources **Warning**, one
  with a paused workload **Suspended** (but **Failed** when its sync or comparison failed as well). **Refresh**,
  **Hard refresh** and **Sync** ask for the typed name; a **Sync** confirmed after the application changed (Argo CD
  started a sync of its own, say) is refused, never merged into it. Checked against Argo CD 3.6. Not yet tried on an emulator or a device.
- **The Cilium pack**, read-only. Network policies (namespaced and clusterwide), endpoints, nodes, identities and load
  balancer IP pools get columns, health, sections and relations: a policy's validity as Cilium's operator checked it,
  with its message, the endpoints it selects, and the first entry of each of its rule lists (deny rules included) as
  text; an endpoint's state, identity, addresses, node IP and named ports, its pod, identity and service account; a
  node's addresses and pod CIDRs, and its node; an identity's namespace, app and service account; a pool's free and
  used addresses. An endpoint that is ready shows **Healthy**, one being created or waiting for its identity
  **Progressing**, one not ready **Failed**, one whose policy Envoy rejects **Warning**; an invalid policy, a node the
  operator could not give pod addresses and a pool that overlaps another show **Failed**. An IPv6 pool's address
  counts show exactly and sort by their value, also beyond what 64 bits hold. An endpoint's identity link finds its CiliumIdentity only where
  Cilium allocates identities as CRDs, its default. No actions. Checked only against the CRDs of Cilium 1.20, with
  objects written from them, not against a running Cilium. Not yet tried on an emulator or a device.

- **Your own descriptors.** Settings › **Your descriptors** imports a descriptor file (UTF-8, at most 256 KiB and 16
  descriptors) and lists your files. A file is checked whole first; one with a problem is not kept, and each problem is
  shown with its line. A file that passes changes nothing until you confirm it in a trust prompt that shows what it
  would do: the built-in descriptor it replaces, its columns, health, sections and relations, and its actions with
  their calls, which never run. Cancel removes it; a file not yet confirmed, also after pock8s closed, stays listed as
  not trusted and is never used. A changed file asks again. Import, confirmation and removal go to the security log
  with the file's SHA-256. In an object's detail, the frame of your descriptor says **Yours:** with the file and the
  built-in it replaces. A heading that only looks like one of the app's sections, for example with a Cyrillic letter,
  says **(descriptor)** too. Not yet tried on an emulator or a device.

- **Helm releases.** **Helm releases** in the namespace and kind pickers, or `helm` in the palette, lists the releases
  of the namespace, or of all: status, newest revision, number of revisions and when it changed, read from the labels
  of Helm's storage Secrets only; without `list` on Secrets it says which permission is missing. A release shows its chart, app version, description, hooks and history, its manifest
  with every value of a Secret sealed, and the diff of two revisions. A manifest pock8s cannot seal for sure (larger
  than 512 KiB or 100 documents) is withheld whole, with the reason. The values, the notes and the chart's defaults are
  shown only after you verify again, for two minutes, as YAML, and the reveal goes to the security log. pock8s sends no
  rollback: it gives you the `helm rollback` command to copy, and says when Flux or Argo CD applies the release.
  Releases of Helm 3 and Helm 4 alike, kept by Helm's default Secret driver. Not yet tried on an emulator or a device.

- **Search across clusters.** In the palette, plain text has a switch **Search in: This cluster / All clusters**. With
  all clusters, pock8s looks for the name in common kinds of every cluster and shows a row per cluster: what it found,
  whether it read only the first 200 of a kind, a cluster that is not reachable or lets you list nothing. A cluster that
  needs you to sign in says so; the search never opens a login by itself, and never trusts a server you have not
  confirmed yet. Not yet tried on an emulator or a device.

- **CPU and memory from metrics-server.** Node and pod lists show each row's CPU and memory as `kubectl top` prints them,
  in the table as two columns. The overview of a node, a pod, a Deployment, StatefulSet, DaemonSet, ReplicaSet or Job has
  a **Usage** section: the values, their share of the requests, limits or allocatable where they are set, and a small line
  of the last reads, which a screen reader reads out as lowest, highest and current value. pock8s reads usage every
  20 seconds only while such a screen is open, keeps the last 30 reads in memory only, and forgets them at the lock. When
  metrics-server is not installed or not available, pock8s says so and why, with `kubectl get apiservice
  v1beta1.metrics.k8s.io` to copy; it never shows that as zero. Usage needs `list` or `get` on `nodes` and `pods` of
  `metrics.k8s.io`; without it, it names the permission like everywhere else. When metrics-server restarts or sends an
  answer pock8s cannot read, the last values stay with their age and fresh ones follow by themselves. A value pock8s cannot
  read is named, never shown as zero, and a workload with such a pod shows no sum. Checked against `kubectl top` on a k3d
  cluster. Not yet tried on an emulator or a device.
- **Sort by CPU and memory.** The node and pod lists sort by usage: tap **CPU** or **Memory** in the table's header, or
  choose it in the sort menu on a phone. The largest comes first, a second tap turns it round, and rows without a value stay
  last. Not yet tried on an emulator or a device.
- **Prometheus charts.** The overview of a node, a pod or a workload shows CPU and memory over the last hour, and a
  workload's restarts in that hour, from a Prometheus in the cluster. This is on for every cluster, also those you already
  have: when you first open such an overview, pock8s lists the cluster's Services by the labels of the common installs
  (kube-prometheus-stack, the Prometheus Operator, the prometheus chart, VictoriaMetrics' single server from its operator),
  and when there is exactly one it asks it a query that names nothing, then reads it. Anyone who may create a Service can set
  those labels, and the queries name what you open, so choose **Custom** on a cluster where others may create Services; the
  line above the charts always names the Service. When there are no charts, a warning says why: nothing found, not allowed
  (with the permission), no answer, or several found, of which pock8s reads none until you choose. **Set up** opens the
  cluster's settings, where you choose **Automatic**, **Custom** with a namespace, Service, port and path prefix of your own,
  or **Off**, which sends nothing. **Don't show again** hides that warning for the cluster. pock8s reaches Prometheus only
  through the API server's service proxy, with your sign-in, sends only its built-in queries, once a minute while the
  overview is open, and keeps no answers. It needs `get` on `services/proxy` for that Service, and `list` on `services` to
  find it. A 401 or 403 of a proxy in front of Prometheus is shown as Prometheus refusing, not as a sign-in or permission
  problem. Nodes fall back to node-exporter where cAdvisor's node series are missing, as kube-prometheus-stack drops them,
  found through kube-state-metrics also where a node's name is not its hostname. You cannot type a query. Checked against a
  small Prometheus on a k3d cluster. Not yet tried on an emulator or a device.

- **Add a credential again.** After a reset of the vault a cluster says **This phone no longer holds this cluster's
  credential**. **Add credential** takes it from a kubeconfig with the same server, or lets you type a token. The
  cluster and its settings stay.
- **Rows and keys.** **Settings > Rows and keys** has two sizes. Compact, the default, is what you know; Large makes every row
  of a detail, foldable YAML line, log line and terminal key at least 48 dp high, and the keys 48 dp wide as well.
- **The terminal with a screen reader or a keyboard.** New output is announced once it stands still, each line can be read by
  itself, and a double tap or **Show keyboard** under **Actions** opens the keyboard. Output that came while a picker, the
  command palette or a question was open is not read out; one sentence says so when that has closed. Ctrl+Shift+Tab and
  Ctrl+Tab leave the terminal; Tab still goes to the shell. The maintainer used the terminal with
  TalkBack on a phone and found nothing to fix.
- **Follow** is a chip in the toolbar of a log that pauses and follows. A line the keyboard or a screen reader is on pauses the
  log and stays in place. The log is one stop for Tab, and the arrows, Page up, Page down, Home and End move in it. A source
  that stopped is announced.
- **Confirm it is you.** The key of a client certificate works for 15 minutes after you unlock pock8s or the phone.
  After that a new connection failed as if the server were not trusted. Now pock8s says that the phone must confirm
  that it is you, and connects again after the prompt.
- **Type the name instead of holding.** In a cluster's settings, **Confirming a write** offers **Type the name** for the
  writes that ask you to hold a button for a second. You then type the object's name, or the number of objects. Holding
  stays the default, on production clusters too, and what always asked for the typed name still does.
- **More time where you need it.** A login in the browser and a request of another app to open a cluster now follow
  **Time to take action** in Android's accessibility settings: a login has 5 minutes and up to 8, a request one minute
  and up to two. The lock waits exactly as long as the login. Not yet tried with the setting on a device.
- **Close in the command palette**, at the end of its field, for a screen reader or a switch.

## Changed

- **One login for clusters that share it.** Clusters with the same OIDC issuer, client and scopes now use one login,
  and pock8s says so. Before, two such clusters could be stored with a login each and still use one session, so a
  token could reach a server that only the other login was allowed for. If you have such clusters, log in once more
  after the update; pock8s asks before the login goes to a server the kept login was not allowed for. Its local
  security log says which clusters were joined.
- **No OIDC login without verified TLS.** A cluster that skips TLS verification can no longer be added with an OIDC
  login. It could never connect.
- **A tap under another app's window is refused.** The confirmations, the actions that run at once and the buttons that
  reveal, trust or allow something refuse a tap while another app draws over pock8s, and say so.
- **Password managers are not offered tokens and keys.**
- **Lists across all namespaces** name the namespace of each row, and a tablet sorts by it.
- **The Helm pages say how old their answers are**, for example "Answers from 12m ago", and a release's page has **Refresh**.
- **The server's name in a certificate.** The import review and the server review show the kubeconfig's
  `tls-server-name`, and the server review says what to do when the cluster's CA was renewed.
- **Screen readers.** The YAML editor and the port forward announce their outcome, Home the result of a check, and a form an
  error under a field, a forward's ports included. Ages,
  restarts, ready counts, CPU, memory and times left are spoken in words, such as "17 restarts, last 5 minutes ago" for
  `17 (5m31s ago)`. Titles are headings, the search fields keep their name
  while they hold text, and the environment is named wherever the screen shows only its coloured square. States are no
  longer said twice.
- **Text in the terminal** is always readable on its background: a colour a program chose that falls short of 4.5:1 is made
  lighter or darker, dimmed text included.
- **Frames and bars in the terminal** are drawn by pock8s itself, not by whatever font the phone has for them, so lines meet
  and bars have no gaps, on every device alike.
- **Rows and keys that were too low** are a little higher: log lines, the terminal's keys and the command field of a wide
  window.
- **Keyboard focus** has a ring that is easy to see, also on the button you hold, returns to the control that opened a sheet,
  and stays on a list's row when its object opens beside the list.
- **The environment of a cluster is written out** in the cluster picker, in the palette and in the cluster list on a phone, and the
  squares and marks beside the names grow with the font size.
- **An open sheet has the screen to itself.** While a sheet, a picker, the command palette or a question is open, a
  screen reader and the keyboard no longer reach what is behind or beside it, Tab goes round in it, and of the app's keys
  only Esc acts. A write that still waits to be sent can be cancelled beside a screen's own sheet by touch and with a
  screen reader; with a keyboard, or under a picker, the palette or a question, close that first.
- **A screen that opens is read from its title**, and the keyboard's focus is there too. Back returns to the row or the
  button you came from, and after a sheet or the command palette a screen reader is back where it was.
- **A table stays a table beside an open object.** On a tablet of 1280 dp a list of pods with their usage takes the room
  its main columns need, and the detail keeps at least 360 dp. On a narrower one or with large text the list still changes
  to the phone's rows, and the row you opened stays in view.
- **A row's actions in large text.** The state stands under the object's name, which no longer breaks within its words
  beside it.
- **Remove cluster** stands at the end of a cluster's settings.
- **The QR scanner** has a **Close** button and says what helps when nothing was read.
- **What to do next.** A screen that shows only a failed connection or refused credentials says what to do, and a new
  forward says that the lock ends it.
- **The built-in packs' SHA-256**, which the action log shows as the origin of a pack's action, is new for all five packs.
  Only comments in the pack files changed; the packs do the same as before.

## Colours

- **Neutral greys and Kubernetes blue.** The blue-grey background and the violet are gone. pock8s is grey without a
  tint, with one blue of its own; poctos gets the same greys with petrol.
- The blue is used sparingly, so it is not taken for the blue of "in progress": on the main button of a screen, the `:`
  button, what is selected, the focus, the cursor and progress. Headings, links, field names and icons are now plain
  text colour.
- Text actions such as **Show all**, **Manage** and **Dismiss** are underlined. Actions inside a row, such as
  **Copy check** and **Show**, have an edge.
- Chips, text fields and outlined buttons have a clearer edge, at least 3:1. A selected row has a bar at its edge, and
  a selected chip a thicker edge.
- The cluster, namespace and kind you are in has the same tint and bar in its picker.
- Booleans in YAML and in the overview are plain text colour, not amber or red: a value is neither a warning nor a
  failure. The tag of a log source is plain text colour beside a bar in the colour of the source.
- A log source that reconnects says **Reconnecting** on its chip.
- **Words that were too faint are readable** in every theme, at 4.5:1 or more: the hint on a button you hold, and its words
  while the fill runs under them; the last known rows of a cluster that did not answer, on Home and in a list; an
  action you may not make, which has a lock in an object's detail; and the selector over a list you opened from another
  object. The stripes that mark production stand out more.
- **The rows of the namespace you just left** stay faint while the new one loads, so that they do not pass for its rows. The
  bar that says something loads now runs over them from the start, and a screen reader announces what is loading, once,
  also while **My access** is refreshed and when a screen opens with placeholders.
- **Discard** in the question before a draft is lost is a red button.
- **A new logo and app icon.** The 8 and its green dot stay. They now stand on a blue circle instead of a violet shape
  with seven sides, and the app icon is blue to its edge.

## Documentation

- The README and the website say what pock8s can do to a cluster, that you are responsible for it, that pock8s is provided as
  is, without guarantees, and that it is unofficial.
- The source is public at [github.com/johnnycube/pock8s](https://github.com/johnnycube/pock8s), under the Apache License 2.0. The website
  links to it, bugs and ideas go to its issues, and security problems can be reported there privately. Obtainium needs no GitHub token.

## Licences

- **Licences** has a row for libyuv, which is part of the camera library, with its BSD licence, and the row of SQLCipher says
  that it contains database code of Android, under the Apache License 2.0. Both were missing.
  SQLCipher's row shows both of its notices.
- The intro of **Licences** and its page in the guide say that pock8s is provided as is, without warranty, as the README
  and the website do. The intro also names the address of the source.

## Building and releasing

- The encrypted database runs on SQLCipher 4.22.0 with SQLite 3.55.0, which fixes nine known faults in SQLite. Nothing
  pock8s does with its database reaches them. The database file and its key stay the same.
- The Kubernetes client library, [kube-kmp](https://github.com/johnnycube/kube-kmp), is public too. It comes from Maven Central,
  in version 1.0.0, checked against checksums in this repository. The app builds from this repository alone. Releases up to 0.4.0
  built the library from a checkout beside it.
- `releaseApk` signs only with the keystore that `POCK8S_RELEASE_KEYSTORE` names. The build no longer looks for one in a folder
  of its own; without the setting `releaseApk` stops and says why (`docs/RELEASING.md`).
- GitHub builds the APK of a release from its signed tag, and the maintainer signs that very file on their own computer with
  `scripts/release.sh`. The signing key is no longer on GitHub (`docs/RELEASING.md`, "The release script").
- A build type `minified` runs the release code on an emulator, under its own application id and with the debug signature.
  `verifyMinifiedIsRelease`, part of every build, fails unless its APK holds the same code as the release APK
  (`docs/RELEASING.md`, "The minified check").

## Fixes

- **A confirmed write is finished without its screen.** Leaving the screen no longer cancels a delete you confirmed or loses the answer
  of a write: the countdown with **Cancel**, a request on its way and its outcome show at the bottom of every screen.
  While the on-screen keyboard is open they stand above it. Locking pock8s or going to another app still stops what was
  not sent, and pock8s says so.
- **A cluster's texts can no longer crash a screen.** An object with a repeated condition or finalizer, a field whose name
  holds a dot, a crafted Event, or a server that gives an object, a Helm revision or an Event twice closed the app when
  it was opened.
- **A server's message is always shown as text of the server**, with invisible characters marked and its length limited:
  on Home, over a Secret's values, in the message after a failed jump and on a Helm release's values.
- **Long diffs no longer hold up the phone.** They are drawn in parts.
- **A forward's notification** shows as soon as you allow notifications, also for the first forward, so **Stop** is at hand
  outside pock8s.
- **Pasting a very large kubeconfig** no longer freezes the app. The field says how many characters were pasted.
- **Forms for clusters.** A CA or client certificate over 64 KB is refused with a message instead of being cut without a word,
  and such a message is brought into view above the keyboard.
- **Prometheus charts** show each value at its time: a few minutes of data no longer fill the whole hour, and a gap is a gap.
  In the settings, **Custom** says when no Service is entered yet, the answer of **Save and check** is brought into view, and
  an HTTP 404 points at the path prefix.
- **Large text in lists.** The rows of a list, the dock and the chips grow instead of cutting their text off, and the dock
  keeps the namespace. On Home a phone no longer cuts the age of old news or a long cluster name.
  **My access** gives the namespace and its switches lines of their own.
- **Large text around the lists.** The rail and the breadcrumb of a wide window grow with the text, and so do the icons in
  buttons. Home writes "Read-only" and "TLS not verified" in words, and the sheets of a log cut no names.
- **Scrolled back in the terminal,** new output no longer moves the lines you read.
- **No health where there is none.** A kind without health, such as a ConfigMap, no longer says Unknown. An object's
  detail shows the same health as its row in the list.
- **An unreachable cluster.** Its list keeps its rows and offers **Retry** once pock8s stopped trying by itself. A detail that
  never loaded no longer claims to show the last known state.
- **A relation that could not be read is asked again** by itself after a passing fault, and so is one that was not found:
  when the object changes, and about once a minute.
- **A browser login that ran out while Android had pock8s paused** no longer keeps the app open: it locks when you return.
- **Open on a forward's address** no longer closes the app on a phone without a browser.
- **Notices on the pages for clusters** stay visible while the page scrolls. When you enter a cluster by hand, **Add
  cluster** brings the first field that is missing or wrong into view.
- **Texts that were wrong.** The palette says where to reconcile, suspend and resume Flux objects, removing a cluster says
  that its log lines stay, a changed CA names **Review server**, and a descriptor file that is too large is told the
  real limit, 256 KiB.
- **PodMetrics, NodeMetrics and ComponentStatus no longer look like a lost connection.** Their lists said
  "Reconnecting" and "Unreachable for a few seconds. Showing the last known data." for as long as they were open, and
  asked the cluster again and again, which on a slow mobile network looked exactly like a bad connection. The cluster
  lists these kinds but does not offer live updates for them, and answered every attempt with 405. Now pock8s asks
  discovery first: such a kind is listed once and then every 30 seconds while its list is on screen (never in the
  background or while the app is locked), with the note **This kind cannot be watched; pock8s refreshes it every 30 s**
  and a **Refresh**. Its detail is listed by name the same way. A kind the cluster does not list at all, such as
  TokenReview, says **The server does not allow listing TokenReview.** and asks nothing, and a 405 of a read says which
  request the server does not allow, for which kind, without a Retry, and is not tried again by itself. **Retry** after
  any other failure of a list or detail now asks the cluster again instead of showing the same failure, at once also
  for a list that could not be reached, and on every screen that shows it. Not yet tried on an emulator or a device.
- **A log whose connection died goes on.** A connection that died without notice looked like a quiet container. pock8s
  usually notices within about a minute and says so in the log; where the connection cannot be checked (plain http, some
  proxies) it quietly asks again after 5 minutes without a line. It goes on from the last line.
- **Logs of quiet and finished pods.** A quiet container's log no longer stops after its sixth lost connection, and the pods of a
  finished Job no longer say **Reconnecting** for ever. Very long lines can no longer use up the app's memory.
- **A login that could not be renewed or read.** When the login provider cannot be reached, a list keeps its rows and
  tries again by itself. When the login on the phone cannot be read, the list says so in place of the rows, with
  **Retry**, and Retry asks again.
- **An identity provider on your LAN.** Logging in there, and renewing the login in the background, asks for local
  network access on Android 17 instead of failing as unreachable.
- **A token that is not one.** A stored token that is empty or holds a character no token has is told as that, not as
  a locked vault.
- **A list that is too large says so.** An answer past what pock8s accepts is never shown in part. The rows from
  before stay, with the reason.
- **A delete behind a proxy's login page.** A proxy can answer a delete with a page of its own that looks like a
  success. pock8s now says that the outcome is unknown.
- **A keystore that does not answer no longer reads as a lost vault key.** pock8s said the stored credentials could no
  longer be decrypted, and offered only **Reset vault**, also when Android's keystore just failed for a moment; and
  some keystore errors closed the app at unlock. Now only Android's own report that the key is gone counts as a loss,
  on Android 11 after a second look; a keystore that does not give the key says so, asks you to lock the phone and
  unlock it with PIN, pattern, password or fingerprint, and deletes nothing. Some phones with Android 12 to 14 need
  that after a face unlock. **Reset vault** is offered only when it still fails after two locks of the phone. The
  write window's verification no longer makes a new vault key when the old one is gone, which locked the vault for
  good.
- **A damaged vault file has a way out.** The lock screen said "Unlock failed" for ever, or the app closed, when the vault
  file was damaged or could not be read. Now it says the file is damaged and offers **Reset vault**, and a file that
  could only not be read just now says so and offers a retry; after three such tries in a row it offers **Reset vault**
  too. After every failure **Unlock** stays the first button; **Reset vault** comes below it when the vault may never
  open again, and is held for a second to confirm, as a write is: a tap does nothing. Too many wrong fingers, a prompt
  that ran out of time and a phone without a screen lock now say so in their own words and never offer a reset, since
  anyone holding the phone can cause the first two. A reset now finishes when the screen rotates, also removes client
  certificate keys a damaged file no longer named, and keeps your clusters. A reset that could not delete everything
  says **The reset did not finish** and can be held again; a vault file that could not be deleted fails it before the
  vault key goes. Not yet tried on an emulator or a device.
- **Your cluster list is no longer lost to a passing fault.** A key store that failed for a moment, or a key file that
  could not be read just then, made pock8s start an empty database and delete the old one, and after the next unlock the
  stored credentials of those clusters went too. Now only a database key that is lost for good (as when the screen lock
  is removed) starts an empty list. The old database is then moved aside, not deleted, and pock8s says that your cluster
  list is gone before it shows the empty one. Not yet tried on an emulator or a device.
- **A database that does not open has its own screen.** A damaged local database, or one pock8s could not read just then,
  closed the app after every unlock. Now a screen says what happened and offers **Try again**; for a damaged database, or
  after three failed tries in a row, it also offers **Reset local data**, which asks first, removes every cluster with
  its credentials and logs, keeps the old file aside, makes a new database key and locks the app. Not yet tried on an emulator or a device.
- **Hold to confirm counts from the press to the release.** The button confirmed when its second was over, so a
  release at 0.92 s that a busy phone handed over late still confirmed. Now only letting go confirms, and only when
  Android stamped the release one second or more after the press; the button says **Let go to confirm** once the
  second is over. A canceled touch or key, a finger that slides off or scrolls, a second finger, another key, a key
  that was held before the button had the focus, or pock8s going to the background confirms nothing. A screen reader's
  long press confirms once, as before. In split screen the touch that switches to pock8s holds too, and a keyboard
  hold right after a touch works even when Android keeps the first key down to itself. A key kept down after its hold
  ended, for example because the outcome on the button changed, has to be let go and pressed again. Not yet tried on
  an emulator or a device.
- **The Flux pack, checked against Flux 2.8.** Every column, health rule, section, relation and action of the Flux pack
  was compared with real Flux objects. A HelmRelease that names its chart with `chartRef` (an OCIRepository or a
  HelmChart) showed no chart, no version and no source. The list's **Chart** and **Version** still show the chart asked
  for in the spec, also for a release that never installed, and a new **Last release** column shows the chart version of
  Flux's newest Helm release, whichever way the chart is named. That release may be a failed one, for example after a
  failed upgrade: the detail shows its chart, version and status beside the chart reference. A **Chart source**
  relation leads to the OCIRepository or HelmChart. A release named by `chartRef` shows no Chart and Version in the
  list, only its last release. A GitRepository can now be suspended and resumed
  like a Kustomization or HelmRelease, and a Kustomization's source may be an ExternalArtifact.
- An import that is interrupted, for example by leaving the screen at that moment, no longer leaves a token or key in the
  encrypted vault that no cluster uses. What an earlier version left there, also a login without a cluster, is deleted after
  the next unlock.
- When a cluster of an import cannot be stored, its login goes too. Before, the next cluster could share it and then had
  no client secret. An import also no longer closes the app when the vault cannot delete an entry, or when the database cannot
  be read or the security log cannot be written.
- A login whose client secret is missing, as an earlier version could leave it, is not shared with a new cluster. Its own
  cluster cannot log in: remove it and import it again. The login screen now says so before the browser opens.
- Importing a cluster that shares a login while the last cluster of that login is being removed no longer leaves the new
  cluster without a login.
- A cluster that shares a login for a server the login was already allowed for no longer loosens that: when the server shows
  another certificate authority than before, pock8s asks again.
- Confirming a certificate authority and allowing a server fail with a message when the security log cannot be written.
  Before, the app closed.
- A local database that cannot be read or written, for example on a full phone, no longer closes the app on the import
  review, the trust screen, the login and consent screen or a cluster's settings (its name and code included), nor when
  you remove a cluster or star one in the cluster picker. The screen says which step failed: the phone's storage, or
  the login, the question to the server, the logout or the reconnection that came with it. A reconnection that fails
  right after a login says that you are signed in. A first CA pin whose login
  consent could not be saved is not kept: the trust screen still offers Pin, and nothing trusts the server until it works.
- Accepting a changed certificate authority is one step. Before, when the login's consent could not be saved, pock8s said
  that nothing was saved but kept the new authority, and the next try did nothing. Now the old one stays, and the trust
  screen offers the change again. Allowing a server for a login no longer says that it failed after it was saved.
- A cluster you enter by hand with a CA fingerprint is stored together with its pin. Before, a save that failed after the
  cluster was stored left it without the pin, and an OIDC login's consent was bound to the pin in a separate step.
- The clean-up after the unlock, and the removal of a cluster, keep the login of another cluster whose stored entry
  cannot be fully read. Before, removing a cluster could log out and delete a login that such a cluster still named.
- When the app locks while the prompt for a write window is showing, the prompt closes, and an answer that arrives just
  after the lock opens no window. Before, the prompt stayed over the lock screen.
- Names and values from a cluster now show the blank braille pattern (U+2800) and the variation selectors as `‹U+…›`
  markers, as they already did for other invisible characters. One emoji or text presentation selector (U+FE0F or
  U+FE0E) right after an emoji is not marked, so ❤️ shows as a red heart; anywhere else, and two or more in a row,
  it is. After a digit, `#` or `*` it is not marked only in a keycap such as 1️⃣, so `8080` with a hidden selector
  after it does not look like `8080`. The YAML editor follows the same rule. A Secret's value with any variation
  selector, an emoji's own included, still says before you copy it that it holds invisible characters. The system's
  confirmation prompt leaves out the blank braille pattern and the Hangul fillers in a cluster's or a Secret's name.
- pock8s no longer trusts a server by itself. Before, the first connection to a cluster you had not pinned yet, from
  Home or from opening the cluster, pinned the certificate authority it saw without showing it to you. Now nothing
  connects to such a cluster: opening it shows **First connection**, where you compare the fingerprint and pin it, and
  Home and the search say **Not trusted yet** with **Review server**. After you pin, pock8s returns to the cluster
  screen that opened the trust screen. Pinning no longer moves a login's consent to a server with another certificate authority.
- With large text, the line under the detail's actions that names a missing permission keeps whole words: **Copy
  check** moves under it. Before, the line broke in the middle of words.
- **"Android's settings" without a backslash.** The lock screen and two other texts about Android's keystore and
  screen lock showed `Android\'s` with a backslash.
- **Failures in words, also in the release build.** When the phone's storage could not be written, a screen said
  "Unexpected failure: Unexpected(message=Saving the redirect failed: SQLiteException)". It now says "pock8s could not
  save this on the phone. Nothing was changed on the cluster." Every other failure has a sentence of its own too. Some
  failure texts, the action log's words for a failed shell or port-forward and the security log's entry for an
  insecure connection were made from the names of the app's classes, which the release build shortens to letters; they
  are written out now.
- **A port-forward connection that was not the confirmed one.** When a connection of a running forward was not the
  request you confirmed, the forward said it stopped when the app locked. It now says **A connection of this forward
  was not opened: it was not the request you confirmed. Nothing of it was sent, and the forward ended.**, and the log
  records `CONNECTION_MISMATCH`.
- **"Nothing more was sent".** When the first try of a write could not connect and the confirmation ran out before the
  second try, pock8s said "Nothing was sent". As the first try had already been handed on, it now says **Nothing more
  was sent**, and the log records `LAPSED_AFTER_ATTEMPT`. A plain lapse keeps its words.
- **Large text on a narrow phone.** At twice the font size on a phone 320 dp wide: a CA fingerprint wraps between its
  groups of four instead of being cut at the edge; Home puts a cluster's code above its name, so the name and the
  version are no longer cut or broken inside a word; the logs show their target on a line of their own and wrap the
  toolbar instead of cutting **Previous** at the edge; an object's detail shows its status beside the namespace, under
  the name, which was cut to a few letters; the Helm list shows "all namespaces" under the title and **Refresh**, where it no longer breaks
  inside the word. A name from the cluster that is cut on its last line of two or more now ends with "…"; Android cut it
  there without a mark, so a long name read as whole.
- **Helm history rows.** On a phone, **Open** and **Diff with previous** now stand under the revision's text in every
  row. Before, a row put them beside the text when they fitted and under it when not, so rows of one list differed.
- **Typing on a phone.** The command palette lost letters typed at a normal pace, so `deploy shop` could end as `deoy `,
  and the filter of a list its last one: the answer to an earlier letter overwrote the field. A field now keeps what you
  type. The same for the fields of a cluster, the ports of a forward, a scale's count, and labels and annotations.
- **A field shows what pock8s takes.** A port field kept a dot or a sixth digit that the forward did not use, and a
  cluster's code a fifth letter that was not saved. They no longer get into the field.
- **Back closes what is open first.** With a row's actions, a log line, the sources of a log, a picker, the palette or a
  question open, the system's Back closes that; the list of objects in **Apply a manifest** too.
- **A phone held sideways** keeps the phone's layout, the dock and two-line rows, instead of the tablet's table with
  twelve narrow columns. The detail, the editor and the review of a change stay in one column too, and a phone's open
  detail stays open when you turn it.
- **Ages in lists count on.** The age of an object, the time since a pod's last restart, an event's **Last Seen** and a
  CronJob's **Last Schedule** stood still until the server sent the row again. They count from what the server said when it
  sent the row. When the phone's clock is wrong, or a custom resource's **Age** counts from something else than the
  object's creation, an age the server wrote to the second (`5s`, `4m12s`) still counts on, and a coarser one (`9h`)
  stays as the server wrote it.
- **The keyboard.** An action's sheet, the shell and its keys stood a dock's height above the keyboard, and the start of a
  port-forward made no room for it. They stand on the keyboard now, and the buttons of a confirmation that asks for a
  name or a port stay in view while you type. In a low window the confirming button stands beside the field from the
  start. When the keyboard or a turn of the phone moves the button after the name is typed, it takes a tap again only
  after it has stood still for half a second.
- **Too long a kubeconfig or token.** Of a pasted kubeconfig over 512 KB pock8s kept the start, and after one more key it
  could be read as if it was whole. A token, a private key or a client secret over 64 KB was cut without a word. Now
  nothing of them is kept, and the field says why.
- **Typing while pock8s saves.** The fields of a new cluster are closed while it is added. A cluster's name typed on
  during its save stays in the field, with **Save** and without "Saved" beside it.
- **The cluster picker** opened with **Open write window** out of view when you had four clusters. The row now stands
  beside the list, always in view, and the picker opens where the active cluster is.
- **A deleted object** "waits for its finalizers" only when it has some; any other says that it is being deleted.
- **The port-forward notification** names both ports first, so Android no longer cuts the local one.
- **A Secret's hidden value** shows its size in bytes, as `kubectl describe` does, not the length of its base64 text.
- **The values of a Secret you only look at no longer stay in memory.** An open list of Secrets kept the annotation in which `kubectl apply`
  stores the whole Secret, and an open Secret kept its values behind the masked ones. Neither was shown, logged or
  written to disk. pock8s now drops these values as soon as an answer of the cluster is read, before it keeps anything.
- **A Secret's annotations are masked** like its values, since tools such as kapp keep a copy of the whole Secret in one. Their keys
  stay visible, **Show** shows one value after the same verification, and **Edit annotations** still sets them; Edit YAML keeps or removes them.
- **Smaller words.** Home says **Not checked** for a cluster it has not asked; a CPU's percentage fits the value beside
  it; "The server answered 503" has no colon without a reason after it; a single hidden row or usage read is counted in
  the singular; a Helm release says how it was applied only when it says so itself.
- **A new sort shows the top of the list.** Before, the list went along with the row that had been first. For the same
  reason a list kept sorted by CPU or memory sometimes opened scrolled away from its top: its rows had come before their
  first values.
- **Tables follow the width.** On a foldable or a small tablet a table squeezed its columns and could show a CPU of
  `85m` as `8`. Now it shows as many columns as can be read, and a phone's rows with the sort menu where the main ones do
  not fit. No value is cut without an ellipsis. While no object is open, a list that needs it also has the room of the
  empty detail pane.
- **A phone held sideways.** The camera no longer lies over the screens, the pickers, the palette and the confirmations.
  With the keyboard open the palette keeps its input and the first suggestion in view. With large text a list's title
  and filter scroll away with the rows; they come back at the top, with a new sort, and when a screen reader scrolls back.
- **The search field of the pickers and the palette's input** stand above the gesture bar.
- **Large text in the pickers, the palette and the cluster list.** Names and recent commands wrap instead of losing their
  middle, and a cluster's code stays on one line, with its server's address under it. The name you type to confirm a
  delete is always shown whole.
- **The list of nodes** no longer names a namespace beside its title, and the pods opened from it are
  announced as those of all namespaces.
- **Table headers and the button that removes a scope** are 48 dp high.
- **Screen readers.** The sort menu says the current key and its direction, a CPU or memory header without values says why
  it does not sort, and the head of a row's action sheet is a button that says what it opens. A list or a log that
  scrolls no longer takes a screen reader away from where it reads; before, it did after a PIN was typed. Not heard with
  TalkBack on an emulator; whether the walk on a phone met these points is not recorded.

- **Removing a cluster closes its write window**, before anything else and once more at the end, also when the removal fails. A
  prompt you answer while the cluster goes opens no window, and a write you confirmed that was not sent yet is refused.
- **With a screen reader, notices are read where they stand.** On a tablet a notice such as "Opened because another app
  asked" stands above the list and the detail, and was read after both. Now it is read before them, and its words before its
  **Dismiss**. Tried with TalkBack on an emulator with the size of a tablet; the walk on a device, see "Known problems",
  was on a phone.
- **With a screen reader, each control is said once.** The text on the command button and field, the keys above the palette's
  keyboard, a filter chip, **Follow** and **Copy** of a log, **Shell** of a container, **Edit YAML** on the YAML tab, and
  the default namespace and **Review** of a manifest was said a second time after the description, and so were **Use this**
  in the settings of the Prometheus charts and the word "restricted" of a kind in the palette. Where one of
  these has a written label, what is said now begins with it, for Voice Access. The command field, **Shell**, **Follow** and
  **Copy** were heard with TalkBack on an emulator. The maintainer used Voice Access on a phone and found nothing
  to fix.
- **Retry on the YAML tab** says that the YAML loads. A screen reader heard nothing about it before.
- **A confirmation always shows the whole name of its object.** On a phone, a name that needed a second line in the box of the
  target was neither drawn nor read, so a delete, a restart, a scale, an edit, an apply or a shell could be confirmed without
  its name. Now the name has its room at every width and font size, for a hold and for a typed name. Seen on an emulator, at
  normal and at double font size.
- **With a screen reader, a confirmation begins at its title.** After the PIN, and on a sheet of a single step, the reader began at
  the button that deletes. Now it begins at the title, then come the cluster and the object. The button you hold is one stop.
  Every sheet and picker begins at its title too, not at **Close**.
- **With a screen reader or a keyboard, a new step is said.** The review of a kubeconfig, "1 cluster added", the server trust after
  **Grant access**, a cluster that is read-only in Edit YAML, and the review and the result of Edit YAML and Apply put the focus
  on their title. A screen opened from the command palette or the rail begins at its title, and on a tablet so does a detail
  opened from a row.
- **With a screen reader, a delete that waits names its object** at once, and **Cancel** says that the delete was stopped. It said
  only the seconds before, and nothing after **Cancel**.
- **With a screen reader, a lost cluster is said**, once when the connection is lost and once when it is back.
- **With a screen reader, an action you may not use says its name before the reason**, without a double full stop, and each **Copy
  check** says what it is for. **Refresh** on My access says once that it loads.
- **Lists in words.** A screen reader says each value of a row with the name of its column, such as "Ready True" or "Node
  worker-1", also for the columns of a custom resource. The title of a list is one heading, "pods in shop". On a tablet a row is
  one stop; the word of its state was a second one. The row you are on is no longer read again each time its age changes.
- **Rows in the pickers and in Settings say their words** also when they are partly scrolled out. They said only "Button".
- **The namespace picker says that it loads.** While the first list was on its way it said that your permissions do not
  allow listing namespaces, also to a cluster admin. The namespace in use is marked before you chose one.
- **YAML, changes and events are read as wholes:** a line with its number and whether it is folded, a change as "from 2 to 3"
  with its path, an event of an object. A tap on a line just below one that folds no longer folds that one. A masked value in
  the editor is called masked; its internal token was read out.
- **What changes elsewhere is said once:** how many rows a filter leaves, "No permission to list" and "Could not list", and
  the start and the result of a refresh on Home. The results of Edit YAML and Apply were said twice.
- **The terminal says why it ended**, and the reader is on that reason. Output that comes while **Actions** is open gets the
  same short notice as under a picker.
- **Changing the theme** keeps the place of a screen reader, and pock8s is no longer started anew when Android changes
  between light and dark.
- **The cluster's code after a return.** When Android had ended pock8s behind a detail or another screen, the line under the
  title showed the cluster's internal id. It shows the code as soon as the clusters are read, and nothing until then.
- **A cluster that is renamed while it is lost,** or has the same code as another, is reported lost and back once each to a
  screen reader. A write window that fails to open a second time over **Edit YAML** or **Apply** is read out again.
- **The prompt for a client key** says when the cluster's name could not be read, instead of naming none.
- **A message over a review in Apply**, such as that the confirmation lapsed, is read out, as in Edit YAML.
- **Smaller points of a screen reader.** Home begins at **Needs attention**. The environments of a new cluster are a named
  group. "Not selected" is no longer said after each row, the restricted kinds say whether they are open, and a kind that is
  not known yet has its plural name.
- **No double full stop.** Notices, the empty Activity panel, choices with a sentence below them and other rows were read with
  two full stops where two texts meet.
- **A long value is said as far as it is shown**, with the count of what was cut, and no longer hides the values after it. A phone's
  row that is too long to say ends with how many values were left out.
- **Typing while Edit YAML or Apply checks the text** ends the check and leaves you in the text, with the cursor where it was. The
  focus went to the screen's title, or nowhere.
- Most of these points were heard with TalkBack on an emulator. Only tests check these: a typed name; in Edit YAML a cluster that
  is read-only, a conflict, an unknown outcome and a check that is refused at once, the last also in Apply; "Could not list"; a
  terminal that ended with the server's own words; most of the double full stops; the count of what was cut from a long value;
  a pod's status that a tablet's row says once; and typing while a text is checked. The maintainer walked through the core
  flows with TalkBack on a phone; which of these points came up is not recorded.
- **More of a phone held sideways.** With the keyboard open the terminal showed no line of output, and its
  confirmations went behind the keyboard. Now lines stay in view, and a confirmation takes the height there is and
  shows its target again when the keyboard goes. The pickers show the result that Enter takes above the keyboard. The
  YAML tab, **Edit YAML** and **Apply a manifest** showed no line of the text until you scrolled; their buttons share
  a row now, and the two editors name the target beside the title.
- **Turning the phone** no longer puts the keyboard's focus into a list's filter, which opened the on-screen keyboard.
- **The rail of a tablet** starts below the clock and the status icons.
- **Home and a screen reader.** Moving up at the top of Home left the refresh sign over the first rows. Only a finger pulls it
  down now; **Refresh** does the same. The check that Home makes when it opens is not announced each time.
- **Frames of a screen reader on small buttons.** The chips of a log, the tabs of a detail, the **Close** of a sheet and other
  buttons above a list had a frame half as high as they are, because the rows under them took the rest.
- **Remove animations.** On the unlock and database screens, in the buttons of an action, on **Edit YAML** and on **Apply a
  manifest** the sign that something runs was gone with animations off. It stands still now and stays visible, as elsewhere.
- **A copy that Android refuses** is no longer called copied. pock8s says that it was refused.
- **Show all** tells a screen reader what it belongs to and whether it is open.
- **The keyboard's focus** is back on a button that was disabled while its request ran, such as **Unlock**, **Add cluster** or
  **Save**. The rail keeps the focus on its cluster when the clusters change their order.
- **Esc on a keyboard** goes back the way Back does. It left **Edit YAML** without asking whether to discard a changed draft,
  **Add a cluster** as a whole instead of going back a step, and **Apply a manifest** without asking while the focus was
  outside the screen.
- **Restricted beside a long name** in the command palette stands on one line, under the name where the row is too narrow. It had
  one letter on each line, and its row pushed the others out of view.
- **Search in with large text on a narrow phone.** In the command palette **This cluster** and **All clusters** stand under each
  other where a line does not hold both. **All clusters** could not be seen or tapped at twice the font size, and an empty space
  took most of the list.
- **The sign of an empty list** grows with the font size.
- **The action log's CSV** is written only while pock8s is unlocked, and has every value in quotes. A `'` stands
  before every part that starts like a formula, also behind a NUL or another character that does not show. Checked with
  LibreOffice, with comma, semicolon and tab as separator. `cluster` holds the cluster's name now; its id is the last
  column, `cluster_id`, which a sheet that read `cluster` as an id must use.
- **"The server will start a new rollout"** stands over a review only when the pod template changes. It also stood there
  for a change of the replicas alone.
- **The prompt for a write window** names the cluster by its name and code, or by its code alone when the name is long, and
  says the 10 minutes; or it says that the cluster's name could not be read. It named no cluster.
- **Warnings in a list of events** counts the events of type Warning. It said 0. **Failing**, which means nothing for an
  event, is gone from that list.
- **A write window that closed during a review:** the message says when you must review the changes again. It promised the
  same changes, also after a lock, which takes the dry run with it.
- **Review in Edit YAML and Apply** stays in place, disabled, while the server is asked. A screen reader that had pressed
  it fell into the text.
- **A manifest that becomes invalid while you type** is announced once, with its first problem.
- **The red line number in Edit YAML** goes with the problem it belonged to.
- **Start empty in Apply** puts the cursor into the text, and a tap anywhere below the text goes to its end.
- **What an export of the action log says** is in view when Settings opens again after a lock.
- **Fewer double full stops,** in the problems that open their line, the notes in a list and the messages in a list's cells.
- The last ten points are checked by tests only, not yet on an emulator or a device.

## Fixes found by the checks of 0.4.0

These were to be 0.4.1, which was never released: a check of its build on an emulator found more faults, which are repaired here too.

### The clipboard

- **Security:** after more than 60 seconds in another app, a sensitive copy, such as a Secret's value, could stay on
  the clipboard under the unlock prompt and be cleared only after the unlock; leaving the prompt with Home then left
  it there (seen in 1 of 3 runs on an emulator with 0.4.0). The unlock prompt asked to be shown as pock8s came back
  and took the front before pock8s could look at the clipboard. Now the prompt comes only once pock8s has looked and
  cleared its copy, and when the prompt closes, for any reason, pock8s tries a clear it could not do once more. It
  still never clears what it has not seen to be its own copy. So in split screen or a freeform window, a locked pock8s
  shows its unlock prompt only once you tap its window. pock8s 0.4.0 has this; its notes name it as a known problem.
- Checked on an emulator with a debug build: a Secret's value copied, another app for 93 seconds, and back: the copy
  was gone 1.4 to 1.8 seconds after the return and was not seen on the clipboard under the prompt in 5 of 5 runs; in
  2 of them the order of clear and prompt could not be told within the 0.3 seconds between two polls. It stayed gone
  after Home on the prompt (5 of 5). A copy made in another app before the return was kept (2 of 2). With the
  notification shade pulled down at the return, the copy stayed while the shade was open and was cleared within 0.4
  seconds after it closed (2 of 2). After the power key and the device's unlock, exactly one prompt (5 of 5). In
  split screen no prompt came while the other app had the focus, then exactly one at a tap on pock8s's window (2 of
  2). The clear as the screen goes off still works (3 of 3).
- The "Copied" notice after copying YAML or a Secret's value, on a Secret's overview and in **Sealed values** on the
  apply screen, stayed on screen after the clipboard was cleared, also after a lock had cleared it. It now goes once
  the copy is off the clipboard, cleared or replaced, and when pock8s locks. Checked on an emulator: it goes at the
  lock and after 60 seconds; in split screen it goes once pock8s has the focus again, see "Known problems".

### Apply a manifest

- **Sealed values on a phone with the keyboard open.** The screen left a blank band the height of pock8s's dock
  between **Review** and the keyboard, and the opened list left the editor no line. Now the screen ends at the
  keyboard, and while the keyboard is open the list stays folded to its title and the target and object lines fold
  away; tapping the title closes the keyboard and opens the list.
- **Sealed values at the largest font size.** A value you showed was cut until a swipe inside the list, and **Hide
  all** was several swipes away. Now the list grows so the value is whole beside its key's name, and **Hide all**
  stands in the list's title line; while the list is folded it is a lock icon there, and a screen reader hears how
  many values are shown.
- Checked on an emulator at font size 1.0 and 2.0 on a phone-sized screen: no blank band above the keyboard, the list
  folded while the keyboard is open, a tap on its title closes the keyboard and opens it, **Hide all** in the title
  line, and a value shown whole on one line. At 2.0 the opened list is still small, see "Known problems".

### The YAML tab

- **Edit YAML on the YAML tab.** The YAML tab of an object's detail has **Edit YAML** at its top. It opens the same
  editor as the overview's and follows the same rules: a lock and the permission it needs where you may not, and absent for a kind whose
  API offers no `update`. On a narrow phone or with large text, the permission stands on its own line under the
  button. Checked on an emulator: enabled, denied with its reason whole at font size 2.0 and on a 320 dp wide screen,
  and absent for a kind without `update`.
- **Your place is kept after Edit YAML.** Back from the editor, the search was kept but the view jumped to the current
  match instead of the line you had scrolled to (found on the emulator). Now it shows the line you left it at; only
  **Next**, **Previous** or a new search moves it to a match. Not yet tried on an emulator or a device.
- **Line numbers at the largest font size** stood at the bottom of each tall line, so a number read as the next
  line's (found on the emulator). They now stand on the first line of their YAML line, on one line. The open block of
  **Edit YAML** had the same fault with 1,000 lines or more, or with the sign of removed lines before a three-digit
  number: its numbers wrapped and drifted from their lines. They now keep one line each.
- **Four-digit line numbers at the largest font size.** The emulator check of the 0.4.1 build found them still at
  fault: on the YAML tab a number of 1,000 or more was cut to its first three digits, also on a 412 dp wide screen, and
  in the open block of **Edit YAML** every number wrapped over two rows and drifted from its line. Android 14 and newer
  grow large text less than small text, and the room for the numbers grew with the font size as small text does. It is
  now measured from the widest number in the font as it is drawn. Not yet tried on an emulator or a device.

### The keyboard and the terminal

- **What pock8s asks of the keyboard.** The log's filter, the YAML tab's search, a list's filter, the command palette
  and the search of the cluster, namespace and kind pickers now set Android's flags that ask the keyboard not to learn
  from what you type and to show no suggestions, as the YAML editor and its search already did: names, hosts and a
  Secret's keys are technical text a keyboard should not offer in other apps. So do the terminal, where a command can
  hold a password or a token, the fields of **Add a cluster** and of a cluster's settings, and the lines of **Edit
  labels** and **Edit annotations**. The terminal's autocorrect was off before, but the guide's "suggestions are off"
  said more than it did.
- **Keys only for names and commands.** The emulator check of the 0.4.1 build found that Gboard follows the first flag
  (it shows its incognito mark) but still showed its strip of suggestions in the kind picker and the terminal. The
  pickers' search, the command palette, a list's filter and the terminal now also ask for keys only, the input type of
  a visible password, which is how Termux asks. It asks the keyboard only: the field is not marked as a password
  in what pock8s tells Android about it. With it, many keyboards leave out their microphone and their clipboard chip in
  these fields, so voice input and the chip may be gone there; **Actions > Paste** in the terminal always pastes. Not
  yet tried on an emulator or a device.
- **A word sent twice in the terminal.** pock8s typed through a hidden field and emptied it after each word. A keyboard
  that holds a word open while you type it, as Gboard does for its suggestions and keyboards for Chinese or Japanese do,
  could send the whole word again, and so could one that opened a word over text the field no longer held. The terminal now has an input
  connection of its own instead: it keeps the line you are typing until Enter and sends the shell only what changed.
  Text typed right after Enter can no longer overtake it. Asking for keys only, above, stays as a second guard. Not
  yet tried on an emulator or a device.
- **Scroll the terminal without dragging.** **Actions** has **Scroll up a page** and **Scroll down a page**, Shift with
  Page up or Page down does the same on a hardware keyboard, and a screen reader has its scroll action. Not yet tried on
  an emulator or a device.
- **A shell that prints too fast says so.** When more than 16 MB of its output waited for the phone, the shell ended with "The
  response is larger than the app accepts". It now says that it printed faster than pock8s could take in.
- All of these are requests: what a keyboard does with them is its own choice, and pock8s cannot make one show no
  suggestions.

### The QR scanner

- **The scanner lets go of the camera the moment the scan ends.** It closed when it should, but Android released the
  camera only when it stopped the scanner's window, which after the power key can come seconds later while the display
  sleeps. Now the camera is released at once when a code is read, the scan is cancelled, pock8s locks, you leave
  pock8s or the screen goes off; the permission dialog and the notification shade keep the scan. The same as poctos's
  scanner. Not yet tried on an emulator or a device.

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
  word over text the old hidden field no longer held, and the terminal's own input connection, above, is made to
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
  sizes, split screen and rotation, and Voice Access. The maintainer also checked the app on a tablet. Which of the single
  points above came up is not recorded, so a point that says "not yet tried on an emulator or a device" has had no check
  of its own. Everything above that says "checked on an emulator" was checked on an emulator with API level 37
  and a debug build of the code before the last fixes of this release. The emulator check of the 0.4.1 build
  then confirmed the scanner's camera (released 1.3 to 1.4 seconds after the power key, 3 of 3) and the kept place on
  the YAML tab within one layout. The fixes made after it, the four-digit line numbers and the keyboard and terminal
  above, were not on an emulator yet. No check on a device is recorded for the release build, a hardware keyboard, freeform
  windows and the return from an OIDC sign-in.

## Install and verify

pock8s needs Android 11 or newer, a screen lock, and a Keystore in secure hardware. Install `pock8s-1.0.0.apk` from this release, or let
[Obtainium](https://github.com/ImranR98/Obtainium) follow the releases of this repository. It is signed with the same key as
0.4.0, so it installs over it. Before you install, check the signing certificate on a computer:

```
apksigner verify --print-certs pock8s-1.0.0.apk
```

The certificate SHA-256 digest must be `eaca207a7af7b71d027974807c2c44ac3463b66c8b4d6f983b1b14d5336005e7`
(EA:CA:20:7A:7A:F7:B7:1D:02:79:74:80:7C:2C:44:AC:34:63:B6:6C:8B:4D:6F:98:3B:1B:14:D5:33:60:05:E7), the same as every earlier release.
`pock8s-1.0.0.apk.sha256` holds the checksum of the file, and `pock8s-1.0.0.cdx.json` lists what the app is built from, with versions and
licences, in the format CycloneDX. The [installation guide](https://pock8s.johanneskueber.com/docs/install/) has every step.

You can also build the APK yourself and compare it: `docs/RELEASING.md`, "Reproduce a release". Report security problems privately, see
[SECURITY.md](https://github.com/johnnycube/pock8s/blob/main/SECURITY.md).
