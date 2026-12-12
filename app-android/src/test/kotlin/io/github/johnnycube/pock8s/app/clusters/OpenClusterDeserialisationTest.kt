package io.github.johnnycube.pock8s.app.clusters

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Parcel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ObjectInputStream
import java.io.Serializable
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Counts its own deserialisation: any run of it is code of another app running in pock8s. */
class DeserialisationProbe : Serializable {
    private fun readObject(input: ObjectInputStream) {
        input.defaultReadObject()
        OpenClusterDeserialisationTest.built++
    }

    private companion object {
        const val serialVersionUID = 1L
    }
}

/**
 * S5 review L1, the reviewer's probe as a regression test: the entry reads another app's extras without building an
 * object of any class. On SDK 30 a bundle reads every value on the first access, so a Serializable under any key makes
 * the whole request unreadable, which is no request; from SDK 33 on only the key read is built, so one under another key
 * leaves the servers readable. The probe never runs on either.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, Build.VERSION_CODES.BAKLAVA], application = Application::class)
class OpenClusterDeserialisationTest {
    companion object {
        @JvmStatic
        var built = 0
    }

    /** The intent as it arrives from another app: its extras still a Parcel, with the app's loader as Android sets it. */
    private fun received(build: Intent.() -> Unit): Intent {
        val parcel = Parcel.obtain()
        try {
            Intent(OpenClusterActivity.ACTION_OPEN_CLUSTER).apply(build).writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            return Intent.CREATOR.createFromParcel(parcel).apply { setExtrasClassLoader(DeserialisationProbe::class.java.classLoader) }
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun `a serializable under the servers' key is not built`() {
        built = 0
        val intent = received { putExtra(OpenClusterActivity.EXTRA_SERVERS, DeserialisationProbe()) }
        assertEquals(emptyList(), OpenClusterIntents.servers(intent))
        assertEquals(0, built, "the probe's readObject ran")
    }

    @Test
    fun `a serializable under another key is not built`() {
        built = 0
        val intent = received {
            putExtra(OpenClusterActivity.EXTRA_SERVERS, arrayOf("https://k8s.example"))
            putExtra("other", DeserialisationProbe())
        }
        val expected = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) listOf("https://k8s.example") else emptyList()
        assertEquals(expected, OpenClusterIntents.servers(intent))
        assertEquals(0, built, "the probe's readObject ran")
    }

    @Test
    fun `a nested set holding a serializable is not built`() {
        built = 0
        var nested: Serializable = DeserialisationProbe()
        repeat(5) { nested = hashSetOf(nested) }
        val payload = nested
        val intent = received { putExtra(OpenClusterActivity.EXTRA_SERVERS, payload) }
        assertEquals(emptyList(), OpenClusterIntents.servers(intent))
        assertEquals(0, built)
    }

    @Test
    fun `the entry builds nothing of the intent either`() {
        built = 0
        val intent = received {
            putExtra(OpenClusterActivity.EXTRA_SERVERS, DeserialisationProbe())
            putExtra("other", DeserialisationProbe())
        }
        val component = ComponentName(RuntimeEnvironment.getApplication(), OpenClusterActivity::class.java)
        val activity = Robolectric.buildActivity(OpenClusterActivity::class.java, intent.setComponent(component)).create().get()
        assertTrue(activity.isFinishing)
        assertEquals(0, built, "nothing of the caller's intent was built, by the entry or by Android in it")
    }
}
