---
title: Add a cluster
weight: 2
---

You add clusters from a kubeconfig or by hand. Open **Add a cluster** from Home, from the cluster picker, or type
`import` in the [command palette](../navigate/#command-palette).

## Four sources

| Source | What happens |
| --- | --- |
| **Open a kubeconfig file** | You choose the file in the system picker. pock8s reads it once and keeps no copy. Files larger than 512 KB are refused. |
| **Paste a kubeconfig** | The pasted text stays hidden and is never saved. Paste the whole file, including users and clusters. |
| **Scan a QR code** | The camera is asked for when you choose this source and is used only for this scan. |
| **Enter by hand** | One cluster: server URL, CA or fingerprint, and a token, a client certificate or an OIDC login. |

A kubeconfig with several contexts becomes several clusters in one step. Credentials go straight into the
[vault](../app-lock/).

## Review the import

Before anything is saved and before any network call, a review screen shows every context of the file:

- the server, the credential type and how TLS is checked,
- findings, for example a proxy, a file reference or a credential that cannot be used,
- a name, a code of 2 to 4 letters or digits for the dock, and an environment: Production, Staging, Development or
  Lab. pock8s suggests one from the context name: `prod`, `prd` or `live` as a part of the name is Production,
  `staging`, `stg` or `uat` Staging, `dev` or `test` Development. Any other name is suggested as Production, so a
  cluster is never less protected by accident.

Choose the contexts you want. The screen says what is kept and what is dropped:

- **Added:** each chosen context's server, its CA, its credential (into the vault), and the name and environment
  you choose.
- **Dropped:** file references, exec and cloud plugins, proxies, impersonation, and every context you do not choose.

A context that reads a token or certificate from a file on your computer is left out: pock8s never reads such files.
Exec plugins cannot run on a phone, and cloud logins (EKS, GKE, AKS) are not supported yet; such contexts are added
without a credential. kubelogin's `oidc-login` is the exception: pock8s runs that OIDC login itself, see
[Sign in](../sign-in/).

When several contexts use the same OIDC login, the review offers **Use the same login as …**. One login then covers
these clusters. You still allow each server before a token is sent to it.

{{< screenshot src="feature-clusters/add-review/compact-dark.png" alt="Review the kubeconfig: 4 of 6 contexts will be added, with what is added and dropped, and a context card with name, code and environment" caption="The import review" >}}

## Server trust and CA pinning

pock8s pins the certificate authority of every cluster with verified TLS. After the import, **Check the server**
contacts the server without credentials and shows:

- the CA fingerprint, the SHA-256 of its public key,
- the server version, if the server shows it to anonymous requests.

Compare the fingerprint with the one from your cluster admin or your own records. Tap **Pin this CA** only if they
match. If you enter a fingerprint by hand when you add the cluster, the CA is pinned at once.

If you start browsing before you pinned it, pock8s pins the CA it sees on the first connection, before it sends any
credential.

From then on, a server that presents another CA is blocked. The app opens the server review and shows the pinned and
the presented fingerprint. If nobody told you about a new CA, someone may be intercepting the connection: keep the
cluster blocked and ask the cluster admin. **Accept the new CA** asks for your fingerprint or device PIN.

{{< screenshot src="feature-clusters/trust-first-use/compact-dark.png" alt="Server trust screen with the server, its version and the CA fingerprint, and the Pin this CA button" caption="First connection: compare, then pin" >}}

## TLS choices

- **Verify TLS** is the default. A CA from the kubeconfig replaces the system CAs for that cluster only. CAs that
  you or a device administrator installed on the phone are never trusted.
- **Skip verification** is for a homelab only. You confirm a warning, and the cluster keeps an insecure badge.
- **Plain http** is for a homelab cluster too, and only for a cluster without credentials, such as `kubectl proxy`
  or an anonymous read-only endpoint. pock8s never sends credentials over plain http.

Production clusters always verify TLS. Both homelab choices are refused for them. A homelab context whose name
pock8s does not recognise is suggested as Production, so set its environment to Lab or Development first; then the
choice becomes available.

## Cluster settings

In a cluster's settings you can rename it, change its code and environment, choose whether exec and port-forward
count as writes ([Write window](../write-safety/#exec-and-port-forward)), check the server again, open its login,
and remove it. Moving a cluster to a less protected environment asks for your fingerprint or device PIN. A cluster
with an OIDC login can also [sign in through the pock8s link](../sign-in/#sign-in-through-the-pock8s-link) instead of
the loopback address.
To keep a read-only and an admin identity for one cluster, add it twice: see
[Read-only and admin registrations](../registrations/).
Removing a cluster deletes it, its credentials in the vault and its history from this device. Nothing changes on the
cluster itself.
