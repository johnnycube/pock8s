---
title: pock8s
layout: hextra-home
description: A Kubernetes admin app for Android with k9s-style navigation, OIDC login, every CRD and a strict security model. Read-only for now.
---

{{< hextra/hero-badge link="/releases/v0.1.1/" >}}
  Version {{< version >}}: read the release notes
{{< /hextra/hero-badge >}}

<div class="hx:mt-6 hx:mb-6">
{{< hextra/hero-headline >}}
  Your clusters on your phone,&nbsp;<br class="hx:sm:block hx:hidden" />at k9s speed
{{< /hextra/hero-headline >}}
</div>

<div class="hx:mb-8">
{{< hextra/hero-subtitle >}}
  pock8s is an open source Kubernetes admin app for Android.&nbsp;<br class="hx:sm:block hx:hidden" />Two taps to any cluster, namespace or kind, every CRD included.
{{< /hextra/hero-subtitle >}}
</div>

<div class="hx:mb-4 hx:flex hx:flex-wrap hx:gap-3">
{{< hextra/hero-button text="Get it on GitHub Releases" link="https://github.com/johnnycube/pock8s/releases/latest" >}}
{{< hextra/hero-button text="Install with Obtainium" link="/docs/install/#obtainium" style="background: transparent; color: inherit; border: 1px solid currentColor;" >}}
</div>

<p class="pock8s-status">
  <strong>Status:</strong> pock8s {{< version >}} is a read-only browser. It reads clusters and their logs and never
  changes them. It runs on Android 11 and newer only; there is no iOS, desktop or web app yet.
  <a class="hx:underline" href="/docs/">Read the guide</a>.
</p>

<div class="hx:mt-12 hx:mb-4">
<h2 class="hx:text-2xl hx:font-semibold">Why pock8s</h2>
<p class="hx:mt-2 hx:text-gray-600 hx:dark:text-gray-400">Mobile Kubernetes clients kept failing in four places. pock8s is built around them.</p>
</div>

{{< hextra/feature-grid cols="2" >}}
  {{< hextra/feature-card
    title="Navigation"
    icon="terminal"
    link="/docs/navigate/"
    subtitle="A k9s-style command palette with completion: `deploy kube-system`, `po @homelab`, `po -l app=api`. On phones a context dock holds cluster, namespace and kind; on tablets a rail and a breadcrumb. Any cluster, namespace or kind is two taps away."
  >}}
  {{< hextra/feature-card
    title="Auth"
    icon="key"
    link="/docs/sign-in/"
    subtitle="OIDC with PKCE that works with your kubelogin `oidc-login` client, bearer tokens, and client certificates whose private key becomes a non-exportable Keystore key. When a login expires, the login opens by itself."
  >}}
  {{< hextra/feature-card
    title="Custom CRDs"
    icon="puzzle"
    link="/docs/browse/"
    subtitle="Every kind the server serves, unknown CRDs included. Lists come from the server's Table API, so CRD printer columns appear as `kubectl get` shows them. No per-kind code."
  >}}
  {{< hextra/feature-card
    title="Security model"
    icon="shield-check"
    link="/security/"
    subtitle="Credentials in a vault behind strong biometrics or the device credential, a SQLCipher database, an app lock, the CA pinned on first use, production clusters read-only, screenshots blocked. No account, no analytics, no crash upload."
  >}}
{{< /hextra/feature-grid >}}

<div class="hx:mt-12 hx:mb-2">
<h2 class="hx:text-2xl hx:font-semibold">Screenshots</h2>
<p class="hx:mt-2 hx:text-gray-600 hx:dark:text-gray-400">From the app's screenshot tests, with made-up clusters. Scroll sideways for more.</p>
</div>

{{< screenshot-strip >}}
{{< screenshot src="feature-resources/list-pods/compact-dark.png" alt="Pod list on a phone with a status glyph and word per row, restarts, age, a filter field and the Failing and Warnings chips" caption="Live pod list" >}}
{{< screenshot src="feature-palette/palette-namespaces/compact-dark.png" alt="Command palette with the line deploy kub and namespace suggestions kube-public, kube-node-lease and kube-system" caption="Palette completes the namespace" >}}
{{< screenshot src="feature-detail/detail-deployment/compact-dark.png" alt="Deployment detail with Overview, Events and YAML tabs, disabled write actions and conditions" caption="Object detail" >}}
{{< screenshot src="feature-detail/detail-yaml/compact-light.png" alt="YAML viewer in the light theme with line numbers, folding and a masked annotation" caption="YAML viewer, light theme" >}}
{{< screenshot src="feature-logs/logs-workload/compact-dark.png" alt="Logs of a deployment merged across pods, each line tagged with its source" caption="Logs of a whole workload" >}}
{{< screenshot src="feature-logs/logs-line-sheet/compact-light.png" alt="Log line sheet with source, time, the raw line and the JSON formatted" caption="One log line as JSON" >}}
{{< screenshot src="feature-shell/shell-home/expanded-dark.png" alt="Tablet layout with a rail of clusters and kinds on the left, a breadcrumb on top and the cluster list" caption="Tablet: rail and breadcrumb" >}}
{{< screenshot src="feature-resources/list-pods/expanded-light.png" alt="Pod table on a tablet in the light theme with Status, Name, Ready, Restarts, Age and Node columns" caption="Tablet: the full table, light theme" >}}
{{< /screenshot-strip >}}

<div class="hx:mt-12 hx:mb-2">
<h2 class="hx:text-2xl hx:font-semibold">Not yet</h2>
</div>

<div class="pock8s-list hx:max-w-3xl hx:text-gray-700 hx:dark:text-gray-300">

- No writes of any kind: no edit, apply, scale, restart or delete.
- No exec, attach or port-forward.
- No cloud logins (EKS, GKE, AKS) and no kubeconfig exec plugins other than kubelogin's `oidc-login`.
- No Play Store or F-Droid listing. The APK is attached to each GitHub Release.

</div>
