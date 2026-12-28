---
title: Helm releases
description: "See the Helm releases of a cluster in pock8s, read-only: status and history, the manifest of each revision, the diff between two, and the values."
weight: 8
---

pock8s shows the Helm releases of a cluster, read-only: their status and history, the manifest each revision applied, the
diff between two revisions, and, after you verify again, the values. It reads what Helm keeps in the cluster, so it needs
no helm binary and no chart repository. It sends nothing but reads, and no rollback. The [demo cluster](../demo/) has two
releases to look at.

pock8s reads releases kept by Helm's default storage, one Secret per revision (`sh.helm.release.v1.<release>.v<revision>`),
of Helm 3 and Helm 4 alike. Releases kept by the ConfigMap or SQL driver are not shown.

## Open the list

- In the namespace or kind picker, tap **Helm releases**. It lists the releases of the namespace you are in, or of all
  namespaces when all are chosen.
- Or type `helm` in the palette.

Each row shows the release's name, its status with a mark and a word (deployed, failed, pending-upgrade, superseded and so
on), its newest revision, how many revisions it has and when it last changed. This comes from the labels of Helm's Secrets
only: the list reads no release itself.

Helm releases are read when you open the page and at **Refresh**, not watched. From a minute on the heading says how old
what you see is, for example **Answers from 12m ago**. A release has **Refresh** too: it reads the history and the
revision shown again, for example to follow an upgrade. Shown values close when you tap it.

The chart is kept in the release, not in the labels. To see each release's chart and version as `helm list` writes them
(for example `grafana-8.5.2`) with the app version, tap **Show charts** at the top of the list. From then on, until you
leave the list, pock8s reads the storage Secret of each row's newest revision as the row comes into view, one at a time,
and keeps only the chart's name and versions. Each read needs `get` on that Secret, as opening a release does, and shows
in the cluster's audit log as a Secret read. A row whose chart could not be read says **chart not read**, and the
release's page says why.

The list needs `list` on Secrets in the namespace, as `helm list` does. Without it, the list says which permission is
missing and offers the `kubectl auth can-i` command to copy for whoever administers the cluster. It reads at most 500 storage Secrets. When there
are more, it says so, and a release whose revisions may go on past that point is marked **may be incomplete**. A Secret
that looks like Helm's but makes no revision is counted below the list, never hidden.

{{< screenshot src="feature-helm/helm-list/compact-dark.png" alt="Helm releases of all namespaces on homelab: cert-manager deployed, ingress-nginx failed and may be incomplete, grafana pending-upgrade, each with its namespace, chart, revision and age" caption="The releases of a cluster, with their charts" >}}

## One release

Tap a release. Its page has five tabs:

- **Overview**: status, chart and version, app version, revision, description, when it was first and last deployed,
  whether Helm 4 applied it client-side or server-side, its hooks by name and events, and on an earlier revision the rollback command (below).
  When Flux or Argo CD applies the release, **Applied by** names its HelmRelease or Application; a Flux HelmRelease
  opens its detail.
- **History**: every revision, newest first, with its status and age. **Open** shows that revision in the other tabs;
  **Diff with previous** compares it with the revision before. On a phone both stand under the revision's text, on a
  tablet at the end of its row.
- **Manifest**: what the revision applied, with every value of a Secret sealed: a lock and "sealed" stand where the value
  was. A sealed value is never shown, not even after a verification. Hooks are listed on the overview without their
  manifests, because Helm keeps a hook's Secret unsealed.
- **Values**: the values, the notes and the chart's defaults, behind a verification (below).
- **Diff**: the manifests of two revisions, unified or side by side. By default a revision is compared with the one before
  it; tap the older revision beside **compared with** to pick any older one instead, for example the last one that worked
  before a run of upgrades. Secrets are sealed on both sides, so a changed value of a Secret does not show; the page says
  so. A long diff shows its first 3,000 lines and counts the rest.

Opening a release reads one Secret, the storage Secret of the revision you look at; it needs `get` on that Secret.

{{< screenshot src="feature-helm/helm-release/compact-dark.png" alt="The release grafana: deployed, chart grafana 8.5.2, app version 11.3.0, revision 7, applied by a Flux HelmRelease" caption="One release" >}}

### A withheld manifest

pock8s seals a manifest's Secrets as it does for a manifest you apply, with the same limits: at most 512 KiB of text and
100 documents. A larger chart, for example one with many CRDs or a big dashboard, has its manifest **withheld** whole,
with the reason in words. The rest of the release is shown. The same goes for a manifest pock8s cannot read for sure.

## Values, notes and the chart's defaults

The values you set at install or upgrade (`helm get values`), the notes the chart printed (`helm get notes`) and the
chart's default values can hold a password, so they are behind the same reveal as [a Secret's value](../secret-values/).

1. Open the **Values** tab and tap **Show values**.
2. Verify with your fingerprint, face or screen lock. The prompt names the release's storage Secret, its
   namespace and the cluster.
3. The values are shown as YAML for two minutes, with a countdown: "Hidden in 1:42". The notes and the chart's defaults
   stay collapsed under "may contain secrets" until you open them.

On Android 14 and later only accessibility tools such as TalkBack get the shown text.

**Hide**, **Refresh**, another revision, another tab, leaving the page (Back, a link such as **Applied by**, the palette), locking
the app or switching to another app hides them at once. Showing them again asks again. Each reveal is written to the
[security log](../write-safety/#the-security-log) on the phone, which pock8s does not show. Values longer than 1
million characters are not shown; defaults that long are left out with a sentence, and the values are shown.

## Roll back

pock8s sends no rollback, it gives you the command. Open an earlier revision under **History**; **Copy command** in
**Rollback command** on its overview copies the command for that revision, for example:

```
helm rollback 'grafana' 6 --namespace 'monitoring'
```

{{< screenshot src="feature-helm/helm-release-earlier/compact-dark.png" alt="The release grafana at its earlier revision 6, failed, and at the end of its overview Rollback command: pock8s sends no rollback, the command helm rollback 'grafana' 6 --namespace 'monitoring', and Copy command" caption="An earlier revision, with its rollback command" >}}

Run it where helm is set up for the cluster. When Flux or Argo CD applies the release, roll back in Git or in that tool
instead: a helm rollback would be undone at their next reconcile.
