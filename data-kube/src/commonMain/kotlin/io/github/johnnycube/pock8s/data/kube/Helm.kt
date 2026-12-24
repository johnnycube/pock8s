package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.IncludeObject
import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.client.TableOptions
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmPayload
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmRevisionEntry
import io.github.johnnycube.pock8s.domain.model.HelmRevisionPage
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.HelmStoredRead
import io.github.johnnycube.pock8s.domain.model.HelmStoredRelease
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.HelmStoragePort
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.encoding.Base64

/**
 * Helm's storage Secrets on one cluster (M7-5), for the Secret driver of Helm 3 and Helm 4.
 *
 * The list is one Table page with metadata only (`includeObject=Metadata`), selected by the label `owner=helm` (and
 * `name=<release>` for a history) and by the field `type=helm.sh/release.v1`: no value of a Secret is in the answer. Of each
 * row only the name and the labels are read, and only where name and labels say the same revision; the others are counted.
 *
 * A read is one GET of one Secret, built from a release name Helm accepts, so the name cannot reach another path. It is
 * refused before its value is touched when the type, the labels or the name say another release, or when the object was
 * cut; its value `release` only when it is larger than [HelmLimits.MAX_STORED_BYTES]. The value leaves as a [HelmPayload]
 * with the API's base64 taken off, for the domain's decoder. No value goes into a failure, as for [KubeSecretValuePort].
 * No discovery: Secrets are `v1` on every cluster.
 */
internal class KubeHelmStoragePort(private val holder: ClientHolder, private val auth: AuthContext) : HelmStoragePort {
    override suspend fun revisions(namespace: String?, release: String?, limit: Int): Outcome<HelmRevisionPage> {
        if (release != null && !HelmLimits.isReleaseName(release)) return Outcome.Failure(KubeFailure.InvalidName(release))
        if (namespace != null && !HelmLimits.isNamespace(namespace)) return Outcome.Failure(KubeFailure.InvalidName(namespace))
        val subject = RequestSubject("list", "", SECRETS.resource, namespace)
        val listed = outcomeOf(subject, auth) {
            val target = if (namespace == null) SECRETS_REF.allNamespaces() else SECRETS_REF.inNamespace(namespace)
            val selector = buildString {
                append("${HelmLimits.OWNER_LABEL}=${HelmLimits.OWNER}")
                release?.let { append(",$NAME_LABEL=$it") }
            }
            val options =
                ListOptions(
                    labelSelector = selector,
                    fieldSelector = "type=${HelmLimits.SECRET_TYPE}",
                    limit = limit.coerceIn(1, HelmLimits.MAX_LISTED),
                )
            holder.get().listTable(target, options, METADATA)
        }
        val page = when (listed) {
            is Outcome.Success -> listed.value
            is Outcome.Failure -> return listed
        }
        // Not a server's Table but a plain list, which kube-kmp turns into one: its objects are whole Secrets with their data.
        // None of it is read; the list fails instead of showing what it did not ask for.
        if (!page.serverRendered) return Outcome.Failure(KubeFailure.Unexpected(NOT_A_TABLE))
        val rows = page.rows.map { row -> row.obj?.let(::entryOf) }
        return Outcome.Success(
            HelmRevisionPage(
                entries = rows.filterNotNull().filter { namespace == null || it.namespace == namespace },
                unreadable = rows.count { it == null } + rows.count { it != null && namespace != null && it.namespace != namespace },
                more = page.continueToken != null,
                last = page.rows.lastOrNull()?.obj?.let { obj ->
                    val name = obj.name ?: return@let null
                    ObjectRef(GroupKind.SECRET, obj.namespace, name)
                },
            ),
        )
    }

    override suspend fun read(namespace: String, release: String, revision: Int): HelmStoredRead {
        if (!HelmLimits.isReleaseName(release) || revision < 1) return HelmStoredRead.Failed(KubeFailure.InvalidName(release))
        if (!HelmLimits.isNamespace(namespace)) return HelmStoredRead.Failed(KubeFailure.InvalidName(namespace))
        val name = HelmLimits.secretName(release, revision)
        val subject = RequestSubject("get", "", SECRETS.resource, namespace, name)
        val obj = when (val read = outcomeOf(subject, auth) { holder.get().get(SECRETS_REF.obj(name, namespace)) }) {
            is Outcome.Success -> read.value
            is Outcome.Failure ->
                return if (read.failure == KubeFailures.OVER_LIMIT) {
                    HelmStoredRead.Refused(HelmRefusal.TOO_LARGE)
                } else {
                    HelmStoredRead.Failed(read.failure)
                }
        }
        val entry = entryOf(obj)
        val uid = obj.uid
        if (entry == null || uid == null || entry.namespace != namespace || entry.release != release || entry.revision != revision ||
            (obj.raw["type"] as? JsonPrimitive)?.content != HelmLimits.SECRET_TYPE
        ) {
            return HelmStoredRead.Refused(HelmRefusal.NOT_STORAGE)
        }
        val stored = ((obj.raw["data"] as? JsonObject)?.get(HelmLimits.RELEASE_KEY) as? JsonPrimitive)
            ?.takeIf { it.isString }?.content
            ?: return HelmStoredRead.Refused(HelmRefusal.NOT_STORAGE)
        if (stored.length > MAX_API_CHARS) return HelmStoredRead.Refused(HelmRefusal.TOO_LARGE)
        val bytes = try {
            Base64.Default.decode(stored)
        } catch (_: IllegalArgumentException) {
            return HelmStoredRead.Refused(HelmRefusal.NOT_BASE64)
        }
        if (bytes.size > HelmLimits.MAX_STORED_BYTES) {
            bytes.fill(0)
            return HelmStoredRead.Refused(HelmRefusal.TOO_LARGE)
        }
        return HelmStoredRead.Stored(HelmStoredRelease(entry, uid, HelmPayload(bytes)))
    }

    override fun toString(): String = "KubeHelmStoragePort"

    private companion object {
        val SECRETS = GroupVersionResource("", "v1", "secrets")
        val SECRETS_REF = ResourceRef(SECRETS, namespaced = true)
        val METADATA = TableOptions(IncludeObject.METADATA)
        const val NOT_A_TABLE = "the server answered the list of Helm's Secrets without a table"
        const val NAME_LABEL = "name"
        const val VERSION_LABEL = "version"
        const val STATUS_LABEL = "status"
        const val MODIFIED_LABEL = "modifiedAt"

        /** The API's base64 of [HelmLimits.MAX_STORED_BYTES], padded. */
        const val MAX_API_CHARS = (HelmLimits.MAX_STORED_BYTES + 2) / 3 * 4

        /** The revision a storage Secret's name and labels agree on, or null when they do not, or it is none. */
        fun entryOf(obj: KubeObject): HelmRevisionEntry? {
            val (release, revision) = obj.name?.let(HelmLimits::parseSecretName) ?: return null
            val namespace = obj.namespace?.takeIf(HelmLimits::isNamespace) ?: return null
            val labels = obj.labels
            if (labels[HelmLimits.OWNER_LABEL] != HelmLimits.OWNER || labels[NAME_LABEL] != release ||
                labels[VERSION_LABEL] != revision.toString()
            ) {
                return null
            }
            val word = labels[STATUS_LABEL].orEmpty()
            val modifiedAt = labels[MODIFIED_LABEL]?.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toLongOrNull()
            return HelmRevisionEntry(namespace, release, revision, HelmStatus.of(word), word, modifiedAt)
        }
    }
}
