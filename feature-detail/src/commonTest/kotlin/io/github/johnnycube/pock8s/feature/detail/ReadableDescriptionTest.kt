package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.testing.SchemaFixtures
import io.github.johnnycube.pock8s.domain.testing.SchemaFixtures.path
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Descriptions arrive hard-wrapped at 80 columns, as generators copy Go comments; on a phone those breaks cut every line
 * in two. The reflow joins them and keeps what a break means: paragraphs, list items and examples.
 */
class ReadableDescriptionTest {
    @Test
    fun kubernetesTextKeepsItsParagraphsAndItsListOfValues() {
        val pod = GroupVersionKind(GroupKind.POD, "v1")
        val text = SchemaFixtures.all.single { it.gvk == pod && it.path == path("spec.topologySpreadConstraints[].whenUnsatisfiable") }

        assertEquals(
            "WhenUnsatisfiable indicates how to deal with a pod if it doesn't satisfy the spread constraint. - DoNotSchedule " +
                "(default) tells the scheduler not to schedule it. - ScheduleAnyway tells the scheduler to schedule the pod in " +
                "any location, but giving higher precedence to topologies that would help reduce the skew. A constraint is " +
                "considered \"Unsatisfiable\" for an incoming pod if and only if every possible node assignment for that pod " +
                "would violate \"MaxSkew\" on some topology. For example, in a 3-zone cluster, MaxSkew is set to 1, and pods " +
                "with the same labelSelector spread as 3/1/1: | zone1 | zone2 | zone3 | | P P P | P | P | If " +
                "WhenUnsatisfiable is set to DoNotSchedule, incoming pod can only be scheduled to zone2(zone3) to become " +
                "3/2/1(3/1/2) as ActualSkew(2-1) on zone2(zone3) satisfies MaxSkew(1). In other words, the cluster can still " +
                "be imbalanced, but scheduler won't make it *more* imbalanced. It's a required field.\n\n" +
                "Possible enum values:\n" +
                "- `\"DoNotSchedule\"` instructs the scheduler not to schedule the pod when constraints are not satisfied.\n" +
                "- `\"ScheduleAnyway\"` instructs the scheduler to schedule the pod even if constraints are not satisfied.",
            readable(text.description!!),
        )
    }

    @Test
    fun aKubebuilderTextIsJoinedAndItsBulletsStay() {
        val gateway = "ParentRefs references the resources (usually Gateways) that a Route wants\n" +
            "to be attached to. Note that the referenced parent resource needs to\n" +
            "allow this for the attachment to be complete.\n" +
            "\n" +
            "There are two kinds of parent resources with \"Core\" support:\n" +
            "\n" +
            "* Gateway (Gateway conformance profile)\n" +
            "* Service (Mesh conformance profile, ClusterIP Services only)\n" +
            "\n" +
            "ParentRefs must be _distinct_. This means either that:\n" +
            "\n" +
            "* They select different objects.  If this is the case, then parentRef\n" +
            "  entries are distinct.\n" +
            "* They do not select different objects, but for each optional field used,\n" +
            "  each ParentRef that selects the same object must set the same set of\n" +
            "  optional fields to different values.\n" +
            "\n" +
            "1. First, the Gateway is checked.\n" +
            "2. Then the Service."

        assertEquals(
            "ParentRefs references the resources (usually Gateways) that a Route wants to be attached to. Note that the " +
                "referenced parent resource needs to allow this for the attachment to be complete.\n\n" +
                "There are two kinds of parent resources with \"Core\" support:\n\n" +
                "* Gateway (Gateway conformance profile)\n" +
                "* Service (Mesh conformance profile, ClusterIP Services only)\n\n" +
                "ParentRefs must be _distinct_. This means either that:\n\n" +
                "* They select different objects. If this is the case, then parentRef entries are distinct.\n" +
                "* They do not select different objects, but for each optional field used, each ParentRef that selects " +
                "the same object must set the same set of optional fields to different values.\n\n" +
                "1. First, the Gateway is checked.\n" +
                "2. Then the Service.",
            readable(gateway),
        )
    }

    @Test
    fun anIndentedExampleAfterABlankLineIsKeptAsWritten() {
        val text = "Command to run.\r\nThe shell is not\nused.\n\n\tcommand:\n\t  - sleep\n    - \"3600\"\n\nAfter it."

        assertEquals(
            "Command to run. The shell is not used.\n\n    command:\n      - sleep\n    - \"3600\"\n\nAfter it.",
            readable(text),
        )
    }

    @Test
    fun blankLinesCollapseToOneParagraphBreak() {
        assertEquals("One.\n\nTwo.", readable("\n\nOne.\n\n\n\n   \nTwo.\n\n"))
    }
}
