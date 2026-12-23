package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.descriptor.SourcedTree
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlin.time.Instant

private val CERTIFICATE = GroupKind("cert-manager.io", "Certificate")
private val ISSUER = GroupKind("cert-manager.io", "Issuer")
private val CLUSTER_ISSUER = GroupKind("cert-manager.io", "ClusterIssuer")

private fun certificateDescriptor(health: String, relations: String = "[]") = """
    {"apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1", "kind": "ResourceDescriptor",
     "metadata": {"name": "certificate"},
     "spec": {"match": {"group": "cert-manager.io", "kind": "Certificate"},
              "health": $health,
              "relations": $relations}}
""".trimIndent()

private fun certificate(spec: String = "{}", status: String = "{}") = node(
    Json.parseToJsonElement(
        """{"apiVersion": "cert-manager.io/v1", "kind": "Certificate",
            "metadata": {"name": "web", "namespace": "shop"}, "spec": $spec, "status": $status}""",
    ),
) as FieldNode.Fields

/** A clock that stands still at [at]. */
private class FixedClock(private val at: Instant) : Clock {
    override fun now(): Instant = at
}

/**
 * The format's comparison of an object's time with the clock (`within`, `notWithin`) and the `byName` relation, as the
 * cert-manager pack uses them (M6-3, step A5c): a Certificate that expires soon is a warning, its Secret is a relation
 * by `spec.secretName`, and its `issuerRef` names the issuer's group as `group`.
 */
class TimesAndNamesTest {
    private val now = Instant.parse("2026-12-22T19:30:00Z")
    private val runtime = DescriptorsRuntime(FixedClock(now))

    private fun load(text: String) {
        runtime.load(listOf(SourcedTree.Read("pack", 0, treeOf(text))), emptyList())
        assertEquals(emptyList(), runtime.catalog.value.broken, "the descriptor loads")
    }

    private fun health(status: String): HealthState? {
        val content = certificate(status = status)
        return runtime.readObject(CERTIFICATE, "v1", content).health.also {
            assertEquals(it, runtime.read(CERTIFICATE, "v1", content).health, "a row reads the same health as the detail")
        }
    }

    @Test
    fun withinHoldsForATimeUpToTheDurationAheadOrPastAndNotWithinForTheRest() {
        load(
            certificateDescriptor(
                """{"warning": {"path": ".status.notAfter", "within": "15d"},
                    "healthy": {"path": ".status.notAfter", "notWithin": "15d"}}""",
            ),
        )
        assertEquals(HealthState.WARNING, health("""{"notAfter": "2027-01-06T19:30:00Z"}"""), "exactly 15 days ahead")
        assertEquals(HealthState.HEALTHY, health("""{"notAfter": "2027-01-06T19:30:01Z"}"""), "a second more")
        assertEquals(HealthState.WARNING, health("""{"notAfter": "2026-12-01T00:00:00Z"}"""), "past")
        assertEquals(HealthState.WARNING, health("""{"notAfter": "2026-12-23T00:00:00+02:00"}"""), "an offset")
        // Missing, or no time: within is false and notWithin true, as equals and notEquals are on a missing field.
        assertEquals(HealthState.HEALTHY, health("{}"))
        assertEquals(HealthState.HEALTHY, health("""{"notAfter": "next week"}"""))
        assertEquals(HealthState.HEALTHY, health("""{"notAfter": 1767225600}"""))
    }

    @Test
    fun theRuntimeComparesWithItsOwnClock() {
        val text = certificateDescriptor("""{"warning": {"path": ".status.renewalTime", "within": "0s"}}""")
        load(text)
        val content = certificate(status = """{"renewalTime": "2026-12-22T19:30:01Z"}""")
        assertEquals(null, runtime.readObject(CERTIFICATE, "v1", content).health)
        val later = DescriptorsRuntime(FixedClock(Instant.parse("2026-12-22T19:30:01Z")))
        later.load(listOf(SourcedTree.Read("pack", 0, treeOf(text))), emptyList())
        assertEquals(HealthState.WARNING, later.readObject(CERTIFICATE, "v1", content).health)
    }

    @Test
    fun aDurationIsWholeSecondsMinutesHoursOrDaysWithinTenYears() {
        for (good in listOf("0s", "90m", "360h", "15d", "3660d")) {
            val loaded = DescriptorLoader.load(
                treeOf(certificateDescriptor("""{"warning": {"path": ".status.notAfter", "within": "$good"}}""")),
                DescriptorOrigin.USER,
            )
            assertIs<DescriptorLoadResult.Loaded>(loaded, good)
        }
        for (bad in listOf("15", "1.5h", "-1h", "1h30m", "15D", "P15D", "01h", "3661d", "9999999s", "")) {
            val failed = assertIs<DescriptorLoadResult.Failed>(
                DescriptorLoader.load(
                    treeOf(certificateDescriptor("""{"warning": {"path": ".status.notAfter", "notWithin": "$bad"}}""")),
                    DescriptorOrigin.USER,
                ),
                bad,
            )
            assertEquals(Code.NOT_DURATION, failed.problem.code, bad)
            assertEquals("spec.health.warning.notWithin", failed.problem.field, bad)
        }
    }

    @Test
    fun aRelationByNameIsAnObjectOfItsOneKindInTheObjectsNamespace() {
        load(
            certificateDescriptor(
                "{}",
                """[{"name": "Secret", "byName": ".spec.secretName", "kinds": [{"group": "", "kind": "Secret"}]}]""",
            ),
        )
        fun refs(spec: String) = runtime.readObject(CERTIFICATE, "v1", certificate(spec = spec)).relations.single().refs
        assertEquals(listOf(RelationRef.Target(GroupKind.SECRET, "shop", "web-tls")), refs("""{"secretName": "web-tls"}"""))
        assertEquals(emptyList(), refs("{}"))
        assertEquals(emptyList(), refs("""{"secretName": null}"""))
        // Only a name: a mapping, a number that is not whole, a negative one, true or a text no object can be named is
        // unreadable, never a lookup.
        for (
        spec in listOf(
            """{"secretName": {"name": "x"}}""",
            """{"secretName": 7.5}""",
            """{"secretName": -7}""",
            """{"secretName": 1e3}""",
            """{"secretName": true}""",
            """{"secretName": "a,b"}""",
        )
        ) {
            assertEquals(listOf(RelationRef.Unreadable), refs(spec), spec)
        }
    }

    /**
     * Cilium names an identity by its number, and an endpoint's `status.identity.id` holds that number as a JSON number: a
     * whole number that is not negative is the name its digits spell (M6-3, step A6c), with a suffix after it as after
     * any name.
     */
    @Test
    fun aRelationByNameReadsAWholeNumberAsTheNameItsDigitsSpell() {
        load(
            certificateDescriptor(
                "{}",
                """[{"name": "Identity", "byName": ".status.identity.id", "kinds": [{"group": "cilium.io", "kind": "CiliumIdentity"}]},
                    {"name": "Numbered", "byName": ".status.identity.id", "suffix": "-x", "kinds": [{"group": "", "kind": "ConfigMap"}]}]""",
            ),
        )
        val identity = GroupKind("cilium.io", "CiliumIdentity")
        fun refs(status: String) = runtime.readObject(CERTIFICATE, "v1", certificate(status = status)).relations.map { it.refs }
        assertEquals(
            listOf(
                listOf(RelationRef.Target(identity, "shop", "21849")),
                listOf(RelationRef.Target(GroupKind("", "ConfigMap"), "shop", "21849-x")),
            ),
            refs("""{"identity": {"id": 21849}}"""),
        )
        assertEquals(listOf(RelationRef.Target(identity, "shop", "0")), refs("""{"identity": {"id": 0}}""")[0])
        assertEquals(listOf(RelationRef.Target(identity, "shop", "21849")), refs("""{"identity": {"id": "21849"}}""")[0])
        for (bad in listOf("-5", "5.0", "12345678901234567890")) {
            assertEquals(listOf(RelationRef.Unreadable), refs("""{"identity": {"id": $bad}}""")[0], bad)
        }
    }

    /**
     * CloudNativePG names a Cluster's Services and Secrets after it: `byName: .metadata.name` with `suffix: -rw` is the
     * read-write Service. The name read and the suffix are checked as one object name; no name read is no target.
     */
    @Test
    fun aRelationByNameMayAddAFixedSuffix() {
        load(
            certificateDescriptor(
                "{}",
                """[{"name": "Read-write", "byName": ".metadata.name", "suffix": "-rw", "kinds": [{"group": "", "kind": "Service"}]},
                    {"name": "App", "byName": ".spec.secretName", "suffix": "-app", "kinds": [{"group": "", "kind": "Secret"}]}]""",
            ),
        )
        fun refs(spec: String) = runtime.readObject(CERTIFICATE, "v1", certificate(spec = spec)).relations.map { it.refs }
        assertEquals(
            listOf(
                listOf(RelationRef.Target(GroupKind("", "Service"), "shop", "web-rw")),
                listOf(RelationRef.Target(GroupKind.SECRET, "shop", "db-app")),
            ),
            refs("""{"secretName": "db"}"""),
        )
        assertEquals(listOf(RelationRef.Unreadable), refs("""{"secretName": ""}""")[1])
        assertEquals(emptyList(), refs("{}")[1])
        // The whole must be a name: 251 characters and a suffix of three are past the limit of 253.
        assertEquals(listOf(RelationRef.Unreadable), refs("""{"secretName": "${"a".repeat(251)}"}""")[1])
    }

    @Test
    fun aSuffixIsTheEndOfANameAndOnlyForByName() {
        fun problem(relation: String) = assertIs<DescriptorLoadResult.Failed>(
            DescriptorLoader.load(treeOf(certificateDescriptor("{}", "[$relation]")), DescriptorOrigin.USER),
            relation,
        ).problem
        for (bad in listOf("", "-RW", "-r/w", "-{{ name }}", "- rw", "a".repeat(64))) {
            val failed =
                problem("""{"name": "S", "byName": ".metadata.name", "suffix": "$bad", "kinds": [{"group": "", "kind": "Service"}]}""")
            assertEquals(Code.NOT_NAME_SUFFIX, failed.code, bad)
            assertEquals("spec.relations[0].suffix", failed.field, bad)
        }
        val onRef = problem(
            """{"name": "Issuer", "ref": ".spec.issuerRef", "suffix": "-x", "kinds": [{"group": "cert-manager.io", "kind": "Issuer"}]}""",
        )
        assertEquals(Code.NOT_ALLOWED_FOR, onRef.code)
        assertEquals(listOf("ref"), onRef.args)
    }

    @Test
    fun aRelationByNameDeclaresExactlyOneKind() {
        val failed = assertIs<DescriptorLoadResult.Failed>(
            DescriptorLoader.load(
                treeOf(
                    certificateDescriptor(
                        "{}",
                        """[{"name": "Secret", "byName": ".spec.secretName",
                             "kinds": [{"group": "", "kind": "Secret"}, {"group": "", "kind": "ConfigMap"}]}]""",
                    ),
                ),
                DescriptorOrigin.USER,
            ),
        )
        assertEquals(Code.TOO_MANY, failed.problem.code)
        assertEquals("spec.relations[0].kinds", failed.problem.field)
    }

    /** cert-manager's `issuerRef` says `group`, not `apiVersion`: an issuer of another group is another kind. */
    @Test
    fun aReferencesGroupPicksItsKind() {
        load(
            certificateDescriptor(
                "{}",
                """[{"name": "Issuer", "ref": ".spec.issuerRef",
                     "kinds": [{"group": "cert-manager.io", "kind": "Issuer"}, {"group": "cert-manager.io", "kind": "ClusterIssuer"}]}]""",
            ),
        )
        fun refs(ref: String) = runtime.readObject(CERTIFICATE, "v1", certificate(spec = """{"issuerRef": $ref}""")).relations.single().refs
        assertEquals(listOf(RelationRef.Target(ISSUER, "shop", "ca")), refs("""{"name": "ca", "kind": "Issuer"}"""))
        assertEquals(
            listOf(RelationRef.Target(CLUSTER_ISSUER, "shop", "root")),
            refs("""{"name": "root", "kind": "ClusterIssuer", "group": "cert-manager.io"}"""),
        )
        assertEquals(
            listOf(RelationRef.NotAllowed("Issuer.issuer.example.com")),
            refs("""{"name": "ca", "kind": "Issuer", "group": "issuer.example.com"}"""),
        )
        // An apiVersion, where a reference has one, decides over a group.
        assertEquals(
            listOf(RelationRef.NotAllowed("Issuer.evil.example.com")),
            refs("""{"name": "ca", "kind": "Issuer", "apiVersion": "evil.example.com/v1", "group": "cert-manager.io"}"""),
        )
    }

    /**
     * cert-manager reads an `issuerRef` without a `kind` as an Issuer in the object's namespace, and without a `group` as
     * cert-manager.io: a relation's `defaultKind` says so. Without it such a reference is unreadable, as before.
     */
    @Test
    fun aReferenceWithoutAKindIsOfTheRelationsDefaultKind() {
        val kinds = """[{"group": "cert-manager.io", "kind": "Issuer"}, {"group": "cert-manager.io", "kind": "ClusterIssuer"}]"""
        load(
            certificateDescriptor(
                "{}",
                """[{"name": "Issuer", "ref": ".spec.issuerRef", "kinds": $kinds,
                     "defaultKind": {"group": "cert-manager.io", "kind": "Issuer"}},
                    {"name": "No default", "ref": ".spec.issuerRef", "kinds": $kinds}]""",
            ),
        )
        fun refs(ref: String) = runtime.readObject(CERTIFICATE, "v1", certificate(spec = """{"issuerRef": $ref}""")).relations
            .map { it.refs.single() }
        val issuer = RelationRef.Target(ISSUER, "shop", "letsencrypt")
        assertEquals(listOf(issuer, RelationRef.Unreadable), refs("""{"name": "letsencrypt"}"""))
        assertEquals(listOf(issuer, RelationRef.Unreadable), refs("""{"name": "letsencrypt", "kind": ""}"""))
        assertEquals(listOf(issuer, RelationRef.Unreadable), refs("""{"name": "letsencrypt", "group": "cert-manager.io"}"""))
        // An empty group is cert-manager.io for cert-manager; without a default it is the core group, which is not declared.
        assertEquals(
            listOf(issuer, RelationRef.NotAllowed("Issuer")),
            refs("""{"name": "letsencrypt", "kind": "Issuer", "group": ""}"""),
        )
        // A kind the reference names still decides, and a group of another issuer is still another kind.
        assertEquals(
            List(2) { RelationRef.Target(CLUSTER_ISSUER, "shop", "root") },
            refs("""{"name": "root", "kind": "ClusterIssuer"}"""),
        )
        assertEquals(
            listOf(RelationRef.NotAllowed("Issuer.issuer.example.com"), RelationRef.Unreadable),
            refs("""{"name": "ca", "group": "issuer.example.com"}"""),
        )
        assertEquals(List(2) { RelationRef.Unreadable }, refs("""{"kind": "Issuer"}"""))
    }

    @Test
    fun aDefaultKindIsOneOfTheDeclaredKindsOfAReference() {
        fun problem(relation: String) = assertIs<DescriptorLoadResult.Failed>(
            DescriptorLoader.load(treeOf(certificateDescriptor("{}", "[$relation]")), DescriptorOrigin.USER),
            relation,
        ).problem
        val undeclared = problem(
            """{"name": "Issuer", "ref": ".spec.issuerRef", "kinds": [{"group": "cert-manager.io", "kind": "Issuer"}],
                "defaultKind": {"group": "cert-manager.io", "kind": "ClusterIssuer"}}""",
        )
        assertEquals(Code.NOT_A_DECLARED_KIND, undeclared.code)
        assertEquals("spec.relations[0].defaultKind", undeclared.field)
        val byName = problem(
            """{"name": "Secret", "byName": ".spec.secretName", "kinds": [{"group": "", "kind": "Secret"}],
                "defaultKind": {"group": "", "kind": "Secret"}}""",
        )
        assertEquals(Code.NOT_ALLOWED_FOR, byName.code)
        assertEquals(listOf("byName"), byName.args)
        val unknownKey = problem(
            """{"name": "Issuer", "ref": ".spec.issuerRef", "kinds": [{"group": "cert-manager.io", "kind": "Issuer"}],
                "defaultKind": {"group": "cert-manager.io", "kind": "Issuer", "version": "v1"}}""",
        )
        assertEquals(Code.UNKNOWN_FIELD, unknownKey.code)
    }
}
