# Architecture

How pock8s is put together, on one page. [spec.md](spec.md) has the whole design (its chapters "Architecture", "Security model" and
"Production guard rails"), [CONTRIBUTING.md](../CONTRIBUTING.md) the rules a change has to respect and the tests that hold them, and
[decisions/](decisions/) says why some things are so.

```mermaid
flowchart TD
    app["app-android: the shell, the lock, the graph"]
    features["feature-*: the screens"]
    kit["ui-kit: the design system, the confirmation sheet"]
    nav[navigation]
    domain["domain: model, ports, use cases, the rules of the writes"]
    descriptors["descriptors: what a kind shows and can do, as data"]
    terminal["terminal-core: the terminal emulator"]
    db[data-db]
    vault[data-vault]
    gateway[data-kube]
    channel["data-kube-writes: the write channel"]
    demo["data-demo: the demo cluster, in memory"]
    lib[kube-kmp]
    app --> features & descriptors & db & vault & gateway & demo
    features --> kit & nav & domain
    features -- "feature-terminal" --> terminal
    kit --> domain
    nav --> domain
    descriptors --> domain
    db --> domain
    vault --> domain
    demo --> domain
    gateway --> domain & channel & lib
    channel --> domain & lib
    lib -- "HTTPS, WebSocket" --> api[API servers of the clusters]
    db --> sqlcipher[(encrypted database)]
    vault --> keystore[(Android Keystore)]
```

Dependencies point inward. `checkModuleDependencies` fails the build for one that does not. `domain-testing` (the fakes) and
`ui-testing`, which only tests use, are left out of the picture.

## Modules

- **`domain`** is pure Kotlin: what a cluster and an object are, the ports, one class per use case, and who may write when.
- **`data-kube`** reads kubeconfigs, signs in, opens the sessions and turns every `KubeException` into a `KubeFailure`. Beside the write
  channel no other module knows kube-kmp.
- **`data-kube-writes`** is the only code that sends a write, opens a shell or forwards a port to a cluster. It alone may compile against
  the library's writes.
- **`data-demo`** is the demo cluster. Its session factory stands in front of the gateway's and answers for the demo's fixed id alone, from
  memory. It knows no client and no vault, and reaches no server ([decision 0010](decisions/0010-demo-cluster.md)).
- **`data-vault`** keeps the credentials, sealed by a key in the Android Keystore that a fingerprint, a face or the PIN unlocks.
  **`data-db`** keeps the rest in SQLCipher: the clusters without their credentials, and the logs of what was written and shown.
- **`data-helm`** and **`data-observability`** decode what the gateway read, Helm's releases, metrics-server's usage and
  Prometheus's query results, within the domain's limits. They know no client and send nothing.
- **`descriptors`** reads the packs that tell a screen what matters in a kind. A pack is data and runs no code. Every kind works
  without one.
- **`terminal-core`** takes the bytes of a shell apart and depends on nothing, so hostile output meets no code that knows a credential.
- **`ui-kit`** has everything the screens share, the text of untrusted origin and the only maker of a `Confirmation` among it.
- **`app-android`** wires it all at compile time with Metro (`AppGraph`, and a `ClusterGraph` for each open cluster) and has what only
  Android can do.
- `build-logic` has the checks of the build itself. `site` is the website, `branding` the logo; neither is part of the app.

## The way of a read

1. An unlock opens the vault and the database. A session to a cluster opens when a screen needs it, at most three at a time.
2. A view model calls a use case, the use case a port of `domain`, and the gateway asks the API server, which must have the certificate
   or the CA that the import confirmed.
3. A list arrives as the server's table and is then watched. The values of a Secret are masked in the gateway. One way shows a value,
   after a fresh authentication and for two minutes.
4. A kind the user may not read is shown as such, and text from a cluster as untrusted text.
5. A lock closes the sessions and lets go of the credentials. The screens load again after the next unlock.

## The way of a write

1. Behind a write window a cluster is read-only. A fresh authentication opens the window for ten minutes.
2. An edit or a manifest goes through the server's dry run first, and its diff is what the user confirms. The confirmation sheet makes
   the `Confirmation`, with more friction the more a write can destroy.
3. `WriteGate` hands it to `ActionGuard`, logs "started" and gets a ticket for exactly this request. A ticket is good for one use and
   15 seconds.
4. The write channel takes the ticket. Right before the request leaves, kube-kmp asks it whether the server and the request are still
   the confirmed ones and the ticket still holds. A write is sent once.
5. What came of it is logged. A write whose outcome cannot be known says so and is never sent again by itself.

## Boundaries

- The build holds the fence around the writes: what each module compiles against, snippets that must not compile, and scans of the
  source (CONTRIBUTING.md, "Writes").
- A credential is in the vault and in an open session only: in no database, log, message or saved state.
- The app connects to the clusters and the identity providers that the user imported and to nothing else. The page of a login opens in the browser.
  The demo cluster connects to nothing; a port-forward of it listens on the loopback address.
- Three entries are open to other apps: the launcher, the return of a login, and the request to open a cluster by its address.
- What the release APK is built from is listed in an SBOM (`./gradlew writeSbom`), and the licences screen is held against it.
- Two builds of one commit give the same APK ([RELEASING.md](RELEASING.md), "Reproduce a release").
