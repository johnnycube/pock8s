package io.github.johnnycube.pock8s.data.kube

import com.sun.management.ThreadMXBean
import io.github.johnnycube.pock8s.data.kube.OpenApiFixtures.path
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import kotlinx.serialization.json.Json
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.measureTime

/**
 * What the first description of a Pod field costs, on the real 1.6 MB `api/v1` document of a k3s 1.37 server: reading
 * the downloaded document (a cold cache: nothing stored, nothing parsed), reading what the store kept of it (a warm
 * disk cache, after a restart), and asking a field of a document already parsed (warm in memory, every field after
 * the first). The download itself is the network's and is not measured here.
 *
 * The budgets are on allocated bytes, which do not depend on how busy the machine is; the times are printed for the
 * record. A budget that fails means the document is parsed whole again, or a lookup started converting the kind.
 */
class SchemaCostTest {
    private val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
    private val image = path("spec.containers[].image")

    private inline fun allocated(block: () -> Unit): Long {
        val thread = Thread.currentThread().threadId()
        val before = threads.getThreadAllocatedBytes(thread)
        block()
        return threads.getThreadAllocatedBytes(thread) - before
    }

    private fun median(times: List<Duration>): Duration = times.sorted()[times.size / 2]

    @Test
    fun theFirstDescriptionOfAPodReadsTheSchemasOnlyAndTheNextOnesWalkAPath() {
        val body = OpenApiFixtures.bytes("api-v1")
        lateinit var document: OpenApiDocument

        // The first run in a new JVM also loads and compiles the JSON reader, which a device does once per process.
        val firstEver = measureTime {
            document = OpenApiDocument.parse(body, "hash")
            assertIs<FieldLookup.Described>(document.lookup(OpenApiFixtures.POD, image))
        }
        Json.parseToJsonElement(body.decodeToString())

        val stored = assertNotNull(OpenApiDocument.schemasOnly(body))
        OpenApiDocument.parse(stored, "hash")

        val cold = allocated { OpenApiDocument.parse(body, "hash").lookup(OpenApiFixtures.POD, image) }
        val disk = allocated { OpenApiDocument.parse(stored, "hash").lookup(OpenApiFixtures.POD, image) }
        val whole = allocated { Json.parseToJsonElement(body.decodeToString()) }
        val warm = allocated { repeat(LOOKUPS) { document.lookup(OpenApiFixtures.POD, image) } } / LOOKUPS
        val coldTimes = ArrayList<Duration>(RUNS)
        val diskTimes = ArrayList<Duration>(RUNS)
        val wholeTimes = ArrayList<Duration>(RUNS)
        // Taken in turns, so none is measured while another's code is still being compiled.
        repeat(RUNS) {
            coldTimes += measureTime { OpenApiDocument.parse(body, "hash").lookup(OpenApiFixtures.POD, image) }
            diskTimes += measureTime { OpenApiDocument.parse(stored, "hash").lookup(OpenApiFixtures.POD, image) }
            wholeTimes += measureTime { Json.parseToJsonElement(body.decodeToString()) }
        }
        val warmTimes = List(RUNS) { measureTime { repeat(LOOKUPS) { document.lookup(OpenApiFixtures.POD, image) } } / LOOKUPS }

        println(
            "api/v1 ${body.size} bytes. Cold (parse and first field): $firstEver the first time in this JVM, " +
                "${median(coldTimes)} once warmed up, ${cold / KIB} KiB allocated. " +
                "Warm disk cache (${stored.size} bytes stored, parse and first field): ${median(diskTimes)}, ${disk / KIB} KiB. " +
                "The whole document as a tree: ${median(wholeTimes)}, ${whole / KIB} KiB. " +
                "Warm in memory (one more field): ${median(warmTimes)}, $warm bytes allocated.",
        )
        assertTrue(cold < COLD_BUDGET, "reading the document allocated $cold bytes")
        assertTrue(disk < COLD_BUDGET, "reading the stored schemas allocated $disk bytes")
        assertTrue(cold < whole / 2, "leaving `paths` unread saves more than half: $cold of $whole bytes")
        assertTrue(warm < WARM_BUDGET, "one field of a parsed document allocated $warm bytes")
    }

    private companion object {
        const val KIB = 1024
        const val RUNS = 25
        const val LOOKUPS = 1_000

        /** The text and the tree of `components.schemas`, 28 % of the document; the whole document as a tree is 13 MiB. */
        const val COLD_BUDGET = 6L * 1024 * 1024

        /** A path of four steps: a few short lists and one description. */
        const val WARM_BUDGET = 8L * 1024
    }
}
