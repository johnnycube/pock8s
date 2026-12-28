---
title: Edit YAML
description: "Edit a Kubernetes object's YAML on Android with pock8s: the server's dry run, the diff you confirm, and what to do when someone else changed it."
weight: 9
---

**Edit YAML** on the detail of an object, at the top of its YAML tab, or in the actions of its row, opens the object in the YAML editor. Nothing
reaches the cluster until the server has answered a dry run of exactly your change, you have seen the diff, and you
confirm it. The editor needs `update` on the object; without it, Edit YAML stays visible with the
permission it needs, and in the detail with a lock. A kind whose API offers no `update` at all, as the server's
discovery lists it, has no Edit YAML. The account of the [demo cluster](../demo/) has no `update`, so nothing can be edited
there.

Edit YAML changes one object as it is on the cluster. To create objects, or to apply YAML you keep elsewhere, such as a
file from a repository, use [Apply a manifest](../apply/): it sets the fields the manifest names and leaves the
fields of other managers as they are.

## The editor

A small object opens whole for editing. A larger one opens as a list of lines, with line numbers, folding and search,
as the YAML tab shows it; **tap a line** to edit its block: the largest folded section around the line that fits, up
to 150 lines or 12 KiB, or the lines around it that fit. The open block has a border and says which lines it holds,
for example "Editing lines 9–40"; with TalkBack or a keyboard, each line says which lines it opens. **Done** puts the
block back into the document. This keeps typing as fast in an object of 5,000 lines as in one of 50. Lines do not
wrap; scroll sideways for long ones. A single line longer than 12 KiB cannot be edited here: a note above it says so,
and you change it with `kubectl edit`.

**Undo** and **Redo** step back and forth through every change, inside the open block first, then block by block, up
to 50 closed blocks. Search finds every place of a text, ignoring case, and opens the fold it is in. With a hardware
keyboard, **Ctrl+Z** undoes, **Ctrl+Shift+Z** or **Ctrl+Y** redoes, **Ctrl+F** goes to the search, **Esc** closes the
open block, and **Ctrl+Enter** does what **Review changes** does. Cmd works for Ctrl.

Characters that hide or reorder text, such as direction overrides and zero-width spaces, show as `¤` in the open
block, one for each, so you see that they are there; the YAML keeps them as they are.

On a phone, while you type, the cluster's card, the notices and the problems fold away to give the text the room; the
first problem stays in one line. Tap a problem with a line to open that line in the editor.

The editor turns correction and capitals off, and it asks the keyboard not to learn from what you type and to show no
suggestions: it sets Android's flags for no personalised learning and for no suggestions. So a keyboard that follows
them does not keep a key or a value of a Secret. The editor's search, every field where you type an object's name to
confirm, the log's filter, the YAML tab's search, the fields of **Add a cluster** and of a cluster's settings, and the
lines of **Edit labels** and **Edit annotations** ask the same. The fields of names and commands ask for keys only as
well, as a field for a visible password does: the pickers' search, the command palette, a list's filter and the
terminal. In those fields many keyboards leave out their microphone and their clipboard chip, so voice input is not
offered there; the terminal's **Actions > Paste** still pastes. Fields for a number, such as a port, and password fields ask nothing; keyboards do not learn from a password
field.

All of this is a request, and the keyboard decides what it does with it. Gboard, for example, turns to its incognito
mode for the two flags but may still show its suggestions; pock8s cannot make a keyboard show none.

Above the editor pock8s says when a change may not last: when a controller owns the object (a ReplicaSet of a
Deployment), when Flux or Argo CD applies it from a repository, or when it carries `kubectl apply`'s last applied
configuration. On a Secret, an application that only Argo CD's annotation names is not named. These notices add no extra step.

{{< screenshot src="feature-detail/edit-editor/compact-dark.png" alt="The editor on a phone: the cluster and object at the top, a notice that Flux applies the object, the server's reason next to spec.replicas, and the YAML with line numbers" caption="Editing, after the server refused a value" >}}

## Secrets

The values of a Secret are never shown and never leave the cluster's answer: each one is a chip marked with a lock that
you can keep or delete as a whole, but not change, split, copy or type. The values of its
annotations are chips too, since a tool can keep a copy of the Secret there. You can edit a Secret's labels, type and
keys, and set an annotation with [Edit annotations](../actions/). Setting a new value, or `stringData`, comes in a later
version; the editor says so when you try.

When the cluster refuses a change to a Secret, its message could quote the stored values, so pock8s hides the message. It
still shows the kind of reason and the policy or webhook that refused, by the name the cluster gives it. A field that a
policy or webhook names is hidden as well, since it could quote a value too; a field that the API server itself names is
shown.

{{< screenshot src="feature-detail/edit-sections/medium-dark.png" alt="A Secret in the editor on a tablet: masked values as chips on read-only lines, and one block open for editing with a mark on its line" caption="A Secret, one block open" >}}

## Review the changes

**Review changes** checks the YAML first: that it is one object, that its kind, name, namespace, `resourceVersion` and
`uid` are as you opened them, and that each masked value is in its place. A problem stands next to its line and nothing
is sent. Fields the schema does not know are only a hint: the server decides.

Then the server gets a dry run, which checks the change without saving it, of exactly the bytes a save would send, with strict field validation. On a cluster
behind a [write window](../write-safety/), the dry run needs the window too; pock8s asks for it, and your draft stays as
it is. If the server refuses, its reasons stand next to the fields they name, and a refusal without a field still says
that the server refused the object. If it does not answer, nothing was changed and you try again.

When an admission webhook or a policy refuses the change, pock8s shows it as one refusal by the cluster's admission
control, with the webhook's or the policy's own words and the status it answered with, and its reasons below. That holds
whatever status it chose: a webhook's 403 is not shown as a missing permission, and its 409 is not shown as a change by
someone else or as fields another manager owns, so nothing offers to rebase or to take fields over. pock8s says whether
the dry run or the save was refused. "Nothing was changed" in such a refusal speaks for the object: the cluster stored none of it. A webhook may do
more than answer, for example write to a system of its own, and pock8s cannot see or speak for that.

A 403 is a missing permission only when the cluster says so in RBAC's own words ("User … cannot patch …", or that you
may not grant permissions you do not hold), or says nothing at all. Every other 403 is shown as "The cluster refused it
(403)" with the cluster's words: Pod Security, a resource quota, a limit range, a namespace that is being deleted, or a
proxy in front of the cluster. Only a webhook's or a policy's refusal is called admission control's.

The diff shows what the server would store, in three views:

- **Changes**: each field with its value before and after, whether it is your change, set by the server (a default or
  a webhook), or your change that the server set otherwise, and who manages the field now, for example `Managed by
  argocd-controller (Apply)`.
- **Lines**: the YAML before and after, `-` for removed and `+` for added lines.
- **Side by side**: the same in two columns, on tablets and wide windows.

A long diff shows 250 lines at first; the button below them, for example **Show the next 250 lines, 500 left**, adds more.

The diff scrolls, and **Save** stays below it, with the field for the name where one is asked. Where that would leave
the diff less than half the screen, with a large font, a phone held sideways or the keyboard up, the whole review
scrolls instead, the diff first and **Save** below it. **Back to editing**,
or Back, returns to your draft as it is. The server's warnings, such as a deprecated API or a Pod Security warning,
stand above the diff. Every text from the
cluster is shown as it is, with hidden and direction-changing characters marked.

{{< screenshot src="feature-detail/edit-diff/compact-dark.png" alt="The review on a phone: the save button, the change list with spec.replicas from 2 to 3 as your change and imagePullPolicy set by the server" caption="The diff of the dry run" >}}

{{< screenshot src="feature-detail/edit-diff-side/expanded-dark.png" alt="The review on a wide tablet with the YAML before and after side by side" caption="Side by side" >}}

For a new pod template of a Deployment, StatefulSet or DaemonSet the review says that the server will start a new
rollout. A change of the replicas alone starts none, nor does a template that a paused Deployment or the update strategy
`OnDelete` holds back.

## Confirm and save

The confirmation is of the diff on screen and nothing else: change the YAML after the dry run, wait more than ten
minutes, or let the app lock, and you review again. How you confirm depends on the change:

- most objects in a namespace: tap **Save**, or hold it for a second on production and behind a write window;
- Secrets, ServiceAccounts, Roles and RoleBindings, cluster-scoped objects and custom resources, and an edit that
  overwrites someone else's change: type the object's name.

{{< screenshot src="feature-detail/edit-warnings/compact-dark.png" alt="The review on production after an overwrite: the server's warnings, the diff, and a field to type the object's name" caption="Warnings, and the name to type" >}}

After the save pock8s says whether the server stored the object as the dry run showed, or how many values differ, for
example because a webhook changed since. If the write window closed before you confirmed, open it again: the same diff
still confirms, unless pock8s was locked or in the background meanwhile or the diff is older than ten minutes; then you
review again. If pock8s did not send the change, it says why, for example because the app locked after you confirmed,
and what to do. If the answer was lost, pock8s says the outcome is unknown; your draft stays in memory until you leave
the screen, and **Check the object** takes you to the object to see what it holds. pock8s never sends the change again
by itself. A field another manager owns is listed with its manager and never taken over.

## When someone else changed the object

If the object changed on the cluster since you opened it, the server refuses the save, and pock8s shows what changed:

- **Changed by others since you opened it**, each field with its old and new value and who changed it;
- **Your changes**, and whether each still applies as it is;
- **Both changed**, the values you both changed differently, with a choice of **Keep theirs** (the default) or **Keep
  mine** for each.

**Keep my edit on the current version** puts your changes on the current version with your choices and opens the
editor again; **Overwrite their changes**, in red, keeps your value everywhere, so their version is lost, and saving
then asks for the object's name. Either way nothing is sent yet: a new dry run, diff and confirmation follow. **Back to
editing** keeps your draft as it is. If only the status changed, one
tap rebases.

{{< screenshot src="feature-detail/edit-conflict/compact-dark.png" alt="The conflict view on a phone: the replicas changed by others, your image change, and the image both changed with Keep theirs and Keep mine" caption="The conflict view" >}}

A masked value of a Secret cannot be merged. If one changed on the cluster as well, open the current version and make
your change again: opening the current version drops your draft.

## Your draft is not stored

The draft lives in the app's memory only, never on disk, because it may hold a Secret's keys. Turning the phone or
resizing the window keeps it, with the diff and your choices; Back from the editor asks first, and so does Esc on a
keyboard. The command palette, the rail and the dock leave without asking, and the draft is gone. A draft you discard, or
leave after saving, is gone: Edit YAML on the same object starts again from the object as the cluster holds it, with
nothing to undo. If Android closes pock8s while you edit, the draft is gone, and the editor says so and opens the
current version.
