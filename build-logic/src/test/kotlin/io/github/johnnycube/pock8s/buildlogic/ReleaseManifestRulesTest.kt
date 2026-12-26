package io.github.johnnycube.pock8s.buildlogic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReleaseManifestRulesTest {
    private val launcher = "io.github.johnnycube.pock8s.app.MainActivity"

    private val hardened = """android:allowBackup="false" android:networkSecurityConfig="@xml/network_security_config""""

    private fun manifest(application: String, components: String) = unhardened("$hardened $application", components)

    private fun unhardened(application: String, components: String = "") = """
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
    fun `a debuggable or testOnly value that only a resource answers fails`() {
        val xml = manifest("""android:debuggable="@bool/debug" android:testOnly="@bool/test"""", "")
        assertEquals(listOf("The release manifest is debuggable.", "The release manifest is testOnly."), violations(xml))
    }

    @Test
    fun `an application open to backups, to cleartext or for tests only fails`() {
        val network = "The release manifest must set android:networkSecurityConfig=\"@xml/network_security_config\"."
        val backup = "The release manifest must set android:allowBackup=\"false\"."
        assertEquals(listOf(backup, network), violations(unhardened("")))
        assertEquals(
            listOf("The release manifest is testOnly.", backup, network, "The release manifest allows cleartext traffic."),
            violations(
                unhardened(
                    """android:testOnly="true" android:allowBackup="true" android:usesCleartextTraffic="true"
                    android:networkSecurityConfig="@xml/other"""",
                ),
            ),
        )
        val plain = """android:debuggable="false" android:testOnly="false" android:usesCleartextTraffic="false""""
        assertEquals(emptyList(), violations(manifest(plain, "")))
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

    /** The merged manifest keeps a library's `@bool/…` as it is, and what it is only the resources of a device say. */
    @Test
    fun `a component that does not plainly say it is not exported counts as exported`() {
        val xml = manifest(
            "",
            """
            <service android:name="com.example.ByResource" android:exported="@bool/exported" />
            <receiver android:name="com.example.Unsaid"><intent-filter><action android:name="x" /></intent-filter></receiver>
            <activity android:name="$launcher" android:exported="@bool/exported" />
            <service android:name="com.example.Quiet" />
            <service android:name="com.example.Closed" android:exported="false" />
            """,
        )
        assertEquals(
            listOf(
                "Exported activity $launcher must set android:taskAffinity=\"\".",
                "service com.example.ByResource is exported but not on the allow-list.",
                "receiver com.example.Unsaid is exported but not on the allow-list.",
            ),
            violations(xml),
        )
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

    private val permissions = """
        <uses-permission android:name="android.permission.INTERNET" />
        <uses-permission android:name="android.permission.CAMERA" />
        <permission android:name="io.github.johnnycube.pock8s.OWN" android:protectionLevel="signature" />
    """
    private val allowedPermissions = setOf(
        "uses-permission android.permission.INTERNET",
        "uses-permission android.permission.CAMERA",
        "permission io.github.johnnycube.pock8s.OWN protectionLevel=signature",
    )

    private fun permissionViolations(topLevel: String) = ReleaseManifestRules.permissionViolations(
        manifest("", "").replace("<application", "$topLevel<application"),
        allowedPermissions,
    )

    @Test
    fun `the permissions of the list pass`() {
        assertEquals(emptyList(), permissionViolations(permissions))
    }

    @Test
    fun `a permission that is not on the list fails and says where to record it`() {
        val found = permissionViolations("""$permissions<uses-permission android:name="android.permission.READ_CONTACTS" />""").single()
        assertTrue("\"uses-permission android.permission.READ_CONTACTS\"" in found, found)
        assertTrue("ReleasePermissions" in found && "docs/RELEASING.md, \"The permissions\"" in found, found)
    }

    @Test
    fun `a permission of the list that the manifest lacks fails`() {
        val found = permissionViolations(
            permissions.replace("""<uses-permission android:name="android.permission.CAMERA" />""", ""),
        ).single()
        assertTrue("\"uses-permission android.permission.CAMERA\" is on the allow-list but not in" in found, found)
    }

    @Test
    fun `the other ways to ask for something fail as well`() {
        val found = permissionViolations(
            """
            $permissions
            <uses-permission-sdk-23 android:name="android.permission.READ_CONTACTS" />
            <permission android:name="com.example.OWN" />
            <queries>
                <package android:name="com.example.other" />
                <provider android:authorities="com.example.files" />
                <intent><action android:name="android.intent.action.VIEW" /><data android:scheme="https" /></intent>
            </queries>
            """,
        )
        val expected = listOf(
            "permission com.example.OWN",
            "queries intent (action android.intent.action.VIEW) (data scheme=https)",
            "queries package com.example.other",
            "queries provider authorities=com.example.files",
            "uses-permission-sdk-23 android.permission.READ_CONTACTS",
        )
        assertEquals(expected, found.map { it.substringAfter('"').substringBefore('"') })
    }

    @Test
    fun `an entry with other attributes than listed fails on both sides`() {
        val found = permissionViolations(permissions.replace("signature", "normal"))
        assertEquals(2, found.size, found.toString())
        assertTrue("protectionLevel=normal" in found[0] && "protectionLevel=signature" in found[1], found.toString())
    }

    @Test
    fun `every permission of the release has a reason`() {
        assertEquals(emptySet(), ReleasePermissions.allowed.filterValues { it.isBlank() }.keys)
    }
}
