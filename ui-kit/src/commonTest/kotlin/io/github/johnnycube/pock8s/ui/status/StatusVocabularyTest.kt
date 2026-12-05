package io.github.johnnycube.pock8s.ui.status

import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import kotlin.test.Test
import kotlin.test.assertEquals

class StatusVocabularyTest {
    @Test
    fun everyStateHasItsOwnShape() {
        val shapes = HealthState.entries.map { StatusVocabulary.shapeOf(it) }
        assertEquals(HealthState.entries.size, shapes.toSet().size, "a shape shared by two states needs colour to tell them apart")
    }

    @Test
    fun shapesFollowTheSpecTable() {
        assertEquals(StatusShape.CHECK_IN_CIRCLE, StatusVocabulary.shapeOf(HealthState.HEALTHY))
        assertEquals(StatusShape.HALF_FILLED_CIRCLE, StatusVocabulary.shapeOf(HealthState.PROGRESSING))
        assertEquals(StatusShape.TRIANGLE, StatusVocabulary.shapeOf(HealthState.WARNING))
        assertEquals(StatusShape.CROSS_IN_OCTAGON, StatusVocabulary.shapeOf(HealthState.FAILED))
        assertEquals(StatusShape.PAUSE, StatusVocabulary.shapeOf(HealthState.SUSPENDED))
        assertEquals(StatusShape.QUESTION_IN_DIAMOND, StatusVocabulary.shapeOf(HealthState.UNKNOWN))
    }

    @Test
    fun onlySuspendedAndUnknownShareAColourAndTheirShapesDiffer() {
        listOf(Pock8sColors.Dark, Pock8sColors.TrueBlack, Pock8sColors.Light).forEach { colors ->
            val byColour = HealthState.entries.groupBy { colors.status(it) }.values.filter { it.size > 1 }
            assertEquals(listOf(listOf(HealthState.SUSPENDED, HealthState.UNKNOWN)), byColour)
        }
    }
}
