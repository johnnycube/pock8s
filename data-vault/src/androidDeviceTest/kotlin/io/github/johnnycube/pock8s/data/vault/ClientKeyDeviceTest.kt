package io.github.johnnycube.pock8s.data.vault

import android.content.Context
import android.security.keystore.KeyInfo
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyFactory
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Security review, Vault 5: client keys become non-exportable Keystore keys that need an unlocked, authenticated user. */
@RunWith(AndroidJUnit4::class)
class ClientKeyDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store = AndroidClientKeyStore(context, DeviceKeys.policy(context))
    private val aliases = listOf("pock8s.test.client.rsa", "pock8s.test.client.ec")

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
        val pairs = listOf(
            aliases[0] to (TestPems.RSA_PKCS1_KEY to TestPems.RSA_CERTIFICATE),
            aliases[1] to (TestPems.EC_SEC1_KEY to TestPems.EC_CERTIFICATE),
        )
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
}
