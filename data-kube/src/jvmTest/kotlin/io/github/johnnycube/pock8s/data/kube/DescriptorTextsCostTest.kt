package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.yaml.KubeYaml
import io.github.johnnycube.pock8s.domain.testing.WallBudget
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The lines of a descriptor's entries cost time that grows with the text, not faster (A1 review, L3): a flow mapping of
 * 16,000 entries on one line, each with a list as its value, against 1,600, measured as `WallBudget` measures. Finding a
 * key's line copied the line up to the value for each entry, which is quadratic on one long line.
 */
class DescriptorTextsCostTest {
    private fun text(entries: Int) = (0 until entries).joinToString(", ", prefix = "a: {", postfix = "}\n") { "k$it: [x]" }

    @Test
    fun theLinesOfAOneLineFlowMappingGrowWithItsEntries() {
        val small = KubeYaml.decodeAllWithPositions(text(1_600), KubeDescriptorTexts.LIMITS).single()
        val big = KubeYaml.decodeAllWithPositions(text(16_000), KubeDescriptorTexts.LIMITS).single()
        val smallLines = text(1_600).lines()
        val bigLines = text(16_000).lines()
        fun lines(document: io.github.johnnycube.kubekmp.yaml.YamlDocument, text: List<String>) =
            KubeDescriptorTexts.entryLines(document.element as JsonObject, document.positions, text)
        repeat(3) { lines(small, smallLines) }
        val reference = WallBudget.bestOf { lines(small, smallLines) }
        val measured = WallBudget.bestOf { assertEquals(1, lines(big, bigLines)["/a/k15999"]) }
        WallBudget.assertScalesLikeReference("lines of 16,000 entries on one line", reference, measured, maxRatio = 30.0)
    }
}
