# pock8s

A Kubernetes admin app for people who love k9s and want the same speed on a phone.
Android first, then iOS, desktop and web. Kotlin Multiplatform, Compose Multiplatform.

Status: scaffold. Domain logic and the descriptor engine exist and are tested. There is
no usable app yet.

- Multi cluster with a bottom context dock: cluster, namespace and kind are two taps away.
- k9s-style command palette: `po`, `deploy kube-system`, `hr -A`, `ks @homelab`, `po /crash`.
- Every CRD works without extensions. Declarative descriptors add comfort for Flux,
  Argo CD, CloudNativePG, cert-manager and Cilium.
- Secure by default: no account, no telemetry, production clusters read-only until unlocked.
- The UI respects RBAC and explains what is missing.

See `docs/spec.md` for the full spec and the maintainer's task list for the plan.

The Kubernetes client is a separate library, [kube-kmp](https://github.com/johnnycube/kube-kmp).
Check both repositories out side by side.

License: Apache 2.0.
