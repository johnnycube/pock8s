---
title: Browse resources
description: List, filter and sort every Kubernetes kind and CRD in pock8s, open an object's detail, YAML and events, and see what your RBAC allows.
weight: 6
---

pock8s lists every kind the cluster serves: built-in kinds and every CRD, also ones pock8s has never seen. It needs
no code per kind.

## Lists

A list comes from the server's Table API, so its columns are the ones `kubectl get` shows, CRD printer columns
included. Lists update live while you look at them. A few kinds can be listed but not watched, such as the metrics
of pods and nodes: their list says **This kind cannot be watched; pock8s refreshes it every 30 s** and has a
**Refresh**, see [Troubleshooting](../troubleshooting/#this-kind-cannot-be-watched-and-other-405-answers).

- **Phones** show two-line rows: a status glyph, the name, the main value such as the ready count, and below the
  status reason, restarts and age.
- **Tablets** show the full table. Tap a column header to sort by it.

Every row has a status glyph with a word next to it. The six states are Ready, Progressing, Warning, Failed,
Suspended and Unknown; each has its own shape, so the status never depends on colour alone.

### Descriptor columns

Some kinds come with a descriptor, a small file that describes the kind. pock8s ships them for Flux, Argo CD, cert-manager, CloudNativePG and Cilium. A descriptor never
takes the server's columns away; it adds its own after them:

- **The descriptor's name** stands under the filter field, with where it comes from.
- **Its columns** follow the server's, each header marked with the descriptor icon. A descriptor column that replaces
  a server column of the same name (Flux's **Ready**) puts the server's one among the wide columns, in italics, so a
  table shows both on a wide screen and a phone shows the descriptor's. Numbers sort as numbers and ages as ages. On a
  phone, a descriptor's status column on the first line of a row carries its name, as in **Ready: True**.
- **Rows it could not read**, for example because an object is too large to read, keep their place with empty
  descriptor columns and the server's status; a line at the end of the list counts them.
- **Its health.** A cert-manager certificate is **Warning** once it is past the renewal time cert-manager set for it,
  as cert-manager renews it then, and **Failed** once it has expired. A certificate without a renewal time is
  **Warning** within 15 days of its end. pock8s compares these times with your device's clock when it reads the row; a
  list that stays open does not read an unchanged certificate again as time passes. A certificate that is being
  issued is **Progressing**, also when its issuer is broken and the issuance never ends: open it and read **Ready
  reason** and **Ready message** under **Issuance**, which say why. A CloudNativePG cluster follows its operator's
  phase: **Progressing** during a switchover, a restart or an upgrade, **Failed** when the operator waits for you (an
  unknown plugin, an invalid definition), **Warning** while it fails over, after a failed backup or while WAL archiving
  fails, and **Suspended** while it hibernates. An Argo CD application follows Argo CD's health and sync status:
  **Failed** when degraded, when Argo CD cannot compare it with git (a path that does not exist, a destination its
  project does not allow; Argo CD itself may still say Healthy then, so read **First condition** in the detail), or
  when its last sync failed and it is still not in sync; **Progressing** while it rolls out or a sync runs or waits to
  retry; **Warning** when out of sync, when its resources are missing or its health is unknown; **Suspended** when a
  workload of it is paused, even if it is out of sync, but **Failed** when it is paused and its comparison or its sync
  failed as above (Argo CD itself still says Suspended then). A Cilium endpoint follows the state its agent writes:
  **Healthy** when ready, **Progressing** while it is created or waits for its identity, **Failed** when not ready (its
  last regeneration failed), and **Warning** while Envoy rejects its policy (read **Last problem** in the detail). A
  Cilium network policy is **Healthy** or **Failed** as Cilium's operator checked it (its **Message** says what is
  wrong) and shows no health before the check. A Cilium node is **Failed** when the operator could not give it pod
  addresses, a load balancer IP pool **Failed** when its addresses overlap another pool's, **Warning** when none are
  left and **Suspended** when it is disabled. A pool's address counts show every digit and sort by value, also an IPv6
  pool's, which can be larger than 64 bits hold.
- **A broken descriptor**, or one written for other versions than the cluster serves, is not used. A row above the
  list says so and names the problem, and the list under it is the server's own.

When the list is sorted by a column that is no longer there, for example after a descriptor was replaced, it is sorted
by name and a note at the bottom of the screen says so. Your saved sort is kept, so it comes back with the column. If
the descriptors could not be loaded at all, a note there says so too, and lists show the server's columns only.

### Sort

On a phone the **Sort** control above the list sorts by name, age or status, and by a descriptor's main columns. Sort, the text filter and the **Failing**
and **Warnings** chips are kept per kind and cluster, also after a restart.

### Filter

Type into the filter field above the list. The keyboard is asked not to learn from what you
type, to show no suggestions and to show keys only, as for a visible password (see [the editor](../edit/#the-editor)):

| Filter | Shows |
| --- | --- |
| `text` | rows whose name or any cell matches `text`; case does not matter, and the text may be a regular expression |
| `!text` | rows that do **not** match `text` |
| `-l app=api` | objects with the label selector `app=api`, then press Enter |
| `-l app=api crash` | both: the label selector goes to the cluster, `crash` filters what it returns |

After `-l` you can type any selector that `kubectl -l` takes:

| Selector | Matches objects |
| --- | --- |
| `app=api`, `app==api` | whose label `app` is `api` |
| `app!=api` | whose label `app` is not `api`, or that have no label `app` |
| `env in (prod,staging)` | whose label `env` is `prod` or `staging` |
| `env notin (dev,test)` | whose label `env` is neither, or that have no label `env` |
| `canary` | that have the label `canary`, whatever its value |
| `!canary` | that do not have the label `canary` |
| `app=api,tier=web` | that match every requirement |

Spaces inside a selector are fine: `-l env in (prod, staging) crash` filters by the selector and by `crash`. If the
selector is not valid, the field turns red and says why under it, for example that a value must start with a letter
or a digit. Nothing is sent to the cluster until you fix it.

The label selector shows as a chip of its own under the field, on as many lines as it needs. Tap it to remove it.
Back also removes it first: the first Back shows the same list without it, the next goes where Back went before.
With a detail open beside the list, Back closes the detail first and removes the selector after that. A list has one
label selector; a new one replaces the old. It belongs to this list, not to the kind: it stays while
you go deeper and come back, and survives a rotation or the app being closed in the background, but a list of the
same kind opened later starts without it.

Two chips under the field narrow the list further:

- **Failing** shows the failed rows. The chip shows their count.
- **Warnings** shows rows with a warning or a failure.

Every active filter shows as a chip that you can remove. When filters hide rows, the list says how many.

You can also filter from the [palette](../navigate/#command-palette): `po /crash`, `po -l app=api`.

### States

A list always says what it is doing. "Syncing", "empty", "nothing matches the filters", "forbidden" and
"unreachable" each look different. When the cluster cannot be reached, the list keeps the last known rows and says
for how long the cluster has been unreachable. While a list loads, it shows placeholder rows in the shape of the real
ones.

An empty list says why, with an icon, a short title and one sentence. **No pods in shop** means none exists there
yet; the list updates by itself when one is created. **No pods match the filters** says how many rows the filters
hide, with **Clear filters**. A list you may not read says so with the missing permission instead, never as an empty
list. On a tablet the space beside the list says **No object open** until you tap a row's info icon, and **No object
to open** beside a list with no row or one that could not be read.

{{< screenshot src="feature-resources/list-filtered-empty/compact-dark.png" alt="The pod list filtered to nothing: a search icon, No pods match the filters, The filters hide 8 rows. Clear them to see the whole list, and a Clear filters button" caption="A list filtered to nothing" >}}

### Rows

A row has two targets:

- **Tap the body** to go one level down, as Enter does in k9s.
- **Tap the info icon** at the end of the row to open the detail. On a tablet the detail opens next to the list.

Where a tap on the body leads:

| Kind | Leads to |
| --- | --- |
| Deployment, StatefulSet, DaemonSet, ReplicaSet, Job, Service, ReplicationController | its pods |
| CronJob | its jobs |
| Pod | its containers |
| Node | the pods on the node |
| Namespace | sets the namespace |
| A CRD with a scale subresource and a selector | its pods |
| Every other kind | the detail; such rows have no info icon |

**Long-press a row** (or right-click it) for its actions: YAML, Events, Logs, Copy name and Copy kubectl command.
Copy kubectl command is disabled, with the reason under it, for an object whose name or namespace is not safe to
paste into a shell.
Below them are the [standard actions](../actions/) for the object's kind, such as Scale, Restart, Edit labels and
Delete. A pod also offers a [shell in a container](../terminal/), and a pod or a service a
[port-forward](../port-forward/).

## Access and permissions

pock8s never hides anything silently because of RBAC. What you may not do stays visible and says which permission
is missing. These checks are only a convenience; the API server decides.

- **Kinds.** The kind picker shows the kinds you may list in the namespace. Its last row counts the others, for
  example "12 kinds restricted by RBAC". Tap it to see them, dimmed and with a lock. The palette finds them too and
  labels them "restricted". You can still open a restricted kind: its list asks the cluster, which either shows it
  or names the missing permission. With all namespaces selected, pock8s does not know the answer in advance and
  shows every kind.
- **Actions.** An action you may not run stays in the list, disabled. Under it you read the missing permission, for
  example "needs get on pods/log in namespace shop". This is so in a row's actions, in the detail and for the
  palette verb `logs`. A permission that is granted for named objects only counts for those objects.
- **Forbidden at runtime.** When the cluster answers "forbidden", the screen says so with verb, resource and
  namespace, and pock8s asks for your permissions again instead of trusting what it knew.
- **After an admin granted a permission** you do not need to restart: pock8s believes a denial for one minute, then
  asks again. A lock in the kind picker goes away by itself, and opening the kind asks at once.

### Asking for a permission

The line under a disabled action, or on a forbidden screen, is what to ask your cluster admin for: the verb, the
resource and the namespace, for example "get on pods/log in namespace shop".

**Copy check for admin** next to it (**Copy check** where it stands beside an action) copies a line for the admin,
not for you:

```
kubectl auth can-i get pods/api-7d9f8-x2k4q --subresource=log -n shop --as=system:serviceaccount:shop:scaler
```

It asks the cluster whether *you* may do it: `--as` names the user the cluster knows you as, and `--as-group` each
of your groups where they matter. The admin can run it before and after granting the permission and sees "no" turn
into "yes". Running it needs the right to impersonate other users, which most users do not have; from your own
shell it usually fails with "cannot impersonate".

For the admin who gets such a line: it only asks and changes nothing, and it starts with `kubectl auth can-i`. It
names no cluster, so check your current context before you run it. You need the right to impersonate that user and
those groups. What the app shows can be up to a minute old: after you granted the permission, the line says "yes"
at once, and the app follows within a minute.

There is no such button when the cluster does not say who you are, or when a name in the command
(yours, a group, the object or the namespace) holds characters other than letters, digits and `. _ - : @`. Such a
name is not safe to paste into a shell as it is, and pock8s does not guess the quoting. This is so for the user
names an API server makes from OIDC without a username claim (the issuer's URL, `#` and the subject), for the ARNs that
name users on EKS (`arn:aws:iam::123456789012:role/dev`) and for Keycloak groups, which start with `/`. There is
none either when the line would be longer than about a thousand characters, as for a user in dozens of groups:
pock8s shows a command whole or not at all. The permission is still shown.

### My access

**My access** shows what you may do in one namespace of a cluster, in the order of `kubectl auth can-i --list`: the
user and groups the cluster knows you as, then resources, non-resource URLs, resource names and verbs. Open it with
the **My access** row in the namespace picker or the kind picker, or type `access` in the palette. With all
namespaces selected it shows the namespace of your kubeconfig context, or `default`, as kubectl does without `-n`.

- **Refresh** asks the cluster again.
- **Copy check for admin** copies `kubectl auth can-i --list` for the namespace with `--as` for your user, for your cluster
  admin to see the same list (see "Asking for a permission" above). It is missing when the cluster does not say who
  you are.
- A rule that holds for named objects only shows those names.
- Some clusters cannot list every rule, for example with a webhook authorizer. The screen then says that the list is
  incomplete. A permission that is missing from such a list is unknown, not denied: pock8s disables nothing because
  of it, and the cluster decides when you use it.

{{< screenshot src="feature-access/access-narrow-role/compact-dark.png" alt="My access for a service account in namespace shop: the user and groups, then rules such as pods with get, list and watch, and deployments.apps/scale with get and patch" caption="My access for a role with few permissions" >}}

## Detail

The detail of an object has these tabs:

- **Overview:** health, metadata, the owners it belongs to, labels,
  annotations, conditions, finalizers, and spec and status as a foldable tree. Actions to go to the pods, containers
  or jobs, to open logs and to copy the name are at the top, followed by the [standard actions](../actions/).
- **Containers** (pods): every container, init and ephemeral ones included, with readiness and restarts. Each
  container opens its own logs.
- **Events:** the events of the object, warnings marked, with count and last seen. The server keeps events for
  about an hour.
- **YAML:** see below.

Long texts from the cluster, such as a condition message, an event or an annotation, show their first lines. When a
text is cut off, **Show all** below it opens the whole text in place, and **Show less** folds it again. A name too
long for its place is never cut without a mark: on one line "…" stands in its middle, so its end stays in view; on
more lines, as in the header with large text, "…" ends the last line.

Secret values read "hidden" with their length. On a Secret's overview, **Show** beside a value shows it after you
verify again with your fingerprint or device credential, see [Show a Secret's value](../secret-values/).

If the object is deleted while you look at it, the detail says so and keeps the last known state.

### Descriptor sections and relations

On a kind with a descriptor, such as Flux's Kustomization and HelmRelease, the overview starts, below its actions, with
what the descriptor adds:

- **A frame with the descriptor's name**, with where it comes from. Everything the descriptor adds stands inside this
  frame, each heading with the descriptor's mark, so it is never taken for pock8s's own sections; a descriptor section
  called like one of them, such as Status, or only looking like one, says **(descriptor)** after its name. For a
  descriptor you imported, the frame says **Yours:** with the file and which built-in it replaces; see
  [Your own descriptors](../descriptors/#where-your-descriptors-show). A broken descriptor, or one written for
  other versions than the cluster serves, is not used: a banner names the problem and says that the generic view is
  shown, and the overview under it is the usual one.
- **Its sections**, such as Flux's **Reconcile** with the path, the interval and the applied revision, or a
  certificate's dates and why its last issuance failed.
- **Its relations**, such as a Kustomization's source and the objects of its inventory, a HelmRelease's chart source,
  or a certificate's issuer and Secret, and a certificate request's certificate. A CloudNativePG cluster links to its
  primary pod, its three services and its app and superuser Secrets, by the names the operator gives them; the
  superuser Secret exists only when the cluster allows superuser access, so it may read **Not found**. A backup links to
  its cluster and to the scheduled backup that made it, through the `cnpg.io/scheduled-backup` label the operator puts on
  every backup a schedule makes, whoever owns the backup. A pooler links to its cluster, and to its deployment and
  service by the pooler's name only: a pooler named like one of its cluster's services (`<cluster>-rw`, `-ro` or `-r`)
  gets no service of its own, so its **Service** reads **Found** and opens the cluster's service, which does not go
  through PgBouncer. Such a pooler shows **Failed** only if the operator had already marked it inactive for another
  reason; otherwise it shows no health at all. The service's overview says whose it is: a pooler's own service belongs
  to the pooler, not to the cluster. An Argo CD application links to its project, its destination namespace, the
  application set that generated it and the resources Argo CD lists for it; an application set links to its
  applications and its project. The namespace and the resources are looked up in the cluster you are on: for an
  application that deploys to another cluster they read **Not found**, or find an unrelated object of the same name.
  A Cilium endpoint links to its pod, its identity and its service account, a Cilium node to its node, and an identity
  to its namespace. The identity link only finds something where Cilium keeps identities as CiliumIdentity objects
  (identity allocation mode `crd`, the default): with the `kvstore` mode, for an identity of another cluster in a
  cluster mesh and for Cilium's reserved identities (numbers below 256, such as `init` while an endpoint starts) it
  reads **Not found**, which is how the install works, not a fault. An endpoint's **Node IP** column is the address of
  its node, not the node's name. A Cilium network policy, namespaced or clusterwide, shows the first label value of
  the endpoints it selects and the first entry of each of its rule lists as text (the first peer, CIDR, port, HTTP or
  DNS rule, the first deny rule and whether default deny is on); a policy written as several rules shows only whether
  it is valid, and the rules are in its YAML. pock8s never shows a policy's header matches or TLS settings there,
  which may name secrets.
  A certificate does not link to its requests yet, nor a scheduled backup to its backups: open **Certificate requests** or **Backups** and filter by the name. Each target says, in words, what
  pock8s found: **Found** (tap it to open its detail), **Not found**, **Forbidden** with the permission you lack and
  **Copy check** for the `kubectl auth can-i` command, **Could not be looked up** with the reason, or **Not looked up**
  and why: the detail already read as much as it may, the target is not among the first 500 names of its namespace, or
  the cluster's answer was too large. A target of a kind the descriptor does not name is never looked up and
  says **Not allowed by the descriptor**.

To look a target up, pock8s lists only the names of the objects of that kind in that namespace, never an object or its
annotations, so nothing of a Secret but its name is read for a relation. A detail shows at most 16 relations and 50
targets and makes at most 8 such lists, at most every few seconds, and a detail you open again within half a minute
uses the answers it already has; a relation with more targets says how many it shows, as in **9 of 212 shown**. On a wide
screen the targets stand in two columns.

{{< screenshot src="feature-detail/detail-descriptor/expanded-dark.png" alt="Detail of a custom object with a descriptor: the descriptor's name, a Storage section, and relations whose targets read Found, Not found, Forbidden with Copy check, Not allowed by the descriptor and Not looked up, in two columns" caption="A descriptor's sections and relations on a wide screen" >}}

{{< screenshot src="feature-detail/detail-deployment/compact-dark.png" alt="Deployment detail: Overview tab with Pods, Logs and Copy name, the actions from Scale to Delete, metadata, conditions and labels" caption="The overview of a deployment" >}}

### Field descriptions

Every field in the overview leads to its description. The text comes from the schema that the cluster
itself publishes (OpenAPI v3), so it is there for built-in kinds and for every CRD. It is the field's description
that `kubectl explain` prints and, for a field of a named type, the type's description after it.

- **Tap a value** in the spec or status tree, an empty map or list, or a row under Metadata, Annotations,
  Conditions or Finalizers.
- **Long-press a row that folds or a label** (or right-click it). A tap on a row that folds still folds it, and a
  tap on a label opens the list of the same kind in the same namespace, filtered by that label (`-l key=value`).
  Back on that list removes the filter and stays on the list; Back again returns to where you came from. With a
  detail open beside the list, Back closes the detail first. The
  filter's chip under the header removes the filter as well, also while a detail is open beside the list.
- With a hardware keyboard, `d` describes the focused row.
- Screen readers offer "Describe" with the field's name as an action of the row.

The description opens in a sheet: from the bottom on a phone, as a dialog where the detail is wide. It shows

- the field's path as kubectl writes it, for example `spec.template.spec.containers[].image`,
- its type, and what the schema states about it: format, allowed values, default, whether it is required, how a
  list or a map is merged, and whether it can change once it is set,
- the description. An entry of a map (a label, say) or an item of a list often has none of its own; the sheet then
  shows the description of the map or list, under "About the map labels" or "About the list containers",
- for a field of a named type, the type's description under "About" and the type's name, for example
  "About PodTemplateSpec".

Descriptions are wrapped to the screen: the line breaks of the original are joined within a paragraph, and
paragraphs, list items and indented examples stay as they are written. A default that only repeats the empty value
of a required field is left out.

**Parent** leads to the field above, up to the kind itself, so a row that folds is also described from any field
below it. A long description shows its first lines; **Show all** opens the rest. Back, Esc or the close button
closes the sheet and leaves you in the detail where you were. With a keyboard, the focus moves into the sheet when
it opens, stays in it while it is open, and returns to the row you described when it closes.

A description is the cluster's text, and for a CRD the text of whoever wrote the CRD. pock8s shows it as plain
text below everything it says itself: nothing in it becomes a link or formatting, and unusual characters are shown
as codes.

The sheet never shows a field's value. A hidden Secret value stays hidden, and its description is there like any
other.

pock8s downloads the schemas of an API group and version when you first ask for a description of one of its kinds,
and keeps them on the device (see [Privacy](/privacy/)); they are downloaded again only when the cluster's schema
changed. Opening a detail downloads no schema. A CRD is described in the version the detail shows.

When there is no description, the sheet says why:

| The sheet says | Why |
| --- | --- |
| Not in the schema | The object has the field and the schema does not name it, as in a CRD that keeps unknown fields. The sheet offers the nearest field that the schema does describe. |
| No schema for this kind | The cluster publishes schemas, and none for this kind. An aggregated API does not have to publish one. |
| No descriptions on this cluster | The cluster does not serve OpenAPI v3. |
| No permission to read the schemas | The server denied it. The sheet names the URL to ask your admin for: `get` on the non-resource URL `/openapi/v3` or one below it. |
| Could not read the schema | The request failed, for example without a connection. **Retry** asks again. A schema that is already on the device is used without a connection. A schema document larger than 8 MB is not read; the sheet names its size. |

The rest of the detail is the same in each of these cases.

{{< screenshot src="feature-detail/detail-field-long/compact-dark.png" alt="Field description of spec.topologySpreadConstraints[].whenUnsatisfiable of a pod: type string, the allowed values DoNotSchedule and ScheduleAnyway, required, and the description with Show all" caption="A field's description from the cluster's schema" >}}

## YAML viewer

The YAML tab shows the object with syntax highlighting, line numbers and folding. You can search with next and
previous match, collapse or expand everything, and copy the YAML. The YAML is copied as sensitive and taken off the
clipboard after 60 seconds, see [The clipboard](../app-lock/#the-clipboard).

**Edit YAML** stands at the top of the tab and opens the [YAML editor](../edit/), as on the overview. It follows the
same rules there: without `update` on the object it is greyed, with the permission it needs beside it, or under it on
a narrow phone or with large text (the overview has **Copy check** for it), and a kind whose API offers no `update`
has none. Your search and the place you scrolled to stay as they are: when you come back from the editor, the view
shows the line you left it at, and only **Next**, **Previous** or a new search moves it to a match. The keyboard is
asked not to learn from the search and to show no suggestions, as in the editor.

`managedFields` are left out. Secret values and the `last-applied-configuration` annotation are masked as `'***'`. They stay
masked here also while values are shown on the overview.

## Events

- The **Events** tab of an object shows its events.
- **Events** in a row's long-press actions opens the same tab.
- To see all events of a namespace, open the kind `ev` (events) like any other kind, for example `ev` in the
  palette.
- A namespace without events says **No events**: the server keeps events for about an hour by default, and new ones
  appear as they happen. With **Warnings** on and no warning among the events, **No warnings** offers **Show all events**.
