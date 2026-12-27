package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.LabelOperator
import io.github.johnnycube.pock8s.domain.model.LabelRequirement
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.LabelSelectorParse
import io.github.johnnycube.pock8s.domain.model.Selectors

/** What a list asks for with its selectors, matched as the API server does it. */
internal class DemoSelection private constructor(private val labels: List<LabelRequirement>, private val fields: List<FieldRequirement>) {
    private class FieldRequirement(val path: List<String>, val value: String, val equal: Boolean)

    fun matches(state: DemoState, item: DemoObject): Boolean = labels.all { matches(it, item.meta.labels[it.key]) } &&
        (fields.isEmpty() || DemoContent(state, item).whole().let { content -> fields.all { matches(it, content) } })

    private fun matches(requirement: LabelRequirement, value: String?): Boolean = when (requirement.operator) {
        LabelOperator.EQUALS, LabelOperator.DOUBLE_EQUALS, LabelOperator.IN -> value != null && value in requirement.values
        LabelOperator.NOT_EQUALS, LabelOperator.NOT_IN -> value == null || value !in requirement.values
        LabelOperator.EXISTS -> value != null
        LabelOperator.DOES_NOT_EXIST -> value == null
        LabelOperator.GREATER_THAN -> compared(requirement, value) { a, b -> a > b }
        LabelOperator.LESS_THAN -> compared(requirement, value) { a, b -> a < b }
    }

    private fun compared(requirement: LabelRequirement, value: String?, holds: (Long, Long) -> Boolean): Boolean {
        val number = value?.toLongOrNull() ?: return false
        return holds(number, requirement.values.single().toLong())
    }

    private fun matches(requirement: FieldRequirement, content: FieldNode.Fields): Boolean {
        val value = (content.at(*requirement.path.toTypedArray()) as? FieldNode.Text)?.value.orEmpty()
        return (value == requirement.value) == requirement.equal
    }

    companion object {
        /** Null when [selectors] are none a server would take. */
        fun of(selectors: Selectors): DemoSelection? {
            val labels = selectors.labels?.let { text ->
                val parsed = LabelSelector.parse(text) as? LabelSelectorParse.Valid ?: return null
                parsed.selector.requirements
            }
            val fields = selectors.fields?.split(',')?.map { fieldRequirement(it) ?: return null }
            return DemoSelection(labels.orEmpty(), fields.orEmpty())
        }

        private fun fieldRequirement(text: String): FieldRequirement? {
            val operator = listOf("!=", "==", "=").firstOrNull { it in text } ?: return null
            val path = text.substringBefore(operator).split('.')
            return FieldRequirement(path, text.substringAfter(operator), equal = operator != "!=")
        }
    }
}
