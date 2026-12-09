# Kubernetes Admin App: Product and Architecture Spec

Dec 4, 2026

## Summary and decision log

The app is a Kubernetes admin client for Android first, built with Kotlin Multiplatform and Compose Multiplatform, on top of a standalone pure Kotlin Kubernetes client library. It targets experienced admins and homelab users who want k9s speed on a touch device.

| Topic | Decision |
| --- | --- |
| Kubernetes client | Pure Kotlin on Ktor, planned and published as a dedicated standalone library. Discovery and OpenAPI v3 driven, dynamic resources. |
| UI toolkit | Compose Multiplatform, one shared UI for Android, iOS, desktop and web. |
| Auth in v1 | OIDC with PKCE, client certificate, static token, kubeconfig import by file, paste and QR code. Native cloud logins for EKS, GKE and AKS come after 1.0. |
| Network in v1 | Direct connection or OS-level VPN. SSH tunnel, HTTP or SOCKS proxy and identity-aware proxies are prepared as transport ports and stay in the backlog. |
| Navigation | Bottom context dock with cluster, kind and namespace chips, plus a k9s-style command palette. The dock replaces the tab bar. |
| Row tap | A tap on a workload row drills straight to its pods, as Enter does in k9s. A trailing info zone opens the detail, and long-press opens the action sheet. |
| Multi cluster | One active cluster with two-tap switching, plus a cross-cluster home and search. |
| CRDs | Generic view for every CRD from schema and printer columns. Rich support through declarative descriptors. Flux, Argo CD, CloudNativePG, cert-manager and Cilium ship as built-in descriptors. |
| Hard actions in v1 | Logs, exec terminal, port-forward, metrics and top. Drain, debug containers and cp are backlog. |
| Extras in v1 | Helm releases, read-only, and Prometheus charts. The home screen widget and background alerts, an opt-in feature that is off by default, come after 1.0. |
| Helm | Read-only for all releases. Rollback through Flux or Argo CD where they manage the release. Users without GitOps get the matching helm command to copy. Native rollback is backlog. |
| Production clusters | Read-only by default. Biometrics open a 10-minute write window. Exec and port-forward count as writes, on production always, and there they always need the window to start, also on a cluster set to write without one. |
| RBAC in the UI | Forbidden resource kinds are hidden behind a permanent, visible counter row that reveals them in one tap. Forbidden actions stay visible, disabled, with the missing verb. |
| Backup | Passphrase-encrypted export file. No sync backend. |
| Local data | Configs, favourites, history, descriptors and discovery cache in SQLDelight. Resource snapshots only as opt-in per cluster, encrypted, never with Secret contents; they come after 1.0. |
| License and distribution | Apache 2.0 for app and library. The source will be published once the main features are stable; the repositories stay private until then and going public needs the owner's explicit approval. Decided on 7 December 2026: GitHub Releases with Obtainium is the first-class channel, and F-Droid, through reproducible builds, follows once the repositories are public (moved out of 1.0); both carry the owner's signature. Google Play is not part of 1.0. It can follow later with its own signing key (Play App Signing with an app signing key that Google generates, plus a separate upload key) and the same package name, so there are no updates across Play and the other channels. See `docs/ROADMAP.md`, "Distribution and signing". |
| Team | One maintainer. Backlog is cut into small tasks with acceptance tests. |
| Process | Spec review first, repository scaffold after approval. |
| Road to 1.0 | Decided by the owner on 7 December 2026 and written down in `docs/ROADMAP.md`: versions 0.2 to 0.7, then 1.0. Cloud logins, alerts, the widget and snapshots moved behind 1.0. Every implementation step gets an independent review; there is no `v1.0.0` before a security, a UX/UI and an architecture review are in and the owner has decided on them. |

## Product scope

Version 1 is an Android app for phones and tablets that covers daily cluster administration without a laptop. The code is structured for iOS, desktop and web from the first commit, in that order. The order in which version 1 is reached, and what the owner moved behind it, is in `docs/ROADMAP.md`.

### Principles

- **Speed first.** Any cluster, namespace or resource kind is reachable in at most two interactions from any screen.
- **Live by default.** Lists and details are fed by watches. There is no manual refresh as the normal path.
- **Nothing dumbed down.** Every object offers YAML, events, relations and every action that RBAC permits.
- **Generic first.** Every feature works on unknown CRDs. Descriptors only add comfort.
- **Secure by default.** All protections are active at first launch. Opt-outs are explicit and per cluster.
- **No backend.** No account, no telemetry, no relay server. The app talks only to the clusters and identity providers the user configured.

### Scope

| Area | Version 1 | Backlog |
| --- | --- | --- |
| Platforms | Android phone and tablet | iOS, desktop, web |
| Clusters | Unlimited clusters, groups, colour tags, production flag, cross-cluster home and search | Fully merged multi-cluster lists |
| Authentication | OIDC with PKCE, client certificate, static token, kubeconfig import | After 1.0: EKS, GKE and AKS logins. Exec credential plugins on desktop |
| Network | Direct, OS-level VPN | SSH tunnel, HTTP and SOCKS proxy, identity-aware proxy |
| Resources | All built-in kinds, every CRD generically, descriptor packs for Flux, Argo CD, CloudNativePG, cert-manager, Cilium, user descriptors from file | More packs such as Gateway API, Longhorn, Traefik. Descriptors loaded from a ConfigMap |
| Standard actions | Get, describe, YAML edit with dry run and diff, apply, create, delete, scale, rollout restart, undo, pause and resume, cordon and uncordon, trigger CronJob | Drain, debug containers, cp, attach |
| Streaming | Logs across pods and containers, exec terminal, port-forward | Session recording |
| Observability | Events everywhere, metrics-server top, Prometheus charts | Custom dashboards |
| Helm | Releases, values, manifest, notes, history, revision diff. Rollback through Flux or Argo CD where they manage the release | Native Helm rollback for releases without GitOps |
| Background | No background checks and no widget | After 1.0: opt-in alerts, off by default, and the home screen health widget. Push relay |
| Data | Encrypted export and import of configuration | After 1.0: opt-in encrypted snapshots per cluster. End-to-end encrypted sync |

The entries marked "After 1.0" were part of version 1 until the owner's decision of 7 December 2026. Their design in this spec stands; only the order changed. They are the backlog rows M8-1, M8-2, M8-3 and M8-5.

## UX and navigation

Navigation is a bottom context dock plus a command palette. The dock replaces the tab bar and shows cluster, kind and namespace on every screen, so each switch costs two taps from anywhere.

### What the research found

- kubenav keeps the namespace choice inside each resource list, and favourite namespaces are typed by hand in settings. A user review and the developer's reply confirm this ([App Store](https://apps.apple.com/us/app/kubenav/id1494512160)).
- Lens shows the opposite failure. Its multi-select namespace picker turned one switch into four interactions, and one user reported two incidents after the change ([Lens forum](https://forums.k8slens.dev/t/namespace-dropdown-selector-sucks/3737)).
- Android is thinly served: kubenav plus two small closed apps. No touch app reproduces k9s command mode. The closest is an iOS app with a kind shorthand search ([Foredeck](https://apps.apple.com/app/id6807166709)).
- Material guidance advises against stacking a toolbar on a navigation bar ([9to5Google](https://9to5google.com/2025/05/18/material-3-expressive-toolbars/)). The dock therefore is the navigation.
- From Android 17, apps cannot opt out of resizing on screens of 600dp and wider ([Android Developers Blog](https://android-developers.googleblog.com/2026/02/prepare-your-app-for-resizability-and.html?hl=en)). Adaptive layout is mandatory.

### Context dock

- Content from left to right: Home, cluster chip, kind chip, namespace chip, activity badge, command button. Kind comes
  before namespace so the dock reads like the palette's `:` command and k9s (`:deploy shop`); the owner asked for this
  order after using 0.1.1. The breadcrumb on expanded windows stays cluster › namespace › kind, because it is a path
  that the drill levels continue after the kind.
- The cluster chip shows a short code in the environment colour, plus a lock while the cluster is read-only.
- The kind chip shows the short name, for example `po`, `deploy`, `hr`.
- The activity badge appears only while logs, terminals or port-forwards are running. It opens the activity tray.
- A chip opens a bottom sheet. Rows are ordered from the thumb upward: previous value, favourites, recents, full list. The search field sits at the bottom of the sheet.
- Long-press on a chip jumps back to the previous value.
- Namespace is a single namespace or all. There is no multi-select in version 1.
- Last namespace, last kind, favourites, sort and filters persist per cluster across restarts.
- Changing a chip replaces the list in place and adds no back stack entry.
- In logs, terminal and editor the dock gives way to the keyboard. A thin strip with cluster colour, code, namespace and target stays visible.
- A setting mirrors the dock for left-handed use.

[Drawing in the online spec, not exported: Pod list on a phone with the context dock · production cluster, read-only]

The red edge and the lock mark a production cluster in read-only mode. The dock keeps this place and shape on every screen.

### Switching cost

| Task | Touch | Keyboard |
| --- | --- | --- |
| Namespace from favourites or recents | 2 taps | `:ns name` Enter |
| Any namespace | 2 taps plus 2 to 3 characters | `:ns name` Enter |
| Previous namespace | 1 long-press | `:ns -` |
| All namespaces | 2 taps | `0` |
| Pinned kind | 2 taps | `:po` Enter |
| Any kind by alias | 1 tap, type `hr`, Enter | `:hr` Enter |
| Cluster from favourites or recents | 2 taps | `:ctx name` Enter |
| Kind, namespace and cluster at once | Palette: `po kube-system @homelab` | Same string |
| Problem on Home to the failing object | 1 tap | Arrows, Enter |

### Command palette

- Entry points: the `:` button in the dock. On a keyboard `:` for kinds, `/` to filter the current list, Ctrl or Cmd with K for everything.
- Grammar, compatible with k9s where k9s defines it: `<kind-or-alias> [namespace | -A] [@context] [-l selector] [/filter]`.
- Examples: `po`, `deploy kube-system`, `hr -A`, `ks @homelab`, `po /crash`, `po -l app=api`, `po -l env in (prod, staging) shop`, `deploy -l tier=web /api`, `/-l app=api`.
- A selector after `-l` is the list's label filter, the same as a tapped label (see "Lists and drill-down" for the grammar and the checks): `-l` after a kind opens the list with it, `/-l` filters the list on screen where it is. `/text` and `/-l` on the list on screen act as its filter field does: the list, the filter a drill opened it with and the stack stay, the text becomes the list's text filter (kept per kind, as the field keeps it, and shown in the field), and the selector is pushed onto the list. It takes the words of a complete selector, so a namespace or `@context` may follow it; the text after `/` takes the rest of the line and may hold the `-l` instead, as the filter field does. One `-l` per line. An invalid selector replaces the preview of the top row with "Not a label selector" and the reason. The reason is quiet while the user types, so a screen reader does not read it on every keystroke; Enter runs nothing and records nothing, and makes the reason a polite live region, announced once, until the next keystroke. Pinned and recent lines, and suggestions, are parsed again when they run; one that is invalid, by its selector or otherwise, is put into the line instead, so its reason shows.
- Verbs act on the current object or selection: `logs`, `sh`, `restart`, `scale 3`, `cordon`, `reconcile`, `suspend`, `yaml`, `pf 8080`. Destructive verbs open the normal confirmation.
- Plain text searches object names in the active scope.
- Touch aids: a token key row with `@ctx`, `ns`, `-A`, `/`, `-l`, removable scope pills for cluster and namespace, and one top hit row.
- Removing the namespace pill searches all namespaces. Removing the cluster pill searches all clusters.
- The empty state shows pinned commands and the last ten commands, so the palette works without typing.
- Aliases come from discovery short names, descriptors and user aliases. A k9s `aliases.yaml` can be imported.
- Any palette string can be pinned, named and bound to a hardware hotkey. A pinned command stores text only and is parsed again on every run, so its verbs pass `ActionGuard` like typed input. A hotkey is never a confirmation.
- Reserved words are matched before any kind: `ctx`, `context`, `ns`, `namespace`, `home`, `activity`, `settings`, `import` (add a cluster), `access` (My Access of the namespace in view), `pf` and every verb word (`logs`, `log`, `sh`, `shell`, `exec`, `restart`, `scale`, `cordon`, `uncordon`, `reconcile`, `suspend`, `resume`, `yaml`, `describe`, `desc`, `delete`, `del`). An alias that is a reserved word is rejected and reported.
- Name clashes: the core group wins, so no CRD short name or alias can take over `po` or `svc`. A clash between non-core kinds asks which one was meant. The qualified `plural.group` always works.
- Verb arguments are parsed and bounded: `scale` takes 0 to 999 in ASCII digits, `pf` takes a port or `local:remote` from 1 to 65535.

#### Completion

The palette completes the word at the caret by its place in the grammar. Touch and keyboard get the same suggestions.

- Slots:
  - The first word is the kind slot: kinds and their aliases. A kind is completed with the shortest of its names that
    extends the typed word and names that kind alone, so `dep` becomes `deployments`.
  - The word after a complete kind is the namespace slot, unless it starts with `@`, `/` or `-l`. The words of a
    selector after `-l` are the selector's, up to where it is complete. The word after `ns`
    is one too. A cluster-scoped kind has no namespace slot.
  - A word starting with `@` is the context slot, and so is the word after `ctx`.
  - An empty word after a given namespace offers the parts still missing: `@`, `/` and `-l`; after a selector `/` is
    still offered, because the two go together.
  - Nothing is suggested for verbs, plain search text, the filter (everything after `/`), a selector after `-l`, a
    second namespace or a second context.
  - The caret may stand anywhere. The whole word under it belongs to the slot, and `@context` may come before or
    after the namespace.
- Namespaces come from the target cluster: the `@context` of the line, else the active cluster.
  - They match without regard to case: prefix first, then substring, then the typed characters in order as in k9s.
    The matched characters are highlighted.
  - With an empty word the current namespace and the recent ones come first, then favourites, then the rest.
  - At most eight are shown, followed by `-A` and by a row that opens the full namespace picker with the rest of the
    line applied.
  - Names go through `UntrustedText`.
- When the cluster cannot list its namespaces, forbidden or not reachable, the palette offers the namespaces it knows
  without listing: the kubeconfig namespace, the current, previous, favourite and recent ones. A typed name still
  runs, and a quiet line under the "Namespaces" header says why. While the list loads, the remembered names show at
  once and a loading line follows after 400 ms.
- Clusters for the context slot are matched by name and code and shown with their environment badge, the read-only
  lock and "current". Completion inserts the name, or the code when the name has spaces or is not unique.
- Top hit. When the namespace slot holds a word and the cluster listed its namespaces, the top hit is the line with
  the best match, so Enter on `deploy kub` opens deployments in `kube-system`. The best cluster works the same in the
  context slot. Three things stay as typed: a remembered name never replaces a partial word, a lone `-` (the previous
  namespace) is kept, and plain text in the kind slot is a search.
- Ghost text after the caret shows the rest of the best match, or of the highlighted row.
- Acting and completing work the same on every suggestion row: kind, namespace, `-A`, cluster, recent and pinned
  lines.
  - A tap acts, and so does Enter. A kind opens its list in the current scope, a namespace runs the line with it, a
    cluster switches to it, and a recent or pinned line runs.
  - Completion inserts the row's word in place of the word at the caret and adds a space. The caret moves after it,
    and the keyboard and the palette stay open with the next slot's suggestions. Several inputs complete:
    - a long press, with haptic feedback and without also tapping, or a secondary click;
    - the trailing insert arrow;
    - the accessibility action "Insert into command";
    - Tab, or the right arrow while ghost text shows.
  - A grammar row (`@`, `/`, `-l`) inserts its token on a tap as well. Up and Down move through the rows.
- Example: `:`, `dep`, long press on deployments (or Tab) gives `deployments ` and the namespaces of the cluster;
  `kub`, then a tap on kube-system, opens deployments in kube-system.

### Lists and drill-down

- A tap on a workload row drills straight to its pods, as Enter does in k9s. Pod leads to containers, container leads to logs.
- Rows have two lines at 56dp. Line one: status glyph, name in monospace, primary value such as ready count. Line two: status reason, then restarts, age, node or usage.
- A compact one-line density is a setting.
- Columns come from the server-side Table data. Descriptors can override placement.
- Quick filter chips sit under the header: Failing, Warnings, and every active label or text filter as a removable chip.
- Labels are tappable everywhere and filter the current list. In an object's detail, where there is no current list, a tap on a label opens the list of the object's kind in its namespace filtered by `-l key=value`; the label's description is a long-press, right click, `d` or the named action away (decided by the owner, 7 December 2026).
- A label selector the user types is the same filter as a tapped label, everywhere one can be typed (decided by the owner, 7 December 2026: "Yes, everywhere"). It becomes the list's `labelFilter` with the same chip and the same Back rule below, and it is not saved per kind.
  - Where: the list's filter field takes `-l` and a selector anywhere in the line; Enter applies it. The `-l` part becomes the label filter, the rest of the line stays the text filter (`-l app=web crash`, `!canary -l tier=db`). While the line holds `-l`, the text waits for Enter too, because half a selector is not one.
  - Grammar, as `kubectl -l` reads it (apimachinery `labels.Parse`): `key=value`, `key==value`, `key!=value`, `key in (a,b)`, `key notin (a,b)`, `key`, `!key`, `key>1` and `key<1` with whole numbers, several requirements joined by commas. Keys are qualified names (an optional DNS subdomain prefix of at most 253 characters and `/`, a name of at most 63 letters, digits, `-`, `_` and `.` that starts and ends with a letter or digit), values are empty or follow the name rule. As there, `()` is the set of the empty value, and `in` and `notin` are plain words where a key or a value stands (`in=x`, `!in`); every selector the app prints reads back as itself. A selector with spaces runs on over them while it is not complete: inside parentheses, after a comma or an operator, and before a comma, an operator, a parenthesis, or the `in` or `notin` after a bare key; so `-l env in (prod, staging) crash` is a selector and a text. One `-l` per line.
  - An invalid selector is never sent. The field keeps the line, turns to its error colours and names the reason under it, with the part that was typed (`The value "-web" must start and end with a letter or digit…`); the reason is a polite live region, and the next edit clears it. The server stays the authority: it gets the selector as typed, spaces normalised (`env in (prod,staging),tier=web`), as `labelSelector` of the list and its watch, joined by a comma to the drill's selector when there is one.
  - A list has one label filter. A typed selector on a list without one is pushed onto it, as a label tapped in the list's own pane is, so the first Back shows the list unfiltered where it was; on a list that has one it replaces it in place, so one Back still clears it. A list beside a detail is filtered where it is and the detail stays.
  - The chip has a line of its own above the quick filters, `-l` and the selector in monospace, wrapped after its commas, so a selector of several requirements is read whole at every width and text size. A tap anywhere on it removes the filter (48dp target); a screen reader hears "Label filter app=web, remove". The selector is drawn as untrusted text: a tapped label is the cluster's text, a typed one may be pasted.
  - The selector lives in the route, so it survives rotation and process death; a saved selector is parsed again on restore, and one that does not parse starts the stack over at Home. The label selector that 0.1 saved per kind from the filter field is no longer read.
- Back undoes a label filter before it leaves the list: on a list a tapped or typed label filter filtered, the first Back, Esc or tap on the filter's chip shows the same list without that filter; the next Back goes where it went before. When the filtered list was pushed onto the same list unfiltered (a label tapped in the list's own pane on a tablet), Back returns to that list, so the same list never sits twice on the stack. The filter is part of the list's route (`labelFilter`), so the stack decides this (`DrillStack.back`) and it holds for the system back gesture, Esc and a stack restored after process death alike. While a detail sits above the filtered list beside it, Back closes the detail first, and the filter's chip drops the filter where the list is and keeps the detail. A selector that came with a drill (the pods of a Deployment) is the list itself, not a filter on it, and Back leaves it as before (decided by the owner, 7 December 2026).
- Lists update live. Row keys are stable, and reordering waits while a finger is on the list.
- Every list state is distinct: syncing, empty, filtered empty, forbidden, unreachable. An empty list never stands in for another state.
- All lists are virtualised and paged.
- System back pops one drill level, except on a list a label filter filtered, where it drops that filter first (see "Labels are tappable everywhere"). From the list root it leads to Home. Scroll position and filters are restored.
- Every object shows its owner chain as a tappable breadcrumb, for example `deploy/api`, `rs/api-7d9f8`, `pod/api-7d9f8-x2k4q`.

### Row interaction

A row has two targets and one accelerator: the body drills down, a trailing info zone opens the detail, and long-press opens the actions. The second research pass combined both candidate ideas, because each covers what the other lacks.

[Drawing in the online spec, not exported: List row with two targets · body and info zone]

- **Body.** A tap drills to the children. On a 360dp phone the body keeps 87 percent of the row width.
- **Info zone.** A trailing zone of 48 by 56dp with a thin divider and an info icon opens the detail view. It exists only on kinds that drill.
- **Leaf kinds.** ConfigMap, Secret, Ingress and CRDs without a drill rule show no divider and no icon. The whole row opens the detail. The divider therefore always means two targets.
- **Long-press.** A haptic tick, then a bottom sheet for this object: header with object and cluster, read actions, reversible actions, Select and Copy, destructive actions last. Right click opens the same set.
- **No hidden-only function.** Every action in the sheet is also on the detail view. Long-press only saves experts one screen. Platform guidance treats hidden gestures as accelerators for exactly this reason ([Apple HIG](https://developer.apple.com/design/human-interface-guidelines/context-menus), [NN/g](https://www.nngroup.com/articles/3d-touch/)).
- **Selection.** An explicit mode, entered from the sheet, with Space or with Ctrl or Cmd click. Rows then show checkboxes and the dock becomes a selection bar. Long-press never selects, because an accidental selection mode would turn the next drill tap into a bulk selection.
- **Status glyph.** Not a target. One extra target per row is the limit at this row height ([Compose accessibility defaults](https://developer.android.com/develop/ui/compose/accessibility/api-defaults)).
- **Swipe.** No swipe actions in version 1.
- **Precedent.** Apple's list guidance separates a row that drills from an info button that shows details ([Apple HIG](https://developer.apple.com/design/human-interface-guidelines/lists-and-tables)). Android Settings ships rows with two click targets ([AOSP](https://source.android.com/docs/core/settings/patterns-components)).

| Kind | Tap on the body drills to |
| --- | --- |
| Deployment, StatefulSet, DaemonSet, ReplicaSet, Job | Pods |
| CronJob | Jobs |
| Pod | Containers, including init and ephemeral containers |
| Container | Logs |
| Node | Pods on the node |
| Namespace | Sets the namespace chip and shows the last used kind there |
| Service | Pods behind the selector |
| PersistentVolumeClaim | Pods that mount it |
| HelmRelease, Kustomization, Argo CD Application | Managed objects as a mixed list |
| CloudNativePG Cluster | Instance pods |
| ConfigMap, Secret, Ingress, PV, HPA, RBAC kinds | Nothing. The row opens the detail |
| Unknown CRD | Pods if the CRD has a scale subresource with a selector, otherwise the detail |

- A descriptor can declare the drill target of its kind, for example by selector, owner reference or inventory.
- Teaching without a tutorial: one annotated example row after the first cluster connects, one hint line for long-press shown at most twice, and a `?` overlay with all gestures and keys.
- Screen readers get one stop per row with named custom actions for detail, logs, YAML and select.

### Home across clusters

- **Needs attention** is one merged feed across clusters, sorted by severity, then recency. One tap opens the object and switches the active cluster.
- Built-in rules: failing pods, workloads below desired replicas, nodes not ready. Descriptors add rules, for example failed HelmReleases, expiring certificates, unhealthy database clusters.
- **Pinned** objects show live status.
- One row per cluster: status, code, name, version, nodes ready, failed and warning counts, latency, age of data.
- The app does not connect to every cluster at cold start. Pinned clusters refresh in parallel with a short timeout, the rest on demand.
- An unreachable cluster is a normal state on mobile and is shown calmly with its last known data.

Decided with M7-1 (0.2):

- **When.** Opening Home asks the pinned clusters and those with a live session; a cluster asked less than a minute ago is not asked again. Pull to refresh and the Refresh button ask every cluster, a row's button asks one. Nothing runs in the background, no watch is opened, and nothing runs while the app is locked (`VaultLocked` comes back at once and Home keeps what it showed). Leaving Home or the app going to the background (`ON_STOP`) cancels the checks still running: the ViewModel lives as long as the activity, and a check nobody looks at must not go on reading for up to 12 s. The clusters a stop cut short are asked again, all of them, when Home opens next, so a rotation in the middle of "Refresh all" finishes it instead of narrowing it to the pinned and live clusters.
- **Sessions.** A summary reads through `ClusterSessions.glance`: the same gate as `open` (vault, consent, local network, CA pin), but no slot of the three and no LRU move, so Home never evicts a session the user works in. A live session is reused. A lock, a renewal, a removal or an eviction that closes the session while a glance reads makes the glance return `VaultLocked` (a lock) or `SessionClosed` (the rest) instead of what the block read, and a summary with a list cut off that way is no answer: it is not kept, it does not show as a failure, and it does not count as asked, so opening Home asks again.
- **Bounds.** `SummaryPolicy`: 4 s to reach the server (`GET /version`), then the five lists in parallel with 8 s each. At most four clusters read their lists at a time; the limit covers the lists only, not the session gate with its first-contact probe and not `/version`, which run for every cluster at once, because an unreachable cluster holding a place for 4 s would make the others wait. Results arrive per cluster, so a cluster that does not answer delays no other one.
- **Cost per cluster.** `GET /version` plus one page (`limit=500`, no continue) each of nodes, pods, Deployments, StatefulSets and DaemonSets, as plain JSON with gzip. When the pods fill the page, one more page of pods with `status.phase!=Running,status.phase!=Succeeded`, so pending, failed and evicted pods beyond the first page still show; a pod in a crash loop is Running and beyond the first page shows only through its workload below desired. The row says "first 500 of N pods and the M not running". A kind refused cluster-wide is read once more in the cluster's last namespace when the access cache allows it. Measured on k3d with 1 node, 15 pods and 6 Deployments: 150 KB uncompressed, 23 KB on the wire. A full page of 500 pods is a few MB uncompressed. Pods stay full JSON: the owner decided on 7 December 2026 to use the Table format only if it removes no information now, and it does. Measured on k3d with 15 pods: full objects 191,631 bytes (12,601 gzip), a Table with `includeObject=None` 8,180 (1,921 gzip), with `includeObject=Metadata` 105,673 (6,947 gzip). The Table's pod columns are Name, Ready, Status, Restarts, Age, IP, Node, Nominated Node and Readiness Gates; `Metadata` adds only `metadata`. Missing are the conditions, so a pending pod that cannot be scheduled (`PodScheduled=False`, reason `Unschedulable`, a warning on Home) reads only "Pending", and the time of the last `Ready` transition, so the feed's "since" of a crash loop would become the pod's age (30 h instead of minutes on k3d); also missing are each container's state with its terminated reason and exit code and the init containers' states, which `HealthRules` reads one by one.
- **Rules.** The built-in rules use `HealthRules`, the rules of the lists and the detail, so a failed pod on Home is one the list's Failing chip shows. A completed Job pod is healthy and not listed; an evicted pod is failed until it is deleted; a cordoned node that is Ready is suspended, counted as ready and not listed; a workload below desired that is not paused and not being deleted is listed. `AttentionRules` is the seam where descriptor rules (M6) join.
- **Truth of the row.** "Healthy" with its glyph needs every list read and nothing found. A partial answer that found nothing says "No problems found · partial" with the Unknown glyph, and an answer that could read none of the lists is "No access" (Unknown) when the cluster refused every one, and "Lists could not be read" (Unknown) when any of them failed for another reason, such as a timeout; it does not count among the clusters that answered, and it is not kept. A rolling-out Deployment stays "below desired", shown as Progressing (decided by the owner, 7 December 2026).
- **Credentials and trust.** `LoginRequired` shows "Login needed" with a Log in button and `CaChanged` and `TlsUntrusted` show the trust state with Review server; unlike the browse screens Home opens neither screen by itself and never a browser. `LocalNetworkDenied` shows its text only, as on the pickers.
- **RBAC.** A list refused cluster-wide is a gap the row names: the permission it needs, the namespace it was read in, or the first page of how many. Nodes without a complete list have no count. A namespace-bound user sees the problems of the namespace they last used.
- **Persistence.** Per cluster the last answer's time, version (at most 64 code points, cut where the port reads it), node counts, failed and warning counts and whether it was partial (`cluster_summary`, schema v2). Object names and reasons stay in memory, so the feed is empty after a restart until a cluster answers; a remembered count says so.
- **Pinned objects** are not built in 0.2; see the open questions, where the decision for a later step is recorded.

### Logs, terminal and editing

- **Logs.** Source chips per pod and container, each with a colour and a two-character tag. Wrap is on in compact windows and off in medium and expanded ones, with a one-tap toggle. Scrolling up pauses follow and shows a pill with the count of new lines.
- **Log lines.** A tap opens the full line with timestamp, source and pretty-printed JSON when it parses. The buffer is a ring of 5,000 lines by default.
- **Log states.** A container that has not started says it waits, with the reason. A pod without a node counts as waiting too: the server answers its log with an empty 204, so the app reads the pod and shows the scheduler's reason instead of reconnecting in silence. A denied log names the missing `get pods/log`; the Logs actions stay visible and disabled when RBAC is known to deny it.
- **The kubelet's "unable to retrieve container logs".** Right after a crash, for about as long as the restart back-off (at most about 85 seconds, seen on Kubernetes 1.37 with containerd), the kubelet answers the previous log with a 200 that holds only `unable to retrieve container logs for <runtime>://<id>`: it still reports the instance that just exited as the current one, so "previous" names the one before it, which is removed. kube-kmp fails that answer as `LOG_NOT_RETRIEVABLE`; it is never shown as a line. Two states, because the two cases differ in what the screen can promise (decided for this change, pending the owner's review):
  - *Previous log:* `LogFailure.PreviousNotAvailableYet`, "Previous log not available yet", with the reason (the container crashed moments ago, the log is readable after its back-off), Retry and Show the current log; until the restart the current log is the crashed instance's, and the text says so. The follow asks again on its own every 5 seconds for 2 minutes (`LogLimits.notYetRetry`, `notYetRetries`), longer than the back-off, then stops and says so; Retry starts another round. The retry lives in the follow like every other retry of a stream, so it repeats only that source, adds no marker to the log, and runs only while the screen collects the follow: it stops with the streams a few seconds after the screen leaves the foreground. A fixed pause rather than a growing one, because the log reads as soon as the back-off ends. The source keeps its state between attempts, also when the port reports an attempt as opened before its error arrives on a slow link (only a line or a clean end changes it), so the screen does not blink; there is no activity bar, the words say what happens, as for a container that waits to start. The headline and the line under it that says whether the app still asks are one polite live region, so the state is announced when it appears and once more, in words, when the app stops asking. A return to the screen after the bound starts a new round, as the streams resume.
  - *Current log:* `LogFailure.NotRetrievable`. The runtime lost the instance the kubelet names or does not answer, and nothing says when or whether that passes, so "not available yet" would promise too much. The follow retries it like a lost connection (growing pauses, at most `LogLimits.maxReconnects` in a row), then "The log cannot be read" names the reason and offers Retry.
- **New log states of the library.** kube-kmp may add `LogUnavailableReason` entries in any 0.x release. The gateway maps unknown ones to the generic failure (`LogFailure.Other`); its `when` keeps an `else` branch, so the compiler no longer checks it for missing entries, and `LogPortTest` lists every known entry with its mapping instead.
- **Terminal.** Full screen with identity strip. Key row in two pages: `ESC TAB CTRL ALT` and arrows, then `| / - ~ HOME END PGUP PGDN`. Ctrl and Alt are sticky. Pinch changes font size. A dropped connection shows a clear state with one-tap reconnect. The emulator core is `terminal-core` (decision 0004): a VT100 and xterm subset that reflows the main screen on a size change, refuses clipboard writes (OSC 52), keeps no title and follows no link. How it is built (backlog M5-3, module `feature-terminal`):
  - *Where a shell starts.* A pod's detail has Shell, and each card of a main or ephemeral container on the Containers tab has its own. Shell on a pod with one main container opens that container; with more it shows the Containers tab to pick one. A shell needs `get` and `create` on `pods/exec` of that pod (the API server authorizes the WebSocket upgrade as `get`, and from Kubernetes 1.35 asks for `create` as well); when the permission cache knows either is denied, Shell stays visible, disabled, with the missing permission, as Logs does. The palette verbs `sh`, `shell` and `exec` and the key `s` are not wired yet.
  - *Which shell.* The command is `/bin/sh -c` with a short script that sets `TERM` to `xterm-256color` unless the image sets one and runs `bash` when there is one, else `sh`. An image without `/bin/sh` ends with "No shell in this container".
  - *States.* Connecting, running, exited with the exit code, failed with the reason, and closed with why (lock, background, the write window closed, the cluster's session closed). Reconnect is one tap and never automatic: it is a new exec through the gate, with a new confirmation where the tier asks for one. Only a tap opens a shell: the tap on Shell that drilled the terminal, once (the screen saves that it was shown before it asks the guard, so a restored screen opens nothing), a later tap on Shell that drills it again, or Reconnect. Back to the terminal from a screen above it and a restore after the process died show the closed state with Reconnect. Leaving the screen closes the session; there is no background exec and no activity tray entry for a terminal. A container name that is not an RFC 1123 label, which no API server returns, never reaches a request: the screen fails with "no container of this name".
  - *Screen.* The identity strip on top (cluster colour, code and the session's state; under them namespace, pod and container, wrapped, never cut; one Actions menu with Copy screen, Paste, the text size, Disconnect and Close), the terminal surface, the key row under it. The surface draws the core's cells on a canvas in the app's monospace font, with the cursor and the 256 and 24-bit colours; the first 16 colours and the default ones follow the app theme. Its size in cells follows the layout and the font size, and a change goes to the session at most every 200 ms. Pinch changes the font size, from 8 to 28 sp. Dragging scrolls the scrollback (5,000 lines, the core's default); new output does not move a view scrolled back, and a chip jumps back to the bottom.
  - *Input.* A tap on the surface brings up the soft keyboard, which types into the terminal (an ASCII keyboard, autocorrect and capitals off, not a password field, so no autofill is offered; a platform input connection with no suggestions and no personalised learning, as Termux has, is a follow-up); a hardware keyboard types too, with Ctrl, Alt, arrows and the function keys. Ctrl and Alt on the key row latch for the next key and release after it; a second tap releases them. Keys go through the core's encoder, so arrows follow the program's cursor key mode, as `vi` and `less` ask.
  - *Copy and paste.* Copy takes the lines in view and is always a sensitive copy: a terminal shows whatever the pod prints. Paste happens only from the Paste button, never by itself; text that the keyboard inserts at once (more than one character with a line break or a C0, DEL or C1 control character: a clipboard chip, an accessibility Paste, dictation) is treated as a paste too, while Enter alone stays Enter. The text goes through the core's paste encoder, which removes control characters and brackets it when the program turned bracketed paste on; text with a line break is shown first, with its line count (a line break at the end adds none) and its first six lines with control characters as visible marks (the window is secure like every window of the app); a longer text says "First 6 of N lines" above them, so the preview never passes for the whole (8 December 2026: the preview stays). It goes out whole and only after the user confirms, because a shell runs each line.
  - *Untrusted output.* What the pod prints is drawn only as cells inside the surface, never as app text, a title, a dialog or a link. A clipboard write (OSC 52) is refused and said once per session in a snackbar. The bell does nothing. The core's answers to queries go back through a bounded queue that drops them when the session does not take them.
  - *Speed.* The core is not thread safe, so it lives on one thread of its own; output is written in chunks of 16 KB with the thread given up between them, and the surface draws the newest picture once per frame (decision 0004).
  - *Accessibility.* The surface is one node whose description names it ("Terminal, 80 columns by 24 rows") and whose text is the lines in view, so a screen reader can read the screen; the key row's keys are buttons with spoken names, and a latched Ctrl or Alt says so in its state. The key row keeps a minimum touch size at large font sizes and scrolls sideways when it does not fit.
- **Port-forward.** A local port on `127.0.0.1` forwards to a port of a pod, so a browser or a database client on the device reaches it, as `kubectl port-forward` does. How it is built (backlog M5-4, module `feature-portforward`; decided for M5-4 where the spec was open, pending the owner's review, see "Open questions"):
  - *Where it starts.* Port-forward on the detail of a pod or a service opens the start screen. It lists the ports the pod's containers declare (`spec.containers[].ports`, TCP only; UDP and SCTP ports are shown and disabled, because port-forward carries TCP), and a field for a port nobody declared, 1 to 65535. A service resolves to a pod once, at the start, as kubectl does: the pods its selector matches, the ready ones first and of those the oldest, its port to the pod's port (a number, or a named port looked up in that pod's containers). A service without a selector or without a ready pod says so and forwards nothing. The forward then belongs to that pod; when the pod goes, the forward fails and is started again from the service. The local port is chosen by the system unless the user types one (1024 to 65535; Android lets an app bind nothing lower); a port already in use fails with "Port in use" and starts nothing.
  - *Permissions.* A forward needs `get` and `create` on `pods/portforward` of the pod by name, as exec does (kube-kmp measured `get` alone refused on 1.37). When the permission cache knows either is denied, Port-forward stays visible, disabled, with the missing permission; for a service the check runs against the resolved pod on the start screen.
  - *Where forwards are.* Every forward, on every cluster, is in the activity tray (`Route.Activity`; the dock's activity badge and the bottom panel of expanded windows open it, and so does the palette word `pf`). A row names the cluster with its colour and code, the namespace and pod, the pod's port and the local address, and its state: connecting, active with the count of open connections (and the last connection's failure, for example nothing listening on the port in the pod), failed with the reason, or stopped with why. An active forward offers Copy (the address `http://127.0.0.1:<port>`, or `https://` when the pod's port is named `https` or is a usual TLS port such as 443 or 8443; a plain copy) and Open in the browser, and Stop; an ended one offers Dismiss. The tray says how long each forward has run and when it will end at the latest.
  - *The notification.* While a forward connects or runs, an Android foreground service shows one ongoing notification on its own channel ("Port-forwards", low importance, no sound): the cluster code, namespace and pod, the pod's port and the local port of each forward, with the elapsed time as a chronometer, and a Stop action (Stop all when several run). Tapping it opens the app, behind the lock like every start. Names from the cluster are sanitized before they reach the notification, which draws plain text: control, format and bidirectional characters are dropped and each name is cut to 63 characters, so a name cannot hide or reorder what the line says. The service type is `specialUse` (Android 14 and newer ask for a type): a local TCP proxy that the user started and stops is none of the listed types. `dataSync` is for transfers that end (and Android 15 limits it to six hours a day), `connectedDevice` for Bluetooth, USB and similar devices and needs their permissions. The service is not exported; the Stop action is an immutable `PendingIntent` to it. When the last forward ends, the service stops and the notification goes. The app asks for `POST_NOTIFICATIONS` (Android 13 and newer) when the first forward starts; when notifications are denied or the channel is blocked, the tray says so with Allow (or Open settings after the final denial), and forwards stop when the app leaves the screen, because a forward nobody can see or stop must not run. The same holds while the app is already away (M5-4 review L3): the service checks again on every change of a forward and when Android broadcasts that the app's notifications or a channel were blocked, and a notification swiped away (Android 14 and newer allow it; its delete intent is another immutable `PendingIntent` to the service) stops every forward when the app is off the screen, and shows again when it is on. The lock screen shows only a public version, the count without cluster, namespace, pod or port. The first notification already names clusters by their code, read once a forward exists (the database is open then); a code not read yet leaves the cluster out of the line rather than show its internal id, and Stop takes the notification away instead of redrawing it empty (M5-4 review L4). Desktop has no service: a forward lives as long as the app's window.
  - *Lifetime.* A forward survives the app going to the background; that is what the service is for. It ends when the user stops it (tray or notification), when the app locks (on every cluster, lab included: the lock closes the sessions and drops the credentials, and a forward would reach the pod with them), and at the lock's deadline in the background even when the lock itself runs late (the registry checks it on the clock that counts deep sleep, where the lock's timer may pause; while an interactive login waits for the browser there is no deadline, as the lock's timeout waits too, and it counts from the login's end), when the cluster is removed or its session closes (a login, a new CA, changed safety settings, or eviction from the session LRU), when the pod goes or the server refuses it (a 403, the pod not running), and after 30 minutes at the latest (`PortForwardLimits.maxDuration`, on the clock that counts deep sleep). The write window guards the start only: a forward confirmed in one runs on when it closes, runs out or closes because the app left the screen, so a production forward can serve another app until the lock. At most five forwards run at once. Nothing restarts by itself; Start again is one tap through the gate.
  - *Listener.* The gateway binds `127.0.0.1` only, never another address, with kube-kmp's `forwardLocalPort`: each local connection becomes its own WebSocket to the pod, at most 16 at once, each holding at most 1 MiB from the pod for a local client that is behind (kube-kmp's default is 4 MiB; several forwards may run). Any app on the device can connect to a loopback port, which is why a forward is always visible and short-lived. Nothing goes to the cluster before the first local connection except a read of the pod, which fails early when it does not exist or does not run.
- **Editing in three tiers.** Action forms for frequent edits such as scale, image tag, environment, resources, labels. Field edit by tapping a value in the YAML tree, with an input typed from the schema. Full text editor as the last resort on a phone.
- **One apply pipeline for all tiers.** Local schema check, server-side dry run with strict field validation, diff against the live object, apply.
- **GitOps banner.** An object managed by Flux or Argo CD shows who owns it and that manual changes will be reverted, with buttons to open or suspend the owner.

### Production guard rails

- Each cluster has a profile: environment, colour, a code of two to four characters. On import the app suggests production when the context name contains `prod`, `prd` or `live`, and for every name it does not recognise as staging or development (owner decision after the M4-4 security review: every cluster counts as production unless the user changes it; confirmed on 8 December 2026). Production takes no insecure TLS opt-in, so a homelab context with skip-verify or plain http is imported after the user picks Lab or Development for it.
- A production cluster starts read-only. In fact every cluster does: each import starts behind a write window (`WritePolicy.IMPORT_DEFAULT`), and a cluster behind a window gets the production friction below whatever its environment. Biometrics open a write window of 10 minutes with a countdown in the cluster chip. The window closes on timeout and when the app goes to the background.
- Exec and port-forward count as writes. The default can be overridden per cluster, but not on production: there they always count as writes.

| Tier | Examples | Outside production | Production or behind a write window, inside the window |
| --- | --- | --- | --- |
| T0 read | List, describe, logs, events | No friction | No friction |
| T1 reversible, one object | Scale, rollout restart, pause and resume of a rollout, cordon and uncordon, suspend and resume of a CronJob | Runs at once, snackbar with undo where an inverse exists | Confirmation sheet, hold to confirm for one second |
| T2 destructive, small or self-healing | Delete a pod a ReplicaSet, StatefulSet or DaemonSet controls, delete a job, apply an edit to one namespaced object, patch an object of a common kind (workloads, pods, services, config maps, nodes) | Confirmation sheet with outcome labels | Sheet plus hold to confirm. For apply, the diff screen is the confirmation |
| T3 destructive, wide or unrecoverable | Delete namespace, PVC, PV, CRD, node or workload controller. Any bulk delete. Apply to cluster-scoped objects. A patch of any other kind, a custom resource included | Dry-run preview of what goes, then typing the object name | Same, with counts of owned objects. Bulk needs the number of objects typed |

- A confirmation names cluster with colour and code, namespace, object and consequence. Buttons carry the outcome, for example "Delete namespace" and "Keep".
- Every delete waits five seconds in a cancellable snackbar before the request is sent.
- Delete is never a swipe action, and no hotkey deletes without confirmation.
- A local append-only action log records time, cluster, identity, verb, object and result. It can be exported.

How it is built (backlog M4-4):

- **One gate.** Every write goes through the `WriteGate` use case, and nothing else can reach a cluster's `WritePort`. The port takes only a `WriteTicket`, which only `ActionGuard` creates: when it redeems a permit it issued for a confirmation that matched the friction, or for a dry run on a cluster that may be written right now. A ticket is single-use, names its cluster and request, expires after 15 seconds, and carries the lock epoch and the write window it was confirmed in: `claim()` refuses it once the app locked or went to the background, or once that window closed, even if a new one opened. So the check runs again at the moment the port takes the request, after the guard's last look. The gateway's adapter claims first and then refuses a ticket for another cluster. Some writes read first after the claim (discovery, the CronJob of a run now, the Deployment and ReplicaSet of an undo, the object of a delete), which can take seconds, so the write adapter asks the ticket again with `stillAllowed()` immediately before every request that changes the cluster, and the exec adapter right before the upgrade, and the port-forward adapter right before it starts listening (not before each later connection: a forward outlives its ticket's 15 seconds and the trip to the background by design, and what ends it is listed under "Port-forward" below): the same expiry, lock epoch and window, without claiming it again. A lock during such a read sends nothing (M4-2 review M4). Getting the client can wait as well, so the write adapter asks once more after it; in the write adapter the scan finds nothing that waits (a read, a delay, an await) between the last check and the request (M4-2 review N2), and in the exec and port-forward adapters the check's block, which returns, is the statement directly before the upgrade or the listener, so no call of any name fits in between (M5-4 review L1). The gate loads the cluster's profile itself, so a screen cannot hand it a weaker one, waits out the delete delay, reports `Sending` (the last point where a cancel stops the write), and then redeems the permit, logs, sends and logs the outcome in one step that a cancel does not interrupt and that never waits for the screen. If the window closed, the app locked or the cluster's profile tightened in the meantime, nothing is sent and the log records the refusal. How a ticket is sent (`WriteSender`) is internal to the domain; the exec and port-forward use cases are the only other senders (see "Exec" and "Port-forward" below).
- **One write authority.** The app has one write authority, built by its graph: one `WriteWindow`, whose re-authentication verifier is fixed when it is built, and one `ActionGuard` on that window and on the graph's `ClusterRepository`. The guarantee is identity, checked at run time (review of 9 December 2026). Every ticket records the guard that minted it; the gateway's write, exec and port-forward adapters are built with the graph's guard and claim every ticket with it (`claim(guard)`, `issuedBy(guard)` by `===`), so a ticket of any other guard is spent and nothing is sent, whoever built that guard (a feature, a test fixture, Metro's generated factory under a suppression). The authority reads its own inputs: `confirm`, `redeem` and `dryRunTicket` take a cluster's id and load its profile from the guard's own repository, so a second `WriteGate` on the real guard with a repository that lists production as an open lab cluster gets the window and the friction the stored profile asks for, and no ticket without them; only `decide`, a preview that mints nothing, takes a profile from the caller. The guard mints only inside itself, with itself as issuer: the ticket's factory has no issuer parameter. Constructor visibility is defence in depth, not the guarantee: tickets, permits, grants, open windows, the reviewed table's rows and a delete's change have private constructors with internal factories (an internal constructor alone is not enough: another module calls one through a type alias without a diagnostic, Kotlin 2.5.0), `StandardChange.Delete` keeps `copy` private, and the window, the guard, `OpenWriteWindow`, `WriteGate` and `PreviewWrite` have private `@Inject` constructors. Metro's generated factory still reaches a private constructor, behind an error-level deprecation that `@Suppress("DEPRECATION_ERROR")` opens silently; the scan forbids that suppression and the name `MetroFactory` in every source. `CapabilityFenceTest` (task `capabilityFence`, part of `check`) compiles the shapes of the review against the domain with the build's compiler and checks every diagnostic by name, file and line, with positive controls. An app graph test asserts by identity that the graph's guard reads the graph's repository and window and that the gateway claims with it, and that a session of the graph's gateway forwards no port on a ticket of a second authority; the corpus holds the port-forward port's forgeries too (a forward's ticket by constructor or test entry, a bare request handed to the port). Tests build an authority of their own with `domain-testing`'s `TestWriteAuthority`, behind an internal opt-in marker that only the root build file enables, for test compilations; the domain's own test entries (`forTests`, `ticketForTests`, `claimForTests`) sit behind another internal marker that only `domain-testing`'s build file enables, and `ticketForTests` refuses on a guard the graph built. `domain-testing` is on the main classpath of the debug app (its demo clusters), never on the release one: build-logic fails any release configuration that reaches it.
- **What still rests on a scan.** Outside the identity and the compiler: who in `domain` mints, asks the guard or opens a window; the suppression rule (`INVISIBLE_*`, `DEPRECATION_ERROR`, `OPT_IN_*`, friend paths, and no source naming `MetroFactory`); the opt-in flags of the two markers, kept to their two build-file lines; that no main code outside `domain` reaches a session's ports; reflection and the Java class list; and the build-file text rules with `checkSourceFolders`. Two more stay on scans until later steps: `Confirmation` values are public and made only by `ui-kit`'s confirmation sheet (the confirmation-maker rule; backlog M4-7), and `ActionRequest` is a public data class whose reviewed `change` only `PrepareAction` sets and only the gateway reads (M4-5 step A2 hardens it, after M5-4). A second gateway built with a second guard would accept that guard's tickets; `KubeGateway`'s constructor is internal and only the graph calls its factory, which `onlyTheGraphBuildsTheGateway` checks: outside the gateway and its write channel, only `AppGraph` builds a `KubeGateway`, and no code names `KubeGateway` other than as a type: after `:`, in a type argument list, after `is` or `as`, or in an import without `as`, with nothing after it that reads it as a value; every other use (a call, a reference, the companion held as a value, `?.`, an `if`, a scope function, an alias) fails. Of the write fence (M4-5 step A1, below), the opt-in rule is a scan: no source names kube-kmp's `KubeWriteApi`, so no `@OptIn` can stand in for the write channel's build-file line, and `DEPRECATION_ERROR` stays a scan only, as no compiler flag raises it beyond an error.
- **The write fence (M4-5 step A1).** Only the write channel, `data-kube-writes`, may compile against kube-kmp's writes artifact; a module without it cannot call a write, and no `@Suppress` changes that, because the root build file raises a suppressed error to an error in every compilation; `checkCompileClasspaths` requires that flag in every compilation's arguments and refuses any argument it does not know, so a module that sets its arguments instead of adding to them, or adds one that lowers warnings, fails. `ModuleDependencyRules` knows the kind (it may depend on `domain` alone, and only `data-kube` and the app may depend on it) and lets no other module declare the artifact. `checkCompileClasspaths` (build-logic, wired by the root build file in every module, part of `check`) judges what each Kotlin compilation, main and test, really resolves and hands the compiler: the writes artifact by module identity, also when an included build substitutes it, by what the dependents requested (a renamed project that substitutes it) and by content (any jar, klib or class folder holding the library's writes package, whatever its name), and kube-kmp's write marker only in the write channel; the test fixtures' marker in no main compilation (the root build file gives it to the test compilations by their own names, `test`, `hostTest`, `debugUnitTest`, not by a task's name); and in a main compilation, every file, wherever it lies, is explained: a resolved artifact of a module, or of a project from one of the build's main variants (the api and runtime elements of its targets that are not tests) and with the project's own capability (`group:name`), or what Gradle's transforms made of one, the main output (class folders of the compilations that are not tests, and the Android library jars of a variant not named like a test) of the module or of a project it depends on, the module's own Kotlin metadata transforms or a variant's R classes, or a file of this Kotlin's Kotlin/Native distribution or the Android SDK's platforms and build tools; Gradle's caches explain nothing by themselves, so a `files(…)` dependency placed there fails, and a custom variant or another capability of a project fails; a `files(…)` dependency, a jar packed from test output or a folder outside the build is not. The gateways build for the JVM alone, which Android consumes: the classpath fence does not hold on Kotlin/Native, so another target fails the build. `checkWriteFence`, a task of its own with its own heap in each gateway, compiles the snippets of `build-logic/src/main/resources/writeFence/<module>` with the catalog's Kotlin compiler, which must be the plugin's, against the module's own classpath and arguments with the module's name, language and API version (the gateways apply no compiler plugin; A3 adds plugin options if the channel applies one), each snippet on its own, and requires exactly the errors each snippet expects, a non-zero exit for a snippet that expects errors, a zero exit and class files for a positive control, and no crash or internal error in the output; `WriteFenceReportsTest` pins the corpus size per gateway; the corpus is empty until the write channel exists (step A3). Every report carries the build's id, and the domain's `WriteFenceReportsTest`, in the task `checkWriteFenceReports` that runs after all of them, fails unless each module's reports are of this build, judged the compilations the root build file found and say `OK`. The same in pock8s and poctos (`data-talos-writes`, `TalosWriteApi`).
- **Architecture tests.** They match names, not call shapes, so an alias, a scope function or a member reference counts like a call. They read the code as the compiler does: the code inside a string template counts (`"${client.delete(ref)}"`, `"$writes"`), backticks do not hide a name, and `domain` has no import or type aliases that could rename one. In `domain`: only the types' own factories call or reference the constructors of tickets, permits and grants, and only the guard calls those factories (by call, reference, companion or scope function); only `WriteGate` asks the guard to confirm, redeem or cancel; only `PreviewWrite` asks for dry-run tickets; only `OpenWriteWindow` opens a window (a call on any receiver or none, so `with(window) { open(…) }` counts); only the two write use cases touch a session's `writes`; only `OpenExecSession` touches a session's `exec` (the domain's own package path `…domain.usecase.exec`, by import or fully qualified, is no port; any other prefix, a receiver named `usecase` included, is), only the port's own file and `ClusterSession` name `ExecPort`, only `StartPortForward` touches a session's `portForward` and only the port's own file and `ClusterSession` name `PortForwardPort`, only `WriteGate`, `OpenExecSession` and `StartPortForward` name `WriteSender`, and every function of `ExecPort` and of `PortForwardPort` takes a `WriteTicket`. Outside `domain` and its fakes, no main code names a port of a session (`writes`; in pock8s also `exec` and `portForward`) but the uses the test lists. Across the repository: no source or build file suppresses the visibility checks (`INVISIBLE_*`, friend paths), the error-level deprecation of Metro's factories (`DEPRECATION_ERROR`, and no source names `MetroFactory`) or an opt-in error (`OPT_IN_*`), the two opt-in markers of the write authority are named only in `domain`, `domain-testing` and the root build file and enabled only on their two build-file lines, every `Suppress` in the code is `@Suppress(` or `@file:Suppress(` naming its warnings in plain literals (no bracket form `@[Suppress(…)]`, no use-site target, no qualified, referenced or backticked `Suppress`, each rule reading the code as the compiler does, without comments and backticks), and only `ui-kit`'s `WriteConfirmation` makes `Confirmation` values, under no alias. No main code reflects, the build logic's included: no class by name or by a class loader; no methods, constructors, fields or nested classes of a class by property, by getter (called or as a function reference, `Class<*>::getMethods`) or in a scope function, and no reference to them (`::members`); no `Class<…>` or `KClass<…>` as a type or in a cast; no new instance; no access override, no method handles, no `Unsafe`, no `ServiceLoader`; nothing of `java.lang.reflect`, `java.lang.invoke`, `kotlin.reflect`, `kotlin.jvm.internal`, `sun.misc` or `jdk.internal`; no JavaBeans (`java.beans`, the `Introspector` and its descriptors), no `javax.script`, no `ObjectInputStream`; and a class object only as an argument or for its name. No shipped folder holds a `META-INF/services` file, which would let `ServiceLoader` build a class by name, and there are no Java sources: `internal` is public in the bytecode and invisible to Java, so either would reach a ticket's constructor or a window's `open` past every other rule. To end the list, main code names only the Java platform classes it uses today, by import or fully qualified, from an exact list in the test, and nothing of `jdk`, `sun` or `com.sun`: a new one fails the test until the list changes in a reviewed commit. The rules, their names and their shapes are the same in pock8s and poctos; only the domain's own rules and the lists of today's legitimate uses differ. The compiler backs the visibility rule: the root build file raises `ERROR_SUPPRESSION` to an error in every Kotlin compilation (`-Xwarning-level=ERROR_SUPPRESSION:error`), so a suppressed visibility error fails the build even when its name is split over a concatenation or kept in a constant; the scan keeps the flag in place and every flag that would undo it out. Turning all warnings into errors is not used: the build has about 65 warnings today, most of them deprecated test APIs. In `data-kube`, over every main source set: only the write adapter names a write of kube-kmp (`create`, `update`, `patch`, `delete`, `deleteCollection`, `serverSideApply`) with any receiver, apart from a listed few (the access reviews, the vault, the factories); only the exec adapter names `exec`, and it claims its ticket before anything else; only the port-forward adapter names `portForward` or `forwardLocalPort`, it claims its ticket before anything else, asks it again with `stillAllowed()` right before it listens, and binds `LoopbackAddress.IPV4` and no other address; nobody names `execAndCollect`. The gateways (`data-kube` and the coming `data-kube-writes`) name, by import or fully qualified, only the packages and classes of a list in the domain's test (`theGatewaysNameOnlyTheAllowedPackages`): the domain, their own package, kube-kmp's read packages, Kotlin's, coroutines, serialization and Ktor's engine type, so no raw Ktor, OkHttp or gRPC request around the library, and an entry no longer used leaves the list; the Java class list covers the JDK's own HTTP clients. No main code names what Kotlin imports from `java.lang` without an import to start a process or a thread, walk the stack, make a module layer or load native code (`ProcessBuilder`, `Runtime`, `Thread`, `System.loadLibrary` and their kin), nor `kotlin.concurrent`'s `thread`, `timer` or `fixedRateTimer`, but SQLCipher's library load. No main code outside the gateways names a request API (`noOtherMainCodeNamesARequestApi`): OkHttp, Wire, gRPC, Talos's protocol (`dev.talos.api`), Ktor's request builders or the JDK's HTTP clients. The scans read every file of the repository outside the projects' build output, the tooling folders and the test source sets (a fixed list of their names), wherever it lies (`ShippedSources`, domain-testing), the build logic included: a folder a build file added to a source set is read like `src/commonMain`, and so is a folder named `build` that is not a project's output. As a stopgap in text, no build file adds a directory to a source set or sources to a compilation (`srcDir`, `srcDirs`, `setSrcDirs`, `directories`, `source(…)`, `sources`, the variant API's `add…SourceDirectory`), creates a source set, uses `dependsOn`, names a set, a build type or a flavour like a test, touches a task's running (`enabled =`, `onlyIf`, the task graph) or its actions (`actions`, `doFirst`, `doLast`), the check, its inputs or its report, reaches another project (`rootProject`, `project(":x").…`, `allprojects`, `parent`) or calls by name (`withGroovyBuilder`, `invokeMethod`, `javaClass`, `getMethod`), but the uses the domain's test lists line by line with their reasons. Every `.kts` and `.gradle` file counts; the root build file, which wires the check and is reviewed by hand, and the build logic's Kotlin are held to the `srcDir` rule only. Main code must come from where the scans read. `checkSourceFolders` (build-logic, wired in the root build file, part of `check` in every module) collects what every main compilation reads, its source sets' folders and its compile tasks' sources (so `source(…)` on a compile task counts), and each Android variant's Kotlin and Java folders and compilers, in every module with a Kotlin or Android plugin, and judges every file in them. It fails on a file outside the module, in a folder named like a test set (`test…`, `…Test…`) or like a skipped one (`build`, `build-logic`, `node_modules`, a dot folder), or in the build output but the generated code of Compose resources and SQLDelight for a main set; and on a module with such a plugin whose check read nothing. It is tamper-evident and content-hashed: the root build file gives every check the id of the build, new in every build and kept in the root script only, and the check writes it into its report with the fingerprint (count and SHA-256) of the files it judged, then `OK`. The domain's `jvmTest` runs after every check and gets the id, the root's list of modules (so a module with a Groovy or renamed build file counts) and the root's own copy of what each module compiles; its `everyModuleChecksItsSourceFolders` collects those files itself, fails unless every module's report is of this build, holds the same fingerprint and says `OK`, and judges the files itself. A check switched off, skipped, left out, fed another map or replaced cannot pass unseen. The test runs in every build, as the id is new in every build. Residual risk: build scripts are trusted code. A deliberately obscured build file can defeat the text rules, which do not chase names split over strings, and it can still feed `checkSourceFolders` another map or replace its work. The authority is therefore the compile-task check with its tamper-evident, content-hashed report, as the domain's test recomputes and judges it; a build file that reached the root build file's wiring or the domain's test task could still defeat that too, so every change to a build file needs a human review. The long-term answer is a structural write wrapper, so that no write compiles outside it whatever the scans read: pock8s's backlog row M4-5, whose first step (A0, the one write authority above) is done in both apps. A test feeds each shape a reviewer used to slip past the earlier scans through the scan.
- **Risk.** A patch is never below T2 and is T3 on a kind outside a short list of common kinds, as a delete is. On production or behind a window a scale to 0, or one that does not name its count, is T3: the name is typed, as for a wide delete, because the service is down until someone scales it back (M4-2 review L3). A scale of a kind outside Deployment, StatefulSet and ReplicaSet is at least T2, also when its custom resource definition declares a `scale` subresource: what a custom kind's replicas are (a database's instances, a cluster's nodes) is not known (M4-2 review M5); a descriptor's patch of `scale` is at least T2 for the same reason. The guard refuses a scale whose body sets another count than it names, a JSON patch for a scale, a patch of the `scale` subresource that is not a scale, and a delete or a create with a subresource. The facts a delete's tier rests on (the uid, the kind of the controlling owner, whether there are finalizers) are read from the live object by `PrepareAction` and travel in the delete's change, which only `domain` can make or copy (its constructor and `copy` are internal) and which names the object it was read for; a delete without them, from a descriptor or made up elsewhere, is T3 (M4-2 review M2). A pod is a small delete only when a ReplicaSet, a StatefulSet or a DaemonSet controls it, the kinds known to make a replacement; a pod of a Job, a Node (a mirror pod), a KubeVirt virtual machine, a workflow engine or a database operator is T3, because its controller is no promise that it comes back as it was (M4-2 review M1). No main code outside `domain` passes a request's `change`, by name or by position (a tenth argument of the constructor or a `copy` that is not named, or a reference to either), no main code outside `domain` and `data-kube` reads one (`.change`, `::change`, `component10`, a destructuring of ten names; M4-2 review N1), and in the gateway only the write adapter and its request builders read it (`WriteGateArchitectureTest`, `WritesArchitectureTest`). Exec, port-forward and drain have no dry run. The verbs that name an action rather than a patch are accepted only as the reviewed table below has them ("The standard actions").
- **Screens.** `PlanWrite` says what a write needs: the friction and the delete delay, or that the cluster is read-only until a write window opens (`RequestWriteWindow`, which prompts for a fresh strong authentication, as the app lock does, and opens 10 minutes). The answer goes back to `WriteGate`, which emits the delay, the send and the result; cancelling its flow before the send cancels the write. `PreviewWrite` sends the same request as a server-side dry run. The confirmation components are in `ui-kit` (`WriteConfirmation`, `HoldToConfirmButton`, `DryRunPreview`, `DelayedWriteSnackbar`, `UndoSnackbar`, `ReadOnlyNotice`). A hold confirms after one second, timed with a delay, not by the fill animation, so animations off or a faster animator scale cannot shorten it; a screen reader confirms with its long press instead, a keyboard by holding Enter or Space, and the hold ends when the focus moves on. A typed confirmation takes the exact text only. The delete snackbar's countdown is announced at its start and at 3, 2 and 1.
- **The window.** It lives in memory only, per cluster, on the monotonic clock that counts deep sleep (the guard's permits use the same clock). It closes when its 10 minutes are up, when the user closes it from the cluster picker, when the app has been in the background for about a second (`ProcessLifecycleOwner` reports it 700 ms after the last activity stopped; also during a browser login), and on every lock. A new process has none. It does not open when the app locked or went to the background between the prompt's answer and the open, and a lock closes the windows once more after it revoked the pending re-authentication proofs. The cluster chip shows the time left instead of the lock while it is open; the cluster picker of a cluster behind a window offers to open it or close it early.
- **Exec and port-forward.** They count as writes unless the cluster's settings say otherwise. Turning that off lowers protection, so it asks for re-authentication and is recorded in the security log; turning it back on does not ask. The setting relaxes nothing on a production cluster: there exec and port-forward always count as writes, with the production confirmation. And on production they always need an open write window to start, whatever the cluster's write setting says, `OPEN` included, which still lets the other writes of that cluster go without one: a shell or a forward opens a way into the cluster that lasts, the other writes are one change. The guard enforces both (`ClusterProfile.execIsAWrite`, which `ActionGuard` passes to the classifier, and the guard's own window rule for these two verbs), not only the screen; the stored choice is kept and applies again if the cluster's environment changes. The settings say that it does not apply to production.
- **Exec.** A shell is a write of the verb exec on the pod, subresource `exec`, with the container and the command in the request's body, so the confirmation, the permit and the ticket all name them. `OpenExecSession` sends it through `WriteGate` with its own sender, so a shell gets the same plan, confirmation, ticket, bounds and log rows as any write: `STARTED`, then `SUCCEEDED` once the shell is open or `FAILED` with the reason (`FORBIDDEN`, `CONTAINER_NOT_RUNNING`, `NO_SHELL` and so on). What is typed and printed is never logged. The tier is not in the table above; the owner decided it on 8 December 2026: T1 on a cluster outside production with no window, so the tap on Shell opens it with no sheet; T3 on production or behind a write window, so inside the window the container's name is typed (`Friction.TypedConfirmation.Expected.CONTAINER_NAME`: `api`, not a generated pod name such as `api-7d9c8f6b5-x2kqz`, which nobody types right on a phone; the confirmation still names the pod, and the permit binds pod and container); T0 when a cluster outside production says exec is no write, still through the gate and logged. The container's name comes from the cluster and is drawn as untrusted text, and the guard refuses an exec whose container is not an RFC 1123 label (blank, padded, upper case), so the typed confirmation is never answered by an empty field. The port (`ExecPort.open`) takes only a ticket, which the gateway's adapter claims before it looks at anything else. An open session is bound to its ticket: it ends when the app locks or goes to the background (the lock epoch, on every cluster, lab included; kept by the owner on 8 December 2026, and whether a lab shell may outlive a short trip to a password manager or a 2FA app is investigated in backlog M5-5), when the write window it was confirmed in closes or runs out (on production that is every shell, `OPEN` clusters included), when the cluster's session closes, and when the screen's scope ends. Exec has no dry run.
- **Port-forward.** A forward is a write of the verb port-forward on the pod, subresource `portforward`, with the pod's port and the local port in the request's body, so the confirmation, the permit and the ticket name them. `StartPortForward` sends it through `WriteGate` with its own sender, so a forward gets the same plan, confirmation, ticket, bounds and log rows as any write: `STARTED`, then `SUCCEEDED` once the local port listens or `FAILED` with the reason (`FORBIDDEN`, `POD_NOT_RUNNING`, `LOCAL_PORT_IN_USE` and so on). Neither the traffic nor the address of a local client is logged. The tier is decided for M5-4 as for exec: T1 on a cluster outside production with no window, so the tap on Start forwards with no sheet; T3 on production or behind a write window, so inside the window the user types the port in the pod (`Friction.TypedConfirmation.Expected.PORT`), short and what the forward is about, where a generated pod name would be long to type on a phone; T0 when a cluster outside production says exec and port-forward are no write, still through the gate and logged. On production the setting is not honoured: a forward there always needs the window and the typed port, also on a cluster set to write without a window. The port (`PortForwardPort.open`) takes only a ticket, which the gateway's adapter claims before it looks at anything else. A forward outlives the screen that started it: it runs in the scope of `PortForwards`, the app's one registry of forwards, which the tray and the notification read and which stops them (see "Port-forward" under "Logs, terminal and editing" for when). Unlike a shell, a forward is bound to its window only until it listens: the port claims the ticket and asks it again right before it listens, and from then on every forward, with or without a window, is bound to the lock (and its deadline) instead of the window or the lock epoch, which also moves when the app goes to the background. Port-forward has no dry run.
- **The action log.** One row per confirmed action and per dry run: time, attempt, cluster id, code, name and environment, identity (who the server says the user is, or the kind of credential when it cannot say), verb, kind, namespace, objects, subresource, tier, dry run, result (started, succeeded, pending, failed, unknown, cancelled, refused) and a short reason, for example `SERVER_409` or `WINDOW_CLOSED`. A write that is sent gets a `STARTED` row before the request and its outcome row after it, with the same attempt id (decided in the review), so the table stays append-only and a `STARTED` row without an outcome reads "may have been sent". The send is bounded, so a hung or closed session cannot keep a write on "Sending" (review M-A): the write port gives discovery and opening the client 40 seconds and ends that wait at once when the session closes, and the gate gives the whole send 180 seconds, above the port's worst case (40 s, a credential refresh, the 60 s request). An outcome is `UNKNOWN`, not `FAILED`, whenever the request may have reached the server (review F1, M1, M2): the gate's bound, a read or request timeout, a server timeout, a server error other than 501 and 505 (etcd's "request timed out", a proxy's 502 or 503), an answer that cannot be read (only a success has a body to read), a connection lost while the answer was read, the session closed under the request, or an exception that escapes the port; the reason names which. The gate's bound sits above one attempt of the client, not above its retries (three attempts, up to 30 s of Retry-After for a 429), so a slow run of those ends as `UNKNOWN` with `NO_ANSWER`. A connect timeout, a refused connection, the discovery wait or a session closed before the request are `FAILED`: nothing went out. The screen shows an unknown outcome as its own state, neither success nor failure and without a retry: "Outcome unknown: check this object before trying again", with Check to open the object (`UnknownOutcomeSnackbar`). A dry run changes nothing and gets one row. Never a request body, a server message or a token. The newest 5,000 rows are kept, and a trigger refuses to delete any of them. Settings shows the count and exports it as CSV through the system's save dialog; a cell whose first character other than white space (a no-break space included) is `=`, `+`, `-` or `@`, or their fullwidth forms, or that starts with a tab or a line break, is prefixed with `'` so a spreadsheet does not run it.
- **What writes today.** The gateway's adapter sends a delete (with a propagation policy and the uid read before as precondition), a create or a patch (merge, JSON or strategic merge, on the object or its `scale` or `status`) of one named object, and the standard actions below, with the field manager `pock8s`. Bulk writes, apply and drain answer "unsupported" until the steps that build them (M4-1, M4-6; drain is in the backlog, see "Scope"); exec goes through its own adapter (`KubeExecPort`), as a TTY session with stdin, and port-forward through its own (`KubePortForwardPort`), as a loopback listener. The terminal (M5-3) and the standard actions are the first screens that write; the YAML edit (M4-1) uses the same pieces.

The standard actions (backlog M4-2):

They are offered in the action sheet of a row and in the object's detail, in the same order, and each one is disabled with its missing permission when RBAC denies it (`ActionPermissions`; the sheet loads the object to tell cordon from uncordon and suspend from resume). Each action reads the object before it plans, so its request is built from what the cluster holds now: the owners, finalizers and uid of a delete, the count a scale starts from, whether a node is cordoned, a rollout paused or a CronJob suspended. Then `PlanWrite`, the confirmation the guard asks for, and `WriteGate`.

| Action | Kinds | What is sent | Tier |
| --- | --- | --- | --- |
| Scale | Deployment, StatefulSet, ReplicaSet and any kind with a `scale` subresource | Merge patch of `scale`: `{"spec":{"replicas":N}}` | T1 on Deployment, StatefulSet and ReplicaSet, T2 on every other kind. T3 on production or behind a window when the count is 0 |
| Rollout restart | Deployment, StatefulSet, DaemonSet; a Deployment that is not paused | Strategic merge patch that sets the pod template's annotation `kubectl.kubernetes.io/restartedAt` to the time in RFC 3339, as kubectl does. Like kubectl, a paused Deployment is refused, when the action is prepared and again when the request goes out: the new template would roll out unasked at the next resume | T1 |
| Pause and resume a rollout | Deployment | Strategic merge patch `{"spec":{"paused":true}}`; resume sets `null` | T1 |
| Undo a rollout | Deployment that is not paused | JSON patch, as `kubectl rollout undo` sends it: a `test` of the Deployment's uid, a `replace` of `/spec/template` with the template of the chosen revision's ReplicaSet without its `pod-template-hash` label, and a `replace` of `/metadata/annotations` with the ReplicaSet's annotations except kubectl's skip list (last-applied configuration, revision, revision history, desired and max replicas, `deprecated.deployment.rollback.to`, and kubectl master's scheduling keys `scheduling.k8s.io/workload-name`, `group-template-name` and `parent-compositepodgroup`, M4-2 review N3), which keep the Deployment's values. The Deployment and the ReplicaSet are read again when the request goes out: unless the Deployment is the one confirmed (by uid) and not paused, and it still controls the ReplicaSet, which still carries the chosen revision, nothing is sent | T2 |
| Cordon and uncordon | Node | Strategic merge patch `{"spec":{"unschedulable":true}}`; uncordon sets `null` | T1 |
| Suspend and resume | CronJob | Merge patch `{"spec":{"suspend":true}}`; resume sets `false` | T1 |
| Run now | CronJob | Create of a `batch/v1` Job `<cronjob>-manual-<five characters>` from the CronJob's `spec.jobTemplate` as read when the request goes out, with the annotation `cronjob.kubernetes.io/instantiate: manual` and the CronJob as controller owner, as `kubectl create job --from=cronjob/…` does. As kubectl, the owner reference does not set `blockOwnerDeletion`, which needs the permission to update `cronjobs/finalizers`. Where the template sets `cronjob.kubernetes.io/instantiate` itself, `manual` wins (kubectl copies the template's annotations over it): the Job says how it was made | T2 |
| Edit labels, edit annotations | Every kind | Merge patch of `metadata.labels` or `metadata.annotations`: the keys set, and the keys removed as `null` | As any patch: T2 on the common kinds, T3 on every other |
| Delete | Every kind | Delete with the propagation chosen (background, the default, as kubectl; foreground; orphan) and the uid read before as precondition, so an object recreated under the same name is not deleted. The object is read again when the request goes out: when its uid or its controller's kind changed, or it has finalizers now where it had none, nothing is sent | T2 for a pod a ReplicaSet, StatefulSet or DaemonSet controls, a Job or an Event, each without finalizers; T3 for everything else |

- **The reviewed table.** The verbs that name an action (restart, pause and resume of a rollout, undo, cordon, uncordon, suspend, resume, run now, labels, annotations, and the propagation of a delete) carry a structured change (`StandardChange`), not a body: the domain says what changes, the gateway writes the JSON, and the permit binds the change. The guard accepts such a verb only on the kinds of its row in `StandardActions` (`domain`), with the change of that row, one named object, and no body, patch type or subresource of its own; anything else is refused before a confirmation. That table, reviewed with the code, is the only way to a tier below the one of a plain patch, and descriptor data never reaches it: a descriptor action is a patch, a create or a delete, and a patch of a custom kind is T3. Flux reconcile, suspend and resume are T3 for that reason, and `RECONCILE` has no row, so the guard refuses the verb. A row for a built-in pack comes with that pack's contract tests against the real operator (M6-2), which verify the exact patch, and with its own review.
- **Confirmation.** T1 outside production runs at once and reports the result with Undo where an inverse is in the table: scale back to the count read before, uncordon after cordon, resume after suspend and pause, and the reverse. Undo is a new action and passes the gate like any other. On production or behind a window T1 asks for the sheet held for one second and offers no Undo. T2 is the sheet with the outcome on its button ("Run job now", "Undo to revision 3", "Delete pod"), held on production or behind a window. T3 first sends the same request as a server-side dry run and shows the answer, then asks for the object's name; the field to type it in opens only after the server accepted the dry run, so a request it would refuse is not confirmed. `ActionFlow` holds to that itself, not only the screen: a typed confirmation before an accepted dry run is ignored. A dry run without an answer (a timeout, a lost connection) is said as such, not as a refusal, and can be asked again (M4-2 review L7). An action is started only while the sheet or the detail shows it enabled: until the access review answered, the writes are listed disabled (M4-2 review L6). The success notice with Undo stays at least eight seconds, longer when the platform's accessibility settings ask for it (M4-2 review L9). Every name from the cluster in a confirmation, an input and a result is drawn as untrusted text.
- **Inputs.** Scale asks for the count, from 0 to 10,000, and starts at the count read. Labels and annotations take one change per line, as kubectl spells them: `key=value` sets, `key-` removes. A key is a qualified name (an optional DNS subdomain prefix of at most 253 characters, a slash, a name of at most 63); a label value has at most 63 characters of the label syntax; an annotation value is any text on one line, up to 64 KiB in all. An annotation the app masks (the last-applied configuration) is neither shown nor changed. Undo lists the deployment's revisions newest first with their images and change cause; the current one is not offered. Delete offers the propagation as three choices, each saying what happens to the objects the deleted one owns.
- **Outcome.** Success says what changed; a delete that waits for finalizers says so. A failure names the reason; nothing was applied. An unknown outcome is its own state, without a retry: "Outcome unknown: check this object before trying again", with Check, which shows the object as the cluster has it now. The app never repeats an unknown write by itself, which matters most for a delete and for run now. An unknown run now names the Job it may have created, and Check opens that Job (M4-2 review L8). A request that went out is no longer the screen's to stop: a second action started meanwhile does not cancel it, and its outcome waits behind the notice on screen (M4-2 review L10). A failure or an unknown outcome stays until it is dismissed, also when another action starts.
- **Not part of it.** Drain is in the backlog ("Scope"). Bulk actions come with M4-6.

### Status language

Six states are used identically in lists, details, Home and descriptors. Each has its own shape, so the set works in greyscale and for colour-blind users.

| State | Glyph | Colour | Word shown |
| --- | --- | --- | --- |
| Healthy | Check in circle | Green | Ready or Running |
| Progressing | Half-filled circle | Blue | Progressing or Pending |
| Warning | Triangle | Amber | The reason |
| Failed | Cross in octagon | Red | The reason |
| Suspended | Pause | Grey | Suspended |
| Unknown | Question mark in diamond | Grey outline | Unknown or Unreachable |

The app has a dark, a true black and a light theme. The choice is a setting with four values: System (the default, dark or light as Android's dark theme setting says), Dark, Light and True black. It applies at once, without a restart, to the lock screen and every screen, and the window background and the system bar icons follow it. On Android 12 and later the app passes its night mode to `UiModeManager.setApplicationNightMode`, so the system splash screen of the next start matches; Android 11 has no such call, and its splash follows the system setting and may flash in the other theme (the user guide says so). Identifiers, YAML and logs use a monospace face.

### App settings

The app's own settings, not a cluster's: the theme and the lock timeout (security model). The screen (`feature-settings`, `Route.Settings`) is opened from a settings button in Home's title row, just before Manage, and at the top end of the empty Home, so a new user can choose before the first cluster, at every width (2026-12-07), from the palette (`settings`) and from the settings button of the rail on expanded windows; the dock has no entry. The button is a gear (the same glyph as in the rail and the palette, `Pock8sIcons.Settings`), a 48 dp target named "Settings" with a focus ring, and keeps its place beside Manage at twice the font on a 320 dp phone, where Add moves to the next line. Each setting is a radio group whose rows say what the choice means, so a screen reader speaks the meaning with the value; every row is at least 48 dp high. Below them an About section has one row, Licences, which opens the Licences screen. It is two routes, `Route.Licences` (the list) and `Route.LicenceText(id)` (the texts of one entry), each one level deeper, so Back, Esc and the arrow follow the drill stack back to Settings. On compact and medium windows the list and a text are one screen each; on expanded windows `PaneLayout` puts the text beside the list. Each route keeps its scroll position, so the list stays where it was when a text closes and another text starts at its top. The list shows the groups that have entries, in the order app, fonts, glyph sets, libraries, protocol definitions; here the last two do not exist yet apart from libraries. A row reads name, what it is, then licence. A text screen shows the licence and the note, then each text under its file name. Paragraphs are set again for the width of the screen (`LicenceBlocks`): tables, rules and runs of short lines keep their lines, and every word stays in order. The texts, the notices and the index (`app-android/licenses/index.json`; the font texts in `ui-kit/licenses`) are packaged unchanged in the APK under `assets/licenses/` and read through the port `LicenceTexts`; nothing is fetched. The index has the same format in pock8s and poctos. The build fails (`verifyLicenceIndex`, `verifyReleaseLicences`, also before `releaseApk`) when a module of the release runtime classpath has no entry or an entry covers none, so the list cannot go stale. A new font is one entry and its text file. The settings are kept on the device, outside the vault and the database (Persistence).

### Loading and waiting

Whenever the user waits for the cluster, the app shows that it is working, without the page flashing or jumping.

- One indicator. A 2dp indeterminate bar in the accent colour runs on the hairline under a pane's header: the list's, the detail's tab row, the event stream's, a picker sheet's title, a cluster page's heading. It is an overlay of zero height, so showing or hiding it moves nothing. Each pane has its own, so a list and a detail side by side show their own waits.
- No flash. The bar, the placeholders and button progress appear only after 400 ms of continuous waiting, stay at least 500 ms once shown and fade in 150 ms. A fast answer goes from blank straight to content. One state machine on the frame clock decides this for all of them (`ActivityGate` in `ui-kit`, tested with a fake clock).
- What counts as waiting comes from the screen states, not from a separate activity port: the first sync and a relist of a list, the event stream or a picker, discovery and the opening session (all `Syncing`), a watch that reconnects on its own (`Unreachable` with `reconnecting`), the open tab's first load, the YAML request, the access review behind the action sheet, the server probe, the consent grant and the browser login. A running watch is idle however long it runs. A watch that gave up (`reconnecting` false) waits for the user's Retry, not for the cluster, and shows no bar.
- Placeholders instead of a "Syncing" page. Without content, placeholder rows in the exact geometry of the real rows appear with the bar: the 56dp two-line rows, the table's 40dp header and 48dp rows (in the columns of pods, the kind opened most), event rows, picker rows, the overview's sections and the YAML lines. The rows that arrive take their places; the header keeps the count line's height from the start. Placeholders are static; there is no shimmer.
- Scope changes keep the page. A namespace switch replaces the list or event stream; its pane slot hands the previous rows to the new one, which shows them dimmed (38 %), inert, not focusable and not announced, until the first rows of the new namespace replace them in place. The header names the new namespace at once. Rows are handed over only for the same cluster and kind; another kind gets placeholders, never rows that could pass for the new kind.
- Buttons that start a request (Allow this server, Pin this CA, Add cluster, Review, Import, Retry) take no taps while it runs and, after the same delay, show a small spinner in place of their label at the same size and colours. A failure stays in place while its Retry runs instead of blinking through a blank page. Log in needs no spinner: it turns into the waiting card with Cancel at once, and the page's bar shows the wait.
- Reduced motion. With animations off the bar shows a still segment and the spinner a still arc, so the screen still says it is busy.
- Accessibility. The bar, the placeholders and the spinner are indeterminate progress with a description ("Loading pods in shop", "Reconnecting to lab", "Waiting for the browser login"), announced politely once when they appear. When placeholders or dimmed rows are shown they carry the description and the bar stays silent, so it is not read twice. Nothing moves the focus.

### Adaptive layout

| Window | Navigation | Panes | Pickers and palette | Lists |
| --- | --- | --- | --- | --- |
| Compact, phone portrait | Bottom context dock | One | Bottom sheets, palette input above the keyboard | Two-line rows |
| Medium, foldable, small tablet, phone landscape | Bottom context dock | List and detail side by side | Sheets anchored to the dock, at most 480dp wide | Two-line rows, table when detail is closed |
| Expanded, tablet landscape, desktop, web | Left rail with clusters and pinned kinds, context breadcrumb on top | List, detail, bottom panel for logs, terminals and port-forwards | Popovers, palette as centred dialog | Full table with sortable headers |

- The model is the same at every size: three context values, one palette, one drill stack, one activity surface.
- Dock, rail and breadcrumb are own composables switched by window size class in common code.
- With a hardware keyboard the k9s keys work on every platform: `:` palette, `/` filter, Esc up, Enter drill, `d` describe, `y` YAML, `e` edit, `l` logs, `s` shell, Shift with F port-forward.
- iOS uses the same custom dock, not a native tab bar.

### Tablet requirements

Tablets are a first-class target of version 1. A stretched phone layout counts as a defect.

- The layout follows the window size class, not the device type. Split screen, foldables and desktop windows therefore behave the same way.
- Medium width keeps the dock and shows list and detail side by side. Expanded width switches to the left rail, the breadcrumb, full tables and a bottom panel for logs, terminals and port-forwards.
- The detail pane follows the selected row. A tap on the row body still drills down.
- Extra width is used for more information, never for bigger elements. Tables show their lower priority columns. Sheets, forms and text keep a maximum width.
- Keyboard and pointer are first class: the k9s keys, right click for the action menu, hover for full values.
- Rotation, resizing and multi-window never lose state. Scroll position, selection, filters, palette input and running sessions survive.
- Touch targets stay at 48dp at every size. Deliberate exception: the dense data rows of the detail (the spec and status tree, the metadata, label and annotation rows, finalizers) are at least 24dp high by padding, the WCAG 2.2 AA minimum, so that a tree stays readable on a phone; the UX/UI review before 1.0 judges this exception, held in the backlog as M9-5 (decided by the owner, 7 December 2026).
- Every screen has screenshot tests at compact, medium and expanded width, in light and dark. A UI task is not done without them.

### Anti-patterns the design rules out

1. Namespace choice buried per list or in settings.
2. Multi-select pickers for a value that is switched one at a time.
3. Picker order and selection that reset on restart.
4. Lists without status or actions, which force opening every object.
5. "No resources" shown while syncing or forbidden.
6. Connecting to every cluster at start, and rendering every row.
7. A code editor as the only way to change something on a phone.
8. A palette without a visible touch entry point.
9. Generic "Are you sure?" dialogs on everything.
10. Status by colour alone.
11. Accounts, relay servers and paywalled basics.
12. GitOps and operator objects shown as anonymous YAML.

## Architecture

The system is two repositories: a standalone Kubernetes client library and the app. The app follows hexagonal architecture with one class per use case, and Metro wires everything at compile time.

[Drawing in the online spec, not exported: Architecture · shells, features, domain, adapters, client library]

Features and adapters both depend on the domain, never on each other. Only the Kubernetes gateway adapter knows the client library.

### Layers and dependency rule

- **Domain** is pure Kotlin in `commonMain`. It holds the model, the use cases and the port interfaces. It depends on nothing but coroutines and the Metro runtime, for the `@Inject` and scope annotations on use cases (`docs/decisions/0001`). No JSON, no platform code.
- **Adapters** implement outbound ports: Kubernetes gateway on top of the client library, SQLDelight store, credential vault, OIDC browser launcher, Prometheus source, Helm decoder.
- **Features** are Compose Multiplatform screens with a ViewModel per screen. State flows one way: intent, use case, state. Features call use cases only, never adapters.
- **App shells** per platform create the Metro graph and host platform services such as the Android foreground service for port-forward.
- Dependencies point inward only. Gradle module boundaries enforce this: `checkModuleDependencies` runs with `check` in every module and fails the build on a forbidden module edge (`docs/decisions/0003`). Konsist architecture tests on imports follow.

### Use cases

Each use case is one class with a single `invoke` operator, constructor-injected ports, and its own test class. Use cases are app-scoped and reach a cluster through `ClusterSessions`, so a ViewModel follows the active cluster with `flatMapLatest`. Later examples: `ScaleWorkload`, `StreamLogs`, `OpenExecSession`, `StartPortForward`, `RunDescriptorAction`, `RefreshOidcSession`, `ExportBackup`.

Use cases of v0.1, all read-only towards the cluster:

| Area | Use cases |
| --- | --- |
| Clusters | `ObserveClusters`, `PreviewKubeconfig`, `ImportKubeconfig`, `RemoveCluster`, `ChangeClusterSafety`, `AcceptCaChange`, `GrantServerConsent`, `LoginIdentity` |
| Lock | `UnlockApp`, `LockApp` |
| Settings (0.2) | `ObserveAppSettings`, `ChangeTheme`, `ChangeLockTimeout`, `ReadLicenceFile` |
| Writes (0.3) | `PlanWrite`, `WriteGate`, `PreviewWrite`, `RequestWriteWindow`, `CloseWriteWindow`, `ObserveWriteWindows`, `ExportActionLog`, `ObserveActionLogSize` |
| Browse | `ObserveBrowseContext`, `SwitchCluster`, `SwitchNamespace`, `SwitchKind`, `ObserveNamespaces`, `ObserveListPrefs`, `SaveListPrefs`, `SaveListText`, `ObserveListTextChanges`, `ResolvePaletteCommand`, `ResolveDrill` |
| Resources | `ObserveKinds`, `ResolveKind`, `ObserveResourceList`, `ObserveObject`, `GetObjectYaml`, `ObserveEvents` |
| Guard and RBAC | `CheckAccess`, `InvalidateAccess`, `ObserveAccess`, `CheckPaletteVerb`, `OpenWriteWindow`, `AuthorizeSecuritySettings` |

### Ports of v0.1

No port of v0.1 writes to a cluster; 0.3 adds `WritePort`, which takes only a `WriteTicket` (Production guard rails). Every `Flow` of a cluster port is cold, never throws except `CancellationException` and reports failures as states (`ListState`, `ObjectState`, `EventsState`, `DiscoveryState`), so a list can say forbidden or unreachable instead of failing. One-shot calls return `Outcome` with a `KubeFailure`.

| Scope | Ports |
| --- | --- |
| App | `ClusterRepository`, `IdentityRepository`, `IdentityConsentStore`, `NavigationStateStore`, `CredentialVault`, `KubeconfigReader`, `ConnectionProbe`, `LocalNetworkAccess`, `OidcLogin`, `LoginBrowser`, `SecurityLog`, `IdGenerator`, `AppSettingsStore` (0.2), `LicenceTexts`, `ActionLogStore` (0.3), `ClusterSessionFactory`, `ClusterSessions`; from the guard `ReauthProofVerifier`, `SecurityAuditLog`, `Sha256` |
| Cluster, one per live session | `DiscoveryPort`, `ResourcePort` (`watchTable`, `observe`, `yaml`, `scaleSelector`), `EventPort`, `AccessReviewPort` (in `domain.rbac`), `SchemaPort`, `WritePort` (0.3) |

One type per concept, shared by every package of the domain:

- `GroupKind` lives in `domain.model` and normalises the core group (`core` and `""`, any case). Guard, RBAC, palette and descriptors use it.
- `AccessReviewPort` is the cluster-scoped port in `domain.rbac`. A `ClusterSession` exposes it together with the `AccessCache` built on it, so every screen of a cluster asks the same cache and a session that ends takes its answers with it.
- A stored cluster maps onto the guard's `SecuritySettings` with `SecuritySettings.of(config, sha256)`. `ChangeClusterSafety` and `AcceptCaChange` delegate to `AuthorizeSecuritySettings`: call without a proof, prompt on `RequiresReauth`, call again with the `ReauthProof`. There is no second re-authentication path.
- The palette's `KindIndex` is the only resolver from a typed word to a kind. Core wins a clash, a clash between other groups is ambiguous and the app asks.
- `SecurityLog` records lifecycle events (import, removal, CA pinned on first use, consent, insecure TLS accepted at import). `SecurityAuditLog` records settings changes with before and after. One adapter stores both in the same append-only table.

### Sessions

- The **active cluster** is the one selected in the browse context: the cluster chip, `SwitchCluster`, the previous cluster for `:ctx -`. Selecting a cluster opens no connection.
- A **live session** is a cluster admitted by `ClusterSessions.open`. At most three are live, in LRU order. A session idle for five minutes on the monotonic clock closes on the next `open`; the most recent one never idles out. Lock, removal and trust changes close sessions at once. Closing a session cancels its calls, watches and log streams but leaves its idle connections in the process-wide pool for the cluster's next session; the lock retires that pool too (`ConnectionPool`, after the sessions and before the vault, which locks even when a step before it fails): each connection is closed as soon as its last call ends, which for the cancelled calls of the sessions is at once, and for a call no session owns (an OIDC refresh, a connection probe) at the latest at its timeout; the TLS context and a client certificate's key manager are dropped with the engine, not wiped. The lock does not wait for an OIDC refresh in flight: the vault locks under it, the refresh cannot save the rotated token, and with rotating refresh tokens the user has to log in again (backlog M2-8).
- Every session passes the gate in `DefaultClusterSessions` before any credential is used, in this order: the cluster exists and its auth type is supported; the vault is unlocked when the cluster sends credentials; an OIDC identity has this server on its allow-list (consent per new server); the local network permission when the server is on the local network (Android 17); verified TLS has a CA pin, and on first use an unauthenticated probe pins it. A failed gate is a `KubeFailure`, shown as the state of the list that asked.
- Screens recover by themselves, one way for every cause. `ClusterSessions` counts a revision per cluster; a login, a consent, a CA pin or change and a safety change renew the clusters they affect (close the session and move the revision), and every cluster flow (`flowIn`) opens again when its revision moves. The lock closes every session and refuses `open` until `UnlockApp` resumes it, which moves every revision. A flow that meets the lock waits for the unlock and shows no failure, so lists, details, events, Home and pickers come back after the unlock without a Retry.
- A failure only the user can resolve opens the screen that resolves it: `LoginRequired` and `ConsentRequired` open the cluster's login, `TlsUntrusted` and `CaChanged` its server trust. `LocalNetworkDenied` opens nothing: its text is the explanation, and its action, "Grant access" or "Open settings", asks in place (`RequestLocalNetworkAccess`), then renews the refused clusters. A list, detail or events screen does this once per occurrence and only while it is on top; after the user backs out it offers "Log in" or "Review server" instead of a Retry that would fail the same way. The login screen returns to that screen when the identity is logged in and the server allowed.

### Dependency injection with Metro

- `AppGraph` per platform shell holds singletons. Today: `Clock`, a monotonic `TimeSource`, `WriteWindow`, `Sha256`, `ActionGuard` and the action log; it hands out `PlanWrite`, `WriteGate` and `PreviewWrite` for the screens that write. `DefaultClusterSessions` is bound to `ClusterSessions` with `@Binds` once the adapters behind its ports exist; database, vault, cluster repository and descriptor registry join with their adapters.
- `ClusterGraph` is a graph extension in `ClusterScope` (from `domain.di`), created per live cluster session by the `ClusterSessionFactory`. It owns the API client, watch caches and streaming sessions; the `AccessCache` belongs to the `ClusterSession` itself, which the use cases reach through `ClusterSessions`. Lock, removal of the cluster or eviction from the session LRU disposes it and cancels its coroutine scope.
- Feature modules contribute bindings with `@ContributesBinding` and `@ContributesTo`, so shells need no manual wiring.
- Tests build small graphs with fake ports instead of mocking.

### Modules of the app repository

| Module | Content |
| --- | --- |
| `domain` | Model, ports, use cases. No platform code |
| `domain-testing` | Hand-written fakes of every port, `TestTime`, fixtures. Test configurations only |
| `navigation` | Serializable `Route`, `DrillStack`, `Navigator`. Depends on `domain` and kotlinx.serialization core |
| `descriptors` | Descriptor schema, parser, path and condition evaluator, built-in packs |
| `terminal-core` | Terminal emulator core: UTF-8 decoder, parser, screen and scrollback, key encoder. Standard library only (decision 0004) |
| `data-kube` | Gateway adapter over the client library, watch-backed stores |
| `data-db` | SQLDelight schema, queries, migrations |
| `data-vault` | Credential vault per platform, backup crypto |
| `data-observability` | metrics-server and Prometheus adapters |
| `data-helm` | Helm release decoding |
| `ui-kit` | Design system, list rows, status chips, log views, YAML editor. The terminal view lives in `feature-terminal`, its only user |
| `feature-*` | v0.1: shell, clusters, palette, resources, detail, events. v0.1.1: logs. Since then: access, settings (the app's own: theme and lock timeout), terminal (the exec terminal and its key row), portforward (the start screen and the activity tray). Later: home, yaml, helm, metrics |
| `background` | Alert checks and widget data, Android WorkManager and Glance in the shell |
| `app-android`, later `app-ios`, `app-desktop`, `app-web` | Shells, Metro graph creation, platform services |

### Targets

- Android and desktop run on the JVM. iOS uses Kotlin/Native. Web uses Kotlin/Wasm.
- The browser cannot talk to an API server with a private CA or client certificate, and API servers rarely allow cross-origin calls. The web target therefore needs a small gateway deployed in the cluster. That is why web comes last.

## Standalone Kotlin Kubernetes client library

The library is a pure Kotlin Multiplatform Kubernetes client on Ktor under Apache 2.0, with its own repository and documentation; whether it gets version numbers of its own is open (`docs/ROADMAP.md`). It is published to Maven Central with its 1.0, not earlier (decided on 7 December 2026); until then consumers use a composite (included) build. The app is its first consumer, not its owner.

### Design

- **Dynamic first.** Every object is a `KubeObject` over a JSON tree with typed accessors for metadata, owner references and conditions. Typed models for core kinds are generated from OpenAPI later and stay optional.
- **Discovery driven.** The client reads aggregated discovery, falls back to legacy discovery, and caches by ETag. Kinds, short names, verbs and scope come from the server, never from a hard-coded list.
- **Server-side tables.** Lists can be requested in the Table format of `meta.k8s.io/v1`. The server then returns the same columns as `kubectl get`, including printer columns of CRDs.
- **OpenAPI v3 on demand.** Schemas are fetched per group version when a detail view or editor needs them, and cached by hash; a document the index lists without a hash is trusted for 60 seconds, as long as the index itself. The detail asks only when the user opens a field's description; opening a detail fetches no schema.
- **Watches done properly.** List then watch with resource versions, bookmarks, paging with continue tokens, recovery from `410 Gone`, backoff with jitter. An informer-style store exposes a `Flow` of consistent snapshots.
- **All write paths.** Create, update, delete with propagation policy, JSON patch, merge patch, strategic merge patch, server-side apply with field manager and dry run.
- **Subresources.** Scale, status, log, exec, attach, port-forward, eviction, ephemeral containers, token request, proxy.
- **Access reviews.** `SelfSubjectAccessReview` and `SelfSubjectRulesReview` as first-class calls.

### Streaming

- Exec, attach and port-forward use WebSocket. kubectl switched its default from SPDY to WebSocket in Kubernetes 1.31, with subprotocol `v5.channel.k8s.io`.
- The client negotiates `v5.channel.k8s.io` and falls back to `v4.channel.k8s.io`. Supported are the last four Kubernetes minor versions. Older clusters work on a best-effort basis through the fallback.
- Port-forward runs over WebSocket with `v4.channel.k8s.io`, one WebSocket per connection, which the API server passes to the kubelet (kube-kmp, measured on k3s 1.37; the spike M0-7). The newer path, SPDY tunnelled in WebSocket messages, is not used; kube-kmp's `docs/COMPATIBILITY.md` says why.
- Logs are plain HTTP streaming with follow, previous, since, tail and timestamps.

### Modules

| Module | Content |
| --- | --- |
| `kube-core` | `KubeObject`, group version kind and resource, list and status types, errors |
| `kube-client` | REST verbs, discovery, OpenAPI, Table format, watch, informer store, access reviews |
| `kube-stream` | Logs, exec, attach, port-forward |
| `kube-auth` | Credential sources: token, client certificate, OIDC, EKS, GKE, AKS |
| `kube-config` | Kubeconfig parsing and mapping of known exec plugins to native credential sources |
| `kube-transport` | Transport SPI and TLS configuration per engine |
| `kube-testing` | Fake API server, fixtures, conformance suite against real clusters |

### Engines and quality bar

- OkHttp engine on Android and JVM, Darwin engine on iOS, JS engine on Wasm. Client certificates and custom CAs are wired per engine behind one TLS configuration type.
- Explicit API mode, binary compatibility validation, semantic versioning.
- The conformance suite runs against kind clusters for the last four Kubernetes minor versions in CI.

## Authentication and connectivity

Every credential type implements the library's `CredentialSource` SPI in `kube-kmp-transport`, which returns valid credentials or a typed failure; only `data-kube` sees it. The domain speaks through its own ports: `CredentialVault` holds secrets, `OidcLogin` runs logins, `KubeconfigReader` previews imports, `ConnectionProbe` reaches a server without credentials, and `ClusterSessionFactory` builds the `ClusterGraph` of a live session. OIDC gets the most care, because broken refresh handling is the main complaint about existing apps.

### OIDC session rules

1. Login uses authorization code with PKCE (S256) in the system browser: Custom Tabs on Android, `ASWebAuthenticationSession` on iOS, loopback redirect on desktop.
2. The app supports two redirect styles: an app link, and a loopback listener on `localhost`. The loopback style lets users reuse the client registration they already have for kubelogin. Decided on 7 December 2026: the loopback redirect is the default, and the app link is opt-in per cluster at `https://pock8s.johanneskueber.com/oidc/callback`. The app link's `assetlinks.json` lists every certificate the app is signed with: the release certificate and, once the Play listing exists, the Play app signing certificate.
   The choice is stored with the cluster (`ClusterConfig.loginRedirect`), not with the identity: clusters that share one login can return differently, and turning it on needs no re-authentication, because it changes only where the provider sends the browser, which the provider's registration allows or refuses. A change goes to the security log with before and after (`LOGIN_REDIRECT_CHANGED`, the styles only), before it is saved. The redirect style column of identities from 0.1 is not read; 0.1 stored "app link" there for every identity without using it. On Android an exported activity, `LoginLinkActivity`, takes `https://pock8s.johanneskueber.com/oidc/callback` with `autoVerify` and an exact scheme, host and path, hands only the intent's URL to the gateway and finishes. The library's `AppLinkRedirects` gives it to the waiting logins, and each checks it at once with `validateCallback`: first that the query holds exactly one `state` and that it matches, before anything else, so a URL without it, however malformed (a repeated parameter, a bad escape, `state` twice), neither completes nor ends a login; then single use, expiry and RFC 9207 `iss`, as for loopback. The loopback receiver follows the same rule. Another address, an over-long or non-ASCII URL and a URL while no login waits are refused before that. The gateway answers true only when a login took the URL as its answer, and only then does the activity bring the app to the front (closing the Custom Tab, so a forged link cannot close the tab the user types a password into); it shows nothing and logs nothing. When the browser does not hand the link to the app (not verified, or a redirect without a user gesture, such as a provider's instant single sign-on), it loads the website's static page at `/oidc/callback/`: no outside resources, no referrer, `noindex`, a hash-pinned CSP, and one script that turns its "Return to pock8s" link into an Android intent for the app's package with the same query, because Chrome keeps a link to the page's own site in the browser. When the link never reaches the app, the login ends after its five minutes with the stage "no app link", which names both ways out: allow the address at the provider, or turn the setting off. There is no fallback to a custom scheme.
   On Android the loopback listener answers the browser at once, but the app exchanges the code only once the user is back in the app, or has not left it yet, and the vault is unlocked. "Not left yet" is what `ProcessLifecycleOwner` says: it reports the stop 700 ms after the last activity stopped, so a redirect within that time (a fast single sign-on) is exchanged at once, while the tab is still on screen and the network still open. Android blocks the network of an app in the background a few seconds after the browser covers it (loopback is exempt), so an exchange from behind the browser fails: the resolver refuses the app's DNS lookups at once ("network access blocked", shown in 0.1.3 as "Login rejected. The server cannot be reached."), and a connection to an IP address times out; a login typed at the provider takes longer than those seconds, a login through the provider's existing session does not, which is why only the first login failed (found on 7 December 2026). The login screen says "return here to complete it", and so does the browser's page after the redirect. About 70 seconds after the app leaves the screen Android also freezes it (cached process, measured on Android 17): a redirect that arrives then waits in the listener's socket, the browser keeps loading, and the app takes the redirect when the user returns. The provider's code lifetime (Keycloak: one minute by default) bounds how long the user may take to return after the redirect; a later return ends with the exchange refused. A lock (screen off) while the browser is open holds the code until the unlock. If Android ends the process while the browser is open, the login is lost with it; a flag in the login screen's saved state (only that a login was waiting, nothing of the login itself) lets that cluster's login screen, when it is next opened, say so once instead of showing a plain idle screen; with an active session it shows the session and says it under it. The whole login, from opening the browser to the exchange, takes at most five minutes; after that nothing is exchanged. A login that fails names its stage and what to do (`KubeFailure.LoginFailed`, `LoginStage`): the provider unreachable before the browser opens, both ports taken, no redirect, a redirect of another login, the provider's refusal, the user not back in time, the exchange unreachable or refused, the tokens failing their checks.
3. Device code flow is the fallback for identity providers that block mobile browsers.
4. `offline_access` is requested by default. The scope list is editable per identity.
5. Tokens live only in the credential vault. The database stores issuer, client id and scopes, never tokens.
6. Refresh is single flight: one mutex per identity, so parallel requests never burn a rotated refresh token twice.
7. Refresh is proactive, 60 seconds before expiry, and reactive once on a `401`.
8. A rotated refresh token is persisted before the new ID token is used. A crash between the two steps cannot lose the session.
9. `invalid_grant` ends the session cleanly. The user sees one re-login prompt, never a retry loop.
10. Clusters with the same issuer, client id and scopes share one identity. One login covers all of them.
11. The API server receives the ID token as bearer, as kubectl does. If a refresh response carries no new ID token, the app falls back to a silent re-authorization.

### Other credential types

| Type | Handling |
| --- | --- |
| Client certificate | PEM or PKCS#12 import. The private key is imported non-exportable into the platform keystore where the key type allows it, otherwise stored encrypted in the vault |
| Static token | Service account or bootstrap token in the vault. The app shows expiry when the token is a JWT |
| EKS, after 1.0 | Token generated natively by presigning an STS request, with credentials from IAM Identity Center device login or access keys |
| GKE, after 1.0 | Google OAuth login with PKCE, access token as bearer |
| AKS, after 1.0 | Microsoft Entra login with PKCE for the AKS server application, as kubelogin does |
| Cloud cluster discovery, after 1.0 | After cloud login the app lists the account's clusters and imports endpoint and CA |

### Kubeconfig import

- Sources: file picker, paste, QR code. A config with several contexts becomes several clusters in one step.
- Known exec plugins are mapped to native credential sources: `kubectl oidc-login`, `aws eks get-token`, `gke-gcloud-auth-plugin`, `kubelogin` for Azure, and the legacy `auth-provider: oidc`. Until the cloud logins exist (after 1.0), the three cloud plugins are recognised and their users imported without a credential.
- Unknown exec plugins cannot run on a phone. The import lists them and asks for a replacement credential.
- Embedded secrets move straight into the vault. The imported file is not kept.

### Transport

- `Transport` is the library's SPI in `kube-kmp-transport` that produces the connection for a cluster; the app reaches it only inside `data-kube`, through `ClusterSessionFactory`. Version 1 ships `DirectTransport`, which also covers an OS-level VPN.
- Per cluster settings: server URL, CA bundle, TLS server name, optional pinned CA fingerprint.
- Skipping TLS verification is possible only per cluster, with a permanent warning badge, and never on a cluster flagged as production.
- Backlog adapters behind the same port: SSH tunnel through a bastion, HTTP and SOCKS proxy, header or mTLS injection for Cloudflare Access, Teleport, Pomerium.
- Local network (Android 17). An app that targets API 37 reaches the local network only with the runtime permission `ACCESS_LOCAL_NETWORK`; without it a connection is not refused but times out. Homelab clusters live there, so the session gate and the server trust probe check before connecting: a host on the local network while the permission is missing fails with `KubeFailure.LocalNetworkDenied`, and no request is sent. Local means Android's definition: RFC 1918, link-local, CGNAT `100.64/10`, multicast, IPv6 link-local and unique local addresses, `.local` names, and names that resolve to any of these (`LocalNetworkAddresses`, `LocalNetworkAccess.isOnLocalNetwork`). Loopback is never gated, so the OIDC redirect on `127.0.0.1` works; a VPN that carries the address through a subnet route is not gated either. The app explains first and shows the system dialog only after the user's tap; after "don't ask again" the action opens the app's settings. Before Android 17 nothing changes and nothing is asked. Details in `docs/decisions/0003-android-network-security.md`.

## Security model

A lost or borrowed phone must not give access to any cluster, and nothing about a cluster leaves the device unless the user exports it. All controls below are on at first launch.

| Threat | Control |
| --- | --- |
| Lost or stolen device | Vault encrypted with AES-256-GCM. The key sits in the Android Keystore, StrongBox when present, and needs biometric or device credential authentication. Because it accepts both, Android binds it to the screen lock, not to the enrolled biometrics: removing the screen lock destroys it and the vault offers a reset; a new or removed fingerprint and a changed PIN keep it. Whoever can enrol a fingerprint knows the device credential, which opens the vault anyway. A key for biometrics alone is rejected (owner, 7 December 2026, M2-9); a signal for a new fingerprint is M2-10 |
| Unlocked phone in other hands | App lock on launch, on screen off and device lock, and after a timeout in the background. The timeout is a setting with the choices immediately, 30 seconds, 60 seconds (the default) and 5 minutes, and no "never" (decided on 7 December 2026, M2-2); immediately locks when Android reports the app in the background, 700 ms after its last activity stopped, so a rotation does not lock. A shorter timeout is saved at once. A longer one needs a re-authentication proof (strong biometric or device credential) for exactly that change, from the current to the new value, because it leaves the app open longer for whoever holds the phone; the choice list itself is the minimum the security review asks for (App lock 5). Every change goes to the security log with before and after, before it is saved, so a change the log cannot record does not happen (decided 2026-12-07, to be reviewed). The timeout does not run while an interactive login waits for the browser or for the user's return (at most its five minutes), whichever value is chosen, because the lock would drop the tokens; it counts from the login's end. Re-authentication before revealing Secrets on production and before opening a write window |
| Shoulder surfing and screenshots | Secret values masked, reveal per value. Screenshots and the recents preview blocked. Copies that may hold a secret (YAML, log lines, text the user selects or copies out of a field) are flagged sensitive (`ClipDescription.EXTRA_IS_SENSITIVE`, the same key before API 33) and taken off the clipboard after 60 seconds and on lock, only while the clipboard still holds that clip: the app knows it by a random marker in the clip's description, kept in memory only, and never clears another copy. Android lets only the focused app read the clipboard, so a clear due while the app is in the background or the screen is off waits until the window has focus again. A clip outlives a process that is killed or swiped away: on its first readable focus a new process clears a clip with the app's marker key and the sensitive flag (only the app writes that key), or lets the rest of its 60 seconds run out by the copy time in the description (`elapsedRealtime`). The preview is hidden on API 33 and newer only; Android 13 and newer also clear the clipboard by themselves after an hour. Names and commands are plain copies and stay. What Compose copies by itself (a selection, copy and cut in a text field) cannot be told apart, so it is always sensitive: the app root wraps `LocalClipboard` for every screen and every in-window overlay, and a platform window (dialog, popup, menu) gets the platform clipboard back from Compose, so selectable or editable text there sits inside `GuardedClipboard` (`ui-kit`). Every copy, plain or sensitive, loses DEL, the C1 controls and every C0 control except tab and line feed, so an escape sequence or a carriage return from a log line cannot act in the terminal it is pasted into (`pasteSafe`); a CR LF becomes a line feed and a lone CR a space, so the words around it stay apart. A selection copies such a character as the `‹U+XXXX›` marker the screen shows, and Compose's own copies lose the invisible marks `UntrustedText` draws around a value (U+2066 to U+2069, U+200B, U+2060; `withoutRenderMarks`), which in drawn text can only be the renderer's because `UntrustedString` draws the same characters from a cluster as markers. The menu of a selection or a text field offers Copy and Select all, in a field also Cut and Paste, and no other app: Compose's smart selection is off (`ComposeFoundationFlags.isSmartSelectionEnabled`, set before the first composition), which removes the `ACTION_PROCESS_TEXT` items (Translate and the like) and the `TextClassifier` actions and stops sending long-pressed text to the classifier |
| Cloud and device backups | Android backup and device transfer excluded for all app data |
| Export file | Passphrase stretched with Argon2id, content sealed with an AEAD cipher, versioned format |
| Man in the middle | TLS verification always on by default. CA pinned on first use, a changed CA blocks the connection until confirmed |
| Malicious app on the device | No exported components except the launcher and the OAuth redirect (`LoginLinkActivity`, a verified app link for one exact address; only a URL with a waiting login's one `state` ends or completes that login, and only such a URL brings the app to the front), both with an empty task affinity. Overlays of other apps hidden on API 31+, obscured taps rejected on sensitive controls. Cleartext and user-installed CAs refused by the network security config. `state` and PKCE verified. The port-forward service and its receiver are not exported |
| Another app using a port-forward | While a forward runs, every app on the device can connect to its local port and reach the pod with the user's credentials: Android has no per-app control for loopback, so a forward cannot be limited to the browser the user meant. So a forward is a write (the guard, the gate, the action log; on production the window and the typed port), binds `127.0.0.1` only (no other device reaches it), is always visible (an ongoing notification with Stop, on the lock screen only as a count without names; it stops when the notification cannot show and the app is off the screen: notifications off, the app or channel blocked, the notification swiped away), stops when the app locks or its lock deadline passes, after 30 minutes at the latest, and at most five run at once; the write window guards only its start, so on production a running forward serves other apps until the lock |
| Hostile content from a cluster | Terminal ignores clipboard and title escape sequences. Logs and annotations are rendered as text, never as markup. Links open only after confirmation |
| Hostile text pasted into a shell | Paste only from the button. Text the keyboard inserts at once with a line break or a control character counts as a paste: control characters removed, bracketed when the program asks, several lines shown first and sent only on confirmation. A keyboard that commits a paste piece by piece (`ESC`, `[201~`, `echo pwned`, a line break, each as a commit of its own) cannot be told apart from typing, so those pieces go out as typed keys; mainstream keyboards commit a paste in one piece, which the rule above catches. A platform input connection that sees the paste itself is a follow-up (backlog M5-3) |
| Hostile descriptor | Descriptors are data without scripting. An action can only issue the API calls it declares, and the app shows the exact call before the first run |
| Mistakes on production | Production clusters start read-only with a constant colour marker. Biometrics open a 10-minute write window. Friction rises with risk, up to typing the object name for wide or unrecoverable deletes. Dry run and diff precede every apply |
| Data at rest | The database holds no credentials and no resource data. Opt-in snapshots are sealed per row with a vault key and never contain Secret contents |
| Background access | The vault key cannot be used without the user. Alerts need a separate credential that the user provides on purpose, ideally a read-only service account |
| Privacy | No analytics, no crash upload. Crash logs stay local and can be shared by hand. Release builds log no headers or bodies |
| Supply chain | Gradle dependency verification, pinned versions, automated update PRs, SBOM, signed and reproducible release builds (for F-Droid later) |

The app treats RBAC pre-checks as a UX feature only. The API server stays the single authority.

## Resources, CRDs and declarative descriptors

Every kind the cluster serves is usable without any extension, and a descriptor is a data file that makes one kind more comfortable. The built-in support for Flux, Argo CD, CloudNativePG, cert-manager and Cilium uses the same descriptor format that users can write themselves.

### Generic tier, for every kind

- List columns from the server-side Table format, so CRD printer columns appear without configuration.
- Detail view built from the OpenAPI schema: spec and status as a foldable tree with field descriptions.
  - A tap on a value keeps opening its description sheet. When field editing comes in 0.3, the sheet gets an Edit button; the tap does not start an edit (decided by the owner, 7 December 2026).
  - Descriptions are never inline. A tap on a value or on an empty map or list, or a long-press, right click, `d` or the named screen reader action "Describe" on any row (a row that folds keeps its tap for folding, a label row its tap for filtering), opens a sheet inside the detail: path, type, what the schema states (format, allowed values, default, required, list and map hints, `self == oldSelf` immutability, int-or-string, unknown fields kept, embedded objects), then the description as plain untrusted text, and a step to the parent field up to the kind. Back and Esc close it first. The sheet takes the focus when it opens; what is behind it is neither traversed by the keyboard nor read by a screen reader while it is open, and the row it was opened from gets the focus back when it closes. The sheet never shows the value, so masked values stay masked.
  - An entry of a map or an item of a list without a description of its own shows the map's or list's, labelled as such. A field with its own description that refers to a named type also shows the type's description under "About <type>", as `kubectl explain` prints both. A default that is only the zero value (`""`, `0`, `{}`, `[]`, `false`) of a required field is not shown.
  - Descriptions are reflowed for a narrow screen: single line breaks inside a paragraph are joined and runs of spaces collapse; blank-line paragraph breaks, list items (`- `, `* `, `1. `) and blocks indented after a blank line are kept as written.
  - The domain caps what a schema can make the app hold: a description at 16,385 characters, a type, format, default or allowed value at 1,025, one more than the sheet draws, so it can say it cut (decided 7 December 2026, to be reviewed).
  - The kind is described in the version the session shows its objects in (discovery's preferred version). `$ref` and a single-ref `allOf` are followed, the field's own description wins over its type's, lists and maps are walked through `items` and `additionalProperties`, and a recursive schema costs only the path's length.
  - A field the schema does not name, a kind without a published schema (an aggregated API), a cluster without `/openapi/v3`, a forbidden schema URL and a schema document over 8 MiB, which is not parsed, are each said in the sheet (the size cap decided 7 December 2026, to be reviewed); the rest of the detail is unchanged. Only `components.schemas` of a document is stored. The YAML viewer shows no descriptions yet.
- Conventions the app understands everywhere: `status.conditions`, `observedGeneration`, owner references, finalizers, labels, annotations, managed fields hidden by default.
- Events, YAML, edit, delete and relations to owners and owned objects.
- Short names and categories from discovery feed the command palette, so `hr`, `ks` or `cnp` work as in kubectl.

### Descriptor tier

A descriptor matches one group and kind and can add columns, a health rule, relations, detail sections, charts and actions.

```yaml
apiVersion: descriptors.pock8s.johnnycube.github.io/v1alpha1
kind: ResourceDescriptor
metadata:
  name: flux-kustomization
spec:
  match: { group: kustomize.toolkit.fluxcd.io, kind: Kustomization }
  aliases: [ks]
  columns:
    - { name: Ready, path: '.status.conditions[?(@.type=="Ready")].status', as: status }
    - { name: Revision, path: .status.lastAppliedRevision }
    - { name: Suspended, path: .spec.suspend, as: flag }
  health:
    healthy: { path: '.status.conditions[?(@.type=="Ready")].status', equals: 'True' }
    paused: { path: .spec.suspend, equals: true }
  relations:
    - { name: Source, ref: .spec.sourceRef }
    - { name: Inventory, list: .status.inventory.entries }
  actions:
    - id: reconcile
      label: Reconcile
      call: { verb: patch, type: merge }
      body: { metadata: { annotations: { reconcile.fluxcd.io/requestedAt: '{{ now }}' } } }
    - id: suspend
      label: Suspend
      when: { path: .spec.suspend, notEquals: true }
      call: { verb: patch, type: merge }
      body: { spec: { suspend: true } }
```

- Paths use the JSONPath subset that kubectl supports. Conditions are plain data with `equals`, `notEquals`, `exists`, `in`, `allOf`, `anyOf`. There is no scripting.
- An action is one declared API call: patch, create from template, delete or a subresource call. RBAC checks use the same declaration, so a forbidden action is disabled like any built-in one.
- Precedence: user descriptor over built-in pack over generic view. A broken descriptor falls back to the generic view and reports the error. A user descriptor that replaces a built-in one is shown with a badge.
- Until v1, imported descriptors are view-only: only built-in packs carry actions. Approval of an action is keyed by the SHA-256 of its canonical match, call, target and body template, not by its name.
- Action rules: patch, create or delete of the matched object; a create names an explicit `target` (group, version, kind) and its body must have that `apiVersion` and `kind`; subresources `scale` and `status` only. The risk tier is classified from the rendered call, never from the id or label; patches that touch finalizers or owner references, or JSON patch `remove`/`replace` under `/metadata`, are T3. A patch of a custom kind is T3 as well, since the M4-4 security review: a reconcile annotation on a Flux object then asks for the typed name like a delete. An optional `risk` can raise the tier, never lower it. A lower tier comes only from the reviewed table of the standard actions in `domain` ("The standard actions" under "Production guard rails"), never from descriptor data; a row for a pack's action is added with its contract test (M6-2).
- Templates use only the app-supplied variables `now`, `name` and `namespace`, in string values only: never in keys or in a JSON patch `op` or `path`. A descriptor is limited to 64 KiB, nesting depth 16 and fixed counts of columns, conditions and actions.
- Descriptors for core Secrets are refused, and descriptor paths on a Secret see its metadata only.
- Descriptors are validated against a published JSON schema. The same schema drives editor support for authors.

### Built-in packs

| Pack | Kinds | Actions |
| --- | --- | --- |
| Flux | GitRepository, OCIRepository, HelmRepository, HelmChart, Bucket, Kustomization, HelmRelease, image automation kinds, notification kinds | Reconcile, reconcile with source, suspend, resume |
| Argo CD | Application, ApplicationSet, AppProject | Sync, refresh, hard refresh, rollback to a history entry. Sync and health status columns, resource tree as relations |
| CloudNativePG | Cluster, Backup, ScheduledBackup, Pooler, Database | Backup now, switchover, restart, reload, hibernate on and off |
| cert-manager | Certificate, CertificateRequest, Issuer, ClusterIssuer, Order, Challenge | Renew. Expiry column and the chain from certificate to challenge |
| Cilium | Network policies, endpoints, identities, nodes, load balancer IP pools, BGP kinds | Views and status only |

Each pack has contract tests that run against a kind cluster with the real operator installed. The exact patch for every action is verified there, not assumed.

## Features

Each feature below is a vertical slice with its own use cases, and all of them work on generic resources first.

| Feature | Behaviour in version 1 |
| --- | --- |
| Events | Live event stream per cluster and namespace with a warnings filter. Events tab on every object. Repeated events grouped by reason with count and last seen. Warnings of all clusters on the home screen |
| Logs | Follow, previous container, since, tail, timestamps. One container, all containers of a pod, or all pods of a workload merged with a coloured prefix. Text and regex filter, wrap toggle, pause, share as file |
| Exec terminal | TTY with resize, shell detection, extra key row with Esc, Ctrl, Tab, arrows and common symbols, hardware keyboard support. Terminal emulator core in common Kotlin, rendered on a Compose canvas |
| Port-forward | Pod or service target, chosen or random local port, open in browser, presets per cluster (presets are not built in M5-4). Runs in an Android foreground service with a notification that lists and stops forwards |
| Metrics and top | CPU and memory for nodes, pods and containers from metrics-server. Usage against requests and limits. Short in-memory history as sparkline |
| Prometheus charts | Data source per cluster through the API server service proxy, so no extra exposure. Auto-detection of common installs. Built-in queries for nodes, workloads and pods. Descriptors can declare charts |
| YAML | Highlighting, folding, search. Edit, server-side dry run, diff against live object, then apply. Conflict view on `409`. Create from paste, file or template |
| Standard actions | Scale, rollout restart, undo, pause and resume, cordon and uncordon, delete with propagation policy, trigger CronJob, edit labels and annotations |
| Helm | Releases decoded from Helm storage Secrets. Values, manifest, notes, history, diff between revisions. Rollback is offered where Flux or Argo CD manages the release. For other releases the app offers the matching helm rollback command to copy |
| Search and palette | Kinds by name, short name and alias. Objects by name from the live caches. Actions, recent items and favourites. Scope switch to all clusters |
| Alerts, opt-in, after 1.0 | Off by default, enabled per cluster. Periodic check with WorkManager for warning events, nodes not ready, failing workloads, expiring certificates, failed GitOps objects. Local notifications only |
| Widget, after 1.0 | Health per cluster as counts only, no object names on the home screen. Shows the age of the data |
| Backup | Encrypted export and import of clusters, identities, favourites, descriptors and settings. Credentials are included only on explicit choice |

Two technical risks need a spike before estimation: the terminal emulator core in common Kotlin, and the port-forward protocol in the client library.

## RBAC-aware UI

The UI never hides anything silently: kinds the user cannot list sit behind a permanent counter row, and actions the user cannot run stay visible but disabled with the reason.

### Rules

- **Kinds.** The kind picker shows listable kinds. Its last row reads, for example, "12 kinds restricted by RBAC". One tap reveals them dimmed with a lock. A typed filter narrows the restricted kinds too, and they stay behind that one tap. A restricted kind can still be opened, from the picker and from the palette, which finds it and labels it restricted: the list asks the server, which either serves it, and the app then forgets the denial it held, or answers 403, and the list names the missing permission. The lock is what the app last knew, never a gate.
- **Actions.** A forbidden action is greyed out and names the missing permission in full, on as many lines as it takes, for example "needs patch on deployments.apps/scale in namespace shop" (resources are spelled as kubectl spells them), with a copy button for the matching `kubectl auth can-i` command. The permission is on screen, not behind a tap, because a disabled control takes no tap. This holds in the action sheet, in the detail and for a palette verb: `logs` is disabled ahead of time when `get pods/log` is denied. Every action takes its permission from one table (`ActionPermissions`). An action on an object asks for that object by name, so a permission granted for named objects only (`resourceNames`) enables it there and nowhere else. Logs of a workload read pods that are not known yet: a `pods/log` rule limited to names leaves that unknown, not denied.
- **Namespaces.** If listing namespaces is forbidden, the switcher offers the namespace from the kubeconfig context, remembered namespaces and manual entry.
- **Runtime 403.** Shown inline with verb, resource and namespace. It also invalidates the cached permission: the answers of that namespace, or all of them when the denied call had no namespace. A list the server serves although the cache held a denial for it invalidates the same way. An open detail asks its actions again after every invalidation.
- **My Access.** One screen per cluster and namespace mirrors `kubectl auth can-i --list`: who the server says you are, then resources, non-resource URLs, resource names and verbs in kubectl's order. It opens from a "My access" row in the namespace and kind pickers and from the palette word `access`. With all namespaces selected it shows the kubeconfig context's namespace, or `default`, as kubectl does without `-n`. An incomplete rules review shows as unknown, with the server's reason, and the screen says that a permission missing from the list is not a denial. Refresh asks the cluster again and forgets the cached answers for that namespace. Compact and medium windows show a rule on two or three lines (the resource or URL, the names it is limited to, the verbs); only expanded windows show kubectl's four columns, because at medium width the columns leave an API group a third of the window. Long names wrap after a dot, a slash, a colon or an at sign before they wrap inside a word. "Copy check for admin" copies `kubectl auth can-i --list` for the subject, by the rules under "Whom a `can-i` command asks for".
- **Commands to copy.** A copied `kubectl` command ends up in a shell, and its words come from the cluster: kind, name, namespace, user and groups. One rule covers every command the app offers (`KubectlCommand` in `domain`): a command exists only when each of those words starts with a letter or a digit and holds nothing but letters, digits and `. _ - : @`, in at most 253 characters. Such a word means the same in every shell without quoting and cannot be read as an option; `:` and `@` are in the set because service accounts (`system:serviceaccount:shop:viewer`) and users named by e-mail need them, and neither is special to a shell inside a word. Otherwise the app shows the permission as text and offers no copy button. It does not quote. "Copy kubectl command" in the action sheet keeps its place then, disabled, with the reason under it. A command is shown whole and breaks at its spaces only, because Copy copies all of it and a line that ends inside `--as-group=ops` reads as two words; a single word longer than the line breaks where it must. A command is at most 1024 characters. A longer one, as for a subject in dozens of groups, is not offered rather than shown cut.
- **Whom a `can-i` command asks for.** `kubectl auth can-i` answers for whoever runs it, so the copied line names the subject: `--as=<user>` and `--as-group=<group>` for each group. It is the line a cluster admin pastes to see the user's answer before and after granting the permission; running it needs the right to impersonate, which most users do not have. The permission text above it is what the user asks for. The button says whose line it is: "Copy check for admin", or "Copy check" beside a permission in a row of actions, where the full label would cost the permission a line on a phone and is spoken instead. The flags are the fewest that give the subject's answer: the server adds `system:authenticated` to every impersonated user, so it is never passed, and it adds a service account's two groups only while no group is passed, so a service account that has just those gets `--as` alone. Without a subject (the `SelfSubjectReview` failed or the cluster does not serve it) there is no command, here and in My Access, because a line without `--as` would answer for the admin who pastes it. The default OIDC user name of the API server, `<issuer URL>#<subject>`, is not a plain word, nor is an EKS user's ARN or a Keycloak group with its leading `/`: such users see the permission and get no command. "Copy kubectl command" in the action sheet (`kubectl get …`) is the user's own command and carries no `--as`.

### Mechanics

- On connect and on namespace switch the app sends one `SelfSubjectRulesReview` for the namespace. With all namespaces selected no single review applies: the kind picker restricts nothing then, and the server decides.
- Checks that the rules review cannot answer use `SelfSubjectAccessReview`, lazily when a kind or action menu is opened.
- Results are cached by `AccessCache`, one per live cluster session and held by the session, keyed by `AccessIdentity` so a credential switch never reuses answers. A grant lives five minutes, a denial 60 seconds, a failed review 15 seconds as unknown; concurrent questions share one review, and an answer that arrives after an invalidation is not stored. A denial is short-lived because an admin granting a permission is the common case and nothing tells the app about it: the kind picker asks again when a denial expires, so a lock goes away within a minute without a restart. The kind picker, the action checks, the palette and My Access read the same cache and follow its invalidations.
- An incomplete rules review, common with webhook authorizers, means unknown. Unknown is treated as allowed until the server denies it.
- One `SelfSubjectReview` names the subject (user name and groups) for My Access, for the commands to copy, and the identity the cache is keyed by. Only its answer, or a definite 403 or 404, is kept for the session; a review that failed for another reason is asked again.
- Rules follow the API server's matching: `*` for verbs, groups and resources, `*/scale` for one subresource of every resource. `pods/*` and `*/*` grant nothing, as on the server.
- A cluster-scoped kind has no namespace to review. The picker judges it by the rules of the namespace in view, which list cluster-wide grants too, and restricts it only when no rule there covers it. A grant bound in that namespace alone can therefore leave a cluster-scoped kind unlocked that the server then denies; the 403 corrects it.
- A palette verb waits two seconds for its permission check, then runs as unknown and lets the server answer.
- `drain` is in the table with the verbs it is expected to need, verified with the feature that uses it. A port-forward asks for `get` and `create` on `pods/portforward` of the pod by name (M5-4), as a shell does on `pods/exec`; kube-kmp measured both on 1.37 (`get` alone and `create` alone are refused there). A shell asks for `get` and `create` on `pods/exec` of the pod by name (M5-3): the API server authorizes the WebSocket upgrade as `get`, and from Kubernetes 1.35 asks for `create` as well. The standard actions of M4-2 ask for `patch` on the object (on `scale` for a scale), `delete` for a delete and `create jobs` for run now, each for the object by name.
- Descriptor actions declare their API call, so they pass through the same check.

## Persistence

SQLDelight stores configuration and UI state only. Credentials live in the vault, and live resource data stays in memory unless the user enables snapshots for a cluster.

The app settings (theme and lock timeout) are the exception: a small properties file in `noBackupFilesDir`, read once when the process starts and replaced in one step on a change, synced before the rename and published to the app only once written (`FileAppSettingsStore`). The lock screen is the first frame of every process and is drawn in the chosen theme, and the lock needs its timeout when the app leaves the screen; both come before the SQLCipher database, whose key the Keystore unwraps first, is open. Neither value is a secret. No file means the defaults; a file that cannot be read or names no known timeout fails closed to immediately, so a damaged file cannot switch the lock off or lengthen it (decided 2026-12-07, to be reviewed).

| Table group | Content |
| --- | --- |
| Clusters | Cluster, group, colour, environment, write policy, server URL, TLS mode with CA and pin, auth reference (vault entry or identity), OIDC redirect style (loopback or app link) |
| Identities | OIDC and cloud identity settings without tokens: issuer, client id, scopes |
| Navigation state | Favourites, recents, palette history, last namespace and kind per cluster, list sort, text and quick filters per kind (the label filter is part of the list's route) |
| Home summaries | Per cluster the time, version and counts of Home's last answer; no object names. Safe to delete at any time |
| Action log | Every confirmed write and dry run: time, attempt, cluster, identity, verb, object, tier and result, without bodies; a sent write has a `STARTED` row and an outcome row (`action_log`, schema v4, append-only by trigger, newest 5,000 kept and protected from deletion by a second trigger). Whether exec counts as a write is a column of the cluster |
| Descriptors | Imported user descriptors with source and validation state |
| Caches | Discovery and OpenAPI documents by ETag or hash, safe to delete at any time |
| Presets | Port-forward presets, Prometheus data sources, alert settings |
| Snapshots, opt-in, after 1.0 | Last seen lists per cluster as sealed rows with timestamp. Secrets are stored as metadata only |

- Schema changes ship as SQLDelight migration files. CI verifies every migration against the stored schema history.
- Snapshot views show a stale badge with the age of the data and never offer write actions.
- Disabling snapshots for a cluster deletes its rows at once. Removing a cluster deletes its rows and its vault entries.
- Drivers: Android SQLite driver, native driver for iOS, JDBC driver for desktop. The web target uses the worker driver later.

## Test strategy

Every task ships with tests, and a pull request without them does not merge. Tests use fakes of ports instead of mocks, so they survive refactoring.

| Layer | What is tested | Tools |
| --- | --- | --- |
| Domain and use cases | Every use case, every model rule, in `commonTest` on all targets | kotlin.test, coroutines test, Turbine, hand-written fakes |
| Client library, unit | Request building, paging, patch types, watch recovery, discovery parsing, Table parsing, kubeconfig golden files | Ktor MockEngine, recorded fixtures |
| Client library, protocol | WebSocket channel framing, resize, exit codes, port-forward framing | In-process fake stream server |
| Client library, conformance | The same suite against real clusters for the last four Kubernetes minors | kind in CI |
| OIDC | Login, rotation, parallel refresh, expired refresh token, missing ID token on refresh, clock skew | Mock identity provider in a container, plus Dex and Keycloak nightly |
| Persistence | Queries, migrations against schema history, snapshot sealing | SQLDelight in-memory driver, migration verification |
| Vault | Encrypt, decrypt, key invalidation, lock behaviour | Instrumented tests on emulator |
| Descriptors | Schema validation, path and condition evaluation, golden rendering per pack | Fixtures from real CRDs |
| Descriptor packs, contract | Every action against the real operator | kind with Flux, Argo CD, CloudNativePG, cert-manager, Cilium, nightly |
| UI | State to screen for every screen, RBAC denied states, production guard rails | Compose UI tests in common code, screenshot tests |
| Architecture | Layer dependencies, naming of use cases, no adapter imports in features | Konsist |
| End to end | Add cluster, browse, scale, logs, exec, port-forward on an emulator against kind | Maestro, nightly |

- Coverage gates with Kover: 90 percent for domain and descriptors, 80 percent for the client library and adapters.
- Static checks on every pull request: detekt, ktlint, Android lint, API dump check for the library.
- Definition of done for a task: failing test first, implementation, green CI on all configured targets, no new warnings, public API dump updated. A UI task also needs screenshot tests at compact, medium and expanded width.

## Tech stack and versions

All core components are stable releases as of December 2026. Exact versions are pinned in a Gradle version catalog when the scaffold is created.

| Component | Choice | State in December 2026 |
| --- | --- | --- |
| Language | Kotlin 2.5.0 | Released 2 December 2026 ([releases](https://kotlinlang.org/docs/releases.html)) |
| UI | Compose Multiplatform 1.13.0, fallback 1.12.2 | 1.13.0 is the latest listed release. iOS is stable since 1.8.0, web is Beta since 1.9.0 ([compatibility](https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html), [iOS stable](https://blog.jetbrains.com/kotlin/2025/05/compose-multiplatform-1-8-0-released-compose-multiplatform-for-ios-is-stable-and-production-ready/), [web Beta](https://blog.jetbrains.com/kotlin/2025/09/compose-multiplatform-1-9-0-compose-for-web-beta/)) |
| Dependency injection | Metro 1.6.x | Stable API since 1.0. Kotlin 2.5.0 is supported from Metro 1.6.0 ([compatibility](https://zacsweers.github.io/metro/latest/compatibility/)) |
| Database | SQLDelight 2.4.1 | Latest release. Wasm support for the web worker driver exists since 2.1.0 ([releases](https://www.github.com/cashapp/sqldelight/releases)) |
| HTTP and WebSocket | Ktor client 3.6.2 | Released 25 November 2026 ([releases](https://ktor.io/docs/releases.html)) |
| Serialization | kotlinx.serialization JSON, a multiplatform YAML parser | YAML library is chosen in a spike |
| Async and IO | kotlinx.coroutines, kotlinx-io, kotlinx-datetime |  |
| Crypto | Platform keystores for keys. A multiplatform crypto library for AEAD and Argon2id | Library is chosen in a spike |
| Android | minSdk 30, compile and target SDK at the level Compose requires | API level 30 is the first that lets a Keystore key require strong biometrics or the device credential per use. Owner decision, see `docs/decisions/0001` |
| Build | Gradle with version catalog and convention plugins, JDK 21 |  |
| Quality | detekt, ktlint, Kover, Konsist, binary compatibility validator |  |
| CI | GitHub Actions with kind for cluster tests, Renovate for updates |  |

Kotlin compiler plugins have no stable API, so Metro releases follow Kotlin releases. A Kotlin upgrade always waits for the matching Metro release.

## Backlog

The backlog has ten milestones, and each task is sized for one working session with an acceptance test that proves it. The first usable build is the read-only browser at the end of M3. The milestones group the tasks by subject. The order in which they ship, version by version, is in `docs/ROADMAP.md`; the maintainer's task list holds the status of every task.

### Milestones

1. **M0 Foundations.** Both repositories build, test and lint in CI. Spikes are decided.
2. **M1 Client library core.** Read, watch and write any resource on a real cluster.
3. **M2 Vault and authentication.** Clusters can be added securely with token, certificate and OIDC.
4. **M3 Shell and generic resources.** Read-only browser for every kind with events and YAML.
5. **M4 Write actions and guard rails.** Edit, apply and standard actions, RBAC states, production protection.
6. **M5 Streaming.** Logs, exec terminal, port-forward.
7. **M6 Descriptors.** Engine, five built-in packs, user import.
8. **M7 Multi cluster and observability.** Home, cross-cluster search, metrics, Prometheus, Helm.
9. **M8 Cloud logins and background.** EKS, GKE, AKS, alerts, widget, backup, snapshots. Only the backup (M8-4) is part of 1.0, in version 0.7. The cloud logins, the alerts, the widget and the snapshots (M8-1, M8-2, M8-3, M8-5) come after 1.0 by the owner's decision.
10. **M9 Release.** Accessibility, performance, reproducible build, documentation. This is version 1.0, with the gate of `docs/ROADMAP.md`. Google Play, the store of M9-3, is not part of 1.0 (decided on 7 December 2026), and neither is F-Droid (M9-7), which follows once the repositories are public; GitHub Releases are.

### Tasks

| ID | Task | Acceptance test |
| --- | --- | --- |
| M0-1 | Create library and app repositories with convention plugins and version catalog | `./gradlew build` passes for Android and JVM targets in CI |
| M0-2 | Add detekt, ktlint, Kover, Konsist with layer rules | A deliberate layer violation fails CI |
| M0-3 | Metro `AppGraph` and `ClusterGraph` skeleton with one fake binding | Graph test creates and disposes a cluster graph |
| M0-4 | SQLDelight setup with first schema and migration check | Migration verification runs in CI |
| M0-5 | Spike: YAML library and crypto library | Decision record with benchmark and target coverage |
| M0-6 | Spike: terminal emulator core in common Kotlin | vttest subset passes on a prototype |
| M0-7 | Spike: port-forward over WebSocket | Prototype forwards HTTP to a pod on the oldest and newest supported kind version |
| M1-1 | `KubeObject`, group version types, status and error model | Round trip of fixtures without field loss |
| M1-2 | REST verbs with paging and all patch types | Conformance suite green on kind |
| M1-3 | Aggregated discovery with legacy fallback and ETag cache | Short names and verbs resolved for built-in kinds and a CRD |
| M1-4 | Table format lists | CRD printer columns match `kubectl get` output |
| M1-5 | Watch with bookmarks and `410` recovery, informer store | Store stays consistent through forced disconnects |
| M1-6 | Server-side apply and dry run | Conflict and field manager cases covered |
| M1-7 | Access reviews | Results match `kubectl auth can-i` for three test roles |
| M1-8 | Kubeconfig parser with exec plugin mapping | Golden files for k3s, Talos, kubeadm, EKS, GKE, AKS, kubelogin |
| M2-1 | Vault on Android with user-bound key | Instrumented test: no decrypt without authentication |
| M2-2 | App lock and re-authentication gate | UI test: content hidden after background timeout |
| M2-3 | Token and client certificate sources with per-cluster TLS | Connects to kind with each credential type |
| M2-4 | OIDC login with PKCE, app link and loopback redirect | Login against mock identity provider |
| M2-5 | OIDC refresh: single flight, rotation, failure handling | Parallel refresh test burns no token, `invalid_grant` ends session once |
| M2-6 | Add-cluster and kubeconfig import flows with QR | Import of a five-context config creates five clusters |
| M3-1 | Design system and status vocabulary | Screenshot tests in light and dark at compact, medium and expanded width |
| M3-2 | Adaptive navigation shell with cluster, namespace and kind switching: dock on phones and small tablets, rail and breadcrumb on large windows | UI test: each switch within two interactions at compact, medium and expanded width |
| M3-3 | Command palette with kinds, aliases, objects, recents | `po`, `deploy` and a CRD short name resolve |
| M3-3a | Palette completion by the word at the caret: namespaces after a kind, clusters after `@`, the parts that follow; a long press completes, a tap acts | `dep`, complete, `kub`, tap kube-system opens deployments in kube-system; without list permission typed names still run |
| M3-4 | Generic resource list on Table data with live updates, sort, filter, two-target rows and action sheet | List reflects a change on the cluster within one second |
| M3-5 | Generic detail from OpenAPI with conditions, relations, events | Detail renders for a Deployment and an unknown CRD, and sits beside the list on a tablet |
| M3-6 | Event stream per cluster and namespace | Grouping and warning filter verified |
| M3-7 | YAML viewer with highlighting and folding | 5,000 line object scrolls without dropped frames on a mid-range device |
| M4-1 | YAML edit, dry run, diff, apply, conflict view | Conflict on concurrent change shown and resolvable |
| M4-2 | Standard actions | Each action verified on kind |
| M4-3 | RBAC states: counter row, disabled actions, My Access | Three test roles render as specified |
| M4-4 | Production profile with read-only default, write window and risk tiers | No write reaches a production cluster outside the write window |
| M5-1 | Log viewer for container, pod and workload | Merged follow of three pods keeps order per pod |
| M5-2 | Exec session in the library | Resize and exit code verified |
| M5-3 | Terminal UI with key row | Interactive shell and `vi` usable in UI test |
| M5-4 | Port-forward in library and foreground service | Forward survives app background, stops from notification |
| M6-1 | Descriptor schema, parser, path and condition evaluator | Invalid descriptors rejected with line and reason |
| M6-2 | Descriptor-driven columns, health, relations, actions | Generic fallback on broken descriptor |
| M6-3 | Packs: Flux, Argo CD, CloudNativePG, cert-manager, Cilium | Contract tests green against real operators |
| M6-4 | User descriptor import with trust prompt | Imported action shows its API call before first run |
| M7-1 | Cross-cluster home with health and warnings | Unreachable cluster does not block the others |
| M7-2 | Cross-cluster search | Object found across three clusters |
| M7-3 | metrics-server top with sparklines | Values match `kubectl top` |
| M7-4 | Prometheus data source, detection, built-in charts | Charts render against kube-prometheus-stack |
| M7-5 | Helm releases, values, history, revision diff | Decoding verified for Helm 3 and Helm 4 releases |
| M8-1 | EKS, GKE and AKS logins with cluster discovery | Manual verification checklist per provider plus unit tests for token generation |
| M8-2 | Opt-in alerts with background credential | No background network call while the feature is off |
| M8-3 | Health widget | Widget shows counts and data age only |
| M8-4 | Encrypted export and import | Wrong passphrase fails closed, round trip restores all settings |
| M8-5 | Opt-in snapshots | Secret contents never written, verified by database inspection test |
| M9-1 | Accessibility, large font and tablet pass | TalkBack walk-through of the core flows on a phone and on a tablet, plus split screen and rotation checks |
| M9-2 | Startup and list performance budget | Cold start under 1.5 seconds on a mid-range device, 5,000 row list at 60 fps |
| M9-3 | Reproducible build, Play listing | Two independent builds give identical APKs |
| M9-4 | User and contributor documentation | Descriptor authoring guide with tested examples |

## Open questions

Seven points are still open. Each has a recommended answer that the scaffold follows unless changed. The names, the default OIDC redirect style, the minimum Android version and pinned objects on Home are decided, and so are the questions of the standard actions and the exec terminal, which the owner answered on 8 December 2026.

| Question | Recommended answer |
| --- | --- |
| Names of app and library, base package, application ID | Decided: the app is pock8s with application ID io.github.johnnycube.pock8s, the library is kube-kmp in the Maven group io.github.johnnycube. Both live under github.com/johnnycube. Store listings use the form pock8s for Kubernetes |
| OIDC implementation: own code or an existing multiplatform OIDC library | Own token logic in `kube-auth`, platform code only for launching the browser. Refresh correctness is the core requirement, and the existing libraries are young and cover Android and iOS only |
| Default OIDC redirect style | Decided on 7 December 2026: loopback by default. An app link is opt-in per cluster at `https://pock8s.johanneskueber.com/oidc/callback` |
| Descriptor conditions: small vocabulary or CEL | Field paths plus the small condition vocabulary now. CEL only if real descriptors need it |
| Descriptors loaded from a ConfigMap in the cluster | Backlog, and only with an explicit trust prompt per cluster |
| Keyboard on opening a picker | Palette opens with keyboard. Chip pickers open without, with a setting for users with hundreds of namespaces |
| Friction tiers on production | As specified: hold to confirm for reversible actions, typed object name only for wide or unrecoverable deletes |
| Credential for background alerts | A dedicated read-only service account token per cluster that the user adds on purpose. The main credential is never usable in the background |
| Re-apply of an old Helm revision manifest for users without GitOps | Not in version 1. It is not identical to a helm rollback and would mislead |
| Pinned objects on Home: how an object is pinned, how many, and how often its status is read | Decided by the owner, 7 December 2026: a star in the object's detail, at most 20, stored with the navigation favourites (a user's own choice, like a favourite namespace). Home reads each pinned object with one GET when its cluster is asked, never by a watch. A later step after M7-1 |
| Tiers the spec left open for the standard actions (M4-2) | Decided by the owner, 8 December 2026: undo a rollout and run a CronJob now are T2: an undo replaces the running pod template and a manual job can have effects nobody can undo. Label and annotation edits are tiered as any patch, so T3 on a custom kind, because a controller may act on a label or annotation (an annotation is how Flux is told to reconcile) |
| A T3 action whose dry run the server refuses (M4-2) | Decided by the owner, 8 December 2026: the typed confirmation does not open. A webhook that does not declare itself free of side effects refuses every dry run, so such a cluster cannot run T3 actions from the app. A dry run that got no answer (a timeout, a lost connection) is not a refusal and can be asked again |
| Which pod deletes are small (M4-2 review M1) | Only a pod a ReplicaSet, StatefulSet or DaemonSet controls is T2. A Job's pod and a Node's mirror pod are T3 with every other controller: a Job may not run the pod again (its backoff limit, `restartPolicy: Never` with a completed index), and a mirror pod is recreated by the kubelet only from a file on the node. Accepted by the owner with the tiers of the standard actions, 8 December 2026 |
| Deletes from descriptors (M4-2 review M2) | Always T3: the facts that make a delete small are read by `PrepareAction` only. Accepted by the owner, 8 December 2026 |
| Scale to 0 on production (M4-2 review L3) | Decided by the owner, 8 December 2026: T3, the name typed: the service is down until someone scales it back |
| The palette's write verbs (M4-2) | `scale`, `restart` and `delete` in the palette still answer "not available": the standard actions start from the sheet and the detail only, which read the object first. Running them from the palette would go through the same flow and gate. Decided by the owner, 8 December 2026: no write verbs in the palette yet |
| Flux reconcile, suspend and resume below T3 (M4-2) | Decided by the owner, 8 December 2026: only through a row of the reviewed table in `domain`, added with the Flux pack's contract tests (M6-2). Until then T3 |
| A context name the import does not recognise | Decided by the owner, 8 December 2026: it counts as Production; a homelab context that skips TLS verification is set to Lab or Development before its insecure opt-in |
| Exec on production (M5-3) | Decided by the owner, 8 December 2026: a shell is T3 on production or behind a window, confirmed by typing the container's name, not the pod's; the cluster setting that exec and port-forward are no writes does not apply to production. On 9 December 2026: on production a shell and a forward always need an open write window to start, also on a cluster set to write without one. See "Exec" under "Production guard rails" |
| Shells across the background (M5-3) | Decided by the owner, 8 December 2026: the background and the lock close every shell, lab included. Keeping a lab shell across a short trip to another app is investigated in backlog M5-5 |
| Paste preview (M5-3) | Decided by the owner, 8 December 2026: the preview stays and says "First 6 of N lines" when it is cut |
| Wording of the detail's note on writes (M5-3) | Decided by the owner, 8 December 2026: "changes no objects" instead of "is read-only" while a shell could change a container. The standard actions (M4-2) have replaced that note since |
| Scan bypasses of the write path (M4-4 and M4-2 reviews) | Decided by the owner, 8 December 2026: the structural write wrapper M4-5 is the answer, due before the security review of the 1.0 gate and next in line after the current steps |
| Port-forward lifetime (M5-4) | Decided by the owner, 9 December 2026. On production a forward needs an open write window to start, whatever the cluster's write setting. The window guards the start only: once a forward listens it outlives its window and ends on the lock or the lock's deadline in the background, its Stop, its 30 minutes or the removal of its cluster. The limits stay as built: 30 minutes, at most five at once, every lock ends lab forwards too, presets wait in the backlog, and the palette word `pf` only opens the list. Earlier: on production a forward always needs the typed port; shells keep ending in the background (backlog M5-5). Asked for during M5-4 and not built: `stillAllowed()` before each later connection of a forward, as the exec adapter asks it before its upgrade. The adapter asks it once, right before it listens: the ticket lives 15 seconds and a forward outlives it and the trip to the background by design, so asking it per connection would end every forward after 15 seconds; the lock ends it instead (`PortForwards`) |
| Minimum Android version | Decided: Android 11, API level 30. Per-use authentication with strong biometrics or device credential needs it, see `docs/decisions/0001` |

## Sources

- Kotlin: [release table](https://kotlinlang.org/docs/releases.html)
- Compose Multiplatform: [compatibility and versioning](https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html), [1.8.0, iOS stable](https://blog.jetbrains.com/kotlin/2025/05/compose-multiplatform-1-8-0-released-compose-multiplatform-for-ios-is-stable-and-production-ready/), [1.9.0, web Beta](https://blog.jetbrains.com/kotlin/2025/09/compose-multiplatform-1-9-0-compose-for-web-beta/), [1.12.0](https://blog.jetbrains.com/kotlin/2026/08/compose-multiplatform-1-12-0/)
- Metro: [documentation](https://zacsweers.github.io/metro/), [compatibility table](https://zacsweers.github.io/metro/latest/compatibility/)
- SQLDelight: [releases](https://www.github.com/cashapp/sqldelight/releases)
- Ktor: [releases](https://ktor.io/docs/releases.html)
- Kubernetes streaming: [SPDY to WebSocket transition in 1.31](https://kubernetes.io/blog/2024/08/20/websockets-transition), [KEP-4006](https://www.kubernetes.dev/resources/keps/4006/), [streaming protocol versions](https://kubernetes.io/blog/2024/05/01/cri-streaming-explained/)
- Kubernetes API: [dry run, field validation, Table format](https://kubernetes.io/docs/reference/using-api/api-concepts/), [authorization and self review APIs](https://kubernetes.io/docs/reference/access-authn-authz/authorization/)
- k9s: [commands](https://k9scli.io/topics/commands/), [aliases](https://k9scli.io/topics/aliases/), [configuration](https://k9scli.io/topics/config/)
- Existing tools: [kubenav on the App Store](https://apps.apple.com/us/app/kubenav/id1494512160), [Lens namespace selector thread](https://forums.k8slens.dev/t/namespace-dropdown-selector-sucks/3737), [Foredeck](https://apps.apple.com/app/id6807166709)
- Platform guidance: [Material 3 Expressive toolbars](https://9to5google.com/2025/05/18/material-3-expressive-toolbars/), [Android 17 resizability](https://android-developers.googleblog.com/2026/02/prepare-your-app-for-resizability-and.html?hl=en)
- Safety patterns: [NN/g on confirmation dialogs](https://www.nngroup.com/articles/confirmation-dialog/), [Smashing Magazine on dangerous actions](https://www.smashingmagazine.com/2024/09/how-manage-dangerous-actions-user-interfaces)

The UX research files list about 90 further sources. Cloud login details, descriptor action patches and the Helm storage format are design intent from prior knowledge and are verified by the contract tests named in the backlog.
