package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.descriptor.DescribedKind
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorInspection
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorInspector
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPreview
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTree
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.descriptor.StoredDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.TrustWrite
import io.github.johnnycube.pock8s.domain.descriptor.UserDescriptorStore
import io.github.johnnycube.pock8s.domain.descriptor.replacedBy
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlin.time.Instant

/**
 * The user's descriptor files in memory, as the database keeps them; [failure] makes every call throw. Each change
 * writes its lines to [log] first and changes nothing when the log throws, as one transaction would.
 */
class FakeUserDescriptorStore(
    initial: List<StoredDescriptor> = emptyList(),
    private val log: SecurityLog? = null,
) : UserDescriptorStore {
    private val rows = MutableStateFlow(initial)
    private var nextId = (initial.maxOfOrNull { it.id } ?: 0) + 1
    var failure: Exception? = null

    /** Runs inside [trust] after its checks and before its change, for a test of two trusts at once. */
    var duringTrust: (suspend () -> Unit)? = null

    /** The rows as they are, for assertions. */
    val files: List<StoredDescriptor> get() = rows.value

    override fun observe(): Flow<List<StoredDescriptor>> = rows.asStateFlow().map {
        failure?.let { throw it }
        it
    }

    override suspend fun all(): List<StoredDescriptor> {
        failure?.let { throw it }
        return rows.value
    }

    override suspend fun find(id: Long): StoredDescriptor? = all().firstOrNull { it.id == id }

    override suspend fun addPending(
        sha256: String,
        text: String,
        bytes: Int,
        describes: List<DescribedKind>,
        at: Instant,
        logged: (StoredDescriptor) -> SecurityEvent,
    ): StoredDescriptor {
        all().firstOrNull { it.sha256 == sha256 }?.let { return it }
        val row = StoredDescriptor(nextId, sha256, text, bytes, at, DescriptorTrust.PENDING, describes)
        log?.record(logged(row))
        nextId++
        rows.value += row
        return row
    }

    override suspend fun trust(
        id: Long,
        sha256: String,
        at: Instant,
        expected: Set<Long>,
        logged: (replaced: List<StoredDescriptor>) -> List<SecurityEvent>,
    ): TrustWrite {
        val row = all().firstOrNull { it.id == id && it.sha256 == sha256 && it.trust == DescriptorTrust.PENDING }
            ?: return TrustWrite.NotPending
        val replaced = replacedBy(row, rows.value)
        if (replaced.mapTo(HashSet()) { it.id } != expected) return TrustWrite.Changed
        duringTrust?.invoke()
        // The checks again, as the database would after the other transaction ended: one of two trusts wins.
        if (rows.value.none { it.id == id && it.trust == DescriptorTrust.PENDING }) return TrustWrite.NotPending
        if (replacedBy(row, rows.value).mapTo(HashSet()) { it.id } != expected) return TrustWrite.Changed
        logged(replaced).forEach { log?.record(it) }
        val gone = replaced.mapTo(HashSet()) { it.id }
        rows.value = rows.value.filterNot { it.id in gone }.map {
            if (it.id == row.id) it.copy(trust = DescriptorTrust.TRUSTED, trustedAt = at) else it
        }
        return TrustWrite.Done(replaced)
    }

    override suspend fun remove(id: Long, logged: (StoredDescriptor) -> SecurityEvent): StoredDescriptor? {
        val row = all().firstOrNull { it.id == id } ?: return null
        log?.record(logged(row))
        rows.value = rows.value.filterNot { it.id == id }
        return row
    }
}

/**
 * Inspects by script: each tree's `name` and `kind` fields (as [UserDescriptorFixtures.tree] writes them) become a
 * preview; [answer] replaces that when set.
 */
class FakeDescriptorInspector(var answer: DescriptorInspection? = null) : DescriptorInspector {
    var calls: Int = 0
        private set

    override fun inspect(trees: List<DescriptorTree>): DescriptorInspection {
        calls++
        answer?.let { return it }
        return DescriptorInspection.Read(
            trees.mapIndexed { index, tree ->
                val name = (tree.content["name"] as? FieldNode.Text)?.value ?: "d$index"
                val kind = (tree.content["kind"] as? FieldNode.Text)?.value ?: "Widget"
                DescriptorPreview(index, name, GroupKind("example.com", kind), columns = listOf("Ready"), healthRules = 1)
            },
        )
    }
}

object UserDescriptorFixtures {
    /** A tree [FakeDescriptorInspector] reads as descriptor [name] for `example.com/[kind]`. */
    fun tree(name: String, kind: String = "Widget"): DescriptorTree =
        DescriptorTree(FieldNode.Fields(listOf(Field("name", FieldNode.Text(name)), Field("kind", FieldNode.Text(kind)))))
}
