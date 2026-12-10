package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.pock8s.data.kube.EditFixtures.CONFIG_MAPS_RESOURCE
import io.github.johnnycube.pock8s.data.kube.EditFixtures.CONFIG_MAP_REF
import io.github.johnnycube.pock8s.data.kube.EditFixtures.Rig
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds

/**
 * The budgets of the M4-1 design (3.4) for a 5,000-line object, on the CPU time of the test thread, which a machine
 * busy with other builds does not inflate: opening it (read, mask, encode, tokens, owners) within 300 ms, and
 * validating it and rendering its canonical body within 200 ms. The device's own measurement stays with M9-2.
 */
class EditCostTest {
    private val threads = ManagementFactory.getThreadMXBean()

    private inline fun cpu(block: () -> Unit): Duration {
        val start = threads.currentThreadCpuTime
        block()
        return (threads.currentThreadCpuTime - start).nanoseconds
    }

    private fun median(times: List<Duration>): Duration = times.sorted()[times.size / 2]

    /**
     * An object of some 5,000 lines: 500 items of ten fields, 300 data keys, the copy `kubectl apply` keeps, and the
     * `managedFields` of four Apply managers, which share the data keys and own the items, so the owners of every value
     * are looked up as they are at open.
     */
    private fun large(): KubeObject = KubeObject(
        buildJsonObject {
            put("apiVersion", "v1")
            put("kind", "ConfigMap")
            put(
                "metadata",
                buildJsonObject {
                    put("name", "settings")
                    put("namespace", "team-a")
                    put("uid", "uid-settings")
                    put("resourceVersion", "9")
                    put("annotations", buildJsonObject { put(SecretMasking.LAST_APPLIED, "{\"data\":{}}".repeat(200)) })
                    put("managedFields", JsonArray(List(MANAGERS) { manager(it) }))
                },
            )
            put("data", JsonObject((0 until DATA_KEYS).associate { "key-$it" to JsonPrimitive("value $it") }))
            put(
                "items",
                JsonArray(
                    List(500) { index ->
                        JsonObject((0 until 10).associate { field -> "field$field" to JsonPrimitive("value $index-$field: on") })
                    },
                ),
            )
        },
    )

    /** Manager [index] owns every [MANAGERS]th data key; the first also owns the items, a list it set as a whole. */
    private fun manager(index: Int): JsonObject = buildJsonObject {
        put("manager", "applier-$index")
        put("operation", "Apply")
        put("apiVersion", "v1")
        put("time", "2026-12-0${index + 1}T08:00:00Z")
        put("fieldsType", "FieldsV1")
        put(
            "fieldsV1",
            buildJsonObject {
                put("f:data", JsonObject((index until DATA_KEYS step MANAGERS).associate { "f:key-$it" to JsonObject(emptyMap()) }))
                if (index == 0) put("f:items", JsonObject(emptyMap()))
            },
        )
    }

    @Test
    fun aFiveThousandLineObjectOpensAndValidatesWithinBudget() = runBlocking {
        val rig = Rig()
        rig.client.put(CONFIG_MAPS_RESOURCE, large())
        lateinit var base: EditBase
        // Warm up: the first run in a JVM loads and compiles the YAML reader and writer, which a device does once.
        repeat(WARM_UP) { base = rig.open(CONFIG_MAP_REF) }
        val lines = base.text.lines().size
        assertTrue(lines >= 5_000, "$lines lines")
        assertEquals(DATA_KEYS + 1, base.ownership.byPath.size, "the data keys and the items have owners")
        val text = base.text.replace("value 7-3: on", "value 7-3: off")
        repeat(WARM_UP) { rig.ready(base, text) }
        val opens = List(RUNS) { cpu { rig.open(CONFIG_MAP_REF) } }
        val prepares = List(RUNS) { cpu { rig.ready(base, text) } }
        println("Edit of $lines lines: open ${median(opens)}, prepare ${median(prepares)} CPU time of the test thread")
        assertTrue(median(opens) <= OPEN_BUDGET, "open took ${median(opens)}")
        assertTrue(median(prepares) <= PREPARE_BUDGET, "prepare took ${median(prepares)}")
    }

    private companion object {
        const val WARM_UP = 5
        const val RUNS = 7
        const val MANAGERS = 4
        const val DATA_KEYS = 300
        val OPEN_BUDGET = 300.milliseconds
        val PREPARE_BUDGET = 200.milliseconds
    }
}
