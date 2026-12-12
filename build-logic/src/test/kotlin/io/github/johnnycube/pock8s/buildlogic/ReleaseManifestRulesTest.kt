package io.github.johnnycube.pock8s.buildlogic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReleaseManifestRulesTest {
    private val launcher = "io.github.johnnycube.pock8s.app.MainActivity"

    private fun manifest(application: String, components: String) = """
        <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="io.github.johnnycube.pock8s">
            <application $application>
                $components
            </application>
        </manifest>
    """.trimIndent()

    private fun violations(xml: String) = ReleaseManifestRules.violations(xml, setOf(launcher), setOf("android.permission.DUMP"))

    @Test
    fun `the hardened launcher passes`() {
        val xml = manifest(
            "",
            """
            <activity android:name=".app.MainActivity" android:exported="true" android:taskAffinity="" />
            <activity android:name="androidx.SomeInternalActivity" android:exported="false" />
            <receiver android:name="androidx.profileinstaller.ProfileInstallReceiver" android:exported="true"
                android:permission="android.permission.DUMP" />
            """,
        )
        assertEquals(emptyList(), violations(xml))
    }

    @Test
    fun `a debuggable release fails`() {
        val xml = manifest("""android:debuggable="true"""", "")
        assertEquals(listOf("The release manifest is debuggable."), violations(xml))
    }

    @Test
    fun `an exported activity without an empty task affinity fails`() {
        val xml = manifest("", """<activity android:name="$launcher" android:exported="true" />""")
        assertEquals(1, violations(xml).size)
        assertTrue(violations(xml).single().contains("taskAffinity"))
    }

    @Test
    fun `an exported component that is not on the allow-list fails`() {
        val xml = manifest(
            "",
            """
            <service android:name="com.example.Leaky" android:exported="true" />
            <provider android:name="com.example.Guarded" android:exported="true" android:permission="com.example.NORMAL" />
            """,
        )
        assertEquals(2, violations(xml).size)
    }

    @Test
    fun `the open-cluster entry as shipped passes`() {
        val xml = manifest(
            "",
            """
            <activity android:name=".app.MainActivity" android:exported="true" android:taskAffinity="" />
            <activity android:name=".app.clusters.OpenClusterActivity" android:exported="true" android:taskAffinity=""
                android:noHistory="true" android:excludeFromRecents="true">
                <intent-filter>
                    <action android:name="io.github.johnnycube.pock8s.action.OPEN_CLUSTER" />
                    <category android:name="android.intent.category.DEFAULT" />
                </intent-filter>
            </activity>
            """,
        )
        val allowed = setOf(launcher, "io.github.johnnycube.pock8s.app.clusters.OpenClusterActivity")
        assertEquals(emptyList(), ReleaseManifestRules.violations(xml, allowed, emptySet(), allowedBrowsable = setOf("x.LoginLink")))
    }

    @Test
    fun `a browsable filter off its allow-list fails, exported or not`() {
        val xml = manifest(
            "",
            """
            <activity android:name=".app.clusters.OpenClusterActivity" android:exported="true" android:taskAffinity="">
                <intent-filter>
                    <action android:name="io.github.johnnycube.pock8s.action.OPEN_CLUSTER" />
                    <category android:name="android.intent.category.DEFAULT" />
                    <category android:name="android.intent.category.BROWSABLE" />
                </intent-filter>
            </activity>
            <activity android:name="com.example.Hidden" android:exported="false">
                <intent-filter><category android:name="android.intent.category.BROWSABLE" /></intent-filter>
            </activity>
            <activity android:name=".app.clusters.LoginLinkActivity" android:exported="true" android:taskAffinity="">
                <intent-filter><category android:name="android.intent.category.BROWSABLE" /></intent-filter>
            </activity>
            """,
        )
        val allowed = setOf(
            "io.github.johnnycube.pock8s.app.clusters.OpenClusterActivity",
            "io.github.johnnycube.pock8s.app.clusters.LoginLinkActivity",
        )
        val found = ReleaseManifestRules.violations(
            xml,
            allowed,
            emptySet(),
            allowedBrowsable = setOf("io.github.johnnycube.pock8s.app.clusters.LoginLinkActivity"),
        )
        assertEquals(2, found.size, found.toString())
        assertTrue(found.all { "BROWSABLE" in it })
        assertTrue(found.any { "OpenClusterActivity" in it } && found.any { "com.example.Hidden" in it })
    }

    @Test
    fun `an entry dropped from the allow-list fails`() {
        val xml = manifest(
            "",
            """<activity android:name=".app.clusters.OpenClusterActivity" android:exported="true" android:taskAffinity="" />""",
        )
        assertEquals(1, violations(xml).size)
    }
}
