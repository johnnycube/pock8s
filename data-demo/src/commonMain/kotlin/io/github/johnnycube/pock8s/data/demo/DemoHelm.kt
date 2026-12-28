package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmPayload
import io.github.johnnycube.pock8s.domain.model.HelmRevisionEntry
import io.github.johnnycube.pock8s.domain.model.HelmRevisionPage
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.HelmStoredRead
import io.github.johnnycube.pock8s.domain.model.HelmStoredRelease
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RevealFactory
import io.github.johnnycube.pock8s.domain.model.SealFactory
import io.github.johnnycube.pock8s.domain.model.SealedValues
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.port.HelmStoragePort
import io.github.johnnycube.pock8s.domain.port.ManifestPort
import io.github.johnnycube.pock8s.domain.port.SecretValuePort
import kotlin.io.encoding.Base64
import kotlin.time.Instant

/**
 * The Helm releases of the demo, made from the state the world begins with: a release holds the objects of its namespace that carry
 * its chart, and was upgraded whenever a Deployment came to them, with the images its Deployments had by then. What somebody changes
 * in the world later is not in a release, as on a real cluster. No Secret is among the objects.
 */
internal class DemoHelm(start: DemoState) {
    /** One revision, as Helm keeps it in its storage Secret. */
    class Revision(val entry: HelmRevisionEntry, val manifest: String, private val release: FieldNode.Fields) {
        val uid: String get() = DemoMeta.uid(entry.secret)

        /** What Helm puts in the Secret: the release as JSON in base64. Helm packs it with gzip first, and reads it without, too. */
        fun stored(): ByteArray = Base64.Default.encodeToByteArray(DemoJson.write(release).encodeToByteArray())
    }

    val revisions: List<Revision> = RELEASES.flatMap { (namespace, name) -> revisions(start, namespace, name) }

    fun find(secret: ObjectRef): Revision? = revisions.firstOrNull { it.entry.secret == secret }

    private fun revisions(start: DemoState, namespace: String, name: String): List<Revision> {
        val charted = CHARTED.flatMap { start.list(it, namespace) }
        val times = charted.filterIsInstance<DemoDeployment>().map { it.meta.createdAt }.distinct().sorted()
        return times.mapIndexed { index, at ->
            val objects = charted.filter { it.meta.createdAt <= at }.map { if (it is DemoDeployment) asOf(start, it, at) else it }
            val number = index + 1
            val status = if (at == times.last()) HelmStatus.DEPLOYED else HelmStatus.SUPERSEDED
            val manifest = objects.joinToString("") {
                "---\n# Source: $name/templates/${fileOf(it)}\n${DemoYaml.write(applied(start, it))}"
            }
            Revision(
                HelmRevisionEntry(namespace, name, number, status, status.word, at.epochSeconds),
                manifest,
                fields(
                    "name" to text(name),
                    "info" to fields(
                        "first_deployed" to time(times.first()),
                        "last_deployed" to time(at),
                        "description" to text(if (number == 1) "Install complete" else "Upgrade complete"),
                        "status" to text(status.word),
                        "notes" to text("$name is installed in $namespace.\n"),
                    ),
                    "chart" to chart(name, number, objects),
                    "config" to values(objects) { deployment -> fields("replicas" to number(deployment.replicas)) },
                    "manifest" to text(manifest),
                    "version" to number(number),
                    "namespace" to text(namespace),
                ),
            )
        }
    }

    /** [deployment] as the release had it at [at]: with the images and the change cause of its revision then. */
    private fun asOf(start: DemoState, deployment: DemoDeployment, at: Instant): DemoDeployment {
        val then = start.replicaSetsOf(deployment.ref).filter { it.meta.createdAt <= at }.maxBy { it.revision }
        return deployment.copy(meta = deployment.meta.copy(annotations = then.meta.annotations), containers = then.containers)
    }

    /** The chart's defaults run one pod of everything; the user's values ask for as many as there are. */
    private fun chart(name: String, number: Int, objects: List<DemoObject>): FieldNode {
        val first = objects.filterIsInstance<DemoDeployment>().minBy { it.meta.createdAt }
        val version = first.containers.first().image.substringAfterLast(':')
        return fields(
            "metadata" to fields("name" to text(name), "version" to text("1.$number.0"), "appVersion" to text(version)),
            "values" to values(objects) { fields("image" to text(it.containers.first().image), "replicas" to number(1)) },
        )
    }

    private fun values(objects: List<DemoObject>, of: (DemoDeployment) -> FieldNode) =
        FieldNode.Fields(objects.filterIsInstance<DemoDeployment>().map { Field(it.meta.name, of(it)) })

    /** The object as a chart writes it: without what the server and the controllers add. */
    private fun applied(start: DemoState, item: DemoObject): FieldNode.Fields {
        val whole = DemoContent(start, item).whole()
        val metadata = present(
            "annotations" to item.meta.annotations.takeIf { it.isNotEmpty() }?.let(::texts),
            "labels" to item.meta.labels.takeIf { it.isNotEmpty() }?.let(::texts),
            "name" to text(item.meta.name),
            "namespace" to item.meta.namespace?.let(::text),
        )
        return FieldNode.Fields(
            whole.entries.filterNot { it.name == "status" }.map { (field, value) ->
                when {
                    field == "metadata" -> Field(field, metadata)
                    item is DemoService && value is FieldNode.Fields ->
                        Field(field, FieldNode.Fields(value.entries.filterNot { it.name == "clusterIP" }))
                    else -> Field(field, value)
                }
            },
        )
    }

    private fun fileOf(item: DemoObject) = "${item.meta.name}-${item.meta.kind.kind.lowercase()}.yaml"

    companion object {
        private val RELEASES = listOf(DemoWorld.SYSTEM to "cluster-dns", DemoWorld.SHOP to "shop")

        /** What a chart of the demo holds, in the order Helm applies it. */
        private val CHARTED =
            listOf(GroupKind.CONFIG_MAP, GroupKind.SERVICE, GroupKind.DEPLOYMENT, DemoCatalog.CERTIFICATE, DemoCatalog.ISSUER)

        /** The storage Secrets, which the demo's account may read. */
        val SECRETS: Set<String> = setOf(
            HelmLimits.secretName("cluster-dns", 1),
            HelmLimits.secretName("shop", 1),
            HelmLimits.secretName("shop", 2),
            HelmLimits.secretName("shop", 3),
        )
    }
}

/** What a session of the demo reads of [helm]: the storage, the manifests to show, and the values once they are revealed. */
internal class DemoHelmPorts(
    cluster: ClusterId,
    helm: DemoHelm,
    reveals: SecretReveals,
    isClosed: () -> Boolean,
) {
    val storage: HelmStoragePort = object : HelmStoragePort {
        override suspend fun revisions(namespace: String?, release: String?, limit: Int): Outcome<HelmRevisionPage> {
            if (isClosed()) return Outcome.Failure(KubeFailure.SessionClosed)
            val all = helm.revisions.map { it.entry }
                .filter { (namespace == null || it.namespace == namespace) && (release == null || it.release == release) }
            val page = all.take(limit)
            return Outcome.Success(HelmRevisionPage(page, more = page.size < all.size, last = page.lastOrNull()?.secret))
        }

        override suspend fun read(namespace: String, release: String, revision: Int): HelmStoredRead {
            if (isClosed()) return HelmStoredRead.Failed(KubeFailure.SessionClosed)
            val secret = ObjectRef(GroupKind.SECRET, namespace, HelmLimits.secretName(release, revision))
            val found = helm.find(secret) ?: return HelmStoredRead.Failed(KubeFailure.NotFound(secret))
            return HelmStoredRead.Stored(HelmStoredRelease(found.entry, found.uid, HelmPayload(found.stored())))
        }
    }

    /**
     * The app shows a release's manifest only once its Secrets are sealed. The demo's own manifests hold none, so they come back as
     * they are; any other text is refused, as nothing here could seal it.
     */
    val manifests: ManifestPort = object : ManifestPort by ManifestPort.Unavailable {
        override suspend fun seal(text: String, factory: SealFactory, extending: SealedValues?, inEditor: Boolean): ManifestSealing =
            if (extending == null && helm.revisions.any { it.manifest == text }) {
                ManifestSealing.Sealed(text, null)
            } else {
                ManifestPort.Unavailable.seal(text, factory, extending, inEditor)
            }
    }

    /**
     * The values of a release behind the app's own reveal, on the terms of a real session: a grant of the app's one authority with
     * that authority's factory, which still holds, for this cluster and for the Secret as it was read. The demo has no server whose
     * identity a grant could be checked against.
     */
    val values: SecretValuePort = object : SecretValuePort {
        override suspend fun read(grant: RevealGrant, path: ObjectPath, factory: RevealFactory): SecretValueRead {
            val found = helm.find(grant.ref)
            return when {
                !grant.grantedBy(reveals) || !reveals.owns(factory) || grant.ofManifest -> SecretValueRead.Refused
                grant.cluster != cluster -> SecretValueRead.Refused
                !grant.holds() -> SecretValueRead.Ended
                isClosed() -> SecretValueRead.Failed(KubeFailure.SessionClosed)
                found == null -> SecretValueRead.Failed(KubeFailure.NotFound(grant.ref))
                found.uid != grant.uid -> SecretValueRead.Replaced
                path != HelmLimits.RELEASE_PATH -> SecretValueRead.Missing
                // The API's own base64 around what Helm stored.
                else -> factory.value(grant, path, Base64.Default.encode(found.stored()), fingerprint = "")
                    ?.let { SecretValueRead.Shown(it) } ?: SecretValueRead.NotCovered
            }
        }
    }
}
