package io.github.johnnycube.pock8s.domain.usecase.descriptor

import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.palette.KindResolution
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteContext
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteResolution
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolvePaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.kindIndex
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ObserveKindAliasesTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val session = sessions.session(cluster).also { it.discovery.ready(Fixtures.catalog) }
    private val widget = Fixtures.widgets.groupKind
    private val entry = ComfortEntry(widget, "widget", DescriptorOrigin.BUILT_IN, "pack", aliases = listOf("wdg", "po"))
    private val gadget =
        ComfortEntry(GroupKind("example.com", "Gadget"), "gadget", DescriptorOrigin.BUILT_IN, "pack", aliases = listOf("gd"))

    @Test
    fun aServedKindsDescriptorGivesItsAliasesAndAnUnservedOneNone() = runTest {
        val runtime = FakeDescriptorRuntime(ComfortCatalog(listOf(entry, gadget), revision = 1))
        assertEquals(mapOf(widget to setOf("wdg", "po")), ObserveKindAliases(sessions, runtime)(cluster).first())
    }

    @Test
    fun aDescriptorForOtherVersionsGivesNoAlias() = runTest {
        val runtime = FakeDescriptorRuntime(ComfortCatalog(listOf(entry.copy(versions = setOf("v1beta2"))), revision = 1))
        assertEquals(emptyMap(), ObserveKindAliases(sessions, runtime)(cluster).first())
    }

    /** The palette resolves a descriptor's alias, and the core group still wins a clash (spec, name clashes). */
    @Test
    fun thePaletteGoesToTheAliasedKindAndCoreWinsAClash() {
        val aliases = mapOf(widget to setOf("wdg", "po"))
        val index = Fixtures.catalog.kindIndex(aliases)
        assertEquals(widget, assertIs<KindResolution.Resolved>(index.resolve("wdg")).entry.target)
        assertEquals(GroupKind.POD, assertIs<KindResolution.Resolved>(index.resolve("po")).entry.target)
        val context = PaletteContext(browse = null, catalog = Fixtures.catalog, clusters = emptyList(), aliases = aliases)
        val resolution = ResolvePaletteCommand(TestWriteAuthority(TestTime(), sha256 = FakeSha256).guard)("wdg", context)
        assertEquals(widget, assertIs<PaletteResolution.ChangeContext>(resolution).context.kind)
    }
}
