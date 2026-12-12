package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldsLeft
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerFieldsRemoved
import io.github.johnnycube.pock8s.domain.port.ManifestPort

/**
 * Stands in for the read gateway's manifest port (M4-8). [reading] turns a text into what the gateway would read,
 * [prepared] a document into what it would prepare, [left] a conflict's fields into the text without them, and
 * [serverFieldsRemoved] a text into the text without the server's fields; by default each fails. Tests script them with the documents and manifests of [TestWriteAuthority.edits].
 */
class FakeManifestPort : ManifestPort {
    var reading: (String, String?) -> Outcome<ManifestReading> = { _, _ -> Outcome.Failure(KubeFailure.Unexpected("not scripted")) }
    var prepared: (ManifestDocument) -> ManifestPreparation = { ManifestPreparation.Failed(KubeFailure.Unexpected("not scripted")) }
    var left: (ManifestDocument, List<FieldManagerConflict>) -> Outcome<FieldsLeft> = { _, _ -> Outcome.Failure(KubeFailure.Unexpected("not scripted")) }
    var serverFieldsRemoved: (String) -> Outcome<ServerFieldsRemoved> = { Outcome.Failure(KubeFailure.Unexpected("not scripted")) }

    /** The name of every CRD whose apply was noted ([definitionApplied]), in order. */
    val definitionsApplied: MutableList<String> = mutableListOf()

    /** Every document [prepare] was asked for, in order. */
    val prepares: MutableList<ManifestDocument> = mutableListOf()

    override suspend fun read(text: String, defaultNamespace: String?, factory: EditFactory): Outcome<ManifestReading> =
        reading(text, defaultNamespace)

    override suspend fun prepare(document: ManifestDocument, factory: EditFactory): ManifestPreparation {
        prepares += document
        return prepared(document)
    }

    override suspend fun leave(document: ManifestDocument, fields: List<FieldManagerConflict>): Outcome<FieldsLeft> = left(document, fields)

    override suspend fun withoutServerFields(text: String): Outcome<ServerFieldsRemoved> = serverFieldsRemoved(text)

    override suspend fun definitionApplied(name: String) {
        definitionsApplied += name
    }
}
