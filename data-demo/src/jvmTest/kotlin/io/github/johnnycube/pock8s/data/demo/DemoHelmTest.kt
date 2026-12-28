package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.data.helm.HelmDecoders
import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmRelease
import io.github.johnnycube.pock8s.domain.model.HelmReleaseRead
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.HelmStoredRead
import io.github.johnnycube.pock8s.domain.model.HelmValuesRead
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeReauthPrompt
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.helm.DiffHelmRevisions
import io.github.johnnycube.pock8s.domain.usecase.helm.HelmRevisionDiff
import io.github.johnnycube.pock8s.domain.usecase.helm.ListHelmReleases
import io.github.johnnycube.pock8s.domain.usecase.helm.ReadHelmHistory
import io.github.johnnycube.pock8s.domain.usecase.helm.ReadHelmRelease
import io.github.johnnycube.pock8s.domain.usecase.helm.RevealHelmValues
import io.github.johnnycube.pock8s.domain.usecase.reveal.RequestSecretReveal
import io.github.johnnycube.pock8s.domain.usecase.reveal.RevealRequest
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Helm releases of the demo through the app's own use cases and the decoder it reads every release with. */
internal class DemoHelmRig(private val kit: DemoKit, written: SecurityLog? = null) {
    private val decoder = HelmDecoders.jvm()
    val log = FakeSecurityLog()
    val list = ListHelmReleases(kit.sessions)
    val history = ReadHelmHistory(kit.sessions)
    val read = ReadHelmRelease(kit.sessions, decoder, kit.authority.sealManifest(kit.sessions))
    val diff = DiffHelmRevisions(read)
    val ask = RequestSecretReveal(FakeReauthPrompt(kit.verifier), kit.authority.openSecretReveal)
    val reveal = RevealHelmValues(kit.authority.revealSecretValue(kit.sessions, written ?: log, kit.clock), decoder)

    suspend fun release(revision: Int, namespace: String = "shop", name: String = "shop"): HelmRelease =
        assertIs<HelmReleaseRead.Read>(read(ClusterId.DEMO, namespace, name, revision)).release

    /** The values as the tab shows them: a fresh prompt for the Secret of the revision, then the reveal. */
    suspend fun values(release: HelmRelease): HelmValuesRead =
        reveal(assertIs<RevealRequest.Opened>(ask(ClusterId.DEMO, release.entry.secret, release.uid)).grant)
}

class DemoHelmTest {
    @Test
    fun theListShowsBothReleasesAndTheirNewestRevision() = runTest {
        val rig = DemoHelmRig(DemoKit(this))
        val all = rig.list(ClusterId.DEMO, null).value()
        assertEquals(listOf("cluster-dns" to 1, "shop" to 3), all.releases.map { it.name to it.revisions })
        assertTrue(all.releases.all { it.latest.status == HelmStatus.DEPLOYED && !it.mayBeIncomplete })
        assertFalse(all.more)
        assertEquals(listOf("shop"), rig.list(ClusterId.DEMO, "shop").value().releases.map { it.name })
        assertEquals(emptyList(), rig.list(ClusterId.DEMO, "default").value().releases)
        val history = rig.history(ClusterId.DEMO, "shop", "shop").value().entries
        assertEquals(listOf(3, 2, 1), history.map { it.revision })
        assertEquals(listOf(HelmStatus.DEPLOYED, HelmStatus.SUPERSEDED, HelmStatus.SUPERSEDED), history.map { it.status })
    }

    /** What the manifest names is there, and every object the release's Deployments need is in it. */
    @Test
    fun theManifestNamesObjectsOfTheDemo() = runTest {
        val kit = DemoKit(this)
        val rig = DemoHelmRig(kit)
        for ((namespace, name, revision) in listOf(Triple("shop", "shop", 3), Triple("kube-system", "cluster-dns", 1))) {
            val release = rig.release(revision, namespace, name)
            assertEquals(name, release.chart.name)
            val manifest = assertIs<HelmManifest.Sealed>(release.manifest)
            assertEquals(0, manifest.sealedValues)
            val named = manifest.text.split("---\n").drop(1).map { document ->
                assertTrue(document.startsWith("# Source: $name/templates/"), document)
                assertFalse("\nstatus:" in document || "uid:" in document || "clusterIP:" in document, document)
                val lines = document.lines()
                val kind = lines.single { it.startsWith("kind: ") }.removePrefix("kind: ")
                val group = lines.single { it.startsWith("apiVersion: ") }.removePrefix("apiVersion: ").substringBeforeLast('/', "")
                ObjectRef(GroupKind(group, kind), namespace, lines.first { it.startsWith("  name: ") }.removePrefix("  name: "))
            }
            assertTrue(named.any { it.kind == GroupKind.DEPLOYMENT } && named.none { it.kind == GroupKind.SECRET })
            assertEquals(setOf<LookupAnswer>(LookupAnswer.Found), kit.session().resources.lookup(named).values.toSet())
        }
    }

    @Test
    fun aRevisionAddsWhatCameWithIt() = runTest {
        val rig = DemoHelmRig(DemoKit(this))
        val (first, second) = rig.release(1) to rig.release(2)
        assertEquals("Install complete" to "Upgrade complete", first.description to second.description)
        assertEquals(listOf("1.1.0", "1.2.0"), listOf(first, second).map { it.chart.version })
        assertEquals(first.firstDeployed, second.firstDeployed)
        assertTrue(first.lastDeployed < second.lastDeployed)
        val diff = assertIs<HelmRevisionDiff.Shown>(rig.diff(ClusterId.DEMO, "shop", "shop", 1, 2))
        val text = diff.lines.joinToString("\n")
        assertTrue("api-deployment.yaml" in text && "worker-deployment.yaml" !in text, text)
        // And with the image of its time, and the reason the chart notes for it.
        val manifests = listOf(first, second).map { assertIs<HelmManifest.Sealed>(it.manifest).text }
        assertEquals(listOf("web:2.8.0", "web:2.8.1"), manifests.map { Regex("web:[0-9.]+").findAll(it).single().value })
        assertEquals(listOf("2.8.0", "2.8.1"), listOf(first, second).map { it.chart.appVersion })
        assertTrue("change-cause: Install web 2.8.0" in manifests[0] && "change-cause: Update web to 2.8.1" in manifests[1], manifests[1])
    }

    /** A change in the cluster does not change what was installed. */
    @Test
    fun aScaleLeavesTheReleaseAsItWas() = runTest {
        val kit = DemoKit(this)
        val rig = DemoHelmRig(kit)
        val before = rig.release(3)
        kit.openWindow()
        kit.act(API, StandardAction.SCALE, ActionInput.Replicas(5))
        assertEquals(before, rig.release(3))
    }

    /** "Show values" is offered on every release, so it works: behind the app's prompt, with its line in the security log. */
    @Test
    fun theValuesAreShownBehindTheAppsOwnReveal() = runTest {
        val kit = DemoKit(this)
        val rig = DemoHelmRig(kit)
        val release = rig.release(3)
        assertTrue(release.hasValues && release.hasNotes)
        val shown = assertIs<HelmValuesRead.Shown>(rig.values(release)).values
        val text = checkNotNull(shown.text())
        assertTrue("web:" in text && "replicas: 3" in text, text)
        assertTrue("image:" in checkNotNull(shown.defaults()))
        assertEquals(1, rig.log.events.size)
        kit.authority.window.closeAll()
        assertNull(shown.text(), "gone when the app goes to the background")
    }

    @Test
    fun theValuesNeedAGrantOfTheAppForThisVeryRevision() = runTest {
        val kit = DemoKit(this)
        val rig = DemoHelmRig(kit)
        val release = rig.release(3)
        val port = kit.session().secretValues
        val own = kit.authority.reveals
        val path = HelmLimits.RELEASE_PATH
        suspend fun grant(ref: ObjectRef = release.entry.secret, uid: String = release.uid, by: TestWriteAuthority = kit.authority) =
            RequestSecretReveal(FakeReauthPrompt(by.verifier as FakeReauthProofVerifier), by.openSecretReveal)
                .let { ask -> assertIs<RevealRequest.Opened>(ask(ClusterId.DEMO, ref, uid)).grant }

        assertIs<SecretValueRead.Shown>(port.read(grant(), path, own))
        assertEquals(SecretValueRead.Refused, port.read(grant(), path, TestWriteAuthority().reveals))
        val other = TestWriteAuthority(kit.time, clusters = kit.clusters)
        assertEquals(SecretValueRead.Refused, port.read(grant(by = other), path, own))
        assertEquals(SecretValueRead.Refused, port.read(grant(by = other), path, other.reveals))
        val another = kit.row.copy(profile = kit.row.profile.copy(id = ClusterId("another")))
        kit.clusters.save(another)
        val foreign = assertIs<RevealRequest.Opened>(rig.ask(another.id, release.entry.secret, release.uid)).grant
        assertEquals(SecretValueRead.Refused, port.read(foreign, path, own))
        assertEquals(SecretValueRead.Replaced, port.read(grant(uid = "another"), path, own))
        val gone = ObjectRef(GroupKind.SECRET, "shop", "db")
        assertEquals(SecretValueRead.Failed(KubeFailure.NotFound(gone)), port.read(grant(ref = gone), path, own))
        val elsewhere = ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Key("other")))
        assertEquals(SecretValueRead.Missing, port.read(grant(), elsewhere, own))
        val ended = grant()
        ended.end()
        assertEquals(SecretValueRead.Ended, port.read(ended, path, own))
        val closed = kit.factory.create(kit.row).also { it.close() }
        assertEquals(SecretValueRead.Failed(KubeFailure.SessionClosed), closed.secretValues.read(grant(), path, own))
    }

    /** Only the demo's own manifests come back; a text of somebody's is refused, as nothing here could seal a Secret in it. */
    @Test
    fun noOtherTextIsSealed() = runTest {
        val kit = DemoKit(this)
        val seal = kit.authority.sealManifest(kit.sessions)
        val foreign = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: a\nstringData:\n  password: hunter2\n"
        val own = assertIs<HelmManifest.Sealed>(DemoHelmRig(kit).release(3).manifest).text
        for (text in listOf(foreign, own + foreign, "kind: ConfigMap\n")) {
            assertIs<ManifestSealing.Refused>(seal(ClusterId.DEMO, text).value())
        }
    }

    @Test
    fun whatIsNotThereIsNotFoundAndAClosedSessionSaysSo() = runTest {
        val kit = DemoKit(this)
        val session = kit.factory.create(kit.row)
        val missing = assertIs<HelmStoredRead.Failed>(session.helm.read("shop", "shop", 9)).failure
        assertEquals(KubeFailure.NotFound(ObjectRef(GroupKind.SECRET, "shop", "sh.helm.release.v1.shop.v9")), missing)
        val page = session.helm.revisions(null, null, limit = 2).value()
        assertEquals(Triple(2, true, "sh.helm.release.v1.shop.v1"), Triple(page.entries.size, page.more, page.last?.name))
        session.close()
        assertEquals(KubeFailure.SessionClosed, session.helm.revisions(null).failureOrNull())
        assertEquals(KubeFailure.SessionClosed, assertIs<HelmStoredRead.Failed>(session.helm.read("shop", "shop", 1)).failure)
    }

    /** The account's rules name the storage Secrets; they are the ones there are. */
    @Test
    fun theAccountMayReadEveryRevision() = runTest {
        val kit = DemoKit(this)
        val names = kit.session().helm.revisions(null).value().entries.map { it.secret.name }
        assertEquals(DemoHelm.SECRETS, names.toSet())
        assertEquals(DemoHelm.SECRETS.size, names.size)
    }
}
