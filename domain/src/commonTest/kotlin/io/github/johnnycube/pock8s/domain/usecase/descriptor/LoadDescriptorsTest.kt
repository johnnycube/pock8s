package io.github.johnnycube.pock8s.domain.usecase.descriptor

import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorSource
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTree
import io.github.johnnycube.pock8s.domain.descriptor.SourcedTree
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorPacks
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorTexts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LoadDescriptorsTest {
    private fun tree(name: String) = DescriptorTree(FieldNode.Fields(listOf(Field("name", FieldNode.Text(name)))), mapOf("" to 1))

    private val texts = FakeDescriptorTexts(
        mutableMapOf(
            "two documents" to DescriptorTextReading.Read(listOf(tree("a"), tree("b"))),
            "mine" to DescriptorTextReading.Read(listOf(tree("m"))),
            "broken" to DescriptorTextReading.Refused(DescriptorProblem(DescriptorProblem.Code.YAML_SYNTAX, line = 4)),
        ),
    )
    private val runtime = FakeDescriptorRuntime()
    private val load = LoadDescriptors(texts, FakeDescriptorPacks(listOf("two documents")), runtime)

    @Test
    fun everyDocumentOfEveryTextReachesTheRuntimeInOneLoad() {
        load(listOf(DescriptorSource(DescriptorOrigin.USER, "mine.yaml", "mine")))
        val only = runtime.loads.single()
        assertEquals(listOf(SourcedTree.Read("pack-0", 0, tree("a")), SourcedTree.Read("pack-0", 1, tree("b"))), only.packs)
        assertEquals(listOf(SourcedTree.Read("mine.yaml", 0, tree("m"))), only.user)
        assertEquals(listOf("two documents", "mine"), texts.read)
    }

    @Test
    fun anUnreadableTextIsKeptAsTheProblemOfItsSource() {
        load(listOf(DescriptorSource(DescriptorOrigin.USER, "bad.yaml", "broken")))
        val unreadable = SourcedTree.Unreadable("bad.yaml", DescriptorProblem(DescriptorProblem.Code.YAML_SYNTAX, line = 4))
        assertEquals(listOf(unreadable), runtime.loads.single().user)
    }

    @Test
    fun theRuntimesCatalogIsWhatTheAppSees() {
        val entry = ComfortEntry(GroupKind("example.com", "Widget"), "w", DescriptorOrigin.BUILT_IN, "pack-0")
        runtime.catalogAfterLoad = ComfortCatalog(listOf(entry))
        load()
        assertEquals(listOf(entry), runtime.catalog.value.entries)
    }

    @Test
    fun aUserTextCannotPassAsAPack() {
        assertFailsWith<IllegalArgumentException> { load(listOf(DescriptorSource(DescriptorOrigin.BUILT_IN, "fake-pack.yaml", "mine"))) }
        assertEquals(emptyList(), runtime.loads)
    }
}
