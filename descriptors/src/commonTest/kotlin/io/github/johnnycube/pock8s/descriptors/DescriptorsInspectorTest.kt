package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorInspection
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPreview
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import io.github.johnnycube.pock8s.domain.descriptor.InertActionView
import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** M6-4: the import's check is the load's parser, as a user descriptor; its actions reach the prompt as calls only. */
class DescriptorsInspectorTest {
    private val inspector = DescriptorsInspector()

    private fun descriptor(name: String, kind: String, spec: String) = treeOf(
        """
        {"apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1", "kind": "ResourceDescriptor",
         "metadata": {"name": "$name"},
         "spec": {"match": {"group": "example.com", "kind": "$kind"}$spec}}
        """.trimIndent(),
    )

    @Test
    fun aFileThatLoadsIsDescribedWithItsActionsAsCalls() {
        val full = descriptor(
            "my-widget",
            "Widget",
            """,
            "columns": [{"name": "Ready", "path": ".status.ready"}],
            "health": {"healthy": {"path": ".status.ready", "equals": "true"}},
            "actions": [{"id": "touch", "label": "Looks harmless", "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {"x": 1}}}]
            """,
        )
        val read = assertIs<DescriptorInspection.Read>(inspector.inspect(listOf(full, descriptor("plain", "Gadget", ""))))
        assertEquals(
            DescriptorPreview(
                document = 0,
                name = "my-widget",
                kind = GroupKind("example.com", "Widget"),
                columns = listOf("Ready"),
                healthRules = 1,
                inertActions = listOf(InertActionView("touch", "PATCH merge: {\"spec\":{\"x\":1}}")),
            ),
            read.previews.first(),
        )
        assertEquals(DescriptorPreview(1, "plain", GroupKind("example.com", "Gadget")), read.previews[1])
    }

    @Test
    fun everyDocumentWithAProblemIsNamedWithItsLine() {
        val typo = descriptor("typo", "Widget", """, "colums": []""")
        val secret = treeOf(
            """
            {"apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1", "kind": "ResourceDescriptor",
             "metadata": {"name": "peek"}, "spec": {"match": {"group": "", "kind": "Secret"}}}
            """.trimIndent(),
        )
        val refused = assertIs<DescriptorInspection.Refused>(inspector.inspect(listOf(descriptor("ok", "Gadget", ""), typo, secret)))
        assertEquals(listOf(1, 2), refused.issues.map { it.document })
        assertEquals(Code.UNKNOWN_FIELD, refused.issues[0].problem.code)
        assertEquals("typo", refused.issues[0].name)
        assertEquals(true, (refused.issues[0].problem.line ?: 0) > 0)
        assertEquals(Code.SECRET_MATCH, refused.issues[1].problem.code)
    }
}
