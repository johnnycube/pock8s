package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A full descriptor that uses every key of the format once. */
private val everyKey = """
    {
      "apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1",
      "kind": "ResourceDescriptor",
      "metadata": {"name": "widget"},
      "spec": {
        "match": {"group": "example.com", "kind": "Widget", "versions": ["v1", "v1beta2"]},
        "aliases": ["wd"],
        "columns": [
          {"name": "Ready", "path": ".status.conditions[?(@.type==\"Ready\")].status", "as": "status", "replaces": "Status", "primary": true},
          {"name": "Size", "path": ".spec.size", "as": "number"}
        ],
        "health": {
          "failed": {"anyOf": [{"path": ".status.phase", "in": ["Failed", "Error"]}, {"path": ".status.broken", "exists": true}]},
          "progressing": {"path": ".status.expires", "notWithin": "15d"},
          "warning": {"path": ".status.renewAt", "within": "0s"},
          "healthy": {"allOf": [{"path": ".status.phase", "equals": "Running"}, {"path": ".spec.paused", "notEquals": true}]}
        },
        "relations": [
          {"name": "Source", "ref": ".spec.sourceRef", "kinds": [{"group": "example.com", "kind": "Source"}]},
          {"name": "Parts", "refs": ".status.parts", "kinds": [{"group": "", "kind": "ConfigMap"}, {"group": "apps", "kind": "Deployment"}]},
          {"name": "Applied", "fluxInventory": ".status.inventory.entries", "kinds": [{"group": "", "kind": "Service"}]},
          {"name": "Settings", "byName": ".spec.configName", "kinds": [{"group": "", "kind": "ConfigMap"}]}
        ],
        "sections": [{"name": "Storage", "fields": [{"label": "Class", "path": ".spec.storageClass"}, {"label": "Since", "path": ".status.since", "as": "age"}]}],
        "drill": {"ownedBy": {"group": "batch", "kind": "Job"}},
        "actions": [
          {"id": "touch", "label": "Touch", "when": {"path": ".spec.paused", "notEquals": true}, "risk": "T3",
           "call": {"verb": "patch", "type": "json", "subresource": "status"},
           "body": [{"op": "add", "path": "/metadata/annotations/at", "value": "{{ now }}"}]},
          {"id": "backup", "label": "Backup", "call": {"verb": "create"}, "target": {"group": "example.com", "version": "v1", "kind": "Backup"},
           "body": {"apiVersion": "example.com/v1", "kind": "Backup", "metadata": {"name": "{{ name }}-b"}}}
        ]
      }
    }
""".trimIndent()

private val everyKeyJson = Json.parseToJsonElement(everyKey) as JsonObject

/** [everyKeyJson] with the value at [path] (keys and indexes) replaced by [edit]'s result. */
private fun edited(path: List<Any>, edit: (JsonElement?) -> JsonElement?): JsonObject {
    fun at(element: JsonElement, rest: List<Any>): JsonElement {
        if (rest.isEmpty()) return edit(element) ?: error("cannot remove the root")
        return when (val step = rest.first()) {
            is String -> {
                val obj = element as JsonObject
                val child = obj[step]
                val changed = if (rest.size == 1) edit(child) else at(child!!, rest.drop(1))
                JsonObject(if (changed == null) obj - step else obj + (step to changed))
            }
            is Int -> {
                val array = element as JsonArray
                JsonArray(array.mapIndexed { index, item -> if (index == step) at(item, rest.drop(1)) else item })
            }
            else -> error("bad step $step")
        }
    }
    return at(everyKeyJson, path) as JsonObject
}

private fun failed(json: JsonObject, origin: DescriptorOrigin = DescriptorOrigin.BUILT_IN): Pair<DescriptorProblem, Map<String, Int>> {
    val tree = treeOf(json.toString())
    return assertIs<DescriptorLoadResult.Failed>(DescriptorLoader.load(tree, origin)).problem to tree.lines
}

class DescriptorFormatTest {
    @Test
    fun aDescriptorWithEveryKeyLoads() {
        val loaded = assertIs<DescriptorLoadResult.Loaded>(DescriptorLoader.load(treeOf(everyKey), DescriptorOrigin.BUILT_IN)).descriptor
        assertEquals(setOf("v1", "v1beta2"), loaded.versions)
        assertEquals("Status", loaded.columns[0].replaces)
        assertTrue(loaded.columns[0].primary)
        assertEquals(listOf("Storage"), loaded.sections.map { it.name })
        assertEquals(ColumnFormat.AGE, loaded.sections[0].entries[1].format)
        assertEquals(2, loaded.actions.size)
    }

    /** M6-1's acceptance on the descriptor's side: the gateway's reader gives the lines; the app's test reads real YAML. */
    @Test
    fun anUnknownColumnTypeIsRefusedAtItsOwnLine() {
        val (problem, lines) = failed(edited(listOf("spec", "columns", 1, "as")) { JsonPrimitive("colour") })
        assertEquals(lines.getValue("/spec/columns/1/as"), problem.line)
        assertEquals("spec.columns[1].as", problem.field)
        // The words are ui-kit's (`DescriptorProblemTextTest`); the code and its argument are the parser's.
        assertEquals(
            DescriptorProblem(Code.UNKNOWN_VALUE, "spec.columns[1].as", problem.line, listOf("text, status, flag, age, number")),
            problem,
        )
    }

    @Test
    fun aTypoKeyIsRefusedAtItsLineInEveryPlace() {
        val places = listOf(
            listOf<Any>() to "",
            listOf<Any>("metadata") to "metadata",
            listOf<Any>("spec") to "spec",
            listOf<Any>("spec", "match") to "spec.match",
            listOf<Any>("spec", "columns", 1) to "spec.columns[1]",
            listOf<Any>("spec", "health") to "spec.health",
            listOf<Any>("spec", "health", "failed") to "spec.health.failed",
            listOf<Any>("spec", "health", "failed", "anyOf", 1) to "spec.health.failed.anyOf[1]",
            listOf<Any>("spec", "relations", 0) to "spec.relations[0]",
            listOf<Any>("spec", "relations", 1, "kinds", 1) to "spec.relations[1].kinds[1]",
            listOf<Any>("spec", "sections", 0) to "spec.sections[0]",
            listOf<Any>("spec", "sections", 0, "fields", 1) to "spec.sections[0].fields[1]",
            listOf<Any>("spec", "drill", "ownedBy") to "spec.drill.ownedBy",
            listOf<Any>("spec", "actions", 0) to "spec.actions[0]",
            listOf<Any>("spec", "actions", 0, "call") to "spec.actions[0].call",
            listOf<Any>("spec", "actions", 0, "when") to "spec.actions[0].when",
            listOf<Any>("spec", "actions", 0, "body", 0) to "spec.actions[0].body[0]",
            listOf<Any>("spec", "actions", 1, "target") to "spec.actions[1].target",
        )
        for ((place, field) in places) {
            val json = if (place.isEmpty()) {
                JsonObject(everyKeyJson + ("colums" to JsonArray(emptyList())))
            } else {
                edited(place) { JsonObject((it as JsonObject) + ("colums" to JsonArray(emptyList()))) }
            }
            for (origin in DescriptorOrigin.entries) {
                val (problem, lines) = failed(json, origin)
                val typo = if (field.isEmpty()) "colums" else "$field.colums"
                assertEquals(typo, problem.field, "$place $origin: $problem")
                assertEquals(lines.getValue((listOf("") + place.map { "$it" } + "colums").joinToString("/")), problem.line, typo)
                assertEquals(Code.UNKNOWN_FIELD, problem.code, "$problem")
            }
        }
        // A drill is a word or a mapping of known keys only.
        val (drill, _) = failed(edited(listOf("spec", "drill")) { Json.parseToJsonElement("""{"inventry": ".a"}""") })
        assertEquals("spec.drill.inventry", drill.field)
    }

    @Test
    fun aMissingKeyIsReportedAtTheLineOfItsMapping() {
        val (problem, lines) = failed(edited(listOf("spec", "match", "kind")) { null })
        assertEquals("spec.match.kind", problem.field)
        assertEquals(lines.getValue("/spec/match"), problem.line)
        val (label, labelLines) = failed(edited(listOf("spec", "sections", 0, "fields", 1, "label")) { null })
        assertEquals("spec.sections[0].fields[1].label", label.field)
        assertEquals(labelLines.getValue("/spec/sections/0/fields/1"), label.line)
    }

    @Test
    fun everyFieldProblemCarriesItsLine() {
        val broken = listOf(
            listOf<Any>("apiVersion") to JsonPrimitive("v1"),
            listOf<Any>("kind") to JsonPrimitive("Thing"),
            listOf<Any>("metadata", "name") to JsonPrimitive("Not A Name"),
            listOf<Any>("spec", "match", "versions", 1) to JsonPrimitive("2"),
            listOf<Any>("spec", "aliases", 0) to JsonPrimitive("Two Words"),
            listOf<Any>("spec", "columns", 1, "name") to JsonPrimitive("Ready"),
            listOf<Any>("spec", "columns", 1, "path") to JsonPrimitive(".a..b"),
            listOf<Any>("spec", "columns", 1, "primary") to JsonPrimitive(true),
            listOf<Any>("spec", "columns", 1, "replaces") to JsonPrimitive("Status"),
            listOf<Any>("spec", "health", "failed", "anyOf", 1, "exists") to JsonPrimitive("yes"),
            listOf<Any>("spec", "health", "failed", "anyOf", 0, "in") to JsonArray(emptyList()),
            listOf<Any>("spec", "relations", 1, "name") to JsonPrimitive("a\u202Eb"),
            listOf<Any>("spec", "sections", 0, "fields", 1, "as") to JsonPrimitive("colour"),
            listOf<Any>("spec", "drill", "ownedBy", "kind") to JsonArray(emptyList()),
            listOf<Any>("spec", "actions", 0, "risk") to JsonPrimitive("T0"),
            listOf<Any>("spec", "actions", 0, "call", "subresource") to JsonPrimitive("exec"),
            listOf<Any>("spec", "actions", 0, "body", 0, "op") to JsonPrimitive("move"),
            listOf<Any>("spec", "actions", 1, "body", "kind") to JsonPrimitive("Role"),
            listOf<Any>("spec", "actions", 1, "id") to JsonPrimitive("touch"),
        )
        for ((path, value) in broken) {
            val (problem, lines) = failed(edited(path) { value })
            val expected = lines.getValue((listOf("") + path.map { "$it" }).joinToString("/"))
            assertEquals(expected, problem.line, "$path: $problem")
        }
    }

    @Test
    fun existsTakesOnlyTrueOrFalse() {
        for (value in listOf(JsonPrimitive("yes"), JsonPrimitive(1), JsonPrimitive("True"), JsonArray(emptyList()))) {
            val (problem, _) = failed(edited(listOf("spec", "health", "failed", "anyOf", 1, "exists")) { value })
            assertEquals("spec.health.failed.anyOf[1].exists", problem.field, "$value")
            assertEquals(Code.NOT_BOOLEAN, problem.code)
        }
        for (value in listOf(JsonPrimitive(false), JsonPrimitive("false"))) {
            val loaded = assertIs<DescriptorLoadResult.Loaded>(
                DescriptorLoader.load(
                    treeOf(
                        edited(listOf("spec", "health", "failed", "anyOf", 1, "exists")) {
                            value
                        }.toString(),
                    ),
                    DescriptorOrigin.BUILT_IN,
                ),
            ).descriptor
            val exists = (loaded.health.first().condition as Condition.AnyOf).conditions[1] as Condition.Exists
            assertEquals(false, exists.expected)
        }
    }

    @Test
    fun aConditionTakesExactlyOneOperator() {
        val two =
            failed(
                edited(listOf("spec", "health", "healthy", "allOf", 0)) {
                    JsonObject((it as JsonObject) + ("notEquals" to JsonPrimitive("x")))
                },
            )
        assertEquals("spec.health.healthy.allOf[0]", two.first.field)
        val none = failed(edited(listOf("spec", "health", "healthy")) { Json.parseToJsonElement("""{"path": ".a"}""") })
        assertEquals("spec.health.healthy", none.first.field)
        val pathWithAll =
            failed(edited(listOf("spec", "health", "healthy")) { JsonObject((it as JsonObject) + ("path" to JsonPrimitive(".a"))) })
        assertEquals("spec.health.healthy.path", pathWithAll.first.field)
        val emptyAny = failed(edited(listOf("spec", "health", "failed", "anyOf")) { JsonArray(emptyList()) })
        assertEquals("spec.health.failed.anyOf", emptyAny.first.field)
    }

    @Test
    fun namesAreShortSingleLineAndVisible() {
        val fine = "x".repeat(Texts.MAX_NAME)
        DescriptorLoader.load(
            treeOf(
                edited(listOf("spec", "columns", 1, "name")) {
                    JsonPrimitive(fine)
                }.toString(),
            ),
            DescriptorOrigin.USER,
        )
            .let { assertIs<DescriptorLoadResult.Loaded>(it) }
        val bad = listOf(
            "x".repeat(Texts.MAX_NAME + 1) to Code.NAME_TOO_LONG,
            "two\nlines" to Code.NAME_HIDDEN_CHARACTERS,
            "ad\u202Emin" to Code.NAME_HIDDEN_CHARACTERS,
            "zero\u200Bwidth" to Code.NAME_HIDDEN_CHARACTERS,
            "isolate\u2066x" to Code.NAME_HIDDEN_CHARACTERS,
            "bom\uFEFF" to Code.NAME_HIDDEN_CHARACTERS,
            "tag\uDB40\uDC41" to Code.NAME_HIDDEN_CHARACTERS,
            "blank\u2800" to Code.NAME_HIDDEN_CHARACTERS,
            "select\uFE0F" to Code.NAME_HIDDEN_CHARACTERS,
            "mongol\u180B" to Code.NAME_HIDDEN_CHARACTERS,
            " padded" to Code.NAME_SPACES,
            "" to Code.NAME_EMPTY,
        )
        val places = listOf(
            listOf<Any>("spec", "columns", 1, "name"),
            listOf<Any>("spec", "relations", 0, "name"),
            listOf<Any>("spec", "sections", 0, "name"),
            listOf<Any>("spec", "sections", 0, "fields", 0, "label"),
        )
        for (place in places) {
            for ((name, code) in bad) {
                val (problem, _) = failed(edited(place) { JsonPrimitive(name) }, DescriptorOrigin.USER)
                assertEquals(code, problem.code, "$place ${Texts.quote(name)}")
                if (code == Code.NAME_TOO_LONG) assertEquals(listOf("40"), problem.args)
            }
        }
        // 40 characters, one of them outside the basic plane, still fit.
        val emoji = "\uD83D\uDE80" + "x".repeat(Texts.MAX_NAME - 1)
        assertNull(Texts.nameProblem(emoji))
    }

    @Test
    fun columnsHaveOnePrimaryAndReplaceAServerColumnOnce() {
        val twoPrimaries = failed(edited(listOf("spec", "columns", 1, "primary")) { JsonPrimitive(true) })
        assertEquals("spec.columns[1].primary", twoPrimaries.first.field)
        val notBoolean = failed(edited(listOf("spec", "columns", 1, "primary")) { JsonPrimitive("yes") })
        assertEquals(Code.NOT_BOOLEAN, notBoolean.first.code)
        val replacedTwice = failed(edited(listOf("spec", "columns", 1, "replaces")) { JsonPrimitive("Status") })
        assertEquals("spec.columns[1].replaces", replacedTwice.first.field)
    }

    @Test
    fun sectionsAndVersionsAreBounded() {
        val section = (everyKeyJson.getValue("spec") as JsonObject).getValue("sections").let { (it as JsonArray)[0] as JsonObject }
        val nine = JsonArray((1..DescriptorLimits.MAX_SECTIONS + 1).map { JsonObject(section + ("name" to JsonPrimitive("S$it"))) })
        assertEquals("spec.sections", failed(edited(listOf("spec", "sections")) { nine }).first.field)
        val field = (section.getValue("fields") as JsonArray)[0] as JsonObject
        val many = JsonArray((1..DescriptorLimits.MAX_SECTION_FIELDS + 1).map { JsonObject(field + ("label" to JsonPrimitive("F$it"))) })
        assertEquals("spec.sections[0].fields", failed(edited(listOf("spec", "sections", 0, "fields")) { many }).first.field)
        val noFields = failed(edited(listOf("spec", "sections", 0, "fields")) { JsonArray(emptyList()) })
        assertEquals("spec.sections[0].fields", noFields.first.field)
        val noVersions = failed(edited(listOf("spec", "match", "versions")) { JsonArray(emptyList()) })
        assertEquals("spec.match.versions", noVersions.first.field)
    }

    @Test
    fun aFailedDocumentStillNamesItsKind() {
        val failed = assertIs<DescriptorLoadResult.Failed>(
            DescriptorLoader.load(
                treeOf(
                    edited(listOf("spec", "columns", 1, "as")) {
                        JsonPrimitive("colour")
                    }.toString(),
                ),
                DescriptorOrigin.USER,
            ),
        )
        assertEquals("widget", failed.name)
        assertEquals(GroupKind("example.com", "Widget"), failed.match)
        // A typo in spec, read after the match, keeps the kind as well.
        val typo = assertIs<DescriptorLoadResult.Failed>(
            DescriptorLoader.load(
                treeOf(
                    edited(listOf("spec")) {
                        JsonObject((it as JsonObject) + ("colums" to JsonArray(emptyList())))
                    }.toString(),
                ),
                DescriptorOrigin.USER,
            ),
        )
        assertEquals(GroupKind("example.com", "Widget"), typo.match)
    }

    @Test
    fun aProblemQuotesAtMostFortyCharactersOfTheTextAndNoInvisibleOne() {
        val long = "x".repeat(100) + "\u202E"
        val (version, _) = failed(edited(listOf("apiVersion")) { JsonPrimitive("v$long") })
        assertTrue("x".repeat(41) !in version.toString(), version.toString())
        val (key, _) = failed(edited(listOf("spec")) { JsonObject((it as JsonObject) + ("k\u202E$long" to JsonPrimitive(1))) })
        assertTrue("\u202E" !in key.toString() && "x".repeat(41) !in key.toString(), key.toString())
        assertTrue("U+202E" in key.toString(), key.toString())
        val (variable, _) = failed(
            edited(listOf("spec", "actions", 1, "body", "metadata", "name")) { JsonPrimitive("{{ ${"y".repeat(100)} }}") },
        )
        assertTrue("y".repeat(41) !in variable.toString(), variable.toString())
        val (path, _) = failed(edited(listOf("spec", "columns", 1, "path")) { JsonPrimitive(".a.\u202E" + "z".repeat(200) + "[") })
        assertTrue("z".repeat(41) !in path.toString() && "\u202E" !in path.toString(), path.toString())
    }

    @Test
    fun theTreeBridgeKeepsNumbersAndHidesMaskedValues() {
        val tree = treeOf("""{"a": 1.0, "b": 10000000000000000000001, "c": "x"}""")
        val json = FieldNodes.toJson(tree.content, 16)
        assertEquals("""{"a":1.0,"b":10000000000000000000001,"c":"x"}""", json.toString())
        val masked = FieldNodes.toJson(
            io.github.johnnycube.pock8s.domain.model.FieldNode.Fields(
                listOf(
                    io.github.johnnycube.pock8s.domain.model.Field("m", io.github.johnnycube.pock8s.domain.model.FieldNode.Masked(8, "fp")),
                    io.github.johnnycube.pock8s.domain.model.Field(
                        "n",
                        io.github.johnnycube.pock8s.domain.model.FieldNode.Numeric("1,\"x\":2"),
                    ),
                ),
            ),
            16,
        )
        // A literal that is not a JSON number cannot write raw JSON into a body.
        assertEquals("""{"m":null,"n":"1,\"x\":2"}""", masked.toString())
        for (number in listOf("0", "-1", "1.5e-3", "2E+10", "10")) assertTrue(FieldNodes.isJsonNumber(number), number)
        for (text in listOf("", "-", "01", "1.", ".5", "1e", "NaN", "Infinity", "0x10", "1 ")) {
            assertTrue(
                !FieldNodes.isJsonNumber(text),
                text,
            )
        }
    }

    @Test
    fun aTreeLargerOrDeeperThanTheLimitsIsRefusedWithoutACopy() {
        // An anchor bomb as the reader hands it over: one subtree, shared, repeated. The walk counts every repeat and stops.
        var shared: io.github.johnnycube.pock8s.domain.model.FieldNode = io.github.johnnycube.pock8s.domain.model.FieldNode.Text(
            "x".repeat(100),
        )
        repeat(9) { shared = io.github.johnnycube.pock8s.domain.model.FieldNode.Items(List(10) { shared }) }
        val bomb = io.github.johnnycube.pock8s.domain.model.FieldNode.Fields(
            (everyKeyJson.entries.map { (k, v) -> io.github.johnnycube.pock8s.domain.model.Field(k, node(v)) }) +
                io.github.johnnycube.pock8s.domain.model.Field("x", shared),
        )
        val tooLarge = assertIs<DescriptorLoadResult.Failed>(
            DescriptorLoader.load(
                io.github.johnnycube.pock8s.domain.descriptor.DescriptorTree(bomb, mapOf("" to 1, "/x" to 30)),
                DescriptorOrigin.USER,
            ),
        )
        assertEquals(DescriptorProblem(Code.TOO_LARGE_READ, null, tooLarge.problem.line, listOf("64")), tooLarge.problem)
        assertNotNull(tooLarge.problem.line)
        var deep: io.github.johnnycube.pock8s.domain.model.FieldNode = io.github.johnnycube.pock8s.domain.model.FieldNode.Null
        repeat(10_000) { deep = io.github.johnnycube.pock8s.domain.model.FieldNode.Items(listOf(deep)) }
        val tooDeep = assertIs<DescriptorLoadResult.Failed>(
            DescriptorLoader.load(
                io.github.johnnycube.pock8s.domain.descriptor.DescriptorTree(
                    io.github.johnnycube.pock8s.domain.model.FieldNode.Fields(
                        listOf(io.github.johnnycube.pock8s.domain.model.Field("d", deep)),
                    ),
                ),
                DescriptorOrigin.USER,
            ),
        )
        assertEquals(DescriptorProblem(Code.TOO_DEEP, args = listOf("16")), tooDeep.problem.copy(line = null))
    }
}
