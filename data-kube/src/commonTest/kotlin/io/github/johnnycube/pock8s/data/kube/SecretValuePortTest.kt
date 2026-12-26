package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.EditFixtures.APPLIED_MARK
import io.github.johnnycube.pock8s.data.kube.EditFixtures.PASSWORD
import io.github.johnnycube.pock8s.data.kube.EditFixtures.PASSWORD_PLAIN
import io.github.johnnycube.pock8s.data.kube.EditFixtures.SECRETS_RESOURCE
import io.github.johnnycube.pock8s.data.kube.EditFixtures.SECRET_REF
import io.github.johnnycube.pock8s.data.kube.EditFixtures.USER
import io.github.johnnycube.pock8s.domain.edit.Noise
import io.github.johnnycube.pock8s.domain.edit.ObjectDiff
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.guard.RevealOpening
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.MaskingPolicy
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The gateway's one unmasked read: no request without a holding grant of the app's reveal authority for this cluster
 * and server, the uid checked, one value back, nothing of it anywhere but the value.
 */
class SecretValuePortTest {
    private val time = TestTime()
    private val verifier = FakeReauthProofVerifier()
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val clusters = FakeClusterRepository(listOf(lab, prod))

    /** The app's authority, as the graph hands it to the gateway. */
    private val app = TestWriteAuthority(time, verifier, FakeSha256, clusters)
    private val client = FakeKubeClient().apply { put(SECRETS_RESOURCE, EditFixtures.secret()) }
    private val masking = KubeFixtures.editMasking()

    private fun port(
        cluster: ClusterId = lab.id,
        endpoint: Endpoint? = lab.endpoint,
        authority: TestWriteAuthority? = app,
        client: FakeKubeClient = this.client,
        discovery: DiscoveryPort = FakeDiscoveryPort(DiscoveryState.Ready(EditFixtures.CATALOG)),
    ) = KubeSecretValuePort(
        cluster,
        ClientHolder { client },
        discovery,
        masking.fingerprints,
        AuthContext.None,
        authority?.secretReveals,
        endpoint,
    )

    private suspend fun grant(authority: TestWriteAuthority = app, cluster: ClusterId = lab.id, uid: String = UID): RevealGrant {
        val proof = verifier.issue(ReauthPurpose.RevealSecretValues(cluster, SECRET_REF, uid))
        return assertIs<RevealOpening.Opened>(authority.openSecretReveal(cluster, SECRET_REF, uid, proof)).grant
    }

    private suspend fun read(grant: RevealGrant, path: ObjectPath = PASSWORD_PATH, port: KubeSecretValuePort = port()) =
        port.read(grant, path, app.reveals)

    private fun gets(): Int = client.calls.count { it.verb == Verb.GET }

    @Test
    fun aHoldingGrantOfTheAppsAuthorityReadsTheOneValueWithOneGet() = runTest {
        val value = assertIs<SecretValueRead.Shown>(read(grant())).value
        assertEquals(PASSWORD, value.text())
        assertEquals(PASSWORD_PLAIN, value.utf8())
        assertEquals(PASSWORD_PATH, value.path)
        assertEquals(1, gets())
        assertEquals(USER, assertIs<SecretValueRead.Shown>(read(grant(), USER_PATH)).value.text())
    }

    @Test
    fun anAnnotationIsRevealedAsTextUnderTheSameGrant() = runTest {
        val owner = ObjectPath(listOf(Step.Key("metadata"), Step.Key("annotations"), Step.Key("owner")))
        val grant = grant()
        val value = assertIs<SecretValueRead.Shown>(read(grant, owner)).value
        assertEquals("ops", value.text())
        assertEquals("ops", value.utf8())
        val detail = Objects.detail(SECRET_REF.kind, EditFixtures.secret())
        val mask = assertIs<FieldNode.Masked>(detail.content.at("metadata", "annotations", "owner"))
        assertFalse(value.differsFrom(mask))
        app.window.closeAll()
        assertNull(value.text())
        assertEquals(SecretValueRead.Ended, read(grant, owner))
    }

    @Test
    fun theLastAppliedCopyIsNotRevealed() = runTest {
        // It repeats every value: one tap would show them all.
        assertEquals(SecretValueRead.NotCovered, read(grant(), LAST_APPLIED_PATH))
        assertEquals(0, gets())
    }

    @Test
    fun aFactoryOfAnotherAuthoritySendsNothing() = runTest {
        // Debug code with a test authority's factory cannot read around the reveal's use case and its log.
        val second = TestWriteAuthority(time, verifier, FakeSha256, clusters)
        assertEquals(SecretValueRead.Refused, port().read(grant(), PASSWORD_PATH, second.reveals))
        assertEquals(0, gets())
    }

    @Test
    fun aTrustThatChangedInsideTheTwoMinutesSendsNothing() = runTest {
        // The session was built for the registration as it is now, with another CA or no verification.
        val grant = grant()
        val ca = "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----\n"
        val changed = listOf(
            lab.endpoint.copy(tls = TlsMode.Verified(TrustRoots.CustomCa(ca))),
            lab.endpoint.copy(tls = TlsMode.InsecureSkipVerify(time.now())),
        )
        changed.forEach { assertEquals(SecretValueRead.Refused, read(grant, port = port(endpoint = it)), "$it") }
        assertEquals(0, gets())
        assertIs<SecretValueRead.Shown>(read(grant))
    }

    @Test
    fun aLockWhileDiscoveryAnswersSendsNothing() = runTest {
        // The grant is asked again right before the GET.
        val answering = object : DiscoveryPort by FakeDiscoveryPort(DiscoveryState.Ready(EditFixtures.CATALOG)) {
            override suspend fun current(): DiscoveryState {
                app.window.closeAll()
                return DiscoveryState.Ready(EditFixtures.CATALOG)
            }
        }
        assertEquals(SecretValueRead.Ended, read(grant(), port = port(discovery = answering)))
        assertEquals(0, gets())
    }

    @Test
    fun aGrantOfASecondAuthoritySendsNothing() = runTest {
        val second = TestWriteAuthority(time, verifier, FakeSha256, clusters)
        assertEquals(SecretValueRead.Refused, read(grant(second)))
        assertEquals(0, gets())
    }

    @Test
    fun aSessionWithoutTheAuthoritySendsNothing() = runTest {
        assertEquals(SecretValueRead.Refused, read(grant(), port = port(authority = null)))
        assertEquals(SecretValueRead.Refused, read(grant(), port = port(endpoint = null)))
        assertEquals(0, gets())
    }

    @Test
    fun aGrantForAnotherClusterOrServerSendsNothing() = runTest {
        assertEquals(SecretValueRead.Refused, read(grant(cluster = lab.id), port = port(cluster = prod.id, endpoint = prod.endpoint)))
        assertEquals(
            SecretValueRead.Refused,
            read(grant(cluster = lab.id), port = port(cluster = lab.id, endpoint = prod.endpoint)),
            "the registration's server changed",
        )
        assertEquals(0, gets())
    }

    @Test
    fun aGrantThatEndedSendsNothing() = runTest {
        val timedOut = grant()
        time.advanceBy(2.minutes)
        assertEquals(SecretValueRead.Ended, read(timedOut))
        val hidden = grant().apply { end() }
        assertEquals(SecretValueRead.Ended, read(hidden))
        val locked = grant()
        app.window.closeAll()
        assertEquals(SecretValueRead.Ended, read(locked))
        assertEquals(0, gets())
    }

    @Test
    fun aPathNoRevealCoversSendsNothing() = runTest {
        val type = ObjectPath(listOf(Step.Key("type")))
        val label = ObjectPath(listOf(Step.Key("metadata"), Step.Key("labels"), Step.Key("team")))
        val annotations = ObjectPath(listOf(Step.Key("metadata"), Step.Key("annotations")))
        listOf(type, label, annotations).forEach { assertEquals(SecretValueRead.NotCovered, read(grant(), it), it.text) }
        assertEquals(0, gets())
    }

    @Test
    fun anotherSecretUnderTheSameNameShowsNothing() = runTest {
        client.put(SECRETS_RESOURCE, EditFixtures.secret(uid = "uid-of-a-new-db"))
        assertEquals(SecretValueRead.Replaced, read(grant()))
    }

    @Test
    fun aValueThatIsGoneIsMissing() = runTest {
        assertEquals(SecretValueRead.Missing, read(grant(), ObjectPath(listOf(Step.Key("data"), Step.Key("token")))))
        assertEquals(SecretValueRead.Missing, read(grant(), ObjectPath(listOf(Step.Key("stringData"), Step.Key("password")))))
    }

    @Test
    fun aCutSecretAndAFailedReadShowNothingOfAValue() = runTest {
        client.put(SECRETS_RESOURCE, EditFixtures.secret())
        client.failNext(Verb.GET, KubeException.Decode("too many values", overLimit = true))
        val cut = assertIs<SecretValueRead.Failed>(read(grant()))
        assertEquals(KubeFailures.OVER_LIMIT, cut.failure)
        client.failNext(Verb.GET, KubeFixtures.apiError(500, message = "etcd timed out"))
        val failed = assertIs<SecretValueRead.Failed>(read(grant()))
        assertEquals(KubeFailure.Server(500, "etcd timed out"), failed.failure)
    }

    @Test
    fun aSecretThatIsGoneIsNotFound() = runTest {
        val empty = FakeKubeClient()
        assertIs<KubeFailure.NotFound>(assertIs<SecretValueRead.Failed>(read(grant(), port = port(client = empty))).failure)
    }

    @Test
    fun theValueCarriesTheFingerprintTheEditorsMaskShows() = runTest {
        val base = assertIs<Outcome.Success<io.github.johnnycube.pock8s.domain.model.EditBase>>(
            editPort().open(SECRET_REF, app.edits),
        ).value
        val mask = assertIs<FieldNode.Masked>(base.content.at("data", "password"))
        val value = assertIs<SecretValueRead.Shown>(read(grant())).value
        assertFalse(value.differsFrom(mask))
        client.put(SECRETS_RESOURCE, EditFixtures.secret(resourceVersion = "42", password = "bmV3LXNlY3JldA=="))
        val rotated = assertIs<SecretValueRead.Shown>(read(grant())).value
        assertTrue(rotated.differsFrom(mask), "changed since the page was read")
    }

    @Test
    fun noValueOutlivesItsReveal() = runTest {
        val grant = grant()
        val value = assertIs<SecretValueRead.Shown>(read(grant)).value
        app.window.closeAll()
        assertNull(value.text())
        assertEquals(0, value.length)
    }

    @Test
    fun nothingOfAValueIsInTheTextualFormsOfTheRead() = runTest {
        val port = port()
        val grant = grant()
        val read = read(grant, port = port)
        val value = assertIs<SecretValueRead.Shown>(read).value
        listOf(read.toString(), value.toString(), grant.toString(), port.toString()).forEach { text ->
            listOf(PASSWORD, PASSWORD_PLAIN, "password").forEach { assertFalse(it in text, "$it in $text") }
        }
    }

    /** The masked paths stay as they are while a reveal is open: the detail, the YAML view, the editor and its diff. */
    @Test
    fun everyOtherReadStaysMaskedWhileARevealIsOpen(): Unit = runTest {
        val grant = grant()
        assertIs<SecretValueRead.Shown>(read(grant))
        assertTrue(grant.holds())

        val detail = Objects.detail(SECRET_REF.kind, EditFixtures.secret())
        assertIs<FieldNode.Masked>(detail.content.at("data", "password"))
        assertFalse(PASSWORD in detail.toString(), "detail")

        val yaml = assertIs<Outcome.Success<String>>(resourcePort(this).yaml(SECRET_REF, MaskingPolicy(emptySet(), emptySet()))).value
        listOf(PASSWORD, USER, APPLIED_MARK).forEach { assertFalse(it in yaml, "YAML view: $yaml") }

        val base = assertIs<Outcome.Success<io.github.johnnycube.pock8s.domain.model.EditBase>>(
            editPort().open(SECRET_REF, app.edits),
        ).value
        listOf(PASSWORD, USER, APPLIED_MARK).forEach { assertFalse(it in base.text, "editor: ${base.text}") }
        assertFalse(PASSWORD in base.content.toString())

        val edited = assertIs<Rendered.Body>(editPort().rendered(base, base.text.replace("team: payments", "team: billing")))
        val diff = ObjectDiff.changes(base.content, edited.content, base.listKeys, Noise(false))
        listOf(PASSWORD, USER, APPLIED_MARK).forEach { assertFalse(it in diff.toString(), "diff: $diff") }
        listOf(PASSWORD, USER, APPLIED_MARK).forEach { assertFalse(it in edited.content.toString(), "edit tree") }
    }

    private fun editPort() = KubeEditPort(
        ClientHolder { client },
        FakeDiscoveryPort(DiscoveryState.Ready(EditFixtures.CATALOG)),
        SchemaReader.None,
        masking,
        AuthContext.None,
        kotlin.coroutines.EmptyCoroutineContext,
    )

    private fun resourcePort(scope: TestScope) = KubeResourcePort(
        ClientHolder { client },
        FakeDiscoveryPort(DiscoveryState.Ready(EditFixtures.CATALOG)),
        TestTime(),
        AuthContext.None,
        scope.backgroundScope,
    )

    private companion object {
        const val UID = "uid-db"
        val PASSWORD_PATH = ObjectPath(listOf(Step.Key("data"), Step.Key("password")))
        val USER_PATH = ObjectPath(listOf(Step.Key("data"), Step.Key("user")))
        val LAST_APPLIED_PATH = ObjectPath(listOf(Step.Key("metadata"), Step.Key("annotations"), Step.Key(SecretMasking.LAST_APPLIED)))
    }
}
