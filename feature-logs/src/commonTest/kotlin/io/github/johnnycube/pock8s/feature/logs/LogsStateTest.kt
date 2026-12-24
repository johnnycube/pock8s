package io.github.johnnycube.pock8s.feature.logs

import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogPhase
import io.github.johnnycube.pock8s.feature.logs.LogsHarness.Companion.source
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the pane says while no source has a line, for a workload whose sources are in different conditions. */
class LogsStateTest {
    private fun content(vararg sources: Pair<SourceCondition, LogFailure?>): LogsContent = LogsScreenState(
        cluster = "LAB",
        target = LogsHarness.workload,
        phase = LogPhase.Following,
        sources = sources.mapIndexed { index, (condition, failure) ->
            SourceItem(source("api-$index"), SourceStyle(SourceTags.tag(index, 0), index), "$index", condition, failure = failure)
        },
    ).content

    private val complete = SourceCondition.COMPLETE to null
    private val streaming = SourceCondition.STREAMING to null
    private val waiting = SourceCondition.WAITING to LogFailure.WaitingToStart("ImagePullBackOff")

    @Test
    fun anEndedSourceDoesNotHideWhatTheOthersWaitFor() {
        assertEquals(LogsContent.WAITING, content(complete, waiting))
        assertEquals(LogsContent.WAITING, content(waiting, complete))
        assertEquals(LogsContent.LOADING, content(complete, SourceCondition.CONNECTING to null))
        assertEquals(LogsContent.NOT_FOUND, content(complete, SourceCondition.FAILED to LogFailure.NotFound))
    }

    @Test
    fun newLinesArePromisedOnlyWhileASourceStreams() {
        assertEquals(LogsContent.NO_LINES, content(streaming))
        assertEquals(LogsContent.NO_LINES, content(complete, streaming, waiting))
        assertEquals(LogsContent.EMPTY_LOG, content(complete, complete))
    }
}
