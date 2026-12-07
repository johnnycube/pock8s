package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.data.kube.OpenApiFixtures.path
import io.github.johnnycube.pock8s.domain.model.FieldDescription
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldPosition
import io.github.johnnycube.pock8s.domain.model.FieldStep
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.SchemaUnavailable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One field at a time out of the documents a real API server published (see [OpenApiFixtures]). */
class OpenApiDocumentTest {
    private val core by lazy { OpenApiFixtures.document("api-v1") }
    private val apps by lazy { OpenApiFixtures.document("apps-v1") }
    private val gadget by lazy { OpenApiFixtures.document("gadget-v1") }
    private val gadgetAlpha by lazy { OpenApiFixtures.document("gadget-v1alpha1") }
    private val extensions by lazy { OpenApiFixtures.document("apiextensions-v1") }

    private fun OpenApiDocument.describe(gvk: GroupVersionKind, text: String): FieldDescription =
        assertIs<FieldLookup.Described>(lookup(gvk, path(text)), text).description

    private fun OpenApiDocument.missing(gvk: GroupVersionKind, text: String): FieldLookup.NotInSchema =
        assertIs<FieldLookup.NotInSchema>(lookup(gvk, path(text)), text)

    @Test
    fun aPodFieldIsFoundThroughReferencesAndListItems() {
        val image = core.describe(OpenApiFixtures.POD, "spec.containers[].image")
        assertEquals(OpenApiFixtures.POD, image.gvk)
        assertEquals("spec.containers[].image", image.path.text)
        assertEquals("string", image.type)
        assertEquals(FieldPosition.PROPERTY, image.position)
        assertTrue(image.description.orEmpty().startsWith("Container image name."), image.description)
        assertFalse(image.required)

        val startedAt = core.describe(OpenApiFixtures.POD, "status.containerStatuses[].state.running.startedAt")
        assertEquals("Time", startedAt.type)
        assertEquals("date-time", startedAt.format)
    }

    @Test
    fun aListSaysWhatItHoldsAndHowItsItemsAreKeyed() {
        val containers = core.describe(OpenApiFixtures.POD, "spec.containers")
        assertEquals("[]Container", containers.type)
        assertTrue(containers.required, "PodSpec requires containers")
        assertEquals("map", containers.listType)
        assertEquals(listOf("name"), containers.listMapKeys)
        assertEquals("merge", containers.patchStrategy)
        assertEquals("name", containers.patchMergeKey)
        assertTrue(containers.description.orEmpty().startsWith("List of containers belonging to the pod."))

        val item = core.describe(OpenApiFixtures.POD, "spec.containers[]")
        assertEquals(FieldPosition.ITEM, item.position)
        assertEquals("Container", item.type)
        assertTrue(item.description.orEmpty().startsWith("A single application container"), item.description)
        assertNull(item.listType, "the list's hints belong to the list, not to its items")
    }

    /** Kubernetes puts a field's description beside an `allOf` with one reference; the type has its own, which loses. */
    @Test
    fun theDescriptionOnTheFieldWinsOverTheOneOfItsType() {
        val metadata = apps.describe(OpenApiFixtures.DEPLOYMENT, "metadata")
        assertEquals("ObjectMeta", metadata.type)
        assertTrue(metadata.description.orEmpty().startsWith("Standard object's metadata."), metadata.description)
        assertEquals("{}", metadata.default)

        val created = apps.describe(OpenApiFixtures.DEPLOYMENT, "metadata.creationTimestamp")
        assertEquals("Time", created.type)
        assertEquals("date-time", created.format, "the format is the type's and nothing on the field replaces it")
        assertTrue(created.description.orEmpty().startsWith("CreationTimestamp is a timestamp"), created.description)

        // No description on the map's values: the type's own is all there is.
        val cpu = core.describe(OpenApiFixtures.POD, "spec.containers[].resources.limits.cpu")
        assertEquals(FieldPosition.MAP_ENTRY, cpu.position)
        assertEquals("Quantity", cpu.type)
        assertTrue(cpu.description.orEmpty().startsWith("Quantity is a fixed-point representation"), cpu.description)
    }

    @Test
    fun enumDefaultFormatAndPatchHintsComeFromTheSchema() {
        val policy = core.describe(OpenApiFixtures.POD, "spec.containers[].imagePullPolicy")
        assertEquals(listOf("Always", "IfNotPresent", "Never"), policy.enumValues)
        assertTrue("Possible enum values" in policy.description.orEmpty())

        val replicas = apps.describe(OpenApiFixtures.DEPLOYMENT, "spec.replicas")
        assertEquals("integer", replicas.type)
        assertEquals("int32", replicas.format)
        assertNull(replicas.default)

        val strategy = apps.describe(OpenApiFixtures.DEPLOYMENT, "spec.strategy")
        assertEquals("DeploymentStrategy", strategy.type)
        assertEquals("retainKeys", strategy.patchStrategy)
        assertEquals("{}", strategy.default)

        val port = core.describe(OpenApiFixtures.POD, "spec.containers[].livenessProbe.httpGet.port")
        assertEquals("IntOrString", port.type)
        assertTrue(port.intOrString)
        assertTrue(port.required, "HTTPGetAction requires port")
        assertTrue(port.description.orEmpty().startsWith("Name or number of the port"), port.description)
    }

    @Test
    fun mapsDescribeTheirEntriesWhateverTheKey() {
        val labels = apps.describe(OpenApiFixtures.DEPLOYMENT, "metadata.labels")
        assertEquals("map[string]string", labels.type)

        val key = FieldPath("metadata", "labels", "app.kubernetes.io/name")
        val entry = assertIs<FieldLookup.Described>(apps.lookup(OpenApiFixtures.DEPLOYMENT, key)).description
        assertEquals(FieldPosition.MAP_ENTRY, entry.position)
        assertEquals("string", entry.type)
        assertNull(entry.description)
        assertFalse(entry.required)

        val selector = apps.describe(OpenApiFixtures.DEPLOYMENT, "spec.selector.matchLabels.app")
        assertEquals(FieldPosition.MAP_ENTRY, selector.position)

        // A Secret's values are described like any map's; the schema knows nothing of what a Secret holds.
        val password = core.describe(OpenApiFixtures.SECRET, "data.password")
        assertEquals("string", password.type)
        assertEquals("byte", password.format)
    }

    /** An entry of a map or an item of a list often has no text of its own; the map or the list it is in does. */
    @Test
    fun anEntryOrAnItemCarriesTheDescriptionOfWhatHoldsIt() {
        val label = apps.describe(OpenApiFixtures.DEPLOYMENT, "metadata.labels.app")
        assertNull(label.description)
        assertTrue(label.containerDescription.orEmpty().startsWith("Map of string keys and values"), label.containerDescription)

        val selector = apps.describe(OpenApiFixtures.DEPLOYMENT, "spec.selector.matchLabels.app")
        val matchLabels = selector.containerDescription.orEmpty()
        assertTrue(matchLabels.startsWith("matchLabels is a map of {key,value} pairs"), matchLabels)

        val node = core.describe(OpenApiFixtures.POD, "spec.nodeSelector.disktype")
        assertTrue(node.containerDescription.orEmpty().startsWith("NodeSelector is a selector"), node.containerDescription)

        val item = core.describe(OpenApiFixtures.POD, "spec.containers[]")
        assertTrue(item.containerDescription.orEmpty().startsWith("List of containers belonging to the pod."), item.containerDescription)

        // A field of its own has no container to speak of.
        assertNull(apps.describe(OpenApiFixtures.DEPLOYMENT, "spec.replicas").containerDescription)
    }

    /** kubectl explain prints a field's text and then its type's; both are carried when both are there. */
    @Test
    fun aFieldOfANamedTypeCarriesTheTypesDescriptionToo() {
        val template = apps.describe(OpenApiFixtures.DEPLOYMENT, "spec.template")
        assertEquals("PodTemplateSpec", template.typeName)
        assertTrue(template.description.orEmpty().startsWith("Template describes the pods that will be created."), template.description)
        val type = template.typeDescription.orEmpty()
        assertTrue(type.startsWith("PodTemplateSpec describes the data a pod should have"), type)

        // Without a text of its own the type's is the description, and it is not said twice.
        val cpu = core.describe(OpenApiFixtures.POD, "spec.containers[].resources.limits.cpu")
        assertNull(cpu.typeName)
        assertNull(cpu.typeDescription)
        // A plain field refers to no type.
        assertNull(apps.describe(OpenApiFixtures.DEPLOYMENT, "spec.replicas").typeDescription)
    }

    /** A CRD's author decides how long a text is; the answer carries what a screen draws and one character more. */
    @Test
    fun aHugeDescriptionAndLongLiteralsAreCutWhereTheyAreRead() {
        val description = "d".repeat(10_000_000)
        val literal = "v".repeat(5_000)
        val document = OpenApiDocument.parse(
            """
            {"components":{"schemas":{"com.example.v1.Big":{"type":"object",
              "x-kubernetes-group-version-kind":[{"group":"example.com","version":"v1","kind":"Big"}],
              "properties":{"mode":{"type":"$literal","format":"$literal","default":"$literal","enum":["$literal"],
                "description":"$description"}}}}}}
            """.trimIndent().encodeToByteArray(),
            hash = null,
        )
        val mode = document.describe(GroupVersionKind(GroupKind("example.com", "Big"), "v1"), "mode")

        assertEquals(FieldDescription.MAX_DESCRIPTION_LENGTH, mode.description?.length)
        assertEquals(FieldDescription.MAX_LITERAL_LENGTH, mode.type?.length)
        assertEquals(FieldDescription.MAX_LITERAL_LENGTH, mode.format?.length)
        assertEquals(FieldDescription.MAX_LITERAL_LENGTH, mode.default?.length)
        assertEquals(FieldDescription.MAX_LITERAL_LENGTH, mode.enumValues.single().length)
    }

    /** A reference to a schema the document does not hold names no type. */
    @Test
    fun aDanglingReferenceNamesNoType() {
        val document = OpenApiDocument.parse(
            """
            {"components":{"schemas":{"com.example.v1.Odd":{"type":"object",
              "x-kubernetes-group-version-kind":[{"group":"example.com","version":"v1","kind":"Odd"}],
              "properties":{"gone":{"${'$'}ref":"#/components/schemas/com.example.v1.Missing","description":"Points nowhere."}}}}}}
            """.trimIndent().encodeToByteArray(),
            hash = null,
        )
        val gone = document.describe(GroupVersionKind(GroupKind("example.com", "Odd"), "v1"), "gone")
        assertNull(gone.type)
        assertNull(gone.typeName)
        assertEquals("Points nowhere.", gone.description)
    }

    @Test
    fun aDeploymentReachesItsPodTemplate() {
        val image = apps.describe(OpenApiFixtures.DEPLOYMENT, "spec.template.spec.containers[].image")
        assertEquals("spec.template.spec.containers[].image", image.path.text)
        assertEquals("string", image.type)
        val limits = apps.describe(OpenApiFixtures.DEPLOYMENT, "spec.template.spec.containers[].resources.limits")
        assertEquals("map[string]Quantity", limits.type)
    }

    @Test
    fun aFieldTheSchemaDoesNotNameIsSaidSo() {
        val unknown = core.missing(OpenApiFixtures.POD, "spec.containers[].madeUp.deeper")
        assertEquals("spec.containers[]", unknown.nearest.text)
        assertFalse(unknown.nearestKeepsUnknownFields)

        val top = core.missing(OpenApiFixtures.POD, "madeUp")
        assertTrue(top.nearest.isEmpty)

        // A scalar has no items.
        assertEquals("spec.nodeName", core.missing(OpenApiFixtures.POD, "spec.nodeName[]").nearest.text)
    }

    @Test
    fun aCrdTellsEnumDefaultRequiredListKeysAndImmutability() {
        val mode = gadget.describe(OpenApiFixtures.GADGET, "spec.mode")
        assertEquals(listOf("Fast", "Careful"), mode.enumValues)
        assertEquals("\"Careful\"", mode.default)
        assertTrue("[Read more](https://example.com/gadgets)" in mode.description.orEmpty(), "the text is passed on as it is")

        val size = gadget.describe(OpenApiFixtures.GADGET, "spec.size")
        assertEquals("1", size.default)
        assertEquals("int32", size.format)
        assertTrue(size.required)
        assertFalse(size.immutable)

        assertTrue(gadget.describe(OpenApiFixtures.GADGET, "spec.serial").immutable)

        val parts = gadget.describe(OpenApiFixtures.GADGET, "spec.parts")
        assertEquals("[]object", parts.type)
        assertEquals("map", parts.listType)
        assertEquals(listOf("name"), parts.listMapKeys)
        assertTrue(gadget.describe(OpenApiFixtures.GADGET, "spec.parts[].name").required)
        assertFalse(gadget.describe(OpenApiFixtures.GADGET, "spec.parts[].weight").required)

        val port = gadget.describe(OpenApiFixtures.GADGET, "spec.port")
        assertTrue(port.intOrString)
        assertEquals("int-or-string", port.type, "the schema names no type; kubectl calls it what it is")
    }

    @Test
    fun aCrdThatKeepsUnknownFieldsSaysSoAndItsFreeFieldsAreNotInTheSchema() {
        val config = gadget.describe(OpenApiFixtures.GADGET, "spec.config")
        assertTrue(config.preservesUnknownFields)
        assertEquals("object", config.type)

        val free = gadget.missing(OpenApiFixtures.GADGET, "spec.config.retries.max")
        assertEquals("spec.config", free.nearest.text)
        assertTrue(free.nearestKeepsUnknownFields)

        val status = gadget.missing(OpenApiFixtures.GADGET, "status.phase")
        assertEquals("status", status.nearest.text)
        assertTrue(status.nearestKeepsUnknownFields)
    }

    @Test
    fun aCrdEmbedsObjectMetaLikeEveryKind() {
        val name = gadget.describe(OpenApiFixtures.GADGET, "metadata.name")
        assertEquals("string", name.type)
        assertTrue(name.description.orEmpty().startsWith("Name must be unique within a namespace."), name.description)

        val template = gadget.describe(OpenApiFixtures.GADGET, "spec.template")
        assertTrue(template.embeddedResource)
        assertTrue(template.preservesUnknownFields)
        assertEquals("map[string]string", gadget.describe(OpenApiFixtures.GADGET, "spec.template.metadata.labels").type)
    }

    @Test
    fun eachVersionOfACrdHasItsOwnSchema() {
        assertEquals("Number of parts.", gadget.describe(OpenApiFixtures.GADGET, "spec.size").description)
        assertEquals("Size in the old unit.", gadgetAlpha.describe(OpenApiFixtures.GADGET_ALPHA, "spec.size").description)
        assertEquals("spec", gadgetAlpha.missing(OpenApiFixtures.GADGET_ALPHA, "spec.mode").nearest.text)
        // A document holds its own version only.
        assertEquals(
            FieldLookup.Unavailable(SchemaUnavailable.NotPublished(OpenApiFixtures.GADGET)),
            gadgetAlpha.lookup(OpenApiFixtures.GADGET, path("spec.size")),
        )
    }

    /** `JSONSchemaProps` holds `JSONSchemaProps`: a CRD describes schemas with a schema that refers to itself. */
    @Test
    fun aRecursiveSchemaIsFollowedAsFarAsThePathGoesAndNoFurther() {
        val schema = "spec.versions[].schema.openAPIV3Schema"
        val description = extensions.describe(OpenApiFixtures.CRD, "$schema.properties.spec.properties.size.description")
        assertEquals("string", description.type)

        val deep = path(schema) + FieldPath(List(200) { listOf(FieldStep.Key("properties"), FieldStep.Key("field$it")) }.flatten())
        val nested = assertIs<FieldLookup.Described>(extensions.lookup(OpenApiFixtures.CRD, deep)).description
        assertEquals("JSONSchemaProps", nested.type)
        assertEquals(FieldPosition.MAP_ENTRY, nested.position)

        // `items` is a type without fields of its own in the published schema.
        assertEquals("$schema.items", extensions.missing(OpenApiFixtures.CRD, "$schema.items.type").nearest.text)
    }

    @Test
    fun anAggregatedApiThatPublishesASchemaIsDescribedLikeAnyOther() {
        val usage = OpenApiFixtures.document("metrics-v1beta1").describe(OpenApiFixtures.POD_METRICS, "containers[].usage.cpu")
        assertEquals("Quantity", usage.type)
    }

    @Test
    fun aKindTheDocumentDoesNotHoldIsNotPublished() {
        val unknown = GroupVersionKind(GroupKind("apps", "Nope"), "v1")
        assertEquals(FieldLookup.Unavailable(SchemaUnavailable.NotPublished(unknown)), apps.lookup(unknown, path("spec")))
    }

    @Test
    fun theKindItselfIsDescribedByAnEmptyPath() {
        val deployment = assertIs<FieldLookup.Described>(apps.lookup(OpenApiFixtures.DEPLOYMENT, FieldPath())).description
        assertEquals("Deployment enables declarative updates for Pods and ReplicaSets.", deployment.description)
        assertEquals("object", deployment.type)
    }

    /** A CRD's author decides how much a schema lists; the answer stays small and says what it left out. */
    @Test
    fun aLongListOfAllowedValuesIsCountedNotCarried() {
        val values = (1..100).joinToString(",") { "\"v$it\"" }
        val keys = (1..100).joinToString(",") { "\"k$it\"" }
        val document = OpenApiDocument.parse(
            """
            {"components":{"schemas":{"com.example.v1.Many":{"type":"object",
              "x-kubernetes-group-version-kind":[{"group":"example.com","version":"v1","kind":"Many"}],
              "properties":{
                "mode":{"type":"string","enum":[$values]},
                "parts":{"type":"array","x-kubernetes-list-type":"map","x-kubernetes-list-map-keys":[$keys]}}}}}}
            """.trimIndent().encodeToByteArray(),
            hash = null,
        )
        val many = GroupVersionKind(GroupKind("example.com", "Many"), "v1")

        val mode = document.describe(many, "mode")
        assertEquals((1..FieldDescription.MAX_VALUES).map { "v$it" }, mode.enumValues)
        assertEquals(100 - FieldDescription.MAX_VALUES, mode.moreEnumValues)
        assertEquals(FieldDescription.MAX_VALUES, document.describe(many, "parts").listMapKeys.size)
        assertEquals(0, apps.describe(OpenApiFixtures.DEPLOYMENT, "spec.strategy.type").moreEnumValues)
    }

    /** The stored form of the core document: its schemas as the server wrote them, and the same answers. */
    @Test
    fun whatIsKeptOfADocumentAnswersLikeTheWhole() {
        val whole = OpenApiFixtures.bytes("api-v1")
        val kept = assertNotNull(OpenApiDocument.schemasOnly(whole))

        assertTrue(kept.size < whole.size / 2, "${kept.size} of ${whole.size} bytes")
        // Schemas and nothing else: not the operations, not how the server authenticates.
        val text = kept.decodeToString()
        assertTrue(text.startsWith("{\"components\":{\"schemas\":{"), text.take(40))
        assertFalse("securitySchemes" in text || "\"paths\"" in text || "BearerToken" in text)
        val image = path("spec.containers[].image")
        assertEquals(core.lookup(OpenApiFixtures.POD, image), OpenApiDocument.parse(kept, hash = null).lookup(OpenApiFixtures.POD, image))
        assertNull(OpenApiDocument.schemasOnly("[]".encodeToByteArray()))
    }
}
