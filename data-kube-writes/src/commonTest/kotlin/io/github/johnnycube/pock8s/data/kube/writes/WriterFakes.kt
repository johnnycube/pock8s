@file:OptIn(InternalKubeKmpApi::class)

package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.client.CreateOptions
import io.github.johnnycube.kubekmp.client.DeleteOptions
import io.github.johnnycube.kubekmp.client.DeleteResult
import io.github.johnnycube.kubekmp.client.GetOptions
import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.KubeClientImplementation
import io.github.johnnycube.kubekmp.client.KubeWriterProvider
import io.github.johnnycube.kubekmp.client.Patch
import io.github.johnnycube.kubekmp.client.PatchOptions
import io.github.johnnycube.kubekmp.client.UpdateOptions
import io.github.johnnycube.kubekmp.client.writer
import io.github.johnnycube.kubekmp.core.CollectionRef
import io.github.johnnycube.kubekmp.core.InternalKubeKmpApi
import io.github.johnnycube.kubekmp.core.KubeClientClosedException
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeHandleImplementation
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ObjectRef
import io.github.johnnycube.kubekmp.stream.ExecOptions
import io.github.johnnycube.kubekmp.stream.ExecSession
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.writes.ConnectionTrust
import io.github.johnnycube.kubekmp.writes.KubeWriter
import io.github.johnnycube.kubekmp.writes.OutgoingWrite
import io.github.johnnycube.kubekmp.writes.SendCheck
import io.github.johnnycube.kubekmp.writes.WriteKind
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailureException
import io.github.johnnycube.pock8s.domain.port.SecureRandomBytes
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * kube-kmp's fake client as the channel's tests need it: [alter] changes what the check is shown of each attempt, one
 * field at a time, as a library or adapter bug would change what leaves (design 8.2); [beforeGet] runs inside every read
 * before the fake answers, [beforeSend] inside a create, update, patch, delete or exec before the fake's writer has it (where
 * kube-kmp's fence refuses), [afterSend] after a create, update, patch or delete went out and before its answer reaches the
 * adapter, and [afterUpgrade] after an exec's upgrade was allowed and before the server's answer reaches the adapter.
 * The writes themselves are the fake's, which records only the attempts the check allowed.
 */
@OptIn(KubeClientImplementation::class)
internal class HookedClient(val fake: FakeKubeClient = FakeKubeClient()) : KubeClient by fake, KubeWriterProvider {
    var alter: (OutgoingWrite) -> OutgoingWrite = { it }
    var beforeGet: suspend () -> Unit = {}
    var afterUpgrade: suspend () -> Unit = {}

    /** Runs beside an open shell; what it throws ends the session, as a fault of the connection does. */
    var whileOpen: suspend () -> Unit = {}
    var afterSend: suspend () -> Unit = {}
    var beforeSend: suspend () -> Unit = {}

    /** What the adapter gets for the server's answer to a delete. */
    var deleteAnswer: (DeleteResult) -> DeleteResult = { it }

    /** Every attempt the check was asked about, as the fake showed it, before [alter]. */
    val asked = mutableListOf<OutgoingWrite>()

    override suspend fun get(target: ObjectRef, options: GetOptions): KubeObject {
        beforeGet()
        return fake.get(target, options)
    }

    override fun writer(check: SendCheck): KubeWriter {
        val shown = SendCheck { write ->
            asked += write
            check.allows(alter(write))
        }
        return HookedWriter((fake as KubeClient).writer(shown))
    }

    @OptIn(KubeHandleImplementation::class)
    private inner class HookedWriter(private val delegate: KubeWriter) : KubeWriter by delegate {
        override suspend fun create(target: CollectionRef, obj: KubeObject, options: CreateOptions): KubeObject {
            beforeSend()
            return delegate.create(target, obj, options).also { afterSend() }
        }

        override suspend fun update(target: ObjectRef, obj: KubeObject, options: UpdateOptions): KubeObject {
            beforeSend()
            return delegate.update(target, obj, options).also { afterSend() }
        }

        override suspend fun patch(target: ObjectRef, patch: Patch, options: PatchOptions): KubeObject {
            beforeSend()
            return delegate.patch(target, patch, options).also { afterSend() }
        }

        override suspend fun delete(target: ObjectRef, options: DeleteOptions): DeleteResult {
            beforeSend()
            return deleteAnswer(delegate.delete(target, options)).also { afterSend() }
        }

        override suspend fun <R> exec(pod: ObjectRef, options: ExecOptions, block: suspend (ExecSession) -> R): R {
            beforeSend()
            return delegate.exec(pod, options) { session ->
                afterUpgrade()
                coroutineScope {
                    launch { whileOpen() }
                    block(session)
                }
            }
        }
    }
}

/**
 * A session's connection over [client], as the gateway's; it counts the clients asked for and notes the subject of every
 * failure it maps. [words] maps an error as the gateway's mapping would, with the server's text; by default a failure
 * names only the error's type.
 */
internal class FakeConnection(
    private val client: KubeClient,
    private val words: (Throwable) -> KubeFailure? = { null },
) : WriteConnection {
    var opened = 0
    override val closed = MutableStateFlow(false)

    /** The subject of every failure mapped, in order. */
    val subjects = mutableListOf<RequestSubject?>()

    /** Runs for every client asked for, with its number from 1 on; what it throws is why the client cannot be had. */
    var onClient: (Int) -> Unit = {}

    override suspend fun client(): KubeClient {
        opened++
        onClient(opened)
        return client
    }

    override suspend fun failure(error: Throwable, subject: RequestSubject?): KubeFailure {
        subjects += subject
        return (error as? KubeFailureException)?.failure ?: words(error) ?: KubeFailure.Unexpected(error::class.simpleName.orEmpty())
    }
}

/** Every text of the server an API error carries, its message and each cause's, as the gateway's mapping would pass them on. */
internal fun serverWords(error: Throwable): KubeFailure? = (error as? KubeException.Api)?.let { api ->
    val texts = listOfNotNull(api.status.message) + api.causes.flatMap { listOfNotNull(it.message, it.field, it.reason) }
    KubeFailure.Server(api.code, texts.joinToString(" | "))
}

/** [this] attempt with one field or more changed; what is not named stays, the earlier failures included. */
internal fun OutgoingWrite.altered(
    kind: WriteKind = this.kind,
    method: String = this.method,
    server: String = this.server,
    tlsServerName: String? = this.tlsServerName,
    trust: ConnectionTrust = this.trust,
    group: String = this.group,
    version: String = this.version,
    resource: String = this.resource,
    subresource: String? = this.subresource,
    namespace: String? = this.namespace,
    name: String? = this.name,
    query: List<Pair<String, String>> = this.query,
    contentType: String? = this.contentType,
    body: ByteArray? = this.body(),
    attempt: Int = this.attempt,
    earlierFailures: List<KubeException> = this.earlierFailures,
) = OutgoingWrite(
    kind, method, server, tlsServerName, trust, group, version, resource, subresource, namespace, name, query, contentType, body, attempt,
    earlierFailures,
)

/**
 * What kube-kmp's client throws for a call its close cut short after the request may have left
 * (`KubeClientClosedException` with `maybeSent`); the session closed it, as a lock, an eviction or a removal does.
 */
internal fun closedDuringTheCall(connection: FakeConnection): Nothing {
    connection.closed.value = true
    throw KubeClientClosedException(maybeSent = true)
}

/** The process's fingerprint key as the tests have it: a fixed key over a hash that is not SHA-256 but tells values apart. */
internal fun testFingerprints(): MaskFingerprints = MaskFingerprints(FakeSha256, SecureRandomBytes { count -> ByteArray(count) { 7 } })
