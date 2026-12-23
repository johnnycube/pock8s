package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.app.descriptor.PackRig.Companion.kindWord
import io.github.johnnycube.pock8s.descriptors.RelationSource
import io.github.johnnycube.pock8s.descriptors.ResourceDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlin.test.fail
import kotlin.time.Duration.Companion.seconds

/**
 * kubectl as the oracle of a pack on a live install (M6-3): one object read through the real gateway (its list row with
 * the kept subtrees, and its detail) into the real engine, and every column, the health, every section field and every
 * relation compared with what `kubectl get -o jsonpath` says of the same path at the same resourceVersion. Every target
 * must exist, found by the gateway's lookup and by kubectl, except the ones a test names as missing on purpose (an
 * issuer's CA Secret that was never made), which both must not find. A cluster-scoped kind is read without a namespace,
 * and a target of a kind kubectl's `api-resources` lists as cluster-scoped is expected without one, as the detail looks
 * it up. Shared by [LivePacksTest], [LiveCertManagerPackTest], [LiveCloudNativePgPackTest] and [LiveArgoCdPackTest].
 */
internal class LivePackOracle(private val cluster: LiveFluxCluster, private val rig: PackRig) {
    /**
     * One object read by the gateway and the engine, and by kubectl at the same resourceVersion: a read while the object
     * changed between the two is read again. [health] is the state the test made, null for an object no rule of its
     * descriptor matches (the generic view's).
     */
    suspend fun compare(
        session: ClusterSession,
        type: ResourceType,
        namespace: String?,
        name: String,
        health: HealthState?,
        missing: Set<ObjectRef> = emptySet(),
    ) {
        val kind = type.gvk.groupKind
        var problems: List<String> = emptyList()
        repeat(ATTEMPTS) { attempt ->
            if (attempt > 0) delay(2.seconds)
            problems = differences(session, type, rig.descriptor(kind), namespace, name, health, missing)
            if (problems.isEmpty()) return
        }
        fail("${kind.kind} $name differs from kubectl:\n${problems.joinToString("\n")}")
    }

    private suspend fun differences(
        session: ClusterSession,
        type: ResourceType,
        descriptor: ResourceDescriptor,
        namespace: String?,
        name: String,
        health: HealthState?,
        missing: Set<ObjectRef>,
    ): List<String> {
        val kind = type.gvk.groupKind
        val version = type.gvk.version
        val ref = ObjectRef(kind, namespace, name)
        val detail = session.resources.observe(ref).filterIsInstance<ObjectState.Ready>().first().detail
        val reading = rig.runtime.readObject(kind, version, detail.content)
        val scope = if (namespace == null) NamespaceScope.ClusterWide else NamespaceScope.Named(namespace)
        val row = session.resources.watchTable(type, scope, keep = rig.runtime.keep(kind, version))
            .mapNotNull { state -> (state as? ListState.Ready)?.table?.rows?.firstOrNull { it.ref.name == name } }
            .first()
        val rowReading = rig.runtime.read(kind, version, row.kept ?: fail("$name: the row kept nothing"))

        // kubectl reads every path of the descriptor in one call, each on a line of its own, after the resourceVersion.
        val paths = (
            descriptor.columns.map { it.path.expression } +
                descriptor.health.flatMap { rule -> PackRig.conditionPaths(rule.condition) } +
                descriptor.sections.flatMap { section -> section.entries.map { it.path.expression } }
            ).distinct()
        val lines = jsonpath(kind, namespace, name, (listOf(".metadata.resourceVersion") + paths).joinToString(NEWLINE) { "{$it}" })
            .split('\n')
        if (lines.first() != detail.resourceVersion || row.resourceVersion != detail.resourceVersion) {
            return listOf("changed while read: ${lines.first()}, ${detail.resourceVersion}, ${row.resourceVersion}")
        }
        val oracle = paths.zip(lines.drop(1) + List(paths.size) { "" }).toMap()

        val problems = mutableListOf<String>()
        fun check(what: String, engine: Any?, kubectl: Any?) {
            if (engine != kubectl) problems += "$what: engine '$engine', kubectl '$kubectl'"
        }
        check("the row's reading", rowReading.cells to rowReading.health, reading.cells to reading.health)
        descriptor.columns.forEachIndexed { index, column ->
            check("column ${column.name}", reading.cells[index], oracle.getValue(column.path.expression))
        }
        val now = rig.clock.now()
        check("health", reading.health, PackRig.expectedHealth(descriptor, now) { oracle.getValue(it).ifEmpty { null } })
        check("the state made", reading.health, health)
        descriptor.sections.forEachIndexed { s, section ->
            section.entries.forEachIndexed { e, field ->
                check("${section.name} / ${field.label}", reading.sections[s].entries[e].value, oracle.getValue(field.path.expression))
            }
        }
        problems += relations(session, descriptor, kind, namespace, name, reading, missing)
        return problems
    }

    /**
     * Each relation's references as kubectl reads the same path, and each target found by the gateway's lookup and by
     * kubectl, or by neither when it is one of [missing]. A reference of a kind the relation does not declare is no
     * target, for the engine and the oracle alike. A reference without a kind is of the relation's `defaultKind`.
     */
    private suspend fun relations(
        session: ClusterSession,
        descriptor: ResourceDescriptor,
        kind: GroupKind,
        namespace: String?,
        name: String,
        reading: ComfortReading,
        missing: Set<ObjectRef>,
    ): List<String> {
        val problems = mutableListOf<String>()

        /** A target as the detail looks it up: without a namespace when kubectl says its kind is cluster-scoped. */
        fun word(of: GroupKind, at: String?, named: String) = "${kindWord(of)} ${(if (of in clusterScoped) null else at).orEmpty()}/$named"
        descriptor.relations.forEachIndexed { index, relation ->
            val read = reading.relations[index]
            val path = relation.source.path.expression
            // The targets kubectl reads, and how many references there are, undeclared kinds included.
            val (expected, count) = when (relation.source) {
                is RelationSource.FluxInventory -> {
                    val ids = jsonpath(kind, namespace, name, "{$path[*].id}").split(' ').filter { it.isNotEmpty() }
                    // `<namespace>_<name>_<group>_<kind>`, as cli-utils writes it.
                    ids.map { id ->
                        val parts = id.split('_')
                        word(GroupKind(parts[parts.size - 2], parts.last()), parts.first(), parts[1])
                    } to ids.size
                }
                is RelationSource.ByName -> {
                    // The name read, and the relation's fixed suffix after it (CloudNativePG's `<cluster>-rw`).
                    val target = jsonpath(kind, namespace, name, "{$path}")
                    val suffix = (relation.source as? RelationSource.ByName)?.suffix.orEmpty()
                    if (target.isEmpty()) {
                        emptyList<String>() to 0
                    } else {
                        listOf(word(relation.kinds.single(), namespace, target + suffix)) to 1
                    }
                }
                else -> {
                    // One line per reference: name, kind, apiVersion, group, namespace. The name first, as the output is
                    // trimmed: an empty field before it (a reference without a kind) would lose its tab.
                    val fields = listOf("name", "kind", "apiVersion", "group", "namespace")
                    val template = if (relation.source is RelationSource.Refs) {
                        "{range $path[*]}${fields.joinToString(TAB) { "{.$it}" }}$NEWLINE{end}"
                    } else {
                        fields.joinToString(TAB) { "{$path.$it}" }
                    }
                    val lines = jsonpath(kind, namespace, name, template).split('\n').filter { it.isNotBlank() }
                    lines.mapNotNull { line ->
                        val (refName, refKind, apiVersion, group, refNamespace) = (
                            line.split('\t') + List(fields.size) {
                                ""
                            }
                            ).take(fields.size)
                        var refGroup = if (apiVersion.isNotEmpty()) apiVersion.substringBefore('/', "") else group.ifEmpty { null }
                        // cert-manager's issuerRef: no kind is an Issuer, no group cert-manager.io.
                        val default = relation.defaultKind
                        if (default != null && (refKind.isEmpty() || refGroup == "")) refGroup = refGroup?.ifEmpty { null } ?: default.group
                        val wanted = refKind.ifEmpty { default?.kind.orEmpty() }
                        relation.kinds.singleOrNull { it.kind == wanted && (refGroup == null || it.group == refGroup) }
                            ?.let { word(it, refNamespace.ifEmpty { namespace }, refName) }
                    } to lines.size
                }
            }
            val targets = read.refs.filterIsInstance<RelationRef.Target>()
                .map { ObjectRef(it.kind, if (it.kind in clusterScoped) null else it.namespace, it.name) }
            val engine = targets.map { word(it.kind, it.namespace, it.name) }
            if (engine != expected || read.total != count) {
                problems += "relation ${relation.name}: engine $engine of ${read.total}, kubectl $expected"
            }
            val answers = session.resources.lookup(targets)
            for (ref in targets) {
                val scope = ref.namespace?.let { listOf("-n", it) }.orEmpty()
                val found = cluster.kubectl(
                    *(listOf("get", kindWord(ref.kind), ref.name) + scope + listOf("--ignore-not-found", "-o", "name")).toTypedArray(),
                ).isNotEmpty()
                // Every target exists, but one the test names as missing on purpose: for the lookup and kubectl alike.
                val wanted = if (ref in missing) LookupAnswer.NotFound else LookupAnswer.Found
                val answer = answers[ref]
                if (answer != wanted || found != (wanted == LookupAnswer.Found)) {
                    problems += "relation ${relation.name}: ${word(ref.kind, ref.namespace, ref.name)} is $answer, " +
                        "kubectl finds ${if (found) "it" else "nothing"}, expected $wanted"
                }
            }
        }
        return problems
    }

    /**
     * The kinds the cluster serves cluster-scoped, by kubectl: `api-resources` without headers, read from the right, as
     * the short names may be empty (`APIVERSION NAMESPACED KIND`).
     */
    private val clusterScoped: Set<GroupKind> by lazy {
        cluster.kubectl("api-resources", "--namespaced=false", "--no-headers").lines().filter { it.isNotBlank() }.map { line ->
            val words = line.trim().split(Regex("\\s+"))
            GroupKind(words[words.size - 3].substringBeforeLast('/', ""), words.last())
        }.toSet()
    }

    /**
     * `kubectl get -o jsonpath` of one object, in [namespace] or cluster-wide. With [missingIsEmpty] an object that does not
     * exist (yet) gives an empty text instead of failing.
     */
    fun jsonpath(kind: GroupKind, namespace: String?, name: String, template: String, missingIsEmpty: Boolean = false): String {
        val scope = namespace?.let { listOf("-n", it) }.orEmpty()
        val missing = if (missingIsEmpty) listOf("--ignore-not-found") else emptyList()
        return cluster.kubectl(*(listOf("get", kindWord(kind), name) + scope + missing + listOf("-o", "jsonpath=$template")).toTypedArray())
    }

    companion object {
        const val ATTEMPTS = 5
        const val NEWLINE = "{\"\\n\"}"
        const val TAB = "{\"\\t\"}"
    }
}
