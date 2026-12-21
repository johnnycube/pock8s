package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.informer.InformerOptions
import io.github.johnnycube.kubekmp.transport.Backoff
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class InformerSelectorsTest {
    private val tuned = InformerOptions(
        labelSelector = "app=web",
        fieldSelector = "status.phase=Running",
        pageLimit = 7,
        useWatchList = true,
        backoff = Backoff(initial = 2.seconds, max = 9.seconds),
        parkedRetry = 5.seconds,
        watchTimeoutSeconds = 30..60,
    )

    @Test
    fun selectingChangesOnlyTheSelectorsItIsGiven() {
        assertEquals(
            InformerOptions("app=web", "metadata.name=db", 7, true, Backoff(2.seconds, 9.seconds), 5.seconds, 30..60),
            tuned.selecting(fieldSelector = "metadata.name=db"),
        )
        assertEquals(
            InformerOptions(null, null, 7, true, Backoff(2.seconds, 9.seconds), 5.seconds, 30..60),
            tuned.selecting(labelSelector = null, fieldSelector = null),
        )
        assertEquals(tuned, tuned.selecting())
    }
}
