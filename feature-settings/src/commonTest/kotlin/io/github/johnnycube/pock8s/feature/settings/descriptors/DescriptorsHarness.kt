package io.github.johnnycube.pock8s.feature.settings.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.DescribedKind
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPreview
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.descriptor.InertActionView
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorInspector
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorPacks
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorTexts
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.FakeUserDescriptorStore
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.UserDescriptorFixtures
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorReview
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ImportDescriptorFile
import io.github.johnnycube.pock8s.domain.usecase.descriptor.LoadDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveUserDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReloadDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RemoveDescriptor
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReplacedImport
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReviewStoredDescriptor
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReviewedDescriptor
import io.github.johnnycube.pock8s.domain.usecase.descriptor.TrustDescriptor
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptorFile
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptorState
import io.github.johnnycube.pock8s.ui.input.FilePick
import io.github.johnnycube.pock8s.ui.input.TextCheck
import io.github.johnnycube.pock8s.ui.input.TextFilePicker
import io.github.johnnycube.pock8s.ui.input.TextIntake
import kotlinx.coroutines.Dispatchers
import kotlin.time.Instant

/** The real use cases of Settings › Descriptors over fakes of their ports: what the database, the log and the runtime see. */
internal class DescriptorsRig {
    val widget = GroupKind("example.com", "Widget")
    val texts = FakeDescriptorTexts(
        mutableMapOf(
            "widget" to DescriptorTextReading.Read(listOf(UserDescriptorFixtures.tree("my-widget"))),
            "gadget" to DescriptorTextReading.Read(listOf(UserDescriptorFixtures.tree("my-gadget", "Gadget"))),
            "twice" to DescriptorTextReading.Read(listOf(UserDescriptorFixtures.tree("a"), UserDescriptorFixtures.tree("b"))),
        ),
    )
    val inspector = FakeDescriptorInspector()
    val runtime =
        FakeDescriptorRuntime(ComfortCatalog(listOf(ComfortEntry(widget, "flux-widget", DescriptorOrigin.BUILT_IN, "flux")), revision = 1))
    val log = FakeSecurityLog()
    val store = FakeUserDescriptorStore(log = log)
    val vault = FakeCredentialVault()
    val time = TestTime()
    private val reload = ReloadDescriptors(store, LoadDescriptors(texts, FakeDescriptorPacks(), runtime), Dispatchers.Unconfined)
    private val review = ReviewStoredDescriptor(texts, inspector, FakeSha256, store, runtime)

    val useCases = DescriptorsUseCases(
        observeUserDescriptors = ObserveUserDescriptors(store, runtime, reload),
        importDescriptorFile = ImportDescriptorFile(texts, inspector, FakeSha256, store, runtime, time),
        reviewStoredDescriptor = review,
        trustDescriptor = TrustDescriptor(review, store, reload, time),
        removeDescriptor = RemoveDescriptor(store, reload, time),
        observeVaultState = ObserveVaultState(vault),
        computation = Dispatchers.Unconfined,
    )

    /** The user sources of each load, by their whole hash. */
    fun userLoads(): List<List<String>> = runtime.loads.map { load -> load.user.map { it.source } }

    fun trusted(): List<String> = store.files.filter { it.trust == DescriptorTrust.TRUSTED }.map { it.label }

    fun sources(): List<String> = store.files.filter { it.trust == DescriptorTrust.TRUSTED }.map { it.source }
}

/** A picker that hands back [text] as a picked file, or [pick] as it is. */
internal class ScriptedPicker(private val pick: FilePick) : TextFilePicker {
    var picks: Int = 0
        private set

    override suspend fun pick(reading: () -> Unit): FilePick {
        picks++
        reading()
        return pick
    }

    companion object {
        fun of(text: String): ScriptedPicker = ScriptedPicker(FilePick.Picked((TextIntake.check(text) as TextCheck.Accepted).text))
    }
}

/** Sample states for the goldens: a hostile-looking file among ordinary ones. */
internal object DescriptorsSamples {
    private val at = Instant.parse("2026-12-20T09:30:00Z")
    private val widget = GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization")
    private val gadget = GroupKind("example.com", "Gadget")

    val files = listOf(
        UserDescriptorFile(
            1,
            "sha256:3fa2c1d04b7e8a91",
            2_480,
            at,
            DescriptorTrust.TRUSTED,
            listOf(
                UserDescriptorState(DescribedKind("my-kustomizations", widget), UserDescriptorState.State.InUse("flux-kustomization")),
                UserDescriptorState(DescribedKind("gadgets", gadget), UserDescriptorState.State.Conflict),
            ),
        ),
        UserDescriptorFile(
            2,
            "sha256:9b1e77aa0c425d5d",
            612,
            at,
            DescriptorTrust.PENDING,
            listOf(
                UserDescriptorState(
                    DescribedKind("all-green", GroupKind("helm.toolkit.fluxcd.io", "HelmRelease")),
                    UserDescriptorState.State.NotTrusted,
                ),
            ),
        ),
    )

    val review = DescriptorReview(
        id = 2,
        sha256 = "9b1e77aa0c42" + "5d".repeat(26),
        labelShared = true,
        bytes = 612,
        descriptors = listOf(
            ReviewedDescriptor(
                DescriptorPreview(
                    document = 0,
                    name = "all-green",
                    kind = GroupKind("helm.toolkit.fluxcd.io", "HelmRelease"),
                    versions = setOf("v2"),
                    aliases = listOf("hr"),
                    columns = listOf("Chart", "Ready"),
                    healthRules = 1,
                    sections = listOf("Values"),
                    inertActions = listOf(
                        InertActionView(
                            "reconcile",
                            "PATCH merge: {\"metadata\":{\"annotations\":{\"reconcile.fluxcd.io/requestedAt\":\"{{now}}\"}}}",
                        ),
                        InertActionView("delete-it", "DELETE"),
                    ),
                ),
                replacesBuiltIn = "flux-helmrelease",
            ),
        ),
        replaces = listOf(ReplacedImport(1, "sha256:3fa2c1d04b7e8a91", emptyList())),
    )
}
