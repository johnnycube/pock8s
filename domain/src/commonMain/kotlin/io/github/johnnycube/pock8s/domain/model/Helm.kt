package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What reading Helm releases may cost and hold (backlog M7-5). A release is kept in one Secret of
 * type `helm.sh/release.v1` per revision (Helm's Secret driver, the default of Helm 3 and Helm 4): its value `release` is
 * the release as JSON, gzipped and base64 encoded once more by Helm, inside the API's own base64.
 */
object HelmLimits {
    /** Largest `release` value read, as Helm stored it (its base64 text): 1 MiB. etcd keeps an object below 1.5 MiB. */
    const val MAX_STORED_BYTES: Int = 1024 * 1024

    /** Largest release JSON once inflated: 8 MiB. Inflating stops at this size, so a gzip bomb costs no more. */
    const val MAX_INFLATED_BYTES: Int = 8 * 1024 * 1024

    /** Deepest nesting of objects and arrays in a release's JSON. Values and chart defaults are the deep parts. */
    const val MAX_JSON_DEPTH: Int = 128

    /** Most JSON values (objects, arrays, strings, numbers, literals) in a release's JSON. */
    const val MAX_JSON_ELEMENTS: Int = 200_000

    /**
     * Longest text a reveal shows: the values and the chart's defaults as rendered YAML, and the notes, each at most 1 Mi
     * characters. The values are rendered with a bound (indentation grows with depth), and rendering stops at this size.
     */
    const val MAX_REVEALED_CHARS: Int = 1024 * 1024

    /** Most storage Secrets one list reads, as one page that never follows the continue token. */
    const val MAX_LISTED: Int = 500

    /** Longest release name Helm accepts. */
    const val MAX_RELEASE_NAME: Int = 53

    /** The type of a storage Secret of the Secret driver. */
    const val SECRET_TYPE: String = "helm.sh/release.v1"

    /** The label every storage Secret carries (`owner=helm`), and the list's label selector. */
    const val OWNER_LABEL: String = "owner"
    const val OWNER: String = "helm"

    /** The beginning of a storage Secret's name: `sh.helm.release.v1.<release>.v<revision>`. */
    const val SECRET_PREFIX: String = "sh.helm.release.v1."

    /** The key of the Secret's value that holds the release. */
    const val RELEASE_KEY: String = "release"

    /** Where the release stands in its storage Secret, for a reveal (`data.release`). */
    val RELEASE_PATH: ObjectPath = ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Key(RELEASE_KEY)))

    private val RELEASE_NAME = Regex("[a-z0-9]([-a-z0-9]*[a-z0-9])?(\\.[a-z0-9]([-a-z0-9]*[a-z0-9])?)*")

    private val NAMESPACE = Regex("[a-z0-9]([-a-z0-9]*[a-z0-9])?")

    /** Whether [name] is a namespace name Kubernetes accepts (a DNS-1123 label). */
    fun isNamespace(name: String): Boolean = name.length in 1..63 && NAMESPACE.matches(name)

    /** Whether [name] is a release name Helm accepts, so a storage Secret's name can be built from it without surprise. */
    fun isReleaseName(name: String): Boolean = name.length in 1..MAX_RELEASE_NAME && RELEASE_NAME.matches(name)

    /** The name of the storage Secret of [release] at [revision]. */
    fun secretName(release: String, revision: Int): String = "$SECRET_PREFIX$release.v$revision"

    /** The release and revision a storage Secret's [name] stands for, or null when it is no such name. */
    fun parseSecretName(name: String): Pair<String, Int>? {
        if (!name.startsWith(SECRET_PREFIX)) return null
        val rest = name.removePrefix(SECRET_PREFIX)
        val dot = rest.lastIndexOf(".v")
        if (dot <= 0) return null
        val release = rest.substring(0, dot)
        val revision = rest.substring(dot + 2).takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } && it[0] != '0' }
            ?.toIntOrNull() ?: return null
        return if (isReleaseName(release)) release to revision else null
    }
}

/** A release's status as Helm writes it; [OTHER] for a word this app does not know. Text from a cluster. */
enum class HelmStatus(val word: String) {
    UNKNOWN("unknown"),
    DEPLOYED("deployed"),
    UNINSTALLED("uninstalled"),
    SUPERSEDED("superseded"),
    FAILED("failed"),
    UNINSTALLING("uninstalling"),
    PENDING_INSTALL("pending-install"),
    PENDING_UPGRADE("pending-upgrade"),
    PENDING_ROLLBACK("pending-rollback"),
    OTHER(""),
    ;

    companion object {
        fun of(word: String?): HelmStatus = entries.firstOrNull { it != OTHER && it.word == word } ?: OTHER
    }
}

/**
 * One revision of a release, as its storage Secret's name and labels say it: no value of the Secret was read. [modifiedAt]
 * is the label `modifiedAt` (Unix seconds), which Helm writes since 3.x; null when it is missing or no number.
 */
data class HelmRevisionEntry(
    val namespace: String,
    val release: String,
    val revision: Int,
    val status: HelmStatus,
    /** The label as written, for a status of [HelmStatus.OTHER]. Text from a cluster. */
    val statusWord: String,
    val modifiedAt: Long?,
) {
    /** The storage Secret of this revision. */
    val secret: ObjectRef get() = ObjectRef(GroupKind.SECRET, namespace, HelmLimits.secretName(release, revision))
}

/**
 * One page of storage Secrets, by their labels only. [unreadable] counts Secrets labelled
 * `owner=helm` whose name or labels do not make a revision: they are counted, not hidden silently. [more] is true when the
 * server holds more than the page.
 */
data class HelmRevisionPage(
    val entries: List<HelmRevisionEntry>,
    val unreadable: Int = 0,
    val more: Boolean = false,
    /**
     * The last Secret of the answer, in the server's order (by namespace, then by name as bytes), readable or not; null for
     * an empty page. When the page is cut, a release whose Secrets may sort after it can have revisions the page lacks.
     */
    val last: ObjectRef? = null,
)

/**
 * A release in the list: its newest revision and how many revisions the page holds of it. [mayBeIncomplete] when the list
 * was cut where this release's Secrets may go on: its newest revision may be missing (names sort `v10` before `v2`).
 */
data class HelmReleaseSummary(val latest: HelmRevisionEntry, val revisions: Int, val mayBeIncomplete: Boolean = false) {
    val namespace: String get() = latest.namespace
    val name: String get() = latest.release
}

/** The releases of a namespace (or of all), newest revision of each, sorted by namespace and name. */
data class HelmReleaseList(val releases: List<HelmReleaseSummary>, val unreadable: Int = 0, val more: Boolean = false)

/**
 * The bytes of a storage Secret's `release` value, as Helm stored them (its base64 text, the API's base64 already
 * removed). Hostile input: only the decoder reads it. [wipe] zeroes the bytes once they are decoded. Never in a
 * `toString`.
 */
class HelmPayload(bytes: ByteArray) {
    private var held: ByteArray? = bytes

    /** The bytes, or null once wiped. The decoder's; nobody else reads them. */
    fun bytes(): ByteArray? = held

    val size: Int get() = held?.size ?: 0

    fun wipe() {
        held?.fill(0)
        held = null
    }

    override fun toString(): String = "HelmPayload($size bytes)"
}

/** Why a release was not decoded. None of them carries a byte of the payload. */
enum class HelmRefusal {
    /** The Secret is no storage Secret of Helm: its type, its labels or its name do not say the same release. */
    NOT_STORAGE,

    /** The stored value is larger than [HelmLimits.MAX_STORED_BYTES]. */
    TOO_LARGE,

    /** The stored value is not Helm's base64. */
    NOT_BASE64,

    /** The gzip stream is broken or cut short. */
    BAD_GZIP,

    /** The release inflates beyond [HelmLimits.MAX_INFLATED_BYTES]: inflating stopped there. */
    INFLATED_TOO_LARGE,

    /** The release is not JSON. */
    NOT_JSON,

    /** The JSON is deeper than [HelmLimits.MAX_JSON_DEPTH] or has more than [HelmLimits.MAX_JSON_ELEMENTS] values. */
    TOO_COMPLEX,

    /** The values or the notes would show more than [HelmLimits.MAX_REVEALED_CHARS]: rendering stopped there. */
    REVEAL_TOO_LARGE,

    /** The JSON is no Helm release: a field is missing or of the wrong type. */
    NOT_A_RELEASE,

    /** The release's name, namespace or revision differ from the Secret's. Shown as neither. */
    MISMATCH,
}

/** The chart of a release, from its metadata. Text from a cluster. */
data class HelmChart(val name: String, val version: String, val appVersion: String?)

/** A hook of a release: what it is, never its manifest (a hook can be a Secret, and Helm keeps its text unsealed). */
data class HelmHook(val name: String, val kind: String, val path: String, val events: List<String>)

/**
 * A release as the decoder read it, before the domain sealed its manifest. [manifest] holds the rendered Secrets of the
 * chart in clear text: only `ReadHelmRelease` reads it, and hands it to the seal at once. The user's values and the notes
 * are not in it, only whether there are any ([hasValues], [hasNotes]): both may hold secrets and are read through a reveal
 * (`RevealHelmValues`). Never in a `toString`.
 */
class DecodedHelmRelease(
    val name: String,
    val namespace: String,
    val revision: Int,
    val status: HelmStatus,
    val statusWord: String,
    val chart: HelmChart,
    val description: String,
    /** The times as Helm wrote them (RFC 3339); empty when it wrote none. */
    val firstDeployed: String,
    val lastDeployed: String,
    val deleted: String,
    /** Whether the chart rendered notes (`helm get notes`). */
    val hasNotes: Boolean,
    val hooks: List<HelmHook>,
    /** Whether the user set values at install or upgrade (`helm get values`). */
    val hasValues: Boolean,
    /** Helm 4 only: `csa` or `ssa`, how the release was applied. Null from Helm 3. */
    val applyMethod: String?,
    val manifest: String,
) {
    override fun toString(): String = "DecodedHelmRelease($namespace/$name v$revision, ${manifest.length} chars of manifest)"
}

/** What decoding a release gave. */
sealed interface HelmDecoding {
    class Decoded(val release: DecodedHelmRelease) : HelmDecoding {
        override fun toString(): String = "Decoded($release)"
    }

    data class Refused(val refusal: HelmRefusal) : HelmDecoding
}

/**
 * What a reveal shows of a release, as the decoder read it: the user's values (`config`) as YAML, the notes, and the chart's
 * default values (`chart.values`) as YAML, each at most [HelmLimits.MAX_REVEALED_CHARS], and whose release they are, which
 * the reveal checks against the Secret it read. [defaults] is null when the chart's defaults would be longer than that: the
 * values and the notes are shown all the same. Never in a `toString`.
 */
sealed interface HelmValuesDecoding {
    class Decoded(
        val name: String,
        val namespace: String,
        val revision: Int,
        val text: String,
        val notes: String,
        val defaults: String? = "",
    ) : HelmValuesDecoding {
        override fun toString(): String = "Decoded($namespace/$name v$revision, hidden)"
    }

    data class Refused(val refusal: HelmRefusal) : HelmValuesDecoding
}

/** A storage Secret as the gateway read it: one GET, its labels checked, the value not yet decoded. */
class HelmStoredRelease(val entry: HelmRevisionEntry, val uid: String, val payload: HelmPayload) {
    override fun toString(): String = "HelmStoredRelease(${entry.secret.name}, $payload)"
}

/** What reading one storage Secret gave. */
sealed interface HelmStoredRead {
    class Stored(val release: HelmStoredRelease) : HelmStoredRead {
        override fun toString(): String = "Stored($release)"
    }

    data class Refused(val refusal: HelmRefusal) : HelmStoredRead

    data class Failed(val failure: KubeFailure) : HelmStoredRead
}

/**
 * A release's manifest for the viewer: [Sealed] with every value of its `v1` Secrets replaced by a token whose value is
 * gone ([sealedValues] of them were sealed), or [Withheld] when the seal could not be sure of every value, with why.
 */
sealed interface HelmManifest {
    data class Sealed(val text: String, val sealedValues: Int) : HelmManifest

    /** [problem] is why the seal refused the text, or null when sealing failed (the cluster, or a seal that was not right). */
    data class Withheld(val problem: ManifestProblem.Kind?) : HelmManifest
}

/** A release as a screen shows it (M7-5): decoded, its manifest sealed, its values behind a reveal. */
data class HelmRelease(
    val entry: HelmRevisionEntry,
    /** The uid of the storage Secret read: a reveal of the values is asked for this one. */
    val uid: String,
    val chart: HelmChart,
    val description: String,
    val firstDeployed: String,
    val lastDeployed: String,
    val deleted: String,
    /** Whether there are notes; they show only through the reveal, with the values. */
    val hasNotes: Boolean,
    val hooks: List<HelmHook>,
    val hasValues: Boolean,
    val applyMethod: String?,
    val manifest: HelmManifest,
    /** Who applies this release, as its objects' labels say; null when none is seen or the manifest was withheld. */
    val owner: HelmOwner? = null,
) {
    /**
     * The command to roll back to this revision, for the user to copy: the app sends no rollback.
     * Release and namespace are validated names, quoted all the same, as text from a cluster pasted into a shell.
     */
    val rollbackCommand: String get() = "helm rollback '${entry.release}' ${entry.revision} --namespace '${entry.namespace}'"
}

/**
 * A GitOps tool that applies a release, as the labels and annotations of the release's objects say it:
 * a relation the screen shows, read-only. Read from the sealed manifest only, so no value of a Secret can pass
 * for one. Text from a cluster, each a checked name.
 */
sealed interface HelmOwner {
    /** Flux's helm-controller: every object carries `helm.toolkit.fluxcd.io/name` and `/namespace` of its HelmRelease. */
    data class Flux(val namespace: String, val name: String) : HelmOwner {
        val ref: ObjectRef get() = ObjectRef(KIND, namespace, name)

        companion object {
            val KIND: GroupKind = GroupKind("helm.toolkit.fluxcd.io", "HelmRelease")
        }
    }

    /**
     * Argo CD: its tracking annotation `argocd.argoproj.io/tracking-id` or its label `argocd.argoproj.io/instance` names the
     * Application. [namespace] is known only when the name has Argo CD's `<namespace>_<name>` form; the Application of a
     * plain name lives in Argo CD's own namespace, which the objects do not name.
     */
    data class ArgoCd(val application: String, val namespace: String?) : HelmOwner
}

/** What reading only the chart of a revision gave, for a row of the release list (`ReadHelmRelease.chart`). */
sealed interface HelmChartRead {
    data class Read(val chart: HelmChart) : HelmChartRead

    data class Refused(val refusal: HelmRefusal) : HelmChartRead

    data class Failed(val failure: KubeFailure) : HelmChartRead
}

/** What reading a release gave. */
sealed interface HelmReleaseRead {
    data class Read(val release: HelmRelease) : HelmReleaseRead

    data class Refused(val refusal: HelmRefusal) : HelmReleaseRead

    data class Failed(val failure: KubeFailure) : HelmReleaseRead
}

/**
 * A release's values, notes and chart defaults, read for a reveal (M7-5; M4-12): the user's values,
 * the notes and the chart's default values of one revision, under a grant for its storage Secret. Only `RevealHelmValues`
 * makes one. Like a [RevealedValue], [text], [notes] and [defaults] return null once the grant stopped holding, and its own
 * copies of the characters are overwritten when the grant ends; the strings it returned, the decoder's text and tree and
 * the response body are not. Never in a `toString`, equal only to itself.
 */
class RevealedHelmValues private constructor(
    private val grant: RevealGrant,
    text: String,
    notes: String,
    defaults: String?,
) {
    private val heldText = MutableStateFlow<CharArray?>(text.toCharArray())
    private val heldNotes = MutableStateFlow<CharArray?>(notes.toCharArray())
    private val heldDefaults = MutableStateFlow<CharArray?>(defaults?.toCharArray())

    /** Whether the chart's defaults were too long to show ([HelmLimits.MAX_REVEALED_CHARS]); the rest is shown. */
    val defaultsTooLarge: Boolean = defaults == null

    /** The values as YAML, or null once the reveal ended. Text from a cluster: draw it as untrusted text. */
    fun text(): String? = shown(heldText)

    /** The notes as Helm rendered them (empty when there are none), or null once the reveal ended. Text from a cluster. */
    fun notes(): String? = shown(heldNotes)

    /**
     * The chart's default values as YAML, or null once the reveal ended or when they were too long ([defaultsTooLarge]).
     * They are the chart's, not the user's, but a chart may carry a default password: behind the same reveal.
     */
    fun defaults(): String? = shown(heldDefaults)

    private fun shown(held: MutableStateFlow<CharArray?>): String? {
        if (!grant.holds()) {
            wipe()
            return null
        }
        return held.value?.concatToString()
    }

    /** Whether these values were read under [grant]. */
    fun readUnder(grant: RevealGrant): Boolean = this.grant === grant

    internal fun wipe() {
        for (held in listOf(heldText, heldNotes, heldDefaults)) {
            val chars = held.value ?: continue
            held.value = null
            chars.fill('\u0000')
        }
    }

    override fun toString(): String = "RevealedHelmValues(hidden)"

    internal companion object {
        /** Values, notes and defaults read under [grant], held by it: the grant's end wipes them. */
        fun of(grant: RevealGrant, text: String, notes: String, defaults: String?): RevealedHelmValues =
            RevealedHelmValues(grant, text, notes, defaults).also { values -> grant.holdWipe(values::wipe) }
    }
}

/** What revealing a release's values gave. */
sealed interface HelmValuesRead {
    class Shown(val values: RevealedHelmValues) : HelmValuesRead {
        override fun toString(): String = "Shown($values)"
    }

    /** The read of the storage Secret under the grant did not show its value; why, as the Secret's reveal says it. */
    data class NotRead(val read: SecretValueRead) : HelmValuesRead

    /** The Secret's value was read but is no release of the grant's Secret; nothing is shown. */
    data class Refused(val refusal: HelmRefusal) : HelmValuesRead
}
