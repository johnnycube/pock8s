---
title: pock8s
description: A Kubernetes admin app for Android with k9s-style navigation, OIDC login, every CRD and a strict security model. Every cluster is read-only until you open a write window.

# The home page is laid out by layouts/home.html from these values. Strings are inline Markdown; {version} becomes
# the release the version of the docs describes. Describe only what is built.

statement: pock8s is a Kubernetes admin app for Android with k9s-style navigation.
lead: >-
  Version {version} reads clusters and their logs, and changes them inside a write window you open: standard
  actions, YAML editing and applying a manifest, both with a dry run and a diff, a shell in a container and
  port-forward.

hero:
  shot: feature-resources/list-pods/compact
  ratio: "400/620"
  alt: >-
    Pod list on a phone: eight pods, each with a status glyph and beside it the reason the server gives or the word
    of the state, such as CrashLoopBackOff, Running, Suspended, Unknown, Restarting and ContainerCreating, with
    restarts and age, a filter field and the chips Failing 1 and Warnings 2. One pod name contains two direction
    marks, shown as their code points
  caption: >-
    Pods on a phone. Each of the six states has its own glyph; beside it stands the reason the server gives, or the
    word of the state. One name hides direction marks, so the app shows them as `‹U+202E›` and `‹U+202C›`.

facts:
  - term: Runs on
    value: Android 11 and newer, phones and tablets
  - term: Needs
    value: "A kubeconfig: a file, pasted text, a QR code, or one cluster typed by hand. The demo cluster needs none"
  - term: Talks to
    value: Only the clusters and identity providers you configure
  - term: Get it from
    value: GitHub Releases or Obtainium, and Google Play once Google has approved the version
  - term: Licence
    value: Apache License 2.0

audience: >-
  For admins and homelab operators who know `kubectl` and k9s and want that speed on a touch screen. Mobile Kubernetes
  clients kept failing in four places: navigation, sign-in, custom resources and the security model. pock8s is built
  around them.

rows:
  - state: works
    name: Demo cluster
    text: >-
      A made-up cluster inside the app, to look around without a cluster of your own. It needs no credential and no
      network, and its screens say that it is the demo.
    link: docs/demo/
    linkText: Demo cluster
  - state: works
    name: Navigation
    text: >-
      A k9s-style command palette with completion: `deploy kube-system`, `po @homelab`, `po -l app=api`. On phones a
      context dock holds cluster, namespace and kind; on tablets a rail and a breadcrumb. Any cluster, namespace or
      kind is two taps away.
    link: docs/navigate/
    linkText: Navigate
  - state: works
    name: Sign-in
    text: >-
      OIDC with PKCE that works with your kubelogin `oidc-login` client, bearer tokens, and client certificates whose
      private key becomes a non-exportable Keystore key. When a login expires, the login opens by itself.
    link: docs/sign-in/
    linkText: Sign in
  - state: works
    name: Every kind
    text: >-
      Every kind the server serves, unknown CRDs included. Lists come from the server's Table API, so CRD printer
      columns appear as `kubectl get` shows them. No code per kind.
    link: docs/browse/
    linkText: Browse resources
  - state: works
    name: Detail, YAML and events
    text: >-
      Each object with its overview, its events and its YAML with line numbers and folding. Secret values are masked
      until you show one on the Secret's overview, after you verify again with your fingerprint or screen lock.
    link: docs/browse/#detail
    linkText: Object detail
  - state: works
    name: Packs
    text: >-
      Columns, health, relations and actions for Flux, Argo CD, cert-manager and CloudNativePG, and Cilium to read.
      For other kinds you can import a descriptor file of your own; it only changes what is shown.
    link: docs/packs/
    linkText: Packs
  - state: works
    name: Helm releases
    text: >-
      Status, history, the manifest of each revision and the diff between two, to read. The values show after you
      verify again. pock8s sends no rollback; it gives you the command.
    link: docs/helm/
    linkText: Helm releases
  - state: works
    name: CPU and memory
    text: >-
      What nodes, pods and workloads use, from metrics-server. For an hour of history, charts from the Prometheus in
      your cluster, unless you turn them off.
    link: docs/usage/
    linkText: CPU and memory
  - state: works
    name: Search across clusters
    text: >-
      Type a name in the palette and look for it in every cluster you added.
    link: docs/navigate/#search-across-clusters
    linkText: Search across clusters
  - state: works
    name: Logs
    text: >-
      Of one container, of all containers of a pod, or of all pods of a workload, merged and followed live.
    link: docs/logs/
    linkText: Logs
  - state: works
    name: Writes
    text: >-
      Scale, restart, roll back, cordon, suspend, relabel and delete, each confirmed, inside a 10-minute write window
      you open with your fingerprint or screen lock, and recorded in an action log on the phone.
    link: docs/actions/
    linkText: Standard actions
  - state: works
    name: YAML editing
    text: >-
      Edit an object as YAML, see the server's dry run of your change as a diff, and resolve a change someone else
      made meanwhile in a conflict view, before anything is saved. A Secret's values stay masked.
    link: docs/edit/
    linkText: Edit YAML
  - state: works
    name: Apply a manifest
    text: >-
      Paste or open a manifest, see its objects and their problems, and apply one object at a time through the server's
      dry run, its diff and your confirmation. Checked against a real cluster and on an emulator.
    link: docs/apply/
    linkText: Apply a manifest
  - state: works
    name: Terminal and port-forward
    text: >-
      A shell in a container with a key row, and port-forward to a pod or a service that keeps running behind a
      notification. Attach comes after 1.0, without a date.
    link: docs/port-forward/
    linkText: Port-forward
  - state: notyet
    name: Cloud logins
    text: >-
      No cloud logins (EKS, GKE, AKS) and no kubeconfig exec plugins other than kubelogin's `oidc-login`.
    link: docs/roadmap/#after-10
    linkText: After 1.0
  - state: notyet
    name: F-Droid
    text: No F-Droid listing. It is to follow later, without a date.
    link: docs/roadmap/#where-to-get-it
    linkText: Where to get pock8s

screens:
  intro: >-
    The layout follows the window, not the device: two-line rows on a phone, the full table, a rail and a breadcrumb
    on a tablet. The pictures come from the app's screenshot tests, with clusters made up for the tests, in the app's dark
    theme.
  tablet:
    shot: feature-shell/home-mixed/expanded
    ratio: "1280/425"
    alt: >-
      Tablet layout: a rail on the left with the clusters PRD, STG and LAB and the first kinds, a breadcrumb on top
      with cluster, namespace and kind, and the list Needs attention with a node that is not ready and pods that fail,
      from all three clusters
    caption: >-
      Home on a tablet: what needs attention in every cluster, beside the rail and under the breadcrumb.
  strip:
    - shot: feature-detail/detail-deployment/compact
      alt: >-
        Deployment detail with the tabs Overview, Events and YAML, its write actions with a lock on Delete only, metadata
        and conditions
      caption: Object detail
    - shot: feature-palette/palette-namespaces/compact
      ratio: "400/610"
      crop: bottom
      alt: >-
        Command palette with the line deploy kub and the namespace suggestions kube-public, kube-node-lease and
        kube-system
      caption: The palette completes the namespace
    - shot: feature-detail/detail-yaml/compact
      alt: YAML viewer with line numbers, folding and a masked annotation
      caption: YAML viewer
    - shot: feature-logs/logs-workload/compact
      alt: Logs of a deployment merged across its pods, each line tagged with its source
      caption: Logs of a whole workload
    - shot: feature-logs/logs-line-sheet/compact
      alt: Sheet of one log line with its source, its time, the raw line and the line formatted as JSON
      caption: One log line as JSON

security:
  - term: Credentials
    text: >-
      Only in a vault encrypted with AES-256-GCM. Its key sits in the Android Keystore and opens after strong
      biometrics or the screen lock. The database is encrypted with SQLCipher and holds no credentials.
  - term: App lock
    text: >-
      pock8s starts locked and locks again after a time in the background that you choose, 60 seconds by default and
      5 minutes at most, when the screen turns off and when the device locks. Locking ends every cluster session and cancels its running requests.
  - term: Server trust
    text: >-
      For a cluster that verifies TLS, the CA is pinned only after you compared its fingerprint, before any credential is sent. CAs installed
      by you or a device administrator are never trusted.
  - term: Production
    text: >-
      A production cluster always verifies TLS. Every cluster is read-only until you open a 10-minute write window
      with your fingerprint or screen lock; it closes when the app goes to the background. Every write is
      confirmed, checked again right before it leaves, and recorded in an action log on the phone. Outside production you
      can let a shell or a port-forward of a cluster start without the window.
  - term: On the screen
    text: >-
      Every window sets `FLAG_SECURE`: screenshots, screen recording and the preview in the recent apps are blocked.
  - term: No backend
    text: No account, no analytics, no crash upload, no relay server.

install:
  needs: >-
    pock8s needs Android 11 or newer, a screen lock, and a Keystore in secure hardware. Each release is one
    signed APK on GitHub, and from 1.0.0 the same version goes to Google Play. It is not on F-Droid.
  steps:
    - title: Download the APK
      text: >-
        Get `pock8s-{version}.apk` from [GitHub Releases](https://github.com/johnnycube/pock8s/releases), or add the
        source URL `https://github.com/johnnycube/pock8s` to [Obtainium](https://github.com/ImranR98/Obtainium),
        which keeps the app up to date.
    - title: Check the signature
      text: >-
        Every APK on GitHub is signed with the same key. Run `apksigner verify --print-certs pock8s-{version}.apk`; the
        line with `certificate SHA-256 digest:` must show this fingerprint.
      fingerprint: true
      after: An APK from GitHub that is signed with another key is not from this project. Do not install it.
    - title: Open it and add a cluster
      text: >-
        pock8s starts locked: unlock it with your fingerprint, with face unlock where the phone rates it as strong,
        or with the screen lock. Then
        [add a cluster](/docs/add-cluster/). No cluster at hand? Try the [demo cluster](/docs/demo/).
  note: >-
    On Google Play the app is signed by Google, with another key. An install from there and an APK from GitHub cannot
    update each other: see [Changing between GitHub and Google Play](/docs/install/#changing-between-github-and-google-play).
---
