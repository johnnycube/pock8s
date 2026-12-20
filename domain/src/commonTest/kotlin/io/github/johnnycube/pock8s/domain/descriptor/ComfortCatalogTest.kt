package io.github.johnnycube.pock8s.domain.descriptor

import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class ComfortCatalogTest {
    private val widget = GroupKind("example.com", "Widget")
    private val builtIn = ComfortEntry(widget, "widget", DescriptorOrigin.BUILT_IN, "pack-0")
    private val user = ComfortEntry(widget, "my-widget", DescriptorOrigin.USER, "my.yaml", replacesBuiltIn = "widget")
    private val problem =
        DescriptorProblem(DescriptorProblem.Code.UNKNOWN_VALUE, "spec.columns[1].as", 12, listOf("text, status, flag, age, number"))

    private fun broken(origin: DescriptorOrigin) = BrokenDescriptor(origin, "x.yaml", 0, "w", widget, problem)

    @Test
    fun aKindWithoutADescriptorIsGeneric() {
        assertEquals(KindComfort.None, ComfortCatalog.Empty.comfortFor(widget, "v1"))
        assertEquals(KindComfort.None, ComfortCatalog(listOf(builtIn)).comfortFor(GroupKind("example.com", "Gadget"), "v1"))
    }

    @Test
    fun theEntryInForceApplies() {
        assertEquals(KindComfort.Applied(user), ComfortCatalog(listOf(user)).comfortFor(widget, "v1"))
    }

    @Test
    fun aDeclaredVersionMustBeTheServedOne() {
        val written = builtIn.copy(versions = setOf("v1beta2"))
        assertEquals(KindComfort.Mismatch(written, "v1"), ComfortCatalog(listOf(written)).comfortFor(widget, "v1"))
        assertEquals(KindComfort.Applied(written), ComfortCatalog(listOf(written)).comfortFor(widget, "v1beta2"))
    }

    @Test
    fun aBrokenUserDescriptorIsShownAndNotSkippedForTheBuiltIn() {
        val catalog = ComfortCatalog(listOf(builtIn), broken = listOf(broken(DescriptorOrigin.USER)))
        val comfort = assertIs<KindComfort.Broken>(catalog.comfortFor(widget, "v1"))
        assertEquals(broken(DescriptorOrigin.USER).problem, comfort.descriptor.problem)
    }

    @Test
    fun aBrokenBuiltInFallsBackToGenericWithItsProblem() {
        val catalog = ComfortCatalog(broken = listOf(broken(DescriptorOrigin.BUILT_IN)))
        assertIs<KindComfort.Broken>(catalog.comfortFor(widget, "v1"))
        // A loaded user descriptor wins over a broken built-in, and over a second user document that failed.
        assertEquals(KindComfort.Applied(user), catalog.copy(entries = listOf(user)).comfortFor(widget, "v1"))
        val both = ComfortCatalog(listOf(user), broken = listOf(broken(DescriptorOrigin.USER)))
        assertEquals(KindComfort.Applied(user), both.comfortFor(widget, "v1"))
    }

    /** A problem is a code and the arguments its words take, never prose: a wrong count is a programming error. */
    @Test
    fun aProblemCarriesExactlyTheArgumentsOfItsCode() {
        DescriptorProblem(DescriptorProblem.Code.REQUIRED, "spec", 3)
        assertFailsWith<IllegalArgumentException> { DescriptorProblem(DescriptorProblem.Code.REQUIRED, args = listOf("x")) }
        assertFailsWith<IllegalArgumentException> { DescriptorProblem(DescriptorProblem.Code.TOO_DEEP) }
        assertEquals("DescriptorSource(USER, a.yaml, 5 characters)", DescriptorSource(DescriptorOrigin.USER, "a.yaml", "token").toString())
    }
}
