package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.testing.SchemaFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The descriptions the fakes show (demo clusters, goldens) are what a real server's documents say, read by the real
 * reader. Without this a fixture could show a fact no cluster publishes, and a golden would bless it.
 */
class SchemaFixturesTest {
    @Test
    fun everyFixtureIsWhatTheServersDocumentSays() {
        val documents = mapOf("" to OpenApiFixtures.document("api-v1"), "apps" to OpenApiFixtures.document("apps-v1"))
        assertTrue(SchemaFixtures.all.size > 100, "the fixtures are there: ${SchemaFixtures.all.size}")
        SchemaFixtures.all.forEach { fixture ->
            val document = documents.getValue(fixture.gvk.groupKind.group)
            // `*` is no property of a map's schema, so the reader takes it for an entry, as it takes any key.
            assertEquals(FieldLookup.Described(fixture), document.lookup(fixture.gvk, fixture.path), fixture.path.text)
        }
    }
}
