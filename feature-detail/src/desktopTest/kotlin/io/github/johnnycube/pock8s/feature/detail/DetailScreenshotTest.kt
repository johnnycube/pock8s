package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.SchemaUnavailable
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.FakeSchemaPort
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SchemaFixtures
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import io.github.johnnycube.pock8s.ui.testing.LargeRows
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test

/** The detail's tabs and states at compact, medium and expanded width in light and dark (CONTRIBUTING.md, "Tests"). */
class DetailScreenshotTest {
    @Test
    fun deploymentOverview() = ScreenshotMatrix.capture("detail-deployment") {
        DetailFixtures.Screen(DetailFixtures.deploymentOverview(), it.size)
    }

    @Test
    fun unknownCrdOverview() = ScreenshotMatrix.capture("detail-crd") { DetailFixtures.Screen(DetailFixtures.widgetOverview(), it.size) }

    /**
     * A descriptor's sections and relations at the overview's top, every relation state in place, the count past the cap;
     * on an expanded window the relations stand two to a row. Tall, so every relation is in the image.
     */
    @Test
    fun descriptorOverview() = ScreenshotMatrix.capture("detail-descriptor", height = 2000) {
        DetailFixtures.Screen(DetailFixtures.describedWidget(), it.size)
    }

    /** A broken descriptor's banner over the generic detail. */
    @Test
    fun brokenDescriptorOverview() = ScreenshotMatrix.capture("detail-descriptor-broken") {
        DetailFixtures.Screen(DetailFixtures.brokenDescriptorWidget(), it.size)
    }

    /** The user's descriptor names its file and the built-in it replaces; headings dressed as the app's say whose they are. */
    @Test
    fun yourDescriptorOverview() = ScreenshotMatrix.capture("detail-descriptor-yours", sizes = listOf(ScreenshotSize.COMPACT)) {
        DetailFixtures.Screen(DetailFixtures.yoursWidget(), it.size)
    }

    /** A pack's action it may not run is locked; a tap opens why. */
    @Test
    fun packActionDeniedWithItsHint() = ScreenshotMatrix.capture(
        "detail-pack-action-denied",
        sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED),
        height = 1400,
    ) { DetailFixtures.Screen(DetailFixtures.packActionsBlocked(hinted = "suspend"), it.size) }

    @Test
    fun packActionNotCheckedWithItsHint() = ScreenshotMatrix.capture(
        "detail-pack-action-unknown",
        sizes = listOf(ScreenshotSize.COMPACT),
        height = 1400,
    ) { DetailFixtures.Screen(DetailFixtures.packActionsBlocked(hinted = "reconcile"), it.size) }

    @Test
    fun packActionDeniedWithItsHintLargeFont() = ScreenshotMatrix.captureLargeFont("detail-pack-action-denied", height = 2600) {
        DetailFixtures.Screen(DetailFixtures.packActionsBlocked(hinted = "suspend"), ScreenshotSize.COMPACT)
    }

    @Test
    fun descriptorOverviewLargeFont() = ScreenshotMatrix.captureLargeFont("detail-descriptor", height = 3200) {
        DetailFixtures.Screen(DetailFixtures.describedWidget(), ScreenshotSize.COMPACT)
    }

    @Test
    fun podOverviewWithOwnerChain() = ScreenshotMatrix.capture("detail-pod") {
        DetailFixtures.Screen(DetailFixtures.podOverview(), it.size)
    }

    @Test
    fun podUsage() = ScreenshotMatrix.capture("detail-pod-usage", height = 1400) {
        DetailFixtures.Screen(DetailFixtures.podUsage(), it.size)
    }

    @Test
    fun podUsageLargeFont() = ScreenshotMatrix.captureLargeFont("detail-pod-usage", height = 2600) {
        DetailFixtures.Screen(DetailFixtures.podUsage(), ScreenshotSize.COMPACT)
    }

    @Test
    fun podPrometheus() = ScreenshotMatrix.capture("detail-pod-prometheus", height = 1900) {
        DetailFixtures.Screen(DetailFixtures.podPrometheus(), it.size)
    }

    @Test
    fun podPrometheusWarning() = ScreenshotMatrix.capture(
        "detail-pod-prometheus-warning",
        height = 1600,
        sizes = listOf(ScreenshotSize.COMPACT),
    ) {
        DetailFixtures.Screen(DetailFixtures.podPrometheusWarning(), it.size)
    }

    @Test
    fun podUsageUnavailable() = ScreenshotMatrix.capture("detail-pod-usage-unavailable", height = 1400) {
        DetailFixtures.Screen(DetailFixtures.podUsageUnavailable(), it.size)
    }

    @Test
    fun podContainers() = ScreenshotMatrix.capture("detail-containers") {
        DetailFixtures.Screen(DetailFixtures.podOverview(DetailTab.CONTAINERS), it.size)
    }

    @Test
    fun logsDenied() = ScreenshotMatrix.capture("detail-logs-denied", sizes = listOf(ScreenshotSize.COMPACT)) {
        DetailFixtures.Screen(DetailFixtures.logsDenied(), it.size)
    }

    @Test
    fun shellDenied() = ScreenshotMatrix.capture("detail-shell-denied", sizes = listOf(ScreenshotSize.COMPACT)) {
        DetailFixtures.Screen(DetailFixtures.shellDenied(), it.size)
    }

    @Test
    fun shellDeniedContainers() = ScreenshotMatrix.capture("detail-shell-denied-containers", sizes = listOf(ScreenshotSize.COMPACT)) {
        DetailFixtures.Screen(DetailFixtures.shellDenied(DetailTab.CONTAINERS), it.size)
    }

    /**
     * The three test roles: a deployment for cluster-admin, a namespace viewer and the narrow role, which scales but may
     * not restart, edit, delete or read the log.
     */
    @Test
    fun deploymentOfTheThreeRoles() = mapOf(
        "cluster-admin" to AccessRoles.clusterAdmin,
        "namespace-viewer" to AccessRoles.namespaceViewer,
        "narrow-role" to AccessRoles.narrow,
    ).forEach { (name, role) ->
        ScreenshotMatrix.capture("detail-deployment-$name") { DetailFixtures.Screen(DetailFixtures.deploymentAs(role), it.size) }
    }

    @Test
    fun events() = ScreenshotMatrix.capture("detail-events") { DetailFixtures.Screen(DetailFixtures.deploymentEvents(), it.size) }

    /** A screen full of events, normal ones and warnings: the third picture of the store listing. */
    @Test
    fun podEvents() = ScreenshotMatrix.capture("detail-events-pod", sizes = listOf(ScreenshotSize.COMPACT)) {
        DetailFixtures.Screen(DetailFixtures.podEvents(), it.size)
    }

    /** The app's setting for large rows: a detail and its YAML, at every width, and with large text. */
    @Test
    fun largeRows() {
        ScreenshotMatrix.capture("detail-large-rows") { LargeRows { DetailFixtures.Screen(DetailFixtures.deploymentOverview(), it.size) } }
        ScreenshotMatrix.capture("detail-yaml-large-rows") { LargeRows { DetailFixtures.Screen(DetailFixtures.deploymentYaml(), it.size) } }
        ScreenshotMatrix.captureLargeFont("detail-large-rows") {
            LargeRows { DetailFixtures.Screen(DetailFixtures.deploymentOverview(), ScreenshotSize.COMPACT) }
        }
    }

    @Test
    fun yaml() = ScreenshotMatrix.capture("detail-yaml") { DetailFixtures.Screen(DetailFixtures.deploymentYaml(), it.size) }

    /**
     * The YAML tab at twice the font on a 320 dp phone: the header's name and status on lines of their own, the toolbar's
     * count, Collapse, Expand and Copy whole.
     */
    @Test
    fun yamlLargeFont() = ScreenshotMatrix.captureLargeFont("detail-yaml", height = 1000) {
        DetailFixtures.Screen(DetailFixtures.deploymentYaml(), ScreenshotSize.COMPACT)
    }

    /** Edit YAML at the YAML tab's top, denied with its reason, as on the overview. */
    @Test
    fun yamlEditDenied() = ScreenshotMatrix.capture("detail-yaml-edit-denied") {
        DetailFixtures.Screen(DetailFixtures.deploymentYamlAs(AccessRoles.narrow), it.size)
    }

    /** At twice the font size the reason stands under the button, whole. */
    @Test
    fun yamlEditDeniedLargeFont() = ScreenshotMatrix.captureLargeFont("detail-yaml-edit-denied", height = 640) {
        DetailFixtures.Screen(DetailFixtures.deploymentYamlAs(AccessRoles.narrow), ScreenshotSize.COMPACT)
    }

    /** Copied YAML may hold a secret (a ConfigMap, a pod's environment); the bar says that it leaves the clipboard again. */
    @Test
    fun yamlCopied() = ScreenshotMatrix.capture("detail-yaml-copied") {
        DetailFixtures.Screen(DetailFixtures.deploymentYaml { onIntent(DetailIntent.CopiedSensitive) }, it.size)
    }

    @Test
    fun largeYaml() = ScreenshotMatrix.capture("detail-yaml-large", sizes = listOf(ScreenshotSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.deploymentYaml(YamlSamples.large(5_000)), it.size)
    }

    @Test
    fun secretMasked() = ScreenshotMatrix.capture("detail-secret", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.secretOverview(), it.size)
    }

    @Test
    fun unreachableWithLastKnownState() = ScreenshotMatrix.capture("detail-unreachable") {
        DetailFixtures.Screen(DetailFixtures.unreachable(), it.size)
    }

    @Test
    fun unreachableWithNothingLoaded() =
        ScreenshotMatrix.capture("detail-unreachable-empty", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
            DetailFixtures.Screen(DetailFixtures.unreachableWithoutData(), it.size)
        }

    /** Spec, "Loading and waiting": placeholders in the overview's geometry under the activity bar. */
    @Test
    fun loading() = ScreenshotMatrix.capture("detail-loading") { DetailFixtures.Screen(DetailFixtures.loading(), it.size) }

    @Test
    fun eventsLoading() = ScreenshotMatrix.capture("detail-events-loading", sizes = listOf(ScreenshotSize.COMPACT)) {
        DetailFixtures.Screen(DetailFixtures.eventsLoading(), it.size)
    }

    @Test
    fun yamlLoading() = ScreenshotMatrix.capture("detail-yaml-loading", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.yamlLoading(), it.size)
    }

    /** A changed CA is resolved on the server trust screen, not by a retry. */
    @Test
    fun caChanged() = ScreenshotMatrix.capture("detail-ca-changed", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.caChanged(), it.size)
    }

    @Test
    fun forbidden() = ScreenshotMatrix.capture("detail-forbidden") { DetailFixtures.Screen(DetailFixtures.forbidden(), it.size) }

    @Test
    fun deleted() = ScreenshotMatrix.capture("detail-deleted", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.deleted(), it.size)
    }

    /** Deleted while its page was open: the last known state stays, and offers no actions. */
    @Test
    fun deletedLastKnown() = ScreenshotMatrix.capture(
        "detail-deleted-last-known",
        sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED),
    ) { DetailFixtures.Screen(DetailFixtures.deletedLastKnown(), it.size) }

    /**
     * Field descriptions: the sheet over the overview, from the bottom on a narrow detail and as a dialog on a wide
     * one. A simple field first.
     */
    @Test
    fun fieldDescription() = ScreenshotMatrix.capture("detail-field") {
        DetailFixtures.Screen(DetailFixtures.fieldOfDeployment("spec.replicas"), it.size)
    }

    /** A real long description with allowed values and a default, folded with "Show all". */
    @Test
    fun fieldDescriptionLongWithAllowedValuesAndDefault() = ScreenshotMatrix.capture("detail-field-long") {
        DetailFixtures.Screen(DetailFixtures.fieldLong(), it.size)
    }

    /** A label has no text of its own; the map of labels says what it is, under the map's name. */
    @Test
    fun fieldOfAMapEntry() = ScreenshotMatrix.capture("detail-field-entry") {
        DetailFixtures.Screen(DetailFixtures.fieldOfDeployment("metadata.labels.team"), it.size)
    }

    /** A field of a named type: its own text, then the type's under "About", as kubectl explain prints them. */
    @Test
    fun fieldOfANamedType() = ScreenshotMatrix.capture("detail-field-type") {
        DetailFixtures.Screen(DetailFixtures.fieldOfDeployment("spec.template"), it.size)
    }

    @Test
    fun fieldNotInTheSchema() = ScreenshotMatrix.capture("detail-field-not-in-schema") {
        DetailFixtures.Screen(DetailFixtures.fieldNotInSchema(), it.size)
    }

    /** No schema to read: the sheet says why, the detail under it is as it always was. */
    @Test
    fun fieldOnAClusterWithoutOpenApiV3() = ScreenshotMatrix.capture("detail-field-no-openapi") {
        DetailFixtures.Screen(DetailFixtures.fieldOfDeployment("spec.replicas") { unavailable = SchemaUnavailable.NoOpenApiV3 }, it.size)
    }

    @Test
    fun fieldWhenTheSchemasAreForbidden() = ScreenshotMatrix.capture("detail-field-forbidden") {
        val forbidden = SchemaUnavailable.Forbidden("/openapi/v3/apis/apps/v1")
        DetailFixtures.Screen(DetailFixtures.fieldOfDeployment("spec.replicas") { unavailable = forbidden }, it.size)
    }

    /** A CRD's description written to deceive stays text, its tricks escaped, below everything the app says. */
    @Test
    fun fieldWithAHostileDescription() = ScreenshotMatrix.capture("detail-field-hostile") {
        DetailFixtures.Screen(DetailFixtures.fieldHostile(), it.size)
    }

    @Test
    fun fieldWhenTheRequestFailed() = ScreenshotMatrix.capture("detail-field-failed") {
        DetailFixtures.Screen(DetailFixtures.fieldOfDeployment("spec.replicas") { failure = KubeFailure.Timeout }, it.size)
    }

    /** The schema is on its way: the sheet is open at once with the path, and says it is reading. */
    @Test
    fun fieldWhileTheSchemaLoads() = ScreenshotMatrix.capture("detail-field-loading") {
        DetailFixtures.Screen(DetailFixtures.fieldOfDeployment("spec.replicas") { gate = CompletableDeferred() }, it.size)
    }

    /** An aggregated API serves its kinds without publishing their schema. */
    @Test
    fun fieldOfAKindWithoutASchema() = ScreenshotMatrix.capture("detail-field-not-published") {
        val schema: FakeSchemaPort.() -> Unit = { unavailable = SchemaUnavailable.NotPublished(Fixtures.widgets.gvk) }
        val state = DetailFixtures.field(DetailHarness.widget, Fixtures.widgetDetail(), SchemaFixtures.path("spec.size"), schema)
        DetailFixtures.Screen(state, it.size)
    }

    /** A schema document larger than the app reads is not parsed, and the sheet says so with both sizes. */
    @Test
    fun fieldWhenTheSchemaIsTooLarge() = ScreenshotMatrix.capture("detail-field-too-large", sizes = listOf(ScreenshotSize.COMPACT)) {
        val tooLarge = SchemaUnavailable.TooLarge("/openapi/v3/apis/apps/v1", 9_437_184, 8_388_608)
        DetailFixtures.Screen(DetailFixtures.fieldOfDeployment("spec.replicas") { unavailable = tooLarge }, it.size)
    }
}
