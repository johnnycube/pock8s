package io.github.johnnycube.pock8s.app

import android.content.Context
import android.content.Intent
import android.util.Base64
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import io.github.johnnycube.pock8s.app.lock.LockState
import io.github.johnnycube.pock8s.data.kube.ClientKeyManager
import io.github.johnnycube.pock8s.data.kube.EditMasking
import io.github.johnnycube.pock8s.data.kube.GatewayPorts
import io.github.johnnycube.pock8s.data.kube.KubeGateway
import io.github.johnnycube.pock8s.data.kube.create
import io.github.johnnycube.pock8s.data.vault.AndroidClientKeyStore
import io.github.johnnycube.pock8s.data.vault.AuthPrompt
import io.github.johnnycube.pock8s.data.vault.BiometricPromptAuthenticator
import io.github.johnnycube.pock8s.data.vault.KeystoreCredentialVault
import io.github.johnnycube.pock8s.data.vault.KeystoreReauthVerifier
import io.github.johnnycube.pock8s.data.vault.KeystoreWrappingKey
import io.github.johnnycube.pock8s.data.vault.SoftwareKeyPolicy
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailureException
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.map
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileInputStream
import java.net.InetAddress
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The prompt for a client key from end to end, on an emulator with the PIN 1111 set: the real Keystore, the real
 * gateway with OkHttp on the platform's TLS, and the real prompt, which is bound to the vault's key and not to the
 * client's. Only the 15 minutes are shorter ([VALIDITY]). The vault here has its own file and its own keys, so the
 * app's stays as it is.
 */
@RunWith(AndroidJUnit4::class)
class ClientKeyPromptDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val graph get() = (context.applicationContext as Pock8sApplication).graph

    private val cluster = ClusterId("client-key-device-test")
    private val ref = VaultRef.forCluster(cluster, VaultRef.Purpose.CLIENT_CERTIFICATE)
    private val file = context.noBackupFilesDir.resolve("client-key-test/credentials.bin")
    private val softwareKeys = SoftwareKeyPolicy.allowWhenDebuggable(context)
    private val vaultKey = KeystoreWrappingKey(context, VAULT_ALIAS, userAuthentication = true, softwareKeys)
    private val authenticator = BiometricPromptAuthenticator(graph.foregroundActivities)
    private val vault = KeystoreCredentialVault(
        file = file,
        vaultKey = vaultKey,
        clientKeys = AndroidClientKeyStore(context, softwareKeys, authValidity = VALIDITY, vaultAlias = VAULT_ALIAS),
        authenticator = authenticator,
        unlockPrompt = AuthPrompt(TITLE),
        ioContext = Dispatchers.IO,
    )
    private val verifier =
        KeystoreReauthVerifier(vaultKey, authenticator, TimeSource.Monotonic, Dispatchers.IO, promptFor = { AuthPrompt(TITLE) })
    private var server: SSLServerSocket? = null

    @Before
    fun start() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        vaultKey.delete()
        file.delete()
    }

    @After
    fun cleanUp() {
        if (device.hasObject(By.text(TITLE))) device.pressBack()
        server?.close()
        runBlocking { withTimeout(TIMEOUT) { vault.delete(ref) } }
        vaultKey.delete()
        file.delete()
        device.pressHome()
    }

    @Test
    fun anExpiredKeyAsksForThePromptAndThePromptMakesItSignAgain() = runBlocking {
        openApp()
        val gateway = KubeGateway.create(
            GatewayPorts(
                vault,
                graph.identityRepository,
                graph.identityConsentStore,
                graph.clusterRepository,
                browser = { error("no login here") },
            ),
            clientKeys = { asked -> vault.clientIdentity(asked).map { ClientKeyManager(it.id, it.keyManager(), it::failure) } },
            channels = graph.kubeWriteChannels,
            masking = EditMasking(graph.maskFingerprints) { ByteArray(it) },
            reveals = graph.secretReveals,
        )
        try {
            assertEquals(Outcome.Success(Unit), prompted { vault.unlock() })
            val secret = VaultSecret.ClientCertificate(CERTIFICATE, SecretValue(KEY))
            assertEquals(Outcome.Success(Unit), vault.put(ref, secret))
            val config = Fixtures.cluster(
                id = cluster.value,
                endpoint = Fixtures.endpoint("https://127.0.0.1:${serve()}", TlsMode.InsecureSkipVerify(Clock.System.now())),
                auth = AuthRef.ClientCertificate(ref),
            )

            delay(VALIDITY + 3.seconds)
            assertEquals(KubeFailure.ClientKeyNeedsAuthentication, failureOf(gateway, config), "the key's time is over")

            assertIs<Outcome.Success<*>>(prompted { verifier.authenticate(ReauthPurpose.UseClientKey(cluster)) })
            assertEquals(null, vault.clientIdentity(ref).getOrNull()!!.failure(), "the prompt is the client key's too")
            assertEquals(null, failureOf(gateway, config), "a new session gets through")
        } finally {
            gateway.close()
        }
    }

    /** Asks the server one question in a session of its own; null when it was answered. */
    private suspend fun failureOf(gateway: KubeGateway, config: ClusterConfig): KubeFailure? {
        // The engines keep a connection for the next session: each question here is to shake hands anew.
        gateway.connectionPool.closeAll()
        val session = gateway.sessionFactory.create(config)
        return try {
            assertTrue(session.access.canI(null, AccessQuery("list", "", "nodes")))
            null
        } catch (e: KubeFailureException) {
            Log.i("pock8s-client-key-test", "the gateway says ${e.failure}")
            e.failure
        } finally {
            session.close()
        }
    }

    /** A server on the loopback interface that asks for a client certificate, takes any and allows whatever it is asked. */
    private fun serve(): Int {
        val anyone = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val tls = SSLContext.getInstance("TLS").apply { init(serverKeys(), arrayOf(anyone), null) }
        val listener = tls.serverSocketFactory.createServerSocket(0, 5, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        listener.needClientAuth = true
        server = listener
        thread(isDaemon = true) {
            while (!listener.isClosed) {
                val socket = try {
                    listener.accept() as SSLSocket
                } catch (_: java.io.IOException) {
                    break
                }
                // A handshake that fails is what the test is about.
                runCatching { socket.use(::answer) }
            }
        }
        return listener.localPort
    }

    private fun answer(socket: SSLSocket) {
        val input = socket.inputStream.bufferedReader(Charsets.ISO_8859_1)
        var length = 0
        while (true) {
            val line = input.readLine() ?: return
            if (line.isEmpty()) break
            if (line.startsWith("content-length:", ignoreCase = true)) length = line.substringAfter(':').trim().toInt()
        }
        repeat(length) { input.read() }
        val head = listOf(
            "HTTP/1.1 201 Created",
            "Content-Type: application/json",
            "Content-Length: ${ALLOWED.length}",
            "Connection: close",
        )
        socket.outputStream.apply {
            write((head.joinToString("\r\n") + "\r\n\r\n" + ALLOWED).encodeToByteArray())
            flush()
        }
    }

    /** The server's identity: the same throwaway key, read by the platform. */
    private fun serverKeys() = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).run {
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(CERTIFICATE.byteInputStream())
        val sec1 = Base64.decode(KEY.lines().filterNot { it.startsWith("-----") }.joinToString(""), Base64.DEFAULT)
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(PKCS8_P256 + sec1))
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setKeyEntry("server", key, CharArray(0), arrayOf(certificate))
        }
        init(store, CharArray(0))
        keyManagers
    }

    /** The app in front and unlocked, so that a prompt of this test has an activity to show itself on. */
    private suspend fun openApp() {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        if (graph.appLock.state.value != LockState.Unlocked) typePin(APP_TITLE)
        waitFor { graph.appLock.state.value == LockState.Unlocked && graph.foregroundActivities.current() != null }
    }

    private suspend fun <T> prompted(ask: suspend () -> T): T {
        waitFor { graph.foregroundActivities.current() != null }
        val answer = CoroutineScope(Dispatchers.Default).async { ask() }
        typePin(TITLE)
        return withTimeout(TIMEOUT) { answer.await() }
    }

    private fun typePin(title: String) {
        assertTrue(device.wait(Until.hasObject(By.text(title)), TIMEOUT), "the prompt \"$title\"")
        shell("input text $PIN")
        shell("input keyevent KEYCODE_ENTER")
    }

    private suspend fun waitFor(condition: () -> Boolean) = withTimeout(TIMEOUT) {
        while (!condition()) delay(100)
    }

    private fun shell(command: String): String {
        val descriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return FileInputStream(descriptor.fileDescriptor).use { it.readBytes().decodeToString() }.also { descriptor.close() }
    }

    private companion object {
        const val PIN = "1111"
        const val TITLE = "Client key test"
        const val APP_TITLE = "Unlock pock8s"
        const val VAULT_ALIAS = "pock8s.test.clientkey.vault"

        /** The first start of the app on a new emulator takes most of a minute. */
        const val TIMEOUT = 60_000L

        /** Long enough for a prompt and a handshake after it on a slow emulator. */
        val VALIDITY = 15.seconds
        const val ALLOWED =
            """{"apiVersion":"authorization.k8s.io/v1","kind":"SelfSubjectAccessReview","status":{"allowed":true}}"""

        /** What PKCS #8 puts before a SEC1 key of P-256 of 121 bytes. */
        val PKCS8_P256: ByteArray = "308193020100301306072a8648ce3d020106082a8648ce3d0301070479".hexToByteArray()

        /** The throwaway pair of data-vault's `TestPems`, made for tests only. */
        const val KEY = """
-----BEGIN EC PRIVATE KEY-----
MHcCAQEEILgHc99vh3kvdCMBuZ5g/q7fRD1mROyYpfSjkhBJG8aToAoGCCqGSM49
AwEHoUQDQgAEPOPfohyQfV/ev/epdIxdcB5+xgbdomcHMwg+ssTllMrMlyK4sI4A
+tKgPuVlx6/K9mgfQ0v7njes3Kalhu0Q/A==
-----END EC PRIVATE KEY-----
"""
        const val CERTIFICATE = """
-----BEGIN CERTIFICATE-----
MIIBWzCCAQKgAwIBAgIUYqBMBHkxUXOIb/3cbwuBmTF6bzEwCgYIKoZIzj0EAwIw
FDESMBAGA1UEAwwJazNzLWFkbWluMB4XDTI2MTIwNTEyNTkxN1oXDTM2MTIwMjEy
NTkxN1owFDESMBAGA1UEAwwJazNzLWFkbWluMFkwEwYHKoZIzj0CAQYIKoZIzj0D
AQcDQgAEPOPfohyQfV/ev/epdIxdcB5+xgbdomcHMwg+ssTllMrMlyK4sI4A+tKg
PuVlx6/K9mgfQ0v7njes3Kalhu0Q/KMyMDAwHQYDVR0OBBYEFI1w/TkAs1VmUcw8
6RmKivWNGsSXMA8GA1UdEwEB/wQFMAMBAf8wCgYIKoZIzj0EAwIDRwAwRAIgQePh
5pEP04KEI/nRq2onq5ivGCTjKDF8zFzWBIIskFMCIDW41SjDa6DuCj0giC0d49t5
4PYU8/JSRaGBadyqWwvM
-----END CERTIFICATE-----
"""
    }
}
