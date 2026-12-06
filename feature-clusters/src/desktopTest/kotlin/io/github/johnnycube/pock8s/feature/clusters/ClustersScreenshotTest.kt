package io.github.johnnycube.pock8s.feature.clusters

import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterScreen
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterState
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListScreen
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginScreen
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsScreen
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustScreen
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test

/** The screenshot matrix of every cluster screen: compact, medium and expanded, dark and light. */
class ClustersScreenshotTest {
    private fun add(name: String, state: AddClusterState) = ScreenshotMatrix.capture(name) { AddClusterScreen(state, onIntent = {}) }

    @Test
    fun addChoose() = add("add-choose", ClustersSamples.addChoose())

    @Test
    fun addPaste() = add("add-paste", ClustersSamples.addPaste())

    @Test
    fun addManual() = add("add-manual", ClustersSamples.addManual())

    @Test
    fun addManualHomelab() = add("add-manual-homelab", ClustersSamples.addManualHomelab())

    @Test
    fun addReview() = add("add-review", ClustersSamples.addReview())

    @Test
    fun addDone() = add("add-done", ClustersSamples.addDone())

    @Test
    fun trustFirstUse() {
        val state = ClustersSamples.trustFirstUse()
        ScreenshotMatrix.capture("trust-first-use") { ServerTrustScreen(state, onIntent = {}) }
    }

    @Test
    fun trustChanged() {
        val state = ClustersSamples.trustChanged()
        ScreenshotMatrix.capture("trust-ca-changed") { ServerTrustScreen(state, onIntent = {}) }
    }

    @Test
    fun loginConsent() {
        val state = ClustersSamples.loginConsent()
        ScreenshotMatrix.capture("login-consent") { ClusterLoginScreen(state, onIntent = {}) }
    }

    @Test
    fun loginActive() {
        val state = ClustersSamples.loginActive()
        ScreenshotMatrix.capture("login-active") { ClusterLoginScreen(state, onIntent = {}) }
    }

    /** A lock (screen off) cut the login short: after the unlock the screen says so and offers it again. */
    @Test
    fun loginInterrupted() {
        val state = ClustersSamples.loginInterrupted()
        ScreenshotMatrix.capture("login-interrupted") { ClusterLoginScreen(state, onIntent = {}) }
    }

    @Test
    fun settings() {
        val state = ClustersSamples.settings()
        ScreenshotMatrix.capture("cluster-settings") { ClusterSettingsScreen(state, onIntent = {}) }
    }

    @Test
    fun settingsRemove() {
        val state = ClustersSamples.settings(confirmRemove = true)
        ScreenshotMatrix.capture("cluster-settings-remove") { ClusterSettingsScreen(state, onIntent = {}) }
    }

    @Test
    fun list() {
        val state = ClustersSamples.list()
        ScreenshotMatrix.capture("cluster-list") { ClusterListScreen(state, onIntent = {}, onBack = {}) }
    }
}
