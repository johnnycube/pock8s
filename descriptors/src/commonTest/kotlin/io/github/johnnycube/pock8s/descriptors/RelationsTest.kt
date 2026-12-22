package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import io.github.johnnycube.pock8s.domain.descriptor.RelationReading
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.descriptor.SectionField
import io.github.johnnycube.pock8s.domain.descriptor.SectionReading
import io.github.johnnycube.pock8s.domain.descriptor.SourcedTree
import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val SOURCE = GroupKind("source.toolkit.fluxcd.io", "GitRepository")
private val OCI = GroupKind("source.toolkit.fluxcd.io", "OCIRepository")
private val DEPLOYMENT = GroupKind("apps", "Deployment")
private val CONFIG_MAP = GroupKind("", "ConfigMap")

private fun descriptor(relations: String, sections: String = "") = """
    {"apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1", "kind": "ResourceDescriptor",
     "metadata": {"name": "ks"},
     "spec": {"match": {"group": "kustomize.toolkit.fluxcd.io", "kind": "Kustomization"},
              "drill": {"inventory": ".status.inventory.entries"},
              $sections
              "relations": $relations}}
""".trimIndent()

private val fluxRelations = """
    [{"name": "Source", "ref": ".spec.sourceRef",
      "kinds": [{"group": "source.toolkit.fluxcd.io", "kind": "GitRepository"},
                {"group": "source.toolkit.fluxcd.io", "kind": "OCIRepository"}]},
     {"name": "Inventory", "fluxInventory": ".status.inventory.entries",
      "kinds": [{"group": "apps", "kind": "Deployment"}, {"group": "", "kind": "ConfigMap"}, {"group": "", "kind": "Secret"},
                {"group": "rbac.authorization.k8s.io", "kind": "ClusterRole"}]},
     {"name": "Parts", "refs": ".spec.parts", "kinds": [{"group": "", "kind": "ConfigMap"}]}]
""".trimIndent()

private fun obj(spec: String = "{}", status: String = "{}") = node(
    Json.parseToJsonElement(
        """{"apiVersion": "kustomize.toolkit.fluxcd.io/v1", "kind": "Kustomization",
            "metadata": {"name": "web", "namespace": "shop"}, "spec": $spec, "status": $status}""",
    ),
) as FieldNode.Fields

/** Relations as a detail reads them (0.5 design, section 4): fixed shapes, declared kinds, a bounded number of references. */
class RelationsTest {
    private val kind = GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization")
    private val runtime = DescriptorsRuntime()

    private fun load(text: String = descriptor(fluxRelations)) {
        runtime.load(listOf(SourcedTree.Read("pack", 0, treeOf(text))), emptyList())
    }

    private fun relations(content: FieldNode.Fields): List<RelationReading> = runtime.readObject(kind, "v1", content).relations

    @Test
    fun aReferenceNamesOneOfTheDeclaredKindsInTheObjectsNamespace() {
        load()
        val read = relations(obj(spec = """{"sourceRef": {"kind": "GitRepository", "name": "repo"}}"""))
        assertEquals(RelationReading("Source", listOf(RelationRef.Target(SOURCE, "shop", "repo")), total = 1), read[0])
        val elsewhere = relations(
            obj(
                spec = """{"sourceRef": {"apiVersion": "source.toolkit.fluxcd.io/v1beta2", "kind": "OCIRepository",""" +
                    """ "name": "r", "namespace": "flux"}}""",
            ),
        )
        assertEquals(listOf(RelationRef.Target(OCI, "flux", "r")), elsewhere[0].refs)
    }

    /** The reviewer's plant "a kind from data outside `kinds`": shown as the data's word, never a target. */
    @Test
    fun aKindTheRelationDoesNotDeclareIsNotAllowedAndNeverATarget() {
        load()
        val foreign = relations(obj(spec = """{"sourceRef": {"kind": "ConfigMap", "name": "settings"}}"""))
        assertEquals(listOf(RelationRef.NotAllowed("ConfigMap")), foreign[0].refs)
        // A reference shaped like a Secret is seen as its metadata only, like any Secret in an object: no target either.
        val secret = relations(obj(spec = """{"sourceRef": {"kind": "Secret", "name": "token"}}"""))
        assertEquals(listOf(RelationRef.Unreadable), secret[0].refs)
        // The right kind name in another group is another kind.
        val otherGroup =
            relations(obj(spec = """{"sourceRef": {"apiVersion": "evil.example.com/v1", "kind": "GitRepository", "name": "r"}}"""))
        assertEquals(listOf(RelationRef.NotAllowed("GitRepository.evil.example.com")), otherGroup[0].refs)
        // An inventory entry of an undeclared kind, and of a declared kind name in the wrong group.
        val inventory = relations(
            obj(
                status = """{"inventory": {"entries": [{"id": "shop_x_rbac.authorization.k8s.io_RoleBinding"},""" +
                    """ {"id": "shop_y_evil_Deployment"}]}}""",
            ),
        )
        assertEquals(
            listOf(RelationRef.NotAllowed("RoleBinding.rbac.authorization.k8s.io"), RelationRef.NotAllowed("Deployment.evil")),
            inventory[1].refs,
        )
        val long = relations(obj(spec = """{"sourceRef": {"kind": "${"K".repeat(500)}", "name": "r"}}"""))[0].refs.single()
        assertEquals(RelationRef.MAX_KIND_TEXT, assertIs<RelationRef.NotAllowed>(long).kind.length)
    }

    @Test
    fun aFluxInventoryIdNamesNamespaceNameGroupAndKind() {
        load()
        val read = relations(
            obj(
                status = """{"inventory": {"entries": [
                    {"id": "shop_web_apps_Deployment", "v": "v1"},
                    {"id": "shop_settings__ConfigMap", "v": "v1"},
                    {"id": "shop_token__Secret", "v": "v1"},
                    {"id": "not-an-id"},
                    {"id": "shop_a_b_c_d"},
                    {"v": "v1"},
                    {"id": "_system__controller__foo_rbac.authorization.k8s.io_ClusterRole"},
                    {"id": "_ns1__Namespace"}]}}""",
            ),
        )[1]
        assertEquals(
            listOf(
                RelationRef.Target(DEPLOYMENT, "shop", "web"),
                RelationRef.Target(CONFIG_MAP, "shop", "settings"),
                RelationRef.Target(GroupKind.SECRET, "shop", "token"),
                RelationRef.Unreadable,
                RelationRef.Unreadable,
                RelationRef.Unreadable,
                // cli-utils writes a colon of a name as `__`; a cluster-wide object has an empty namespace.
                RelationRef.Target(GroupKind("rbac.authorization.k8s.io", "ClusterRole"), null, "system:controller:foo"),
                // The core group is empty: a Namespace, which this relation does not declare.
                RelationRef.NotAllowed("Namespace"),
            ),
            read.refs,
        )
    }

    /** No text of the cluster reaches a request but a checked name: no comma, `=` or `/` that could widen a selector. */
    @Test
    fun aNameOrNamespaceThatIsNoNameCannotBeRead() {
        load()
        for (name in listOf("a,metadata.namespace!=x", "a=b", "../../secrets", "", "-a", "a".repeat(254))) {
            val read = relations(obj(spec = """{"sourceRef": {"kind": "GitRepository", "name": ${Json.encodeToString(name)}}}"""))
            assertEquals(listOf(RelationRef.Unreadable), read[0].refs, name)
        }
        val namespace = relations(obj(spec = """{"sourceRef": {"kind": "GitRepository", "name": "r", "namespace": "Shop,x"}}"""))
        assertEquals(listOf(RelationRef.Unreadable), namespace[0].refs)
        val notText = relations(obj(spec = """{"sourceRef": {"kind": "GitRepository", "name": 7}}"""))
        assertEquals(listOf(RelationRef.Unreadable), notText[0].refs)
    }

    @Test
    fun aKindNameTwoDeclaredGroupsShareNeedsItsApiVersion() {
        load(
            descriptor(
                """[{"name": "Source", "ref": ".spec.sourceRef",
                     "kinds": [{"group": "a.example.com", "kind": "Repo"}, {"group": "b.example.com", "kind": "Repo"}]}]""",
            ),
        )
        assertEquals(listOf(RelationRef.Unreadable), relations(obj(spec = """{"sourceRef": {"kind": "Repo", "name": "r"}}"""))[0].refs)
        assertEquals(
            listOf(RelationRef.Target(GroupKind("b.example.com", "Repo"), "shop", "r")),
            relations(obj(spec = """{"sourceRef": {"apiVersion": "b.example.com/v1", "kind": "Repo", "name": "r"}}"""))[0].refs,
        )
    }

    /** The reviewer's plant "100 references leading to 100 GETs": a relation reads 50 and counts the rest. */
    @Test
    fun aLongListIsReadUpToTheCapAndCounted() {
        load()
        val entries = (1..212).joinToString(",") { """{"id": "shop_cm-${it}__ConfigMap"}""" }
        val read = relations(obj(status = """{"inventory": {"entries": [$entries]}}"""))[1]
        assertEquals(DescriptorLimits.MAX_RELATION_TARGETS, read.refs.size)
        assertEquals(212, read.total)
        assertEquals(RelationRef.Target(CONFIG_MAP, "shop", "cm-1"), read.refs.first())
    }

    @Test
    fun nothingAtThePathIsAnEmptyRelationAndAValueThatIsNoListCannotBeRead() {
        load()
        val read = relations(obj(spec = """{"parts": {"kind": "ConfigMap", "name": "a"}}"""))
        assertEquals(RelationReading("Source", emptyList(), total = 0), read[0])
        assertEquals(RelationReading("Inventory", emptyList(), total = 0), read[1])
        assertEquals(listOf(RelationRef.Unreadable), read[2].refs)
        val list = relations(obj(spec = """{"parts": [{"kind": "ConfigMap", "name": "a"}, "b", {"kind": "ConfigMap"}]}"""))[2]
        assertEquals(listOf(RelationRef.Target(CONFIG_MAP, "shop", "a"), RelationRef.Unreadable, RelationRef.Unreadable), list.refs)
    }

    @Test
    fun theDetailReadsSectionsActionsAndRelationsTheListDoesNot() {
        load(
            descriptor(
                fluxRelations,
                sections = """"sections": [{"name": "Reconcile", "fields": [{"label": "Path", "path": ".spec.path"}]}],""",
            ),
        )
        val content = obj(spec = """{"path": "./apps", "sourceRef": {"kind": "GitRepository", "name": "repo"}}""")
        val detail = runtime.readObject(kind, "v1", content)
        assertEquals(listOf(SectionReading("Reconcile", listOf(SectionField("Path", "./apps")))), detail.sections)
        assertEquals(3, detail.relations.size)
        val row = runtime.read(kind, "v1", content)
        assertTrue(row.sections.isEmpty() && row.relations.isEmpty())
        val entry = runtime.catalog.value.entries.single()
        assertEquals(listOf("Source", "Inventory", "Parts"), entry.relations)
        assertEquals(DrillTarget.ManagedObjects, entry.drill)
    }

    /** The runtime follows the badge: a mismatched descriptor reads nothing on a detail either. */
    @Test
    fun aDescriptorNotInUseReadsNothingOnADetail() {
        load(descriptor(fluxRelations).replace(""""kind": "Kustomization"}""", """"kind": "Kustomization", "versions": ["v1beta2"]}"""))
        assertEquals(
            ComfortReading.Nothing,
            runtime.readObject(kind, "v1", obj(spec = """{"sourceRef": {"kind": "GitRepository", "name": "r"}}""")),
        )
        assertEquals(ComfortReading.Nothing, runtime.readObject(GroupKind("x.example.com", "Other"), "v1", obj()))
    }

    @Test
    fun aRelationNeedsOneShapeAndItsKinds() {
        fun refused(relation: String): Pair<Code, String?> {
            val result = DescriptorLoader.load(treeOf(descriptor("[$relation]")), DescriptorOrigin.USER)
            val failed = assertIs<DescriptorLoadResult.Failed>(result)
            return failed.problem.code to failed.problem.field
        }
        assertEquals(Code.REQUIRED to "spec.relations[0].kinds", refused("""{"name": "S", "ref": ".spec.a"}"""))
        assertEquals(Code.AT_LEAST_ONE to "spec.relations[0].kinds", refused("""{"name": "S", "ref": ".spec.a", "kinds": []}"""))
        assertEquals(
            Code.EXACTLY_ONE_OF to "spec.relations[0]",
            refused("""{"name": "S", "ref": ".spec.a", "refs": ".spec.b", "kinds": [{"group": "", "kind": "ConfigMap"}]}"""),
        )
        // The draft's `list` is gone: a free list of anything is no shape.
        assertEquals(
            Code.UNKNOWN_FIELD to "spec.relations[0].list",
            refused("""{"name": "S", "list": ".spec.a", "kinds": [{"group": "", "kind": "ConfigMap"}]}"""),
        )
        assertEquals(
            Code.DUPLICATE to "spec.relations[0].kinds[1]",
            refused(
                """{"name": "S", "ref": ".spec.a", "kinds": [{"group": "", "kind": "ConfigMap"}, {"group": "core", "kind": "ConfigMap"}]}""",
            ),
        )
        assertEquals(
            Code.NOT_KIND to "spec.relations[0].kinds[0].kind",
            refused("""{"name": "S", "ref": ".spec.a", "kinds": [{"group": "", "kind": "Config-Map"}]}"""),
        )
        val many = (1..33).joinToString(",") { """{"group": "", "kind": "K$it"}""" }
        assertEquals(Code.TOO_MANY to "spec.relations[0].kinds", refused("""{"name": "S", "ref": ".spec.a", "kinds": [$many]}"""))
        // A Secret may be a target: the lookup reads its metadata only.
        val secret = """{"name": "S", "ref": ".spec.a", "kinds": [{"group": "", "kind": "Secret"}]}"""
        assertIs<DescriptorLoadResult.Loaded>(DescriptorLoader.load(treeOf(descriptor("[$secret]")), DescriptorOrigin.USER))
    }
}
