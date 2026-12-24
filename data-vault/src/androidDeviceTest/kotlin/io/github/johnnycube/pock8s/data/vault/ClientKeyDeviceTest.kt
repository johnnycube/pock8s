package io.github.johnnycube.pock8s.data.vault

import android.content.Context
import android.os.Build
import android.security.keystore.KeyInfo
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509KeyManager
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Security review, Vault 5: client keys become non-exportable Keystore keys that need an unlocked, authenticated user. */
@RunWith(AndroidJUnit4::class)
class ClientKeyDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store = AndroidClientKeyStore(context, DeviceKeys.policy(context))
    private val aliases = listOf("pock8s.test.client.rsa", "pock8s.test.client.ec")

    private val pairs = listOf(
        aliases[0] to (TestPems.RSA_PKCS1_KEY to TestPems.RSA_CERTIFICATE),
        aliases[1] to (TestPems.EC_SEC1_KEY to TestPems.EC_CERTIFICATE),
    )

    @Before
    fun start() {
        DeviceLock.ensureUnlocked()
    }

    @After
    fun cleanUp() {
        aliases.forEach(store::delete)
    }

    @Test
    fun rsaAndEcKeysAreImportedNonExportableAndAuthenticationBound() {
        pairs.forEach { (alias, pem) ->
            val chain = PemKeys.certificates(pem.second)
            store.import(alias, PemKeys.privateKey(pem.first), chain)
            val key = assertNotNull(store.privateKey(alias))
            assertNull(key.encoded, "the key must not be exportable")
            val level = assertNotNull(KeystoreWrappingKey.levelOf(key))
            Log.i("pock8s-vault-test", "client ${key.algorithm} key security level: $level")
            val info = KeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java)
            DeviceKeys.assertMatchesHardware(level, info)
            assertTrue(info.isUserAuthenticationRequired)
            assertEquals(AndroidClientKeyStore.AUTH_VALIDITY.inWholeSeconds.toInt(), info.userAuthenticationValidityDurationSeconds)

            val manager = KeystoreKeyManager(alias, chain, store)
            assertEquals(alias, manager.chooseClientAlias(arrayOf(key.algorithm), null, null))
            assertContentEquals(chain.toTypedArray(), manager.getCertificateChain(alias))
            assertEquals(key, manager.getPrivateKey(alias))
        }
        store.delete(aliases[0])
        assertNull(store.privateKey(aliases[0]))
    }

    private fun shortLived(alias: String, key: String, certificate: String): AndroidClientKeyStore {
        val short = AndroidClientKeyStore(context, DeviceKeys.policy(context), authValidity = 1.seconds)
        short.import(alias, PemKeys.privateKey(key), PemKeys.certificates(certificate))
        Thread.sleep(2_500)
        return short
    }

    /**
     * The end of the 15 minutes, with a key of one second. Only the answer after it is asserted; `ClientKeyPromptDeviceTest` of
     * app-android passes the prompt and asks again.
     */
    @Test
    fun aKeyWhoseAuthenticationRanOutSaysSo() {
        for ((alias, pem) in pairs) {
            val short = shortLived(alias, pem.first, pem.second)
            assertEquals(ClientKeyState.NEEDS_AUTHENTICATION, short.state(alias), alias)
            short.delete(alias)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) assertEquals(ClientKeyState.GONE, short.state(alias), alias)
        }
    }

    /**
     * What the platform's TLS makes of a key the Keystore refuses: an `SSLException`, by which kube-kmp knows a failed
     * handshake (`TransportFailure.Tls`), and only then is the key asked.
     */
    @Test
    fun aHandshakeWithARefusedKeyFailsAsTls() {
        for ((alias, pem) in pairs) {
            val chain = PemKeys.certificates(pem.second)
            val manager = KeystoreKeyManager(alias, chain, shortLived(alias, pem.first, pem.second))
            for (protocol in listOf("TLSv1.2", "TLSv1.3")) {
                val error = assertFailsWith<SSLException>("$alias $protocol") { handshake(manager, protocol) }
                Log.i("pock8s-vault-test", "$alias $protocol: ${generateSequence<Throwable>(error) { it.cause }.joinToString(" <- ")}")
            }
        }
    }

    /** Shakes hands with a server on the loopback interface that asks for a client certificate and takes any. */
    private fun handshake(client: X509KeyManager, protocol: String) {
        val anyone = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        fun context(keys: Array<KeyManager>) = SSLContext.getInstance("TLS").apply { init(keys, arrayOf(anyone), null) }
        val chain = PemKeys.certificates(TestPems.EC_CERTIFICATE).toTypedArray()
        val software = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setKeyEntry("server", PemKeys.privateKey(TestPems.EC_SEC1_KEY), CharArray(0), chain)
        }
        val server = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(software, CharArray(0)) }
        val listener = context(server.keyManagers).serverSocketFactory
            .createServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        listener.use {
            listener.needClientAuth = true
            val serving = thread {
                // The server's side of a handshake that fails: how it ends is the client's to say.
                runCatching { listener.accept().use { it.getInputStream().read() } }
            }
            try {
                context(arrayOf(client)).socketFactory.createSocket("127.0.0.1", listener.localPort).use { socket ->
                    (socket as SSLSocket).enabledProtocols = arrayOf(protocol)
                    socket.soTimeout = 10_000
                    socket.startHandshake()
                }
            } finally {
                listener.close()
                serving.join(10_000)
            }
        }
    }
}
