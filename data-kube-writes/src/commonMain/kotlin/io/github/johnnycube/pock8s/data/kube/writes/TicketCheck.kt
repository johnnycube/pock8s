package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.writer
import io.github.johnnycube.kubekmp.crypto.CertificateFormatException
import io.github.johnnycube.kubekmp.crypto.PlatformCrypto
import io.github.johnnycube.kubekmp.crypto.Spki
import io.github.johnnycube.kubekmp.writes.ConnectionTrust
import io.github.johnnycube.kubekmp.writes.KubeWriter
import io.github.johnnycube.kubekmp.writes.OutgoingWrite
import io.github.johnnycube.kubekmp.writes.SendCheck
import io.github.johnnycube.kubekmp.writes.TrustKind
import io.github.johnnycube.kubekmp.writes.WriteKind
import io.github.johnnycube.pock8s.domain.guard.ConfirmedTrust
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The writer of [this] client for one taken [ticket], with the [TicketCheck] it asks: the only call of kube-kmp's
 * `writer` in the app (M4-5, design 8.2; `WriterBytecodeTest` holds the module's bytecode to it), always with a check
 * built right here, so kube-kmp asks the ticket and compares what leaves with [expected] right before every attempt and
 * every upgrade. Internal, not private: the write, exec and port-forward adapters live in three files.
 */
internal fun KubeClient.writerFor(ticket: WriteTicket, expected: ExpectedWrite): Armed {
    val check = TicketCheck(ticket, expected)
    return Armed(writer(check), check)
}

/** A writer and the check it asks, which says why it refused an attempt ([TicketCheck.refusal]). */
internal class Armed(val writer: KubeWriter, val check: TicketCheck)

/**
 * The write channel's last word on a write (M4-5, design 4.2), asked by kube-kmp right before each attempt of it leaves:
 * after the credentials are resolved, before every WebSocket upgrade of an exec or of each connection of a port-forward,
 * and again where the request leaves the engine's queue. It says yes only for the first attempt, while the ticket holds
 * and the attempt is exactly the request the channel rendered from the ticket's request ([ExpectedWrite]), field by
 * field:
 *
 * - the server and the configured TLS server name, as kube-kmp reports them for the client the attempt goes out on, are
 *   the ones the guard read into the ticket when the user confirmed ([WriteTicket.server]): a client the gateway built for
 *   another cluster sends nothing, whatever cluster id it was wired to;
 * - the trust the library reports for the attempt (`OutgoingWrite.trust`: what the engine the attempt goes out on
 *   trusts, as kube-kmp describes it) is the confirmed one: the same kind and, for the kubeconfig's CA, the SHA-256 of
 *   every certificate of the bundle in order. pock8s computes its side here, from the confirmed PEM, with kube-kmp's
 *   `Spki` parser and digest ([BoundTrust]); it never takes the library's list as the confirmed one. Any disagreement
 *   is another server (`SERVER_CHANGED`): another CA, an added or missing certificate, another order, no verification,
 *   plain HTTP, a block of the bundle that the engine's TLS stack reads and `Spki` does not (or the other way round),
 *   and a kind the library cannot name (`UNKNOWN`, for an engine kube-kmp did not build). The CA pin is left out, as
 *   the guard leaves it out (`ConfirmedServer`): only the trust screen sets it, and the transport checks it on every
 *   connection;
 * - kind, method, group, version, resource, subresource, namespace and name;
 * - the whole query (`dryRun=All` exactly for a dry-run ticket, the field manager, the command and container of a shell,
 *   the port of a forward, and nothing else: an added `force=true` or `gracePeriodSeconds=0` is a mismatch), compared
 *   after a stable sort by key, so the command's words keep their order;
 * - content type and body, byte for byte: a patch's text, and for a create, a run now or a delete the JSON the channel
 *   rendered (the confirmed object, the Job, the delete's uid precondition and propagation).
 *
 * Only attempt 1 ([Refusal.RETRY]): since 0.5.0 kube-kmp sends a write once and tries it again only after an attempt
 * whose connect failed, so that nothing of it left (`OutgoingWrite.earlierFailures` names those failures), never after an
 * answer of the server. The check refuses that second attempt as well, as defence in depth: one confirmation is at most
 * one request that can reach the cluster, whatever the library's rule, and the user confirms again ("Not sent: the
 * cluster could not be reached"). An exec's upgrade and a forward's connection are never tried again by 0.5.0 (the check
 * is asked with attempt 1 only; a forward's connection whose connect fails counts as a failed connection while the
 * forward runs on), so for them [Refusal.RETRY] cannot occur today and is kept only as defence.
 *
 * The ticket holds while [WriteTicket.stillAllowed]: the ticket was taken, has not run out, and neither the lock nor the
 * window changed. A port-forward's connections, which the user confirmed once and which outlive the ticket's seconds and
 * the window, ask [WriteTicket.sessionHolds] instead: no lock since the confirmation, the lock's
 * deadline in the background not passed, the forward's maximum duration not run out.
 *
 * kube-kmp may ask more than once per attempt and from any thread (on the OkHttp engines also on the engine's thread), so
 * the check is idempotent, thread-safe and takes nothing: the ticket was taken ([WriteTicket.takeSend]) before the
 * writer was built, never here. It only notes, once, why it first said no ([refusal]), so the channel can
 * report a write that would have gone to another server as such; the note never changes an answer.
 */
internal class TicketCheck(private val ticket: WriteTicket, private val expected: ExpectedWrite) : SendCheck {
    /** Why the check said no. */
    enum class Refusal {
        /**
         * The attempt would have gone to another server than the one the user confirmed, or verified it with another
         * trust (`SERVER_CHANGED`).
         */
        SERVER,

        /** The attempt is not the request the channel rendered: a fault of the channel or of the library. */
        MISMATCH,

        /** The ticket no longer holds: run out, the app locked or went to the background, the window closed. */
        LAPSED,

        /**
         * The same lapse, for a later attempt after the check had allowed an earlier one: that earlier attempt was handed
         * to kube-kmp to send, so "nothing was sent" would claim more than the check knows. kube-kmp 0.5.0 tries again
         * only after a connect that failed before anything left, so nothing reached the server then either; the words
         * say only "nothing more". Noted only when the attempt is above the highest one allowed: the same attempt asked
         * again (kube-kmp asks at resolve and again at the engine's queue) and refused there never left, a plain [LAPSED].
         */
        LAPSED_AFTER_ATTEMPT,

        /**
         * A second or later attempt (`OutgoingWrite.attempt` above 1): kube-kmp makes one only after the attempts before
         * it failed to connect, so nothing of them left, and the check refuses it all the same. Checked after [SERVER],
         * [MISMATCH] and [LAPSED], which say more: a lapsed ticket stays a lapse.
         */
        RETRY,
    }

    private val noted = MutableStateFlow<Refusal?>(null)

    /** The highest attempt the check said yes to, 0 for none. */
    private val allowed = MutableStateFlow(0)

    /** The confirmed trust as the client describes its own, computed once; null admits no attempt. */
    private val trust: BoundTrust? = BoundTrust.of(ticket.server.trust)

    /** Why the check first said no to an attempt, or null. */
    val refusal: Refusal? get() = noted.value

    override fun allows(write: OutgoingWrite): Boolean {
        val refusal = when (val found = refusalOf(write)) {
            null -> {
                allowed.update { maxOf(it, write.attempt) }
                return true
            }
            Refusal.LAPSED -> if (write.attempt > allowed.value && allowed.value > 0) Refusal.LAPSED_AFTER_ATTEMPT else found
            else -> found
        }
        noted.compareAndSet(null, refusal)
        return false
    }

    private fun refusalOf(write: OutgoingWrite): Refusal? = when {
        !ticket.server.admits(write.server, write.tlsServerName) -> Refusal.SERVER
        trust == null || !trust.admits(write.trust) -> Refusal.SERVER
        !expected.matches(write) -> Refusal.MISMATCH
        !holds() -> Refusal.LAPSED
        write.attempt > 1 -> Refusal.RETRY
        else -> null
    }

    private fun holds(): Boolean = if (expected.kind == WriteKind.PORT_FORWARD) ticket.sessionHolds() else ticket.stillAllowed()
}

/**
 * A confirmed trust in the terms of kube-kmp's [ConnectionTrust]: the kind and, for a custom CA, the SHA-256 of the DER
 * of each `CERTIFICATE` block of the confirmed PEM, in order, lowercase hex, computed by pock8s with kube-kmp's [Spki]
 * and [PlatformCrypto]. The library reports the other side, the trust of the engine a write goes out on, which its TLS
 * stack read from the same bundle; [admits] wants both alike, so a bundle the two read differently, a kind only the
 * library knows (`UNKNOWN`) or any other difference admits nothing, and the check says `SERVER_CHANGED`. The pins are
 * not compared (see [TicketCheck]).
 */
internal class BoundTrust private constructor(private val kind: TrustKind, private val caCertificatesSha256: List<String>) {
    fun admits(trust: ConnectionTrust): Boolean = trust.kind == kind && trust.caCertificatesSha256 == caCertificatesSha256

    override fun toString(): String = "BoundTrust($kind, ${caCertificatesSha256.size} certificates)"

    companion object {
        /** Null for no confirmed server, or a CA bundle without a certificate or one kube-kmp's parser refuses. */
        fun of(confirmed: ConfirmedTrust?): BoundTrust? = when (confirmed) {
            null -> null
            ConfirmedTrust.SystemRoots -> BoundTrust(TrustKind.SYSTEM_ROOTS, emptyList())
            ConfirmedTrust.InsecureSkipVerify -> BoundTrust(TrustKind.INSECURE_SKIP_VERIFY, emptyList())
            ConfirmedTrust.PlainHttp -> BoundTrust(TrustKind.PLAIN_HTTP, emptyList())
            is ConfirmedTrust.CustomCa ->
                digests(confirmed.pemBundle)?.takeIf { it.isNotEmpty() }?.let { BoundTrust(TrustKind.CUSTOM_CA, it) }
        }

        private fun digests(pem: String): List<String>? = try {
            Spki.certificatesFromPem(pem).map { der -> PlatformCrypto.sha256.digest(der).toHex() }
        } catch (_: CertificateFormatException) {
            null
        }

        private fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }
}

/**
 * Exactly what one write's attempts must carry, as the channel rendered it from the ticket's request before it built the
 * writer. [TicketCheck] compares every attempt with it; nothing here comes from kube-kmp.
 */
internal class ExpectedWrite(
    val kind: WriteKind,
    private val group: String,
    private val version: String,
    private val resource: String,
    private val subresource: String?,
    private val namespace: String?,
    private val name: String?,
    query: List<Pair<String, String>>,
    private val body: ExpectedBody = ExpectedBody.None,
) {
    private val query: List<Pair<String, String>> = query.sortedBy { it.first }

    internal fun matches(write: OutgoingWrite): Boolean =
        write.kind == kind &&
            write.method == methodOf(kind) &&
            write.group == group &&
            write.version == version &&
            write.resource == resource &&
            write.subresource == subresource &&
            write.namespace == namespace &&
            write.name == name &&
            write.query.sortedBy { it.first } == query &&
            body.matches(write.contentType, write.body())

    override fun toString(): String = "ExpectedWrite($kind ${group.ifEmpty {
        "core"
    }}/$version $resource ${namespace ?: "-"}/${name ?: "-"})"

    private companion object {
        fun methodOf(kind: WriteKind): String = when (kind) {
            WriteKind.CREATE -> "POST"
            WriteKind.UPDATE -> "PUT"
            WriteKind.PATCH -> "PATCH"
            WriteKind.DELETE, WriteKind.DELETE_COLLECTION -> "DELETE"
            WriteKind.EXEC, WriteKind.PORT_FORWARD -> "GET"
        }
    }
}

/** The body an attempt must carry. */
internal sealed interface ExpectedBody {
    fun matches(contentType: String?, bytes: ByteArray?): Boolean

    /** No body: an exec, a port-forward. */
    data object None : ExpectedBody {
        override fun matches(contentType: String?, bytes: ByteArray?): Boolean = contentType == null && bytes == null
    }

    /**
     * Exactly these bytes: a patch's text, which the channel hands kube-kmp as it is, or the JSON the channel rendered
     * for an object or a delete's options, as kube-kmp serializes it (compact, members in order). A body that differs in
     * one byte, a space or the order of two members included, is no match: the check fails closed (design 4.2).
     */
    class Exactly(private val contentType: String, text: String) : ExpectedBody {
        private val bytes = text.encodeToByteArray()

        override fun matches(contentType: String?, bytes: ByteArray?): Boolean =
            contentType == this.contentType && bytes != null && bytes.contentEquals(this.bytes)
    }
}
