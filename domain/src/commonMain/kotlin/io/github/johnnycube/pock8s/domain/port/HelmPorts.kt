package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.HelmDecoding
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmOwner
import io.github.johnnycube.pock8s.domain.model.HelmPayload
import io.github.johnnycube.pock8s.domain.model.HelmRevisionPage
import io.github.johnnycube.pock8s.domain.model.HelmStoredRead
import io.github.johnnycube.pock8s.domain.model.HelmValuesDecoding
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome

/**
 * Helm's storage on one cluster (backlog M7-5): the Secrets of Helm's Secret driver. A session
 * port of the read gateway; it decodes nothing. Helm's ConfigMap and SQL drivers are not read (after 1.0).
 */
interface HelmStoragePort {
    /**
     * The revisions in [namespace] (all namespaces when null), of [release] only when it is set: one list of Secrets with
     * the label `owner=helm` (and `name=<release>`), metadata only, at most [limit], never the continue token. Only names and
     * labels leave the gateway; no value of a Secret is read. Fails with `Forbidden` naming the list permission.
     */
    suspend fun revisions(namespace: String?, release: String? = null, limit: Int = HelmLimits.MAX_LISTED): Outcome<HelmRevisionPage>

    /**
     * One GET of the storage Secret of [release] at [revision] in [namespace]. Its type, its labels and its name must say
     * the same release, and its `release` value must be at most [HelmLimits.MAX_STORED_BYTES], or it is refused before a
     * byte is decoded. The value goes into a [HelmPayload] for the decoder, the API's base64 taken off.
     */
    suspend fun read(namespace: String, release: String, revision: Int): HelmStoredRead

    /** The port of a session that cannot read Helm's storage; every call fails without a request. */
    object Unavailable : HelmStoragePort {
        private val failure = KubeFailure.Unexpected("Reading Helm releases is not available")

        override suspend fun revisions(namespace: String?, release: String?, limit: Int): Outcome<HelmRevisionPage> = Outcome.Failure(
            failure,
        )

        override suspend fun read(namespace: String, release: String, revision: Int): HelmStoredRead = HelmStoredRead.Failed(failure)
    }
}

/**
 * Decodes Helm's stored releases (`data-helm`): base64, gzip and JSON, each within [HelmLimits]. Inflating stops at the
 * cap, so a gzip bomb costs no more than a release of that size. App-scoped and stateless; it reads no cluster and sends
 * nothing. A refusal carries no byte of the payload.
 */
interface HelmDecoder {
    /** The release without the user's values: those are skipped, only whether there are any is told. */
    suspend fun decode(payload: HelmPayload): HelmDecoding

    /** The user's values, the notes and the chart's defaults of the release, for a reveal only (`RevealHelmValues`). */
    suspend fun values(payload: HelmPayload): HelmValuesDecoding

    /**
     * Who applies a release, from the labels and annotations of the objects of its [sealed] manifest: Flux's helm-controller
     * or Argo CD, or null when none is seen or two owners disagree. Only a manifest the seal took is read, so a value of a
     * Secret, which the seal replaced by a token, cannot pass for an owner.
     */
    fun owner(sealed: HelmManifest.Sealed): HelmOwner?
}
