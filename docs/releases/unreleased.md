<!--
  Draft for the next release. Rename to v<version>.md when the release is cut; the site and the release workflow read
  only v*.md.
-->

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
  for its current state. One the cluster does not allow, or whose permission it could not check, is greyed out, and a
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
- **Discard** in the question before a draft is lost is a red button.
- **A new logo and app icon.** The 8 and its green dot stay. They now stand on a blue circle instead of a violet shape
  with seven sides, and the app icon is blue to its edge.

## Documentation

- The README and the website say what pock8s can do to a cluster, that you are responsible for it, that pock8s is provided as
  is, without guarantees, and that it is unofficial.

## Licences

- **Licences** has a row for libyuv, which is part of the camera library, with its BSD licence, and the row of SQLCipher says
  that it contains database code of Android, under the Apache License 2.0. Both were missing.
  SQLCipher's row shows both of its notices.
- The intro of **Licences** and its page in the guide say that pock8s is provided as is, without warranty, as the README
  and the website do.

## Building and releasing

- `releaseApk` signs only with the keystore that `POCK8S_RELEASE_KEYSTORE` names. The build no longer looks for one in a folder
  of its own; without the setting `releaseApk` stops and says why (`docs/RELEASING.md`).
- A build type `minified` runs the release code on an emulator, under its own application id and with the debug signature.
  `verifyMinifiedIsRelease`, part of every build, fails unless its APK holds the same code as the release APK
  (`docs/RELEASING.md`, "The minified check").

## Fixes

- **A keystore that does not answer no longer reads as a lost vault key.** pock8s said the stored credentials could no
  longer be decrypted, and offered only **Reset vault**, also when Android's keystore just failed for a moment; and some
  keystore errors closed the app at unlock. Now only Android's own report that the key is gone counts as a loss, on
  Android 11 after a second look; anything else says **Unlock failed. Try again.** and deletes nothing. The write
  window's verification no longer makes a new vault key when the old one is gone, which locked the vault for good.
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
  you remove a cluster or star one in the cluster picker. The screen says which step failed. A first CA pin whose login
  consent could not be saved is not kept: the trust screen still offers Pin, and nothing trusts the server until it works.
- A cluster you enter by hand with a CA fingerprint is stored together with its pin. Before, a save that failed after the
  cluster was stored left it without the pin, and an OIDC login's consent was bound to the pin in a separate step.
- The clean-up after the unlock, and the removal of a cluster, keep the login of another cluster whose stored entry
  cannot be fully read. Before, removing a cluster could log out and delete a login that such a cluster still named.
- When the app locks while the prompt for a write window is showing, the prompt closes, and an answer that arrives just
  after the lock opens no window. Before, the prompt stayed over the lock screen.
- Names and values from a cluster now show the blank braille pattern (U+2800) and the variation selectors as `‹U+…›`
  markers, as they already did for other invisible characters. An emoji's presentation selector shows so too. The system's
  confirmation prompt leaves out the blank braille pattern and the Hangul fillers in a cluster's or a Secret's name.
- pock8s no longer trusts a server by itself. Before, the first connection to a cluster you had not pinned yet, from
  Home or from opening the cluster, pinned the certificate authority it saw without showing it to you. Now nothing
  connects to such a cluster: opening it shows **First connection**, where you compare the fingerprint and pin it, and
  Home and the search say **Not trusted yet** with **Review server**. After you pin, pock8s returns to the cluster
  screen that opened the trust screen. Pinning no longer moves a login's consent to a server with another certificate authority.
- With large text, the line under the detail's actions that names a missing permission keeps whole words: **Copy
  check** moves under it. Before, the line broke in the middle of words.
