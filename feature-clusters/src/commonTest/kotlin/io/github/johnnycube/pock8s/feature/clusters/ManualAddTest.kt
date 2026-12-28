package io.github.johnnycube.pock8s.feature.clusters

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterIntent
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterViewModel
import io.github.johnnycube.pock8s.feature.clusters.add.AddStep
import io.github.johnnycube.pock8s.feature.clusters.add.MAX_SECRET
import io.github.johnnycube.pock8s.feature.clusters.add.ManualAuth
import io.github.johnnycube.pock8s.feature.clusters.add.ManualError
import io.github.johnnycube.pock8s.feature.clusters.add.ManualField
import io.github.johnnycube.pock8s.feature.clusters.add.ManualTls
import io.github.johnnycube.pock8s.feature.clusters.add.ResultRow
import io.github.johnnycube.pock8s.feature.clusters.add.SecretField
import io.github.johnnycube.pock8s.feature.clusters.add.SourceKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A cluster typed by hand, with the homelab opt-in rules and the secrets kept out of the saved state. */
@OptIn(ExperimentalCoroutinesApi::class)
class ManualAddTest {
    private fun manualTest(
        saved: SavedStateHandle = SavedStateHandle(),
        harness: ClustersHarness = ClustersHarness(),
        block: suspend TestScope.(ClustersHarness, AddClusterViewModel) -> Unit,
    ) = runTest(UnconfinedTestDispatcher()) {
        val viewModel = harness.add(backgroundScope, saved)
        backgroundScope.launch { viewModel.state.collect {} }
        viewModel.onIntent(AddClusterIntent.Choose(SourceKind.MANUAL))
        block(harness, viewModel)
    }

    private fun AddClusterViewModel.type(field: ManualField, value: String) = onIntent(AddClusterIntent.EditManual(field, value))

    @Test
    fun `a token cluster goes to the vault and the store and never to the saved state`() {
        val saved = SavedStateHandle()
        manualTest(saved) { harness, viewModel ->
            viewModel.type(ManualField.NAME, "north")
            viewModel.type(ManualField.SERVER, "https://north.example.com:6443")
            viewModel.onIntent(AddClusterIntent.EditSecret(SecretField.TOKEN, "typed-token"))
            assertTrue(saved.keys().none { "typed-token" in saved.get<Any?>(it).toString() })
            assertFalse("typed-token" in viewModel.state.value.toString())

            viewModel.onIntent(AddClusterIntent.SubmitManual)

            val stored = harness.clusters.clusters.value.values.single()
            assertEquals("north", stored.name)
            assertEquals("NOR", stored.profile.code)
            val ref = assertIs<AuthRef.Token>(stored.auth).vault
            assertEquals("typed-token", assertIs<VaultSecret.BearerToken>(harness.vault.entries[ref]).token.reveal())
            assertEquals(AddStep.DONE, viewModel.state.value.step)
            assertTrue(assertIs<ResultRow.Imported>(viewModel.state.value.result.single()).needsTrust)
            assertTrue(viewModel.state.value.manual.secrets.token.isEmpty)
        }
    }

    @Test
    fun `errors show only after the first attempt and name every missing field`() = manualTest { harness, viewModel ->
        assertTrue(viewModel.state.value.manualErrors.isEmpty())
        viewModel.onIntent(AddClusterIntent.SubmitManual)
        assertEquals(
            setOf(ManualError.NAME_BLANK, ManualError.CODE_INVALID, ManualError.SERVER_INVALID, ManualError.TOKEN_MISSING),
            viewModel.state.value.manualErrors,
        )
        viewModel.onIntent(AddClusterIntent.ManualAuthChoice(ManualAuth.CLIENT_CERTIFICATE))
        assertTrue(ManualError.CERTIFICATE_MISSING in viewModel.state.value.manualErrors)
        assertTrue(ManualError.KEY_MISSING in viewModel.state.value.manualErrors)
        viewModel.onIntent(AddClusterIntent.ManualAuthChoice(ManualAuth.OIDC))
        viewModel.type(ManualField.ISSUER, "http://login.example.com")
        assertTrue(ManualError.ISSUER_NOT_HTTPS in viewModel.state.value.manualErrors)
        viewModel.type(ManualField.PIN, "not-a-fingerprint")
        assertTrue(ManualError.PIN_INVALID in viewModel.state.value.manualErrors)
        assertTrue(harness.clusters.clusters.value.isEmpty())
    }

    @Test
    fun `the name and the code of the demo are errors of their fields`() = manualTest { harness, viewModel ->
        viewModel.type(ManualField.NAME, "Demo")
        viewModel.type(ManualField.CODE, "demo")
        viewModel.type(ManualField.SERVER, "https://north.example.com:6443")
        viewModel.onIntent(AddClusterIntent.EditSecret(SecretField.TOKEN, "typed-token"))
        viewModel.onIntent(AddClusterIntent.SubmitManual)
        assertEquals(setOf(ManualError.NAME_DEMO, ManualError.CODE_DEMO), viewModel.state.value.manualErrors)
        assertTrue(harness.clusters.clusters.value.isEmpty())

        viewModel.type(ManualField.NAME, "my demo")
        viewModel.type(ManualField.CODE, "DEM")
        assertTrue(viewModel.state.value.manualErrors.isEmpty())
    }

    @Test
    fun `plain http is for anonymous homelab clusters only and needs the acknowledgement`() = manualTest { harness, viewModel ->
        viewModel.type(ManualField.NAME, "pi")
        viewModel.type(ManualField.SERVER, "http://10.0.0.5:8001")
        // With a token, plain http is not on offer.
        viewModel.onIntent(AddClusterIntent.ManualTlsChoice(ManualTls.PLAIN_HTTP))
        assertEquals(ManualTls.VERIFIED, viewModel.state.value.manual.tls)

        viewModel.onIntent(AddClusterIntent.ManualAuthChoice(ManualAuth.NONE))
        viewModel.onIntent(AddClusterIntent.ManualTlsChoice(ManualTls.PLAIN_HTTP))
        assertEquals(ManualTls.PLAIN_HTTP, viewModel.state.value.manual.tls)
        viewModel.onIntent(AddClusterIntent.SubmitManual)
        assertEquals(setOf(ManualError.HOMELAB_NOT_ACKNOWLEDGED), viewModel.state.value.manualErrors)

        viewModel.onIntent(AddClusterIntent.AcknowledgeHomelab(true))
        viewModel.onIntent(AddClusterIntent.SubmitManual)
        val stored = harness.clusters.clusters.value.values.single()
        assertIs<TlsMode.PlainHttp>(stored.endpoint.tls)
        assertTrue(stored.insecure)
    }

    @Test
    fun `choosing production or a credential withdraws the homelab opt-in`() = manualTest { _, viewModel ->
        viewModel.onIntent(AddClusterIntent.ManualTlsChoice(ManualTls.SKIP_VERIFY))
        viewModel.onIntent(AddClusterIntent.AcknowledgeHomelab(true))
        assertEquals(ManualTls.SKIP_VERIFY, viewModel.state.value.manual.tls)

        viewModel.onIntent(AddClusterIntent.ManualEnvironment(Environment.PRODUCTION))
        assertEquals(ManualTls.VERIFIED, viewModel.state.value.manual.tls)
        assertFalse(viewModel.state.value.manual.homelabAcknowledged)
        viewModel.onIntent(AddClusterIntent.ManualTlsChoice(ManualTls.SKIP_VERIFY))
        assertEquals(ManualTls.VERIFIED, viewModel.state.value.manual.tls)

        viewModel.onIntent(AddClusterIntent.ManualEnvironment(Environment.LAB))
        viewModel.onIntent(AddClusterIntent.ManualAuthChoice(ManualAuth.NONE))
        viewModel.onIntent(AddClusterIntent.ManualTlsChoice(ManualTls.PLAIN_HTTP))
        viewModel.onIntent(AddClusterIntent.ManualAuthChoice(ManualAuth.TOKEN))
        assertEquals(ManualTls.VERIFIED, viewModel.state.value.manual.tls)
    }

    @Test
    fun `the code follows the name until it is typed`() = manualTest { _, viewModel ->
        viewModel.type(ManualField.NAME, "staging")
        assertEquals("STA", viewModel.state.value.manual[ManualField.CODE])
        viewModel.type(ManualField.CODE, "stg")
        viewModel.type(ManualField.NAME, "staging-eu")
        assertEquals("STG", viewModel.state.value.manual[ManualField.CODE])
    }

    @Test
    fun `a half-filled form survives a new ViewModel without its secrets`() {
        val saved = SavedStateHandle()
        val harness = ClustersHarness()
        runTest(UnconfinedTestDispatcher()) {
            val first = harness.add(backgroundScope, saved)
            first.onIntent(AddClusterIntent.Choose(SourceKind.MANUAL))
            first.type(ManualField.NAME, "north")
            first.type(ManualField.SERVER, "https://north.example.com")
            first.onIntent(AddClusterIntent.ManualEnvironment(Environment.STAGING))
            first.onIntent(AddClusterIntent.ManualAuthChoice(ManualAuth.CLIENT_CERTIFICATE))
            first.onIntent(AddClusterIntent.EditSecret(SecretField.PRIVATE_KEY, "-----BEGIN PRIVATE KEY-----"))
        }
        runTest(UnconfinedTestDispatcher()) {
            val second = harness.add(backgroundScope, saved)
            backgroundScope.launch { second.state.collect {} }
            val form = second.state.value.manual
            assertEquals(AddStep.MANUAL, second.state.value.step)
            assertEquals("north", form[ManualField.NAME])
            assertEquals("https://north.example.com", form[ManualField.SERVER])
            assertEquals(Environment.STAGING, form.environment)
            assertEquals(ManualAuth.CLIENT_CERTIFICATE, form.auth)
            assertTrue(form.secrets.privateKey.isEmpty)
        }
    }

    @Test
    fun `an OIDC cluster asks for the login next`() = manualTest { harness, viewModel ->
        viewModel.type(ManualField.NAME, "sso")
        viewModel.type(ManualField.SERVER, "https://sso.example.com:6443")
        viewModel.type(ManualField.PIN, "AA".repeat(32))
        viewModel.onIntent(AddClusterIntent.ManualAuthChoice(ManualAuth.OIDC))
        viewModel.type(ManualField.ISSUER, "https://login.example.com/realms/ops")
        viewModel.type(ManualField.CLIENT_ID, "kubernetes")
        viewModel.onIntent(AddClusterIntent.SubmitManual)

        val row = assertIs<ResultRow.Imported>(viewModel.state.value.result.single())
        assertTrue(row.needsLogin)
        assertFalse(row.needsTrust)
        val stored = harness.clusters.clusters.value.values.single()
        assertIs<AuthRef.Oidc>(stored.auth)
        assertEquals("aa".repeat(32), stored.endpoint.pin?.sha256Hex)
    }

    /** Regression: a secret over 64 KiB was cut without a word and stored as it was cut. */
    @Test
    fun `a secret over the limit is refused and not cut`() = manualTest { harness, viewModel ->
        viewModel.type(ManualField.NAME, "north")
        viewModel.type(ManualField.SERVER, "https://north.example.com:6443")
        viewModel.type(ManualField.ISSUER, "https://login.example.com")
        viewModel.type(ManualField.CLIENT_ID, "pock8s")
        val long = "t".repeat(MAX_SECRET + 1)
        listOf(
            ManualAuth.TOKEN to SecretField.TOKEN,
            ManualAuth.CLIENT_CERTIFICATE to SecretField.PRIVATE_KEY,
            // Optional: without the refusal the cluster would be added without it.
            ManualAuth.OIDC to SecretField.CLIENT_SECRET,
        ).forEach { (auth, field) ->
            viewModel.onIntent(AddClusterIntent.ManualAuthChoice(auth))
            viewModel.onIntent(AddClusterIntent.EditSecret(field, long))
            val secrets = viewModel.state.value.manual.secrets
            assertTrue(secrets.of(field).isEmpty && field in secrets.tooLarge, "$field")
            viewModel.onIntent(AddClusterIntent.SubmitManual)
            assertTrue(ManualError.SECRET_TOO_LARGE in viewModel.state.value.manualErrors, "$field")
            assertTrue(harness.clusters.clusters.value.isEmpty(), "$field")
            viewModel.onIntent(AddClusterIntent.EditSecret(field, long.drop(1)))
            assertTrue(viewModel.state.value.manual.secrets.tooLarge.isEmpty(), "$field")
            assertFalse(ManualError.SECRET_TOO_LARGE in viewModel.state.value.manualErrors, "$field")
        }
    }

    /** Regression: a certificate over 64 KiB was cut without a word and sent as it was cut. */
    @Test
    fun `a certificate over the limit is refused and not cut`() = manualTest { harness, viewModel ->
        viewModel.type(ManualField.NAME, "north")
        viewModel.type(ManualField.SERVER, "https://north.example.com:6443")
        viewModel.onIntent(AddClusterIntent.EditSecret(SecretField.TOKEN, "sample"))
        val long = "A".repeat(MAX_SECRET + 1)
        viewModel.type(ManualField.CA_PEM, long)
        assertEquals("", viewModel.state.value.manual[ManualField.CA_PEM])
        viewModel.onIntent(AddClusterIntent.SubmitManual)
        assertEquals(setOf(ManualError.CA_TOO_LARGE), viewModel.state.value.manualErrors)
        assertTrue(harness.clusters.clusters.value.isEmpty())
        // The field is not part of a cluster without a certificate check.
        assertFalse(ManualError.CA_TOO_LARGE in viewModel.state.value.manual.copy(tls = ManualTls.SKIP_VERIFY).errors())
        viewModel.type(ManualField.CA_PEM, long.drop(1))
        assertEquals(MAX_SECRET, viewModel.state.value.manual[ManualField.CA_PEM].length)
        assertFalse(ManualError.CA_TOO_LARGE in viewModel.state.value.manualErrors)

        viewModel.onIntent(AddClusterIntent.ManualAuthChoice(ManualAuth.CLIENT_CERTIFICATE))
        viewModel.type(ManualField.CERTIFICATE_PEM, long)
        assertEquals("", viewModel.state.value.manual[ManualField.CERTIFICATE_PEM])
        viewModel.onIntent(AddClusterIntent.SubmitManual)
        assertTrue(ManualError.CERTIFICATE_TOO_LARGE in viewModel.state.value.manualErrors)
        viewModel.type(ManualField.CERTIFICATE_PEM, "")
        assertFalse(ManualError.CERTIFICATE_TOO_LARGE in viewModel.state.value.manualErrors)
    }
}
