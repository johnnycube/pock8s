package io.github.johnnycube.pock8s.feature.shell.picker

import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NamespaceSource
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.shell.ShellHarness
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PickerContentsTest {
    private fun choices(
        names: List<String> = listOf("default", "payments", "shop"),
        source: NamespaceSource = NamespaceSource.LISTED,
        current: NamespaceScope? = NamespaceScope.Named("shop"),
        previous: NamespaceScope? = NamespaceScope.Named("payments"),
        favourites: List<String> = listOf("payments"),
        recents: List<String> = listOf("payments", "default"),
        manual: Boolean = false,
    ) = NamespaceChoices(names, source, current, previous, favourites, recents, manual, null)

    @Test
    fun `namespaces come as previous and all and favourites and recents not already favourite then the full list`() {
        val content = PickerContents.namespaces(choices())
        assertEquals(
            listOf(SectionKind.PREVIOUS, SectionKind.SCOPE, SectionKind.FAVOURITES, SectionKind.RECENTS, SectionKind.ALL),
            content.sections.map { it.kind },
        )
        assertEquals(listOf("default"), content.sections.single { it.kind == SectionKind.RECENTS }.rows.map { it.label })
        assertTrue(content.sections.single { it.kind == SectionKind.ALL }.rows.single { it.label == "shop" }.selected)
        assertNull(content.notice)
    }

    @Test
    fun `a namespace list from the fallback says so and allows typing a name`() {
        val content = PickerContents.namespaces(choices(source = NamespaceSource.FALLBACK, manual = true))
        assertEquals(PickerNotice.NAMESPACES_FALLBACK, content.notice)
        assertTrue(content.manualEntry)
        assertTrue(PickerContents.namespaces(null).loading)
    }

    @Test
    fun `forbidden kinds stay visible behind the counter and cannot be picked`() {
        val ready = KindsState.Ready(
            catalog = Fixtures.catalog,
            listable = Fixtures.catalog.preferred - Fixtures.secrets,
            restricted = listOf(Fixtures.secrets),
            rulesKnown = true,
        )
        val content = PickerContents.kinds(ready, PickerHistory(), current = null, previous = null)
        val restricted = content.restricted.single()
        assertEquals("secrets", restricted.label)
        assertTrue(restricted.restricted)
        assertNull(restricted.favourite)
        assertFalse(content.rows.any { it.label == "secrets" })
    }

    @Test
    fun `unknown rules are said not hidden`() {
        val ready = KindsState.Ready(Fixtures.catalog, Fixtures.catalog.preferred, emptyList(), rulesKnown = false)
        assertEquals(PickerNotice.KINDS_RULES_UNKNOWN, PickerContents.kinds(ready, PickerHistory(), null, null).notice)
    }

    @Test
    fun `clusters put the previous one first and sort the rest by name`() {
        val content = PickerContents.clusters(
            listOf(ShellHarness.STAGING, ShellHarness.PROD, ShellHarness.LAB),
            active = ShellHarness.LAB.id,
            previous = ShellHarness.PROD.id,
        )
        assertEquals("prod-eu-1", content.sections.first { it.kind == SectionKind.PREVIOUS }.rows.single().label)
        assertEquals(
            listOf("homelab", "prod-eu-1", "staging"),
            content.sections.single { it.kind == SectionKind.ALL }.rows.map { it.label },
        )
    }

    /** The address in the demo's configuration is none anybody could reach, so neither the row nor its words name it. */
    @Test
    fun `the demo cluster names no server`() {
        val content = PickerContents.clusters(listOf(ShellHarness.DEMO, ShellHarness.LAB), active = null, previous = ShellHarness.DEMO.id)
        val (demo, real) = content.rows.partition { it.cluster?.demo == true }
        assertEquals(listOf(null, null), demo.map { it.detail }, "under Previous and in the full list")
        assertEquals(ShellHarness.LAB.endpoint.origin.toString(), real.single().detail)
    }

    @Test
    fun `without a cluster the picker has no section and no heading`() =
        assertEquals(emptyList(), PickerContents.clusters(emptyList(), active = null, previous = null).sections)
}
