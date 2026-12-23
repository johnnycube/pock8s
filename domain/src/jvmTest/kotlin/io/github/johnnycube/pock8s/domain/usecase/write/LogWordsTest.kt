package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.testing.FailureSamples
import io.github.johnnycube.pock8s.domain.usecase.exec.OpenExecSession
import io.github.johnnycube.pock8s.domain.usecase.portforward.StartPortForward
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The action log's words for a failure are written out, since R8 renames the classes they were once taken from. They stay
 * the words debug builds wrote from the class names, so a log kept from before reads the same: this test, on the JVM
 * where the names are whole, compares each with the name it replaced. The server's answers keep their status.
 */
class LogWordsTest {
    @Test
    fun aFailureIsLoggedByTheWordItsNameGave() {
        FailureSamples.all.forEach { failure ->
            val expected = when (failure) {
                is KubeFailure.Server -> "SERVER_${failure.code}"
                is KubeFailure.Conflict -> "CONFLICT_STALE"
                is KubeFailure.AdmissionDenied -> "ADMISSION_DENIED_${failure.code}"
                else -> screaming(checkNotNull(failure::class.simpleName))
            }
            assertEquals(expected, ActionRecord.detailOf(failure), "$failure")
        }
    }

    @Test
    fun aShellOrAForwardOfItsOwnIsLoggedByTheWordItsNameGave() {
        ExecFailure::class.java.permittedSubclasses.forEach { member ->
            val sample = sampleOf(member) as ExecFailure
            assertEquals(screaming(member.simpleName), OpenExecSession.detailOf(sample), member.simpleName)
        }
        PortForwardFailure::class.java.permittedSubclasses.forEach { member ->
            val sample = sampleOf(member) as PortForwardFailure
            assertEquals(screaming(member.simpleName), StartPortForward.detailOf(sample), member.simpleName)
        }
    }

    /** A `data object`'s instance, or a data class built from the first of its constructors with plain values. */
    private fun sampleOf(member: Class<*>): Any = runCatching { member.getField("INSTANCE").get(null) }.getOrElse {
        val constructor = member.constructors.first()
        val arguments = constructor.parameterTypes.map { type ->
            when (type) {
                Int::class.javaPrimitiveType -> 1
                KubeFailure::class.java -> KubeFailure.Timeout
                else -> error("no sample for $type in $member")
            }
        }
        constructor.newInstance(*arguments.toTypedArray())
    }

    private fun screaming(name: String): String = name.replace(Regex("(?<=[a-z0-9])(?=[A-Z])"), "_").uppercase()
}
