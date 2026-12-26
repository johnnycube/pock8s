package io.github.johnnycube.pock8s.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** What a kind is called in a sentence until the server's discovery has said it. */
class LikelyPluralTest {
    @Test
    fun aKindIsNamedInThePlural() {
        val expected = mapOf(
            "Pod" to "pods",
            "CronJob" to "cronjobs",
            "Ingress" to "ingresses",
            "StorageClass" to "storageclasses",
            "NetworkPolicy" to "networkpolicies",
            "Gateway" to "gateways",
            "Endpoints" to "endpoints",
            "PodMetrics" to "podmetrics",
            "Mailbox" to "mailboxes",
            "Batch" to "batches",
        )
        for ((kind, plural) in expected) assertEquals(plural, GroupKind("example.com", kind).likelyPlural, kind)
    }
}
