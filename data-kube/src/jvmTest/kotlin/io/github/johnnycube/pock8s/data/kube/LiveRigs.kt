package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.decodeCertificatePem
import java.net.URLDecoder
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference

// The live tests' shared rigs (LiveEditTest, LiveManifestTest): the gateway's sessions for the domain's use cases, and
// the recording proxy in front of the cluster.

/** The gateway's real sessions of the test's registrations, for the domain's use cases. Never closes, renews or locks. */
internal class LiveSessions : ClusterSessions {
    private val sessions = mutableMapOf<ClusterId, ManagedClusterSession>()
    private val mutableLive = MutableStateFlow<List<ClusterSession>>(emptyList())
    override val live: StateFlow<List<ClusterSession>> = mutableLive
    override val current: StateFlow<ClusterSession?> = MutableStateFlow(null)
    override val revisions: StateFlow<SessionRevisions> = MutableStateFlow(SessionRevisions())

    fun put(id: ClusterId, session: ManagedClusterSession) {
        sessions[id] = session
        mutableLive.value = sessions.values.toList()
    }

    fun managed(id: ClusterId): ManagedClusterSession = sessions.getValue(id)

    override suspend fun open(id: ClusterId): Outcome<ClusterSession> =
        sessions[id]?.let { Outcome.Success(it) } ?: Outcome.Failure(KubeFailure.UnknownCluster(id))

    override suspend fun <T> glance(id: ClusterId, pinFirstContact: Boolean, block: suspend (ClusterSession) -> T): Outcome<T> = when (
        val opened = open(
            id,
        )
    ) {
        is Outcome.Success -> Outcome.Success(block(opened.value))
        is Outcome.Failure -> opened
    }

    override suspend fun dispose(id: ClusterId) = Unit

    override suspend fun renew(ids: Collection<ClusterId>) = Unit

    override suspend fun disposeAll() = Unit

    override suspend fun resume() = Unit
}

/**
 * A local HTTPS proxy in front of the cluster: forwards every request with the client's token and `Accept`, trusting the
 * cluster's CA, and passes back the code, the body, the content type and every `Warning` header. Records every write as
 * it arrived ([writes]); answers the next write itself when told ([answerNextWrite]).
 */
internal class CapturingProxy(private val upstream: String, caPem: String) : Dispatcher() {
    class Write(
        val method: String,
        val path: String,
        val query: List<Pair<String, String>>,
        val contentType: String?,
        val body: ByteArray,
        val answered: Int,
        val answer: String,
    )

    private val arrived = Collections.synchronizedList(ArrayList<Write>())
    private val reviews = listOf("/apis/authorization.k8s.io/", "/apis/authentication.k8s.io/")
    private val warnings = Collections.synchronizedList(ArrayList<String>())
    private val canned = AtomicReference<Pair<Int, String>?>(null)

    private val client: OkHttpClient = run {
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(caPem.decodeCertificatePem()).build()
        OkHttpClient.Builder()
            .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .build()
    }

    /**
     * The writes that reached the proxy, without the reviews the session asks (who am I, what may I do): a `POST` of a
     * review stores nothing.
     */
    fun writes(): List<Write> = synchronized(arrived) { arrived.filter { reviews.none(it.path::startsWith) } }

    /** Every `Warning` header the cluster sent, as it sent it: the test's view of what the channel must scrub. */
    fun warningsSeen(): List<String> = synchronized(warnings) { warnings.toList() }

    fun answerNextWrite(code: Int, status: String) = canned.set(code to status)

    private val dropping = AtomicReference<Boolean>(false)
    private val afterGet = AtomicReference<Pair<String, () -> Unit>?>(null)
    private val seen = Collections.synchronizedList(ArrayList<String>())

    /**
     * The next write goes to the cluster, which applies it, and its answer never comes back: the connection is closed
     * instead (M4-8 A5, an outcome left open). Recorded as answered with the cluster's code.
     */
    fun dropNextWriteAnswer() = dropping.set(true)

    /** Runs [action] after the next `GET` of [path] reached the cluster and before its answer goes back. */
    fun afterNextGet(path: String, action: () -> Unit) = afterGet.set(path to action)

    /** `METHOD path` of every request that reached the proxy, reads included, in order. */
    fun requests(): List<String> = synchronized(seen) { seen.toList() }

    private val targets = Collections.synchronizedList(ArrayList<String>())

    /** `METHOD path?query` of every request, as it arrived: what a read asked for, not only where. */
    fun targets(): List<String> = synchronized(targets) { targets.toList() }

    override fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val body = request.body?.toByteArray() ?: ByteArray(0)
        val target = request.target
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.map {
            URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8) to URLDecoder.decode(it.substringAfter('=', ""), Charsets.UTF_8)
        }
        val write = request.method != "GET"
        seen += "${request.method} $path"
        targets += "${request.method} ${URLDecoder.decode(target, Charsets.UTF_8)}"
        if (write) {
            canned.getAndSet(null)?.let { (code, status) ->
                arrived += Write(request.method, path, query, request.headers["Content-Type"], body, code, status)
                return MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(status).build()
            }
        }
        val type = request.headers["Content-Type"]?.toMediaTypeOrNull()
        val outgoing = Request.Builder().url(upstream + target)
            .method(request.method, if (request.method == "GET") null else body.toRequestBody(type))
        request.headers["Authorization"]?.let { outgoing.header("Authorization", it) }
        request.headers["Accept"]?.let { outgoing.header("Accept", it) }
        client.newCall(outgoing.build()).execute().use { answer ->
            val text = answer.body.string()
            val response = MockResponse.Builder().code(answer.code)
                .addHeader("Content-Type", answer.header("Content-Type") ?: "application/json")
                .body(text)
            for (warning in answer.headers("Warning")) {
                warnings += warning
                response.addHeader("Warning", warning)
            }
            if (write) arrived += Write(request.method, path, query, request.headers["Content-Type"], body, answer.code, text)
            if (!write) {
                afterGet.get()?.let { hook -> if (hook.first == path && afterGet.compareAndSet(hook, null)) hook.second() }
            }
            if (write && reviews.none(path::startsWith) && dropping.compareAndSet(true, false)) {
                return response.onResponseStart(SocketEffect.CloseSocket()).build()
            }
            return response.build()
        }
    }
}
