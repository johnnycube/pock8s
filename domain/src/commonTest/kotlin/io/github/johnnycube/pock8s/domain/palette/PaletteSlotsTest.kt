package io.github.johnnycube.pock8s.domain.palette

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class PaletteSlotsTest {
    private val namespaced = setOf("po", "pods", "deploy", "deployments", "hr", "ks", "svc")
    private val clusterScoped = setOf("no", "nodes", "ns-crd")

    private fun slot(input: String, caret: Int = input.length): PaletteSlot = PaletteSlots.at(input, caret) { word ->
        when (word) {
            in namespaced -> KindScope.NAMESPACED
            in clusterScoped -> KindScope.CLUSTER
            else -> null
        }
    }

    /** `|` marks the caret. */
    private fun at(marked: String): PaletteSlot = slot(marked.replace("|", ""), marked.indexOf('|'))

    private fun namespace(marked: String): PaletteSlot.Namespace = assertIs<PaletteSlot.Namespace>(at(marked), marked)

    @Test
    fun tokensKeepTheirPositionAndDropALeadingColon() {
        assertEquals(
            listOf(PaletteToken("po", 1, 3), PaletteToken("kube-system", 5, 16)),
            PaletteSlots.tokens(":po  kube-system "),
        )
        assertEquals(listOf(PaletteToken("po", 2, 4)), PaletteSlots.tokens(": po"))
        assertEquals(emptyList(), PaletteSlots.tokens("   "))
    }

    @Test
    fun theFirstWordIsTheKindSlot() {
        assertEquals(PaletteSlot.Kind(PaletteToken("", 0, 0)), at("|"))
        assertEquals(PaletteSlot.Kind(PaletteToken("dep", 0, 3)), at("dep|"))
        assertEquals(PaletteSlot.Kind(PaletteToken("dep", 1, 4)), at(":dep|"))
        // Editing the kind of a longer line.
        assertEquals(PaletteSlot.Kind(PaletteToken("dep", 0, 3)), at("de|p kube-system"))
        assertEquals(PaletteSlot.Kind(PaletteToken("deploy", 0, 6)), at("deploy|"))
    }

    @Test
    fun theWordAfterACompleteKindIsTheNamespaceSlot() {
        assertEquals(PaletteSlot.Namespace(PaletteToken("", 7, 7), "deploy", null), at("deploy |"))
        assertEquals(PaletteSlot.Namespace(PaletteToken("kub", 7, 10), "deploy", null), at("deploy kub|"))
        assertEquals("kub", namespace("deploy kub|").query)
    }

    @Test
    fun aliasesAndCaseCountAsKinds() {
        assertEquals("hr", namespace("hr fl|").kind)
        assertEquals("po", namespace("PO kube|").kind)
        assertEquals("deployments", namespace(":deployments |").kind)
    }

    @Test
    fun multipleSpacesAndTheCaretMidString() {
        assertEquals(PaletteSlot.Namespace(PaletteToken("kub", 5, 8), "po", null), at("po   kub|"))
        // Between the words, nearer neither: an empty word at the caret.
        assertEquals(PaletteSlot.Namespace(PaletteToken("", 3, 3), "po", "homelab"), at("po | @homelab"))
        // Inside a word, at its start or in the middle, the whole word is the slot's.
        assertEquals(PaletteToken("kube", 3, 7), namespace("po |kube @homelab").token)
        assertEquals(PaletteToken("kube", 3, 7), namespace("po ku|be @homelab").token)
    }

    @Test
    fun theContextBeforeOrAfterTheNamespaceTargetsItsCluster() {
        assertEquals("homelab", namespace("po @homelab kub|").context)
        assertEquals("homelab", namespace("po kub| @homelab").context)
        assertEquals(null, namespace("po kub|").context)
    }

    @Test
    fun allNamespacesIsANamespaceOption() {
        assertEquals("-", namespace("po -|").query)
        assertEquals("-A", namespace("po -A|").query)
        assertEquals("--all", namespace("po --all|").query)
        // Once given, the namespace slot is filled.
        assertIs<PaletteSlot.Next>(at("po -A |"))
        assertEquals(PaletteSlot.None, at("po -A kub|"))
        assertEquals(PaletteSlot.None, at("po -x|"))
    }

    @Test
    fun aWordStartingWithAtIsTheContextSlot() {
        assertEquals(PaletteSlot.Context(PaletteToken("@", 3, 4), "po"), at("po @|"))
        val context = assertIs<PaletteSlot.Context>(at("po kube-system @hom|"))
        assertEquals("hom", context.query)
        assertEquals(true, context.sigil)
        assertIs<PaletteSlot.Context>(at("po @hom| kube-system"))
        // A second context is invalid; nothing to suggest.
        assertEquals(PaletteSlot.None, at("po @homelab @pr|"))
    }

    @Test
    fun filtersAndSelectorsAreFreeText() {
        assertEquals(PaletteSlot.None, at("po /cra|"))
        assertEquals(PaletteSlot.None, at("po kube-system /crash loop|"))
        assertEquals(PaletteSlot.None, at("/cra|"))
        assertEquals(PaletteSlot.None, at("po -l|"))
        assertEquals(PaletteSlot.None, at("po -l |"))
        assertEquals(PaletteSlot.None, at("po -l app=a|"))
        // A selector with spaces holds the caret until it is complete.
        assertEquals(PaletteSlot.None, at("po -l env in (prod, |"))
        assertEquals(PaletteSlot.None, at("po -l env in (prod, sta|"))
        assertEquals(PaletteSlot.None, at("po -l app = |"))
        assertEquals(PaletteSlot.Namespace(PaletteToken("", 25, 25), "po", null), at("po -l env in (prod, dev) |"))
        // Before the filter the namespace slot is still open.
        assertEquals(PaletteSlot.Namespace(PaletteToken("ku", 3, 5), "po", null), at("po ku| /crash"))
        // A selector does not fill the namespace slot.
        assertEquals(PaletteSlot.Namespace(PaletteToken("", 14, 14), "po", null), at("po -l app=api |"))
    }

    @Test
    fun afterACompleteNamespaceTheMissingPartsAreNext() {
        assertEquals(
            PaletteSlot.Next(PaletteToken("", 15, 15), listOf(GrammarPart.CONTEXT, GrammarPart.FILTER, GrammarPart.SELECTOR)),
            at("po kube-system |"),
        )
        assertEquals(listOf(GrammarPart.FILTER, GrammarPart.SELECTOR), assertIs<PaletteSlot.Next>(at("po kube-system @homelab |")).parts)
        assertEquals(listOf(GrammarPart.CONTEXT), assertIs<PaletteSlot.Next>(at("po kube-system | /crash")).parts)
        // A selector and a text filter go together, so `/` is still offered after `-l`.
        assertEquals(listOf(GrammarPart.CONTEXT, GrammarPart.FILTER), assertIs<PaletteSlot.Next>(at("po kube-system -l app=api |")).parts)
        assertEquals(listOf(GrammarPart.FILTER), assertIs<PaletteSlot.Next>(at("po kube-system @homelab -l app=api |")).parts)
        // A second namespace is invalid; nothing to suggest.
        assertEquals(PaletteSlot.None, at("po kube-system kub|"))
    }

    @Test
    fun aClusterScopedKindHasNoNamespaceSlot() {
        assertEquals(listOf(GrammarPart.CONTEXT, GrammarPart.FILTER, GrammarPart.SELECTOR), assertIs<PaletteSlot.Next>(at("no |")).parts)
        assertEquals(PaletteSlot.None, at("nodes kub|"))
        assertEquals(PaletteSlot.None, at("no -|"))
        assertIs<PaletteSlot.Context>(at("no @hom|"))
    }

    @Test
    fun nsAndCtxTakeANamespaceAndAContext() {
        assertEquals(PaletteSlot.Namespace(PaletteToken("kub", 3, 6), kind = null, context = null), at("ns kub|"))
        assertEquals(PaletteSlot.Namespace(PaletteToken("", 10, 10), kind = null, context = null), at("namespace |"))
        assertEquals(PaletteSlot.Namespace(PaletteToken("-", 3, 4), kind = null, context = null), at("ns -|"))
        assertEquals(PaletteSlot.None, at("ns kube-system |"))
        val context = assertIs<PaletteSlot.Context>(at("ctx hom|"))
        assertEquals(false, context.sigil)
        assertEquals("hom", context.query)
        assertEquals("hom", assertIs<PaletteSlot.Context>(at("context @hom|")).query)
        assertEquals(PaletteSlot.None, at("ctx homelab |"))
    }

    @Test
    fun verbsAndOtherReservedWordsNeverSuggestNamespaces() {
        listOf("logs |", "logs kub|", "scale |", "scale 3|", "pf 8080|", "restart |", "delete kub|", "yaml |", "home |", "sh |")
            .forEach { assertEquals(PaletteSlot.None, at(it), it) }
    }

    @Test
    fun searchTextHasNoSlotsAfterTheFirstWord() {
        assertEquals(PaletteSlot.None, at("api-7d9f8 |"))
        assertEquals(PaletteSlot.None, at("unknown kub|"))
    }

    @Test
    fun aCaretOutsideTheInputIsClamped() {
        assertEquals(PaletteSlot.Namespace(PaletteToken("kub", 3, 6), "po", null), slot("po kub", caret = 99))
        assertEquals(PaletteSlot.Kind(PaletteToken("po", 0, 2)), slot("po kub", caret = -4))
    }

    @Test
    fun replacingAWordLeavesOneSpaceAndTheCaretAfterIt() {
        assertEquals(PaletteEdit("deployments ", 12), PaletteSlots.replace("dep", PaletteToken("dep", 0, 3), "deployments"))
        assertEquals(
            PaletteEdit("po kube-system @homelab", 15),
            PaletteSlots.replace("po kub @homelab", PaletteToken("kub", 3, 6), "kube-system"),
        )
        assertEquals(PaletteEdit("po kube-system ", 15), PaletteSlots.replace("po ", PaletteToken("", 3, 3), "kube-system"))
        assertEquals(PaletteEdit("po @", 4), PaletteSlots.replace("po ", PaletteToken("", 3, 3), "@", space = false))
        assertEquals("po kube-system", PaletteEdit("po kube-system ", 15).line)
    }
}
