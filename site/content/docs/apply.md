---
title: Apply a manifest
description: "Apply a Kubernetes manifest from Android with pock8s: paste or open the YAML, then review and confirm each object after the server's dry run."
weight: 9
---

{{< callout type="info" >}}
The review and the apply have been checked against a real cluster (k3s 1.37 in a throwaway k3d cluster): dry run and
apply, field-manager conflicts, stale and new objects, namespaces and CRDs in order, production's write window, and
the refusals of webhooks, admission policies, Pod Security, quotas, limit ranges and RBAC. The screen has been walked
on an Android emulator with a debug build: a manifest typed, pasted and opened from a file, two documents applied one
after the other, a conflict, production's window and a Secret with its sealed values. The maintainer's walk
through the app on a phone covered editing or applying YAML and found nothing to fix; which of these points it met is
not recorded.
{{< /callout >}}

**Apply a manifest** takes the YAML you would hand to `kubectl apply -f`: one object or several, separated by `---`.
pock8s reads it, lists its objects and shows what is wrong with each, at its line. Then you review and apply one
object at a time: a dry run on the server, its diff, and your confirmation of exactly that diff. Nothing changes on the
cluster before you confirm.

## Where to start

- In a resource list, the **+** button next to the sort opens it with the list's namespace as the default. On a list of
  all namespaces, or of a kind without namespaces, there is no default.
- In the list of namespaces, **Apply YAML here** in a namespace's actions opens it with that namespace.
- In the [command palette](../navigate/#command-palette), `apply` opens it on the cluster in view, with the dock's
  namespace.

The screen is not on Home or on the detail of an object, and other apps cannot share a file to it.

## Three ways in

The screen starts with three buttons and no text field:

- **Paste** takes the text on the clipboard. pock8s looks at the clipboard only when you tap Paste. If it holds no
  text, the screen says so.
- **Open file** opens Android's file picker. pock8s reads the file you pick once and keeps no copy and no lasting
  permission to it. A file picked while the app is locked is read after you unlock, not before; if pock8s locks while
  the file is still being read, what was read is dropped, and after you unlock the screen says so: open the file
  again. A file that has not arrived after 30 seconds is given up, and the screen says that it did not arrive. pock8s
  waits for at most two files at once: if two files opened earlier never arrived, it opens no more until they do, and
  says so. Paste the text instead, or close pock8s completely: stop a running port-forward, then swipe pock8s away from
  the recent apps, and open it again. A file the app that holds it refuses to give counts as unreadable. A file picked just before Android ended pock8s in the background is not opened: pick it again.
  While the file arrives the screen says "Reading the file", and a second Open file waits for it.
- **Start empty** opens an empty document with the cursor in it. A tap below the text goes to its end.

A text larger than 512 KiB, one that is not UTF-8, or one with control characters other than tab and line breaks is
not opened; the screen says which, without showing the text. A byte order mark at the start is dropped.

## A Secret in the manifest

pock8s seals a Secret's values the moment the text comes in, by Paste, Open file or a paste into the editor, before
the editor shows it. Each value of a Secret's `data` and `stringData`, and its `last-applied-configuration`
annotation, is taken out of the text and a locked chip stands in its place. Its other annotations stay in the text as
you wrote them; the diff and the review mask them. The values go back only into what the dry
run and the apply send. The editor, its undo, the problems, the diff, the review, the action log and everything the
screen keeps never hold one. Every object whose `kind` is `Secret` is sealed, in a multi-document text and in the
items of any list, at any depth (`kind: List`, `SecretList`, a list inside a list).

- **Seeing a value.** Under the object, **Sealed values** lists each key with its length. The list takes at most a
  third of the height beside the editor; with little height, as with large text, it starts folded to its title, which
  you tap to open or fold it. While the keyboard is open on a phone, the list stays folded, and the target and object
  lines above it fold away, so the editor keeps its lines. On a wider screen the list also stays folded while the
  keyboard leaves little height. Tapping its title closes the keyboard and opens the list, and the list folds again
  when the keyboard comes back. A value you show is scrolled into view with its key's name, and the list grows for it,
  up to half of the height below its title (a third with large text), so the whole value is in view. While values can
  be shown, **Hide all** stands in the list's title line; while the list is folded it is a lock icon, and a screen
  reader hears how many values are shown. A known problem: at the largest font size the opened list is a small area
  of its own, about 100 dp high, in which a password's **Show** and the token row need a scroll, and the editor keeps
  about two lines beside it. **Show** asks for your
  fingerprint, face or screen lock; the prompt says it is the manifest's Secret ("Show values of Secret db from the
  manifest"). It then shows that one value, inline, as on a [Secret's overview](../secret-values/): each value by its
  own tap, Copy only on its tap, with the same note on when the clipboard clears it, hidden again at Hide all, the
  lock, the background, a change of the text, when you leave the screen by any way (Back, the palette, the dock,
  another cluster) and after two minutes. The security log records that values of the Secret were shown, with its
  namespace and name and "(from a manifest)". Nothing is read from the cluster for it.
- **The lock.** When pock8s locks, the sealed values are dropped, and so is everything that held them put back: a
  review on screen, the question for a write window with its dry run, and a conflict go, and the screen says the
  values were dropped. The text stays with its chips, but the objects that held values can no longer be reviewed: paste
  or open the manifest again. An apply already on its way runs to its answer, which never brings its review back. A
  trip to the background keeps the values.
- **Pasting into the editor.** An insertion of more than one character into the editor (long-press Paste, the
  keyboard's clipboard, a word glided or dictated) and any text put in place of a selection of more than one character
  does not go into the text as it is when the text may hold a Secret: pock8s seals it first and then puts it in with
  chips, as one change that undo takes back, the cursor at its end. Such a paste never enters the editor's text or its
  undo; what the keyboard does with the clipboard is the keyboard's. A paste that cannot be sealed is not taken and the
  screen says why; so is one made while the text changed, and one the lock overtook ("the Secret's values were dropped
  when the app locked").
- **When a text may hold a Secret.** When it holds the word `secret` in any case, standing alone, or a backslash (an
  escape could spell the word). The word does not stand alone when a letter, a digit, `-`, `_`, `.` or `/` stands
  right beside it, so `secretKeyRef`, `secretName`, `imagePullSecrets` and `db-secret` do not count. Every way YAML
  can write a Secret's kind holds the word standing alone. A Deployment that only refers to a Secret is therefore
  pasted and read like any other text, also with a syntax error.
- **Typing a value.** A Secret's value cannot be typed. A value typed where none stands is in the editor and its undo
  for about half a second, until the next reading of the text takes it out again, back to the last text read whole,
  with "A Secret's value cannot be typed. Paste it or open the file.", and the undo that held it is cleared. A text
  that cannot be read, with a syntax error somewhere, is not such a text: the value goes once the text reads again. A
  chip copied, moved to another key or into another Secret is refused at its line. A known problem since 0.4.0: a
  character typed directly beside a chip is not taken out. The chip is refused at its line ("A masked value's marker
  that does not belong to this text."), and its value leaves **Sealed values** until you undo. No value is shown. After you rename a Secret or change
  its namespace, its chips no longer go in: the screen says "This masked value belongs to Secret db. After a change of
  the name or namespace, paste or open the Secret again."
- **The clipboard.** After you paste a text that held a Secret's values, or one that was not taken and may hold some,
  the clipboard still holds it. pock8s offers **Clear the clipboard** once and never clears it without asking. The
  offer goes when the clipboard changes or when pock8s was in the background, since it may then hold something else.
- **A value that also stands elsewhere.** A Secret's value of at least 8 characters that also stands outside its
  Secret (a comment, an image name, another object), as written or in its other encoding (the decoded text of a `data`
  value, the base64 of a `stringData` value), is sealed in the Secret, and the rest stays as you wrote it. The problems
  then say "A value of Secret db also stands here in clear text. pock8s masks it only inside the Secret." at each such
  line, and the review says it again. pock8s cannot hide what you wrote outside the Secret.
- **What is refused whole.** A text in which pock8s cannot seal a value for sure never reaches the editor, and the
  screen says why, at the line, without quoting a value: a text that may hold a Secret (see above) but is not YAML (a syntax error,
  a tab in the indentation, a duplicate key); a value behind an anchor, an alias, a tag or a merge key; a `data` or
  `stringData` that is no mapping, or a value that is no single value; a value that holds a chip's marker (`⟪masked:`);
  a text larger than 512 KiB once its values are sealed.
- **Checks.** A value under `data` that is no base64 is refused at its line. A value that looks like a template's
  placeholder (`${…}`, `{{…}}`, `<…>`) is pointed out; the dry run decides.
- **Other kinds.** Only `kind: Secret` is sealed. A ConfigMap, a SealedSecret, an ExternalSecret or a custom resource
  that carries secrets by convention stands in the editor as written while the text can be read, as does a Secret
  embedded in another kind (a template of a custom resource, for example). A text that cannot be read and may hold a
  Secret is not taken, whatever its kinds.
- **The chip.** In the lines open for editing the chip is still drawn in full, a lock, `masked:`, 32 hexadecimal
  digits and its number; a short chip there is still to come. In the other lines it reads "masked value, locked". It
  cannot be edited, only deleted whole.

When the Secret exists, the review's diff says which values change and which stay, without showing either. A field
manager's conflict and a refusal by admission over a Secret name no value; a warning over a Secret that exists is
hidden whole, since a policy could quote a stored value in it.

## Editing

The manifest then stands in the [YAML editor](../edit/#the-editor), with its undo, search and line numbers. Every
change is read again after a short pause in typing, not on every key. Until that reading is in, each object says "not
previewed" and no problem of the earlier text is shown.

To start over with another text, the menu at the top right has **Replace from clipboard** and **Replace from file**.
They take the text in the same way and, when the editor holds text, ask before they replace it.

## The target and the namespace

The strip at the top names the cluster with its colour and code, and the **default namespace**: the one an object
that names no namespace goes to. Tap it to choose another from the cluster's namespaces, type a name, or choose no
default; the manifest is read again. A typed name must be one a namespace can have: lower-case letters, digits and
hyphens, at most 63, starting and ending with a letter or digit.

An object that names its own namespace keeps it. The list says where each namespace comes from: `shop (default)` when
it came from the default, `in other, not in shop` when the manifest names another one than the default. A kind
without namespaces (a Namespace, a ClusterRole) shows none, and one that names a namespace anyway is a problem: pock8s
does not drop it for you. A namespaced object with no namespace and no default is a problem too.

## Several objects

Each object of the manifest is one row: its kind, its name, its namespace and its status. Tap a row to bring its
first line into view in the editor.

- On a phone, the object on screen stands in one line above the editor, for example
  `2 of 3 · Deployment web · shop (default) · not previewed`. Tap it for the list, with **Previous** and **Next**.
- On a small tablet, the list is a strip above the editor that you can fold away.
- On a large tablet, the list stands at the left with the default namespace above it, and the editor at the right.

A status is always a word with a sign: **problems** with their count; **not previewed** for an object that was read
without a problem and that no dry run has looked at yet; after its review **new**, **changes** with their count or
**no change**; after its apply **applied**; **conflict** when other field managers own fields it sets; **failed** when
the server refused it; **unknown, check it** when the apply went out and no answer came back. A status holds for the
object's text and namespace as they were reviewed: change that object's lines, or the default namespace it goes to, and
it is "not previewed" again, while the other objects keep theirs.

While a review, its conflict or the write window's question is on screen, the default namespace cannot be changed: the
review is of the object in that namespace. A new default also clears the outcome above the text, which was of an object
in the old one.

{{< screenshot src="feature-detail/apply-problems/compact-dark.png" alt="The apply screen on a phone: the lab cluster on top with the default namespace shop, the second of two objects, a ConfigMap with one problem, its problems with their lines, and the YAML below" caption="Two objects, one with a problem" >}}

## Problems

Each problem says what is wrong and at which line and column; tap it to open that line in the editor. The editor marks
the lines too. A problem never quotes the manifest's values; the field's path, where there is one, is shown as text
of the manifest, with hidden characters made visible.

A problem that blocks the object is red. A hint, such as a field the schema does not know, is not: the cluster decides
on it, and it never blocks. A problem that points at another object of the manifest says which one; a kind the cluster
does not serve yet, defined by a CRD in the same manifest, says to apply that one first.

When the text as a whole cannot be read, for example because it is not YAML or holds a Helm template's `{{ }}`, the
problems stand without an object list, and the text stays editable.

If the cluster cannot be reached, the screen says the manifest could not be checked, keeps the text and offers
**Try again**.

### The server's fields

YAML copied from `kubectl get -o yaml` or from pock8s's YAML tab holds fields only the server writes: `status`,
`metadata.managedFields`, `uid`, `resourceVersion`, `generation`, `creationTimestamp` and the like. **Remove the
server's fields** takes them all out in one step. The places where lines went are marked in the line numbers until
your next change, and **Undo** brings them all back at once. A field pock8s could not take out cleanly is listed for
you to remove by hand.

{{< screenshot src="feature-detail/apply-server-fields-removed/medium-dark.png" alt="The apply screen on a tablet after removing the server's fields: a notice that two places were removed, a marked line number where they were, and one field listed to remove by hand" caption="After Remove the server's fields" >}}

## Review and apply

**Review**, at the bottom of the editor, or Ctrl+Enter on a keyboard, reviews the object on screen. pock8s reads the
object from the cluster, renders the manifest's object with the cluster's `resourceVersion` when it exists, and asks
the server for a dry run of a server-side apply: the server checks it, defaults it and runs its admission webhooks
and policies, and stores nothing. The review then shows what the server would store:

- "Server-side apply sets the fields in this manifest. Fields others own stay." Fields of the object that the
  manifest does not name, and that other managers own, are not touched and not shown.
- An object that does not exist yet is new: every line of it is added.
- Each change says whose it is: yours, set by the server, yours but changed by the server, or removed because pock8s
  applied it before and this manifest no longer sets it. For an object that exists, each change names its current
  owners.
- Warnings of the server, notices about who else manages the object (a controller, Flux or Argo CD, `kubectl apply`),
  and, for kinds that control the cluster, what they control: a webhook gets every matching request, Secrets
  included; an admission policy can refuse or change every matching write; an APIService takes the requests of its
  group and version; a change of a CustomResourceDefinition affects every object of its kind; a ClusterRole or its
  binding grants rights in every namespace.
- **Changes**, **Lines** and, on a tablet, **Side by side**, as for [Edit YAML](../edit/#review-the-changes).
  A long diff shows 250 lines at first here too.

The confirmation is the one of every write ([write safety](../write-safety/)): **Apply deployment web** below the diff
for one of the common namespaced kinds (Deployment, StatefulSet, DaemonSet, ReplicaSet, Job, CronJob, Pod, Service,
ConfigMap), held for a second on production or behind a write window; for every other kind, every cluster-wide kind,
Secrets, ServiceAccounts, Roles and RoleBindings, the object's name typed below the diff. The button and the name stay
below the diff; where they would take more than half the screen, with a large font, a phone held sideways or the
keyboard up, the whole review scrolls instead, the diff first. **Back to editing** keeps the text.

The apply sends exactly what the dry run checked, and only while that dry run holds: for ten minutes, and not after the
app locked or went to the background. Typing in the editor ends the review. If the write window closes, or the
confirmation lapses before it went out, the same review comes back with the reason, and you confirm again. If the dry
run is no longer valid, the object says so and **Preview again** runs a new one.

When the dry run would change nothing, the object says "Nothing to change" and no Apply is offered.

After an apply the object is **applied**, and **Review the next object** takes you on. Each object is its own request,
its own dry run and its own confirmation; nothing applies several objects at once.

{{< screenshot src="feature-detail/apply-review-change/compact-dark.png" alt="The review of a change of the Deployment web on a phone: the header about server-side apply, a warning of the server, the change list with replicas from 1 to 2, and the Apply deployment web button" caption="The review of one object" >}}

### When the object changed, or appeared

- **The object changed since your preview**: someone changed it between your dry run and your apply. The server
  refused the apply, so nothing was changed; **Preview again** reads it again and runs a new dry run, with a new diff.
- **The object exists now**: when you reviewed it, it did not exist, and now it does. pock8s does not add your
  manifest's fields to an object you have not seen; nothing was sent. **Preview again**.
- **Applied over an object that appeared since your preview**: someone created it in the instant between pock8s's last
  check and the apply. The apply went out, and your manifest's fields were added to their object.

### Field-manager conflicts

When other managers own fields the manifest sets, with other values, the server refuses the apply rather than take
the fields from them. pock8s shows each field, its manager and how it wrote it, and offers:

- **Leave those fields to their owners** (recommended): the fields go out of the manifest's text, marked in the
  editor, and **Undo** brings them back. A field pock8s could not find in the text is listed for you to remove by
  hand. Then review again.
- **Take them over**: a new dry run that takes the fields from their managers. Its review lists the fields it takes and
  from whom, and the apply asks for the object's name, whatever the kind.
- **Back to editing**.

A conflict whose fields the server does not name, even one of them, is not taken over: "Someone else's change
conflicts", and **Preview again**. Taking over would take a field you were never shown.

{{< screenshot src="feature-detail/apply-conflict/compact-dark.png" alt="A field-manager conflict on a phone: spec.replicas owned by the horizontal pod autoscaler and a label owned by Argo CD, with Leave those fields to their owners, Take them over and Back to editing" caption="Fields other managers own" >}}

### When the server refuses

The refusal stands above the editor with the server's reasons at their lines; tap one to open its line. pock8s says
whether the dry run or the apply was refused. When an admission webhook or a policy refuses, the refusal names it with
its own words, whatever status it answered with: a webhook's 403 is not a missing permission, and its 409 is not a
conflict, so nothing offers to take fields over. A webhook's 401 is its refusal too, not a failed sign-in: the object went out once, with any sign-in. "Nothing was changed" in such a refusal speaks for the object: the cluster stored none of it. A webhook may do
more than answer, for example write to a system of its own, and pock8s cannot see or speak for that. Every other 403 that is not RBAC's own
"User … cannot …" reads "The cluster refused it (403)" with the cluster's words: Pod Security, a resource quota, a
limit range, a namespace being deleted or a proxy in front of the cluster refused it.

- A missing permission names the one the server checked. A new object needs `create` on its kind and one that exists
  needs `patch`: a role that may patch but not create reads "No permission: create …". A Role or ClusterRole that
  grants more than you hold needs `escalate` on it, and a binding to a role whose rights you do not all hold needs
  `bind` on that role, named.
- A namespace that does not exist yet, which an earlier object of the same manifest creates: apply that one first;
  **Open object** takes you to it. A namespace that does not exist and that no object of the manifest makes: "The
  namespace … does not exist on this cluster". Create it first, or choose another default.
- Before it applies an object it found missing, pock8s reads it once more on the cluster, so it never adds a new
  object's fields to one created meanwhile. Without `get` permission on the kind, the apply cannot be checked and is not
  sent; the screen names the permission.
- A dry run that ends without an answer did not finish: nothing changed, try again.
- An apply that went out with no answer back is **Outcome unknown**: check the object before you try again; pock8s
  never sends it again by itself. The object's status is **unknown, check it**, and the words stay above the text after
  **Back to the manifest**.
- Without `get` permission on the kind, pock8s cannot read the object to show what changes, and says so; nothing is
  sent.

After applying a CustomResourceDefinition, pock8s reads the manifest again, so objects of its kind can be checked.

### Production

On production, and on every cluster behind a [write window](../write-safety/), the dry run needs the window: Review
asks you to open it first, and the text stays as it is. One window of ten minutes covers several objects.

## Limits

A manifest holds at most 512 KiB of text and at most 100 objects; the items of a `kind: List` count one each. The
largest CRDs of some operators come close to these bounds or go past them, and do not fit; apply those with `kubectl`.
A text that nests deeper than 256 levels or expands into too many values is not
read. The same limits hold with Secrets in the text.

## What is not stored

The manifest lives in memory only, as long as the screen is open. It is never written to disk, to the app's saved
state or to a log; a Secret's values are held sealed beside it, in memory only, and dropped with it. Rotating the
screen keeps the text, the undo, the list, the selection, every object's status and a review on screen. When the app locks, the text stays; the check runs again after you unlock, and a review asks for a
new dry run.

If Android ends pock8s while the screen is in the background with text in the editor, the manifest is gone: the
screen says "The manifest was not stored. Paste or open it again." and shows the three buttons. pock8s does not
remember which objects you applied before: **Open Settings** and export the
[action log](../write-safety/#the-action-log), which has one row per dry run and per apply, with the object and how it
ended, never its content.

Back with text in the editor asks first; Back from a review, a check that is running, a conflict or the write window's
question returns to the text. With a keyboard, Esc does the same as Back. The command palette, the rail and the dock
leave the screen without asking, and the manifest is gone; the same holds for a draft in Edit YAML. A guard for both
comes as its own step.

Every dry run and every apply is recorded in the action log: the object, the tier, how it ended, the hash of the sent
body (none for a Secret), the number of changed values, the `resourceVersion` before and after and whether it took
fields over. Never the manifest's text, the diff or the file name.

The debug build's demo clusters have no manifest checks: there the screen opens and takes text, and says the manifest
could not be checked.
