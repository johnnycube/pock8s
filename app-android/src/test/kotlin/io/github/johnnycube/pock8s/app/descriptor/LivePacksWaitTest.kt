package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What [LivePacksTest] waits for before it compares: the conditions it awaits for a state must mean that state to the
 * Flux pack, on every recorded object, or the live run compares an object in a passing state and fails now and then.
 * No cluster needed.
 */
class LivePacksWaitTest {
    private val rig = PackRig("flux")

    /**
     * A5 review, N2: helm-controller sets Reconciling=True beside Ready=False while a release's chart is not built yet
     * (HelmChartNotReady), which the pack reads as failed. Waiting for Reconciling=True alone took that state for
     * progressing.
     */
    @Test
    fun aReleaseWaitingForItsChartIsNoProgressingStateToWaitFor() {
        val text = File(rig.fixtures, "helmrelease-progressing.json").readText()
        assertEquals(1, Regex("\"status\": \"Unknown\"").findAll(text).count(), "the fixture changed shape")
        val content = rig.content(
            text.replace("\"status\": \"Unknown\"", "\"status\": \"False\"")
                .replace(
                    "\"reason\": \"Progressing\",\n        \"status\": \"False\"",
                    "\"reason\": \"HelmChartNotReady\",\n        \"status\": \"False\"",
                ),
        )
        assertEquals(HealthState.FAILED, rig.runtime.readObject(HELM_RELEASE, "v2", content).health)
        assertFalse(holds(content, HealthState.PROGRESSING), "Reconciling=True with Ready=False is awaited as progressing")
    }

    /** On every fixture that is not suspended, the conditions awaited for a state hold only when the pack reads that state. */
    @Test
    fun theAwaitedConditionsOfAStateMeanThatStateOnEveryFixture() {
        val files = rig.fixtures.listFiles { file -> file.extension == "json" }.orEmpty().sortedBy { it.name }
        assertTrue(files.isNotEmpty(), "no fixtures in ${rig.fixtures.absolutePath}")
        val reached = mutableSetOf<HealthState>()
        for (file in files) {
            val content = rig.content(file.readText())
            if ((content.at("spec", "suspend") as? FieldNode.Bool)?.value == true) continue
            val apiVersion = (content["apiVersion"] as FieldNode.Text).value
            val kind = GroupKind(apiVersion.substringBeforeLast('/'), (content["kind"] as FieldNode.Text).value)
            val health = rig.runtime.readObject(kind, apiVersion.substringAfterLast('/'), content).health
            for (state in listOf(HealthState.HEALTHY, HealthState.FAILED, HealthState.PROGRESSING)) {
                if (holds(content, state)) {
                    assertEquals(state, health, "${file.name}: awaited as $state")
                    reached += state
                }
            }
        }
        assertEquals(setOf(HealthState.HEALTHY, HealthState.FAILED, HealthState.PROGRESSING), reached, "a state no fixture shows")
    }

    /** Whether [content]'s conditions have the values [LivePacksTest] awaits for [state]. */
    private fun holds(content: FieldNode.Fields, state: HealthState): Boolean {
        val wanted = checkNotNull(LivePacksTest.awaitedConditions(state)) { "$state is not awaited" }
        val conditions = (content.at("status", "conditions") as? FieldNode.Items)?.values.orEmpty().filterIsInstance<FieldNode.Fields>()
        return wanted.all { (template, value) ->
            val type = checkNotNull(TYPE.find(template)) { template }.groupValues[1]
            val condition = conditions.firstOrNull { (it["type"] as? FieldNode.Text)?.value == type }
            (condition?.get("status") as? FieldNode.Text)?.value.orEmpty() == value
        }
    }

    private companion object {
        val TYPE = Regex("""@\.type=="(\w+)"""")
        val HELM_RELEASE = GroupKind("helm.toolkit.fluxcd.io", "HelmRelease")
    }
}
