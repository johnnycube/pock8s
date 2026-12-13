package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.edit.EditPreview
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestApplying
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestPreview
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress

/**
 * Every text a result, a failure, a preview or an action log row carries that may hold the server's words, for the live
 * tests' checks that no Secret value and no admission text got through (B1 review). Their `toString` hides the server's
 * text on purpose (`KubeFailure.AdmissionDenied` prints its code and the number of causes), so a check against it
 * proves nothing: this reads the message, each cause's field, reason and message, the warnings and the diff instead.
 */
internal fun textsOf(value: Any?): List<String> = when (value) {
    null -> emptyList()
    is KubeFailure.AdmissionDenied -> listOf(value.message) + value.causes.flatMap(::causeTexts)
    is KubeFailure.Invalid -> value.causes.flatMap(::causeTexts)
    is KubeFailure.Server -> listOfNotNull(value.message)
    is KubeFailure.Unexpected -> listOf(value.message)
    is KubeFailure.Conflict -> (value.reason as? ConflictReason.FieldManagers)?.fields.orEmpty().flatMap(::conflictTexts)
    is KubeFailure -> listOf("$value")
    is WriteResult.Accepted -> textsOf(value.answer)
    is WriteAnswer -> listOf("${value.content}") + value.warnings + value.managers.flatMap { listOfNotNull(it.manager, it.operation) }
    is WriteResult.Failed -> textsOf(value.failure) + listOfNotNull(value.detail)
    is WriteProgress.Finished -> textsOf(value.result)
    is ManifestApplying.Ended -> textsOf(value.progress)
    is ManifestApplying.Sending -> textsOf(value.progress)
    is ManifestApplying.Applied -> textsOf(value.result)
    // The conflict's owners only: its manifest is the user's own text, not the server's.
    is ManifestApplying.Conflict -> value.conflict.owned.flatMap(::conflictTexts)
    is ManifestPreview.Conflict -> value.conflict.owned.flatMap(::conflictTexts)
    is ManifestPreview.NotFinished -> textsOf(value.result)
    is EditPreview.NotFinished -> textsOf(value.result)
    is ManifestPreview.Refused -> textsOf(value.failure)
    is ManifestPreview.Invalid -> value.causes.flatMap(::causeTexts)
    is ManifestPreview.Ready -> value.warnings + value.diff.entries.map { "$it" } + "${value.stored}"
    is EditPreview.Refused -> textsOf(value.failure)
    is EditPreview.Invalid -> value.causes.flatMap(::causeTexts)
    is EditPreview.Ready -> value.warnings + value.diff.entries.map { "$it" } + "${value.stored}"
    is SecretValueRead.Failed -> textsOf(value.failure)
    is SecurityEvent -> listOfNotNull(value.detail, value.cluster?.value)
    is ActionLogEntry ->
        listOfNotNull(value.identity, value.detail, value.namespace, value.subresource, value.clusterName, value.clusterCode) + value.names
    else -> listOf("$value")
}

private fun causeTexts(cause: InvalidCause): List<String> = listOfNotNull(cause.field, cause.reason, cause.message)

private fun conflictTexts(conflict: FieldManagerConflict): List<String> =
    listOfNotNull(conflict.field, conflict.manager, conflict.operation, conflict.subresource, conflict.apiVersion)
