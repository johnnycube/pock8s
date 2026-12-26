# 0001: The first release's scope, security rules and architecture

Date: 5 December 2026. Status: accepted.

## Context

Before the first release the architecture and the security of the plan were reviewed. The question was what 0.1.0 holds, and which
rules the code follows from the start because changing them later would be expensive: how credentials, trust and local data are
protected, and where the borders between the library, the domain and the app run. This record holds the answers, by subject.

## Release scope

- **v0.1.0 is the read-only browser plus OIDC login.** Kubeconfig import (token, client
  certificate, OIDC), vault, app lock, adaptive shell (dock, rail, breadcrumb), command palette, generic list
  and detail for every kind, events, YAML viewer. No writes.
- Cloud logins (EKS, GKE, AKS) come later. A kubeconfig user that maps to a cloud plugin is imported as
  "unsupported until cloud login" and never receives a token. The cloud logins must then implement: audience allow-list
  (AKS server app id only), cloud credentials only for clusters found by cloud discovery or confirmed per
  server host, validated region, tenant and environment values.

## Security decisions

- **OIDC identity sharing: consent per new server.** An identity keeps an allow-list of servers
  (scheme, host, port, CA fingerprint). Attaching it to a server not on the list shows a blocking consent
  screen that names the server host and the number of other clusters using the identity. Tokens from an
  imported file never overwrite an existing identity's session; they form a separate, unverified identity.
  No token is sent before TLS verification and pinning succeed.
- **Database at rest: SQLCipher.** Random 256-bit database key, wrapped by an AES-256-GCM AndroidKeyStore key
  (StrongBox when available, else TEE, never software), `setUnlockedDeviceRequired(true)`, no per-use user
  authentication.
- **Homelab TLS: per-cluster opt-in with a badge.** `insecure-skip-tls-verify` and `http://` servers only
  after an explicit opt-in per cluster on the import review screen, shown with a permanent warning badge;
  never on production clusters; credentials are never sent over `http://`; user-installed CAs are never
  trusted. A kubeconfig CA replaces system roots for that cluster only.
- **minSdk 30 (Android 11).** The vault key uses `AUTH_BIOMETRIC_STRONG | AUTH_DEVICE_CREDENTIAL` per use,
  and API 30 is the first level that offers it.
- **The vault key stays bound to the screen lock, not to the biometrics** (added 7 December 2026). A key for
  `AUTH_BIOMETRIC_STRONG | AUTH_DEVICE_CREDENTIAL` is bound to the secure user id of the screen lock alone: removing
  the screen lock invalidates it, a new fingerprint or a changed PIN does not, and
  `setInvalidatedByBiometricEnrollment` has no effect on it (API 37 source, `KeyStore2ParameterUtils.addSids`). A key
  for biometrics alone is rejected: it loses the device credential as the way back in and destroys the vault with
  every enrolment. Whoever can enrol a fingerprint knows the device credential anyway. A signal for a new
  fingerprint (a canary key) is an open question (spec, "Open questions").
- TLS trust is a sealed type: `SystemRoots`, `CustomCa`, `Pinned`, `InsecureAcknowledged` (never built from
  an import). Trust on first use pins the CA SPKI SHA-256; a changed CA blocks the connection until the user
  confirms.
- Client certificates: the private key is imported as a non-exportable Keystore key. The library sees an
  opaque `ClientIdentity` handle that the app implements per platform.
- `offline_access` stays the default; logout and removal of an identity's last cluster revoke the refresh
  token (RFC 7009) when the provider advertises a revocation endpoint.
- Imported clusters start with write policy `WRITE_WINDOW` whatever their name. Lowering the environment or
  policy, enabling insecure TLS, or changing server, CA or pin needs re-authentication and is logged.
  Production never allows insecure TLS (domain invariant and SQL CHECK).
- Kubeconfig file references (`token-file`, `client-key`, `certificate-authority`, ...) are never read; the
  import reports them. `proxy-url` is reported as unsupported.
- Strings from clusters are untrusted: one renderer isolates bidi, escapes control and zero-width
  characters, caps length, never auto-links.
- Secrets: `data`, `stringData` and every annotation value are masked in YAML and detail views (since 2026-12-26 every
  annotation, not only last-applied: other tools keep a copy of the object in theirs).
  Secrets are listed from Table data with metadata only, and every annotation is dropped on receipt.
- For later versions, decided now so contracts do not drift: imported descriptors are view-only in version 1;
  delete tiers use an allow-list (T2 only for controller-owned Pods, Jobs, Events; any object with finalizers
  is T3); writes need a single-use permit minted only by `ActionGuard` after confirmation.

## Architecture decisions

- Library: new module `kube-kmp-transport` owns HTTP engines, TLS, `CredentialSource`, limits and the
  error model's transport part; the Ktor `KubeClient` lives in `kube-kmp-client`; `kube-kmp-stream` depends
  on transport.
- Library: live lists use Table watch (`kubectl get -w` style) with `includeObject=Object`, slimmed on receipt
  (no `managedFields`, no last-applied annotation).
- Library: an in-stream watch `ERROR` fails the flow with a typed exception; unknown event types are skipped.
- Library: JSON plumbing becomes internal or opt-in (`@InternalKubeKmpApi`); `KubeObject` gets a documented
  dynamic accessor API. Per-verb option objects keep `KubeClient` signatures stable. ABI churn is accepted
  before 1.0.
- App: object content reaches the domain as a neutral `FieldNode` tree. No JSON in `domain`.
- App: `domain` may depend on Metro's annotations runtime so use cases carry `@Inject`; scope markers live
  in `domain`.
- App: `ClusterSessions` keeps up to three live cluster sessions (LRU, idle timeout). ViewModels are
  app-scoped and follow the active cluster with `flatMapLatest`.
- App: a pure `navigation` module holds routes; features never depend on each other.
- App: screenshot tests with Roborazzi on the JVM desktop target, matrix compact, medium, expanded × light, dark.

## Consequences

- An app that starts locked cannot show clusters before the unlock, and removing the phone's screen lock costs the vault: the
  credentials are imported again.
- Android 10 and older are left out.
- A homelab cluster without verified TLS works, but only after an opt-in the user sees for as long as the cluster exists.
- The domain can be tested without a cluster, an emulator or JSON, and a feature can be moved without another one noticing. The
  price is adapter code that maps the library's types to the domain's.
