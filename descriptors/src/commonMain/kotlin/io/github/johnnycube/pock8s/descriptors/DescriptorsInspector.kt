package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorInspection
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorInspector
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorIssue
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPreview
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTree
import io.github.johnnycube.pock8s.domain.descriptor.InertActionView

/**
 * The import's check of a user's file (M6-4): every document through [DescriptorLoader] as a USER descriptor, the very
 * load the runtime runs once the file is trusted, so the prompt shows what will apply and every problem with its line.
 * Nothing is loaded into any catalog. An action is inert data here as everywhere: only its id and call reach the prompt.
 */
class DescriptorsInspector : DescriptorInspector {
    override fun inspect(trees: List<DescriptorTree>): DescriptorInspection {
        val previews = mutableListOf<DescriptorPreview>()
        val issues = mutableListOf<DescriptorIssue>()
        trees.forEachIndexed { document, tree ->
            when (val result = DescriptorLoader.load(tree, DescriptorOrigin.USER)) {
                is DescriptorLoadResult.Loaded -> previews += preview(document, result.descriptor)
                is DescriptorLoadResult.Failed -> issues += DescriptorIssue(result.problem, document, result.name, result.match)
            }
        }
        return if (issues.isEmpty()) DescriptorInspection.Read(previews) else DescriptorInspection.Refused(issues)
    }

    private fun preview(document: Int, descriptor: ResourceDescriptor) = DescriptorPreview(
        document = document,
        name = descriptor.name,
        kind = descriptor.match,
        versions = descriptor.versions,
        aliases = descriptor.aliases,
        columns = descriptor.columns.map { it.name },
        healthRules = descriptor.health.size,
        relations = descriptor.relations.map { it.name },
        sections = descriptor.sections.map { it.name },
        drills = descriptor.drill != null,
        inertActions = descriptor.inertActions.map { InertActionView(it.id, it.call) },
    )
}
