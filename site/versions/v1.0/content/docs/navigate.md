---
title: Navigate
description: "Change cluster, namespace and kind in pock8s: the context dock on phones, the rail on tablets, the k9s-style command palette and keyboard keys."
weight: 4
---

pock8s keeps three values on every screen: the **cluster**, the **namespace** and the **kind**. You can change each
of them in two taps from anywhere, or type all three at once in the command palette.

## On a phone: the context dock

At the bottom of the screen, where your thumb is, the dock shows from left to right:

- **Home**, your clusters and what needs attention in them (see [Home](../home/)),
- the **cluster** chip with the cluster's code and an environment colour band; a lock marks a read-only cluster, and
  the time left replaces it while a [write window](../write-safety/) is open,
- the **kind** chip with the short name, for example `po` or `deploy`,
- the **namespace** chip,
- the **command button** `:`, which opens the palette.

Kind before namespace is the order of the palette and of k9s, as in `:deploy shop`.

Tap a chip to open its picker. The picker lists the previous value, your favourites, recent values and then all of
them, with a search field at the bottom; the keyboard is asked not to learn from what you type there, to show no suggestions and to show keys only
([what that asks](../edit/#the-editor)). Tap
the star of a row to make it a favourite. In the namespace picker you can also type a name that the list does not
show.

**Long-press a chip** to go straight back to its previous value.

In the cluster picker, **Open write window** stands beside the list and stays there while you scroll: above the list
where the app has its dock, under it in the tablet's picker. It is there when the active cluster is behind a
[write window](../write-safety/), and hides while you search and while the clusters load. The picker opens where the
active cluster is in view.

A phone held sideways keeps this layout: the dock, and lists with two-line rows, all beside the camera. With the keyboard
open a picker there shows its search field, **Close** and the rows, with the match that Enter takes beside the field; its title and **Open write window** are back when you hide
the keyboard. On medium
windows, such as a foldable, the dock stays and the list and the detail sit side by side; until you open an object, a
list with many columns takes the whole width.

## On a tablet: rail and breadcrumb

On large windows a rail on the left holds Home, the command button, your clusters and the pinned kinds. A cluster in
the rail is one tap away. A breadcrumb on top shows cluster › namespace › kind and the levels you drilled into; tap a part to
change it. The command field in the top bar opens the palette (Ctrl K). Both grow with the font size you set in Android.

The layout follows the width and the height of the window, not the device: a window less than 480 dp high has the
phone's layout however wide it is. Split screen and resizing switch between the dock and the rail, and keep your
place.

{{< screenshot src="feature-shell/shell-picker-namespace/expanded-dark.png" alt="Tablet layout: the rail with Home, the command button, the clusters PRD, STG and LAB and the kinds; the breadcrumb with prod-eu-1, payments and deploy; and the namespace picker, opened from it, with the previous namespace, favourites and recent ones" caption="Rail, breadcrumb and the namespace picker on a tablet" >}}

## Command palette

Open the palette with the `:` button, or with `:` or Ctrl K (Cmd K) on a hardware keyboard. The grammar follows k9s
command mode:

```
<kind-or-alias> [namespace | -A] [@cluster] [-l selector] [/filter]
```

Kinds and their short names come from the cluster's API discovery, so CRD short names work as in `kubectl`. Kinds of a
[pack](../packs/) have short names such as `ks` and `hr` too. When a short name belongs to kinds of several API
groups, the palette asks which one you mean; the core group always wins, so `po` and `svc` cannot be taken over. The
qualified name `plural.group` always works.

### Examples

| Type | To |
| --- | --- |
| `po` | list pods in the current namespace |
| `deploy kube-system` | list deployments in `kube-system` |
| `deploy -A` | list deployments in all namespaces |
| `po @homelab` | list pods on the cluster named or coded `homelab` |
| `po /crash` | list pods whose rows contain "crash" |
| `po /!Running` | list pods whose rows do not contain "Running" |
| `po -l app=api` | list pods with the label `app=api` |
| `po shop -l env in (prod, staging),!canary` | list pods in `shop` whose `env` is `prod` or `staging` and that have no label `canary` |
| `deploy -l tier=web /api` | list deployments with the label `tier=web` whose rows contain "api" |
| `/crash` | filter the list on screen, as its filter field does; the list stays where it is |
| `/-l app=api` | filter the list on screen by the label `app=api` |
| `ns shop` | switch to namespace `shop` |
| `ns -` | switch back to the previous namespace |
| `ns -A` | switch to all namespaces |
| `ctx homelab` | switch to cluster `homelab` |
| `ctx -` | switch back to the previous cluster |
| `ns` or `ctx` | open the namespace or cluster picker |
| `logs`, `yaml`, `describe` | the logs, YAML or overview of the object on screen |
| `home` | open Home |
| `access` | open [My access](../browse/#my-access) for the namespace in view |
| `helm` | open [Helm releases](../helm/) |
| `pf` | open your [port-forwards](../port-forward/) |
| `activity` | open Activity |
| `settings` | open the [settings](../settings/) |
| `import` | add a cluster |
| `apply` | open [Apply a manifest](../apply/) on the cluster in view, with the dock's namespace as the default |
| `api` | plain text: find objects named `api`, on this cluster or [all clusters](#search-across-clusters) |

A selector after `-l` is the same filter as a label you tap: the list shows it as a chip, and the first Back removes it
and shows the list without it. The palette takes every selector the [filter field](../browse/#filter) takes, with
spaces where a selector needs them. If the selector is not valid, the palette says why in place of what the line would
do, and Enter sends nothing; a screen reader reads the reason when you press Enter. A pinned or recent line that no
longer runs is put into the palette's line instead, with its reason.

Write verbs such as `scale`, `restart` or `delete` are recognised, but the palette runs none of them: it says, with or
without an argument, that they do not run from the palette and where to start them, from a row's actions or the detail
([Standard actions](../actions/)). The same for `sh` and for `pf` with a port: start a [shell](../terminal/) from a
pod's detail, a [port-forward](../port-forward/) from a pod or a service. `suspend` and `resume` say that you suspend
and resume a CronJob from its row's actions or its detail, and a Deployment's rollout with its own action **Resume
rollout** there. `reconcile` does not run from the palette either. For a Flux kind, open the object's detail:
**Reconcile**, **Suspend** and **Resume** stand there under **From the Flux pack** ([Packs](../packs/#flux)). `pf`
alone opens your port-forwards.

On a touch screen a row of tokens above the field, or beside it on a phone held sideways, inserts `@`, `ns`, `-A`, `/`
and `-l`. **Close** at the end of
the field closes the palette, as Esc, Back and a tap beside it do. With an empty line the
palette shows your pinned and recent commands. Tap the star of a suggestion to pin it. The keyboard is asked not to
learn from the line, to show no suggestions and to show keys only: the palette's own suggestions take the place of the
keyboard's.

### Search across clusters

Plain text finds objects by name. Under a line of three characters or more, **Search in** switches between **This
cluster**, the list on screen, and **All clusters**. With all clusters the palette looks for the name in namespaces, nodes, pods, Deployments,
StatefulSets, DaemonSets, Jobs, CronJobs, Services, Ingresses, ConfigMaps, Secrets and PersistentVolumeClaims of
every cluster you added, and shows a row per cluster with what it found there:

- clusters you are working in answer first, from what their lists already hold, then the others, one after the other;
- each cluster lists the names only, at most 200 per kind: a row that says **first 200 per kind** may have missed
  some, and **some kinds could not be read** means your account may not list all of them;
- a cluster that is away says **Not reachable** after a few seconds, and one that lets you list nothing says
  **No permission to list**;
- a cluster that needs you to sign in says **Sign in to search this cluster**. The search never opens a login page by
  itself: tap **Sign in** to log in, then search again. **Review server** works the same way;
- a cluster whose client certificate needs your confirmation says **Confirm it is you to search this cluster**, and
  one the vault has no credential for says **The credential is missing**, with **Add credential**;
- a cluster you added but never opened says **Not trusted yet**: the search does not contact a server whose certificate
  you have not confirmed yet. Tap **Review server** to check and trust the server on **First connection**.

Typing on matches the names again without asking the clusters, and names read in the last 30 seconds are used again;
Enter opens a single hit once every cluster has answered. Switching back to **This cluster** or closing the
palette stops what is still being read. Tap a hit to open it: pock8s switches to its cluster, namespace and kind. A
Secret is found by its name; its values are never read for the search.

{{< screenshot src="feature-palette/palette-search-all-clusters/compact-dark.png" alt="Palette with the line api, the scope switch on All clusters, and a row per cluster: found, sign in, first 200 per kind, not reachable, searching" caption="Search across clusters" >}}

### Completion

The palette completes the word under the caret by its place in the line:

- the first word completes kinds and their aliases: `dep` becomes `deployments`,
- the word after a kind, or after `ns`, completes namespaces of the target cluster,
- a word starting with `@`, or the word after `ctx`, completes clusters by name or code,
- after a namespace, an empty word offers the parts still missing: `@`, `/` and `-l`.

Namespaces match without regard to case: prefix first, then substring, then the typed letters in order, as in k9s.
If the cluster does not let you list namespaces, the palette offers the ones it knows (from the kubeconfig, your
favourites and recent use), and a typed name still works.

Every suggestion row reacts the same way:

- **Tap** (or Enter) acts: a kind opens its list, a namespace runs the line with it, a cluster switches to it.
- **Long-press**, the row's **arrow**, **Tab**, or **→** while grey ghost text shows, *completes*: the word goes into
  the field with a space, and the palette stays open with the next suggestions.

Example: type `dep`, long-press **deployments** (or press Tab), type `kub`, tap **kube-system**. Deployments in
`kube-system` open. Enter on `deploy kub` does the same: the best match is the top hit.

{{< screenshot src="feature-palette/palette-namespaces/compact-dark.png" alt="Palette with the line deploy kub, ghost text e-system, and namespace suggestions with an insert arrow on each row" caption="Namespace completion with ghost text" >}}

## Keyboard

With a hardware keyboard, outside text fields:

| Key | Does |
| --- | --- |
| `:` | open the palette |
| `/` | open the palette with `/`, to filter the list |
| `0` | all namespaces |
| `l` | logs of the object on screen |
| `d` | describe the focused field in a detail |
| Esc | back; an open sheet or field description closes first, and a list filtered by a label loses that filter first |
| Ctrl K or Cmd K | open the palette |
| Ctrl or Cmd with 1 to 9 | switch to the first to ninth cluster |

The terminal keeps Tab and Esc for the program in the shell. Ctrl+Shift+Tab and Ctrl+Tab leave it; see
[Terminal](../terminal/#the-terminal).

While a sheet, a picker or a question is open, only these work, and the screen behind it takes no keys:

| Key | Does |
| --- | --- |
| Tab, Shift Tab | go round through its controls |
| Esc | close it; the focus goes back to the control that opened it |

To cancel a write that is still waiting to be sent, press Esc first. By touch and with a screen reader you can cancel it
beside a screen's own sheet, such as the actions of a row, but not under a picker, the command palette or a question.

After Esc or Back from a screen, the focus is on the row or button you opened it from. When a screen goes on to its next
step, such as the review of a change, the focus is on the title of that step.

In the palette:

| Key | Does |
| --- | --- |
| Enter | run the line or the highlighted row |
| ↑ ↓ | move through the rows |
| Tab | complete |
| → | complete, while ghost text shows |
| Esc | close |

## Drill down

A tap on a row's body goes one level down, as Enter does in k9s. The info icon at the end of the row opens the
detail. See [Browse resources](../browse/#rows).

System back goes up one level. An open sheet, picker or question closes first, and the screen behind it stays. On a
list filtered by a label, tapped or typed after `-l`, it first removes that filter and stays on the list; the next
Back goes up as usual. With a detail open beside such a list, Back closes the detail first, then removes the filter.
