---
title: Apply a manifest
weight: 9
---

{{< callout type="info" >}}
This build reads a manifest and checks it against the cluster. The review of each object, its dry run and the apply
itself are not in it yet: nothing on this screen changes the cluster. The screen has been tested on the desktop and in
Android unit tests only: it has not been seen on a device yet, and the launch of Android's file picker is unverified.
{{< /callout >}}

**Apply a manifest** takes the YAML you would hand to `kubectl apply -f`: one object or several, separated by `---`.
pock8s reads it, lists its objects and shows what is wrong with each, at its line.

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
  permission to it. A file picked while the app is locked is read after you unlock, not before.
- **Start empty** opens an empty document to type into.

A text larger than 512 KiB, one that is not UTF-8, or one with control characters other than tab and line breaks is
not opened; the screen says which, without showing the text. A byte order mark at the start is dropped.

The manifest then stands in the [YAML editor](../edit/#the-editor), with its undo, search and line numbers. Every
change is read again after a short pause in typing, not on every key. Until that reading is in, each object says "not
previewed" and no problem of the earlier text is shown.

To start over with another text, the menu at the top right has **Replace from clipboard** and **Replace from file**.
They take the text in the same way and, when the editor holds text, ask before they replace it.

## The target and the namespace

The strip at the top names the cluster with its colour and code, and the **default namespace**: the one an object
that names no namespace goes to. Tap it to choose another from the cluster's namespaces, type a name, or choose no
default; the manifest is read again.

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

A status is always a word with a sign: **problems** with their count, or **not previewed** for an object that was read
without a problem and that no dry run has looked at yet. The review of a later build adds new (a plus), changes (a
delta), no change, applied, conflict, failed and skipped.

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

## Limits

A manifest holds at most 512 KiB of text and at most 100 objects; the items of a `kind: List` count one each. The
largest CRDs of some operators come close to these bounds or go past them, and do not fit; apply those with `kubectl`.
A text that nests deeper than 256 levels or expands into too many values is not
read. A Secret's values cannot be applied from pock8s yet; the screen says so at the Secret.

## What is not stored

The manifest lives in memory only, as long as the screen is open. It is never written to disk, to the app's saved
state or to a log. Rotating the screen keeps the text, the undo, the list and the selection. When the app locks, the
text stays; the check runs again after you unlock.

If Android ends pock8s while the screen is in the background with text in the editor, the manifest is gone: the screen says "The manifest was
not stored. Paste or open it again." and shows the three buttons. Leaving the screen with text in the editor asks
first.

The debug build's demo clusters have no manifest checks: there the screen opens and takes text, and says the manifest
could not be checked.
