package io.github.johnnycube.pock8s.data.db

import io.github.johnnycube.pock8s.domain.model.ClusterSettings
import io.github.johnnycube.pock8s.domain.model.ConfirmationSetting
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** The settings document as text: defaults, what is kept, what is refused, and that one content has one text. */
class ClusterSettingsCodecTest {
    private val endpoint = PrometheusEndpoint("vm", "vmselect-main", "8481", "/select/0/prometheus")

    private fun read(text: String) = ClusterSettingsCodec.read(assertNotNull(ClusterSettingsCodec.parse(text), text)).prometheus

    /** [text] after [change], as the store writes it. */
    private fun changed(text: String, change: (PrometheusSetting) -> PrometheusSetting): String =
        rewritten(text) { it.copy(prometheus = change(it.prometheus)) }

    private fun answered(text: String, answer: HoldAnswer): String =
        rewritten(text) { it.copy(confirmation = ConfirmationSetting(answer)) }

    private fun rewritten(text: String, change: (ClusterSettings) -> ClusterSettings): String {
        val root = assertNotNull(ClusterSettingsCodec.parse(text), text)
        val before = ClusterSettingsCodec.read(root)
        return ClusterSettingsCodec.encode(ClusterSettingsCodec.merge(root, before, change(before)))
    }

    private fun hold(text: String) =
        ClusterSettingsCodec.read(assertNotNull(ClusterSettingsCodec.parse(text), text)).confirmation.hold

    @Test
    fun `what is missing is the default`() {
        for (text in listOf("{}", """{"version":1}""", """{"metrics":{}}""", """{"later":{"mode":"off"},"version":2}""")) {
            assertEquals(PrometheusSetting(), read(text), text)
        }
    }

    @Test
    fun `every field is written in its word and read back`() {
        val full = PrometheusSetting(PrometheusMode.CUSTOM, endpoint, PrometheusWarning.NOT_ALLOWED)
        val text = changed("{}") { full }
        assertEquals(
            """{"metrics":{"dismissedWarning":"notAllowed","endpoint":{"namespace":"vm","pathPrefix":"/select/0/prometheus",""" +
                """"port":"8481","service":"vmselect-main"},"mode":"custom"},"version":1}""",
            text,
        )
        assertEquals(full, read(text))
        val words = mapOf(PrometheusMode.AUTOMATIC to "automatic", PrometheusMode.CUSTOM to "custom", PrometheusMode.OFF to "off")
        for ((mode, word) in words) assertEquals(mode, read("""{"metrics":{"mode":"$word"}}""").mode)
        val warnings = mapOf(
            "notInstalled" to PrometheusWarning.NOT_INSTALLED,
            "notAllowed" to PrometheusWarning.NOT_ALLOWED,
            "several" to PrometheusWarning.SEVERAL,
            "noAnswer" to PrometheusWarning.NO_ANSWER,
        )
        assertEquals(PrometheusWarning.entries.toSet(), warnings.values.toSet())
        for ((word, warning) in warnings) assertEquals(warning, read("""{"metrics":{"dismissedWarning":"$word"}}""").dismissed)
        assertEquals("8481", read("""{"metrics":{"endpoint":{"namespace":"a","service":"b","port":8481}}}""").endpoint?.port)
    }

    @Test
    fun `only what the user changed is written`() {
        val putAway = """{"metrics":{"dismissedWarning":"several"},"version":1}"""
        assertEquals(putAway, changed("{}") { it.copy(dismissed = PrometheusWarning.SEVERAL) })
        assertEquals("""{"metrics":{},"version":1}""", changed(putAway) { it.copy(dismissed = null) })
        // Turning it off and on again was a choice: it stays Automatic also when the default changes one day.
        val off = """{"metrics":{"mode":"off"},"version":1}"""
        assertEquals("""{"metrics":{"mode":"automatic"},"version":1}""", changed(off) { it.copy(mode = PrometheusMode.AUTOMATIC) })
        val root = assertNotNull(ClusterSettingsCodec.parse("""{"b":1,"a":2}"""))
        assertSame(root, ClusterSettingsCodec.merge(root, ClusterSettings(), ClusterSettings()))
    }

    /** An older app opens what a newer one wrote: a higher version, a section and fields it does not know. */
    @Test
    fun `an older app changes its field and leaves every other byte`() {
        val newer = """{"alerts":{"levels":[3,1.50,null,true],"text":"a\"b\u0001"},"metrics":{"colour":"petrol",""" +
            """"endpoint":{"namespace":"vm","port":"8481","service":"vmselect-main","tls":{"skip":false}},"mode":"custom"},"version":3}"""
        assertEquals(newer, ClusterSettingsCodec.encode(assertNotNull(ClusterSettingsCodec.parse(newer))))
        assertEquals(newer.replace("\"custom\"", "\"off\""), changed(newer) { it.copy(mode = PrometheusMode.OFF) })
    }

    @Test
    fun `another endpoint replaces the old one whole and the same one keeps what stands beside its names`() {
        val stored = """{"metrics":{"endpoint":{"namespace":"vm","port":"8481","service":"vmselect-main","tls":true},""" +
            """"mode":"custom"},"version":1}"""
        val same = PrometheusEndpoint("vm", "vmselect-main", "8481")
        assertEquals(stored.replace("custom", "off"), changed(stored) { it.copy(mode = PrometheusMode.OFF, endpoint = same) })
        assertEquals(
            """{"metrics":{"endpoint":{"namespace":"vm","port":"8482","service":"vmselect-main"},"mode":"custom"},"version":1}""",
            changed(stored) { it.copy(endpoint = same.copy(port = "8482")) },
        )
    }

    /** It may have been a newer app's Off: what is there and not understood never turns the charts on. */
    @Test
    fun `a mode that is not understood sends nothing and stays until the user chooses`() {
        for (value in listOf("\"quiet\"", "\"OFF\"", "\"Off\"", "false", "0", "null", "[]", "{}")) {
            val text = """{"metrics":{"mode":$value},"version":1}"""
            assertEquals(PrometheusMode.UNREADABLE, read(text).mode, text)
            val dismissed = changed(text) { it.copy(dismissed = PrometheusWarning.SEVERAL) }
            assertEquals("""{"metrics":{"dismissedWarning":"several","mode":$value},"version":1}""", dismissed)
        }
        for (section in listOf("null", "[]", "\"off\"")) assertEquals(PrometheusMode.UNREADABLE, read("""{"metrics":$section}""").mode)
        val replaced = changed("""{"metrics":[],"version":1}""") { it.copy(mode = PrometheusMode.OFF) }
        assertEquals("""{"metrics":{"mode":"off"},"version":1}""", replaced)
    }

    /** A newer app's cause belongs to the choice it was put away for, so it goes with that choice like one known here. */
    @Test
    fun `another mode or endpoint takes a warning put away along also when its word is not known`() {
        for (word in listOf("\"noAnswer\"", "\"tooSlow\"", "7", "null")) {
            val stored = """{"metrics":{"dismissedWarning":$word,"later":1,"mode":"automatic"},"version":1}"""
            val off = changed(stored) { it.copy(mode = PrometheusMode.OFF, dismissed = null) }
            assertEquals("""{"metrics":{"later":1,"mode":"off"},"version":1}""", off)
            val entered = changed(stored) { it.copy(endpoint = endpoint, dismissed = null) }
            assertEquals(false, "dismissedWarning" in entered, entered)
            assertEquals(stored, changed(stored) { it }, "no change, nothing removed")
        }
    }

    @Test
    fun `the hold answer is written in its word and read back`() {
        val typed = """{"confirmation":{"hold":"type"},"version":1}"""
        assertEquals(typed, answered("{}", HoldAnswer.TYPE))
        assertEquals(HoldAnswer.TYPE, hold(typed))
        // Going back was a choice too: it stays Hold also when the default changes one day.
        val held = """{"confirmation":{"hold":"hold"},"version":1}"""
        assertEquals(held, answered(typed, HoldAnswer.HOLD))
        assertEquals(HoldAnswer.HOLD, hold(held))
    }

    @Test
    fun `a missing section or member is hold`() {
        for (text in listOf(
            "{}",
            """{"version":1}""",
            """{"confirmation":{}}""",
            """{"confirmation":{"later":1}}""",
            """{"hold":"type"}""",
        )) {
            assertEquals(HoldAnswer.HOLD, hold(text), text)
        }
    }

    /** It may have been a newer app's stricter way to confirm: what is there and not understood asks for the text. */
    @Test
    fun `a word that is not understood asks for the text and stays until the user chooses`() {
        for (value in listOf("\"both\"", "\"HOLD\"", "\"Type\"", "false", "0", "null", "[]", "{}")) {
            val text = """{"confirmation":{"hold":$value,"later":[1.50]},"version":1}"""
            assertEquals(HoldAnswer.UNREADABLE, hold(text), text)
            val charts = """{"confirmation":{"hold":$value,"later":[1.50]},"metrics":{"mode":"off"},"version":1}"""
            assertEquals(charts, changed(text) { it.copy(mode = PrometheusMode.OFF) })
            assertEquals("""{"confirmation":{"hold":"hold","later":[1.50]},"version":1}""", answered(text, HoldAnswer.HOLD))
        }
        for (section in listOf("null", "[]", "\"hold\"")) {
            assertEquals(HoldAnswer.UNREADABLE, hold("""{"confirmation":$section}"""), section)
            val chosen = answered("""{"confirmation":$section,"version":1}""", HoldAnswer.TYPE)
            assertEquals("""{"confirmation":{"hold":"type"},"version":1}""", chosen)
        }
    }

    @Test
    fun `a broken metrics section leaves the confirmation as it is and the reverse`() {
        val metrics = """{"confirmation":{"hold":"type"},"metrics":[],"version":1}"""
        assertEquals(HoldAnswer.TYPE, hold(metrics))
        assertEquals(PrometheusMode.UNREADABLE, read(metrics).mode)
        assertEquals("""{"confirmation":{"hold":"hold"},"metrics":[],"version":1}""", answered(metrics, HoldAnswer.HOLD))
        val confirmation = """{"confirmation":7,"metrics":{"mode":"off"},"version":1}"""
        assertEquals(PrometheusMode.OFF, read(confirmation).mode)
        assertEquals(
            """{"confirmation":7,"metrics":{"mode":"automatic"},"version":1}""",
            changed(confirmation) { it.copy(mode = PrometheusMode.AUTOMATIC) },
        )
    }

    @Test
    fun `an endpoint that is none is never read`() {
        val wrong = listOf(
            """{"namespace":"a/b","service":"p","port":"web"}""",
            """{"namespace":"a","service":"p"}""",
            """{"namespace":"a","service":"p","port":0}""",
            """{"namespace":"a","service":"p","port":null}""",
            """{"namespace":"a","service":"p","port":true}""",
            """{"namespace":"a","service":"p","port":1e3}""",
            """{"namespace":"a","service":"p","port":-90}""",
            """{"namespace":"a","service":"p","port":90.0}""",
            """{"namespace":"a","service":"p","port":"web","pathPrefix":"/.."}""",
            """{"namespace":"a","service":"p","port":"web","pathPrefix":7}""",
            "\"https://prometheus.example\"",
        )
        for (value in wrong) assertNull(read("""{"metrics":{"mode":"custom","endpoint":$value}}""").endpoint, value)
        assertNull(read("""{"metrics":{"dismissedWarning":"everything"}}""").dismissed)
    }

    @Test
    fun `a damaged document is refused`() {
        val damaged = listOf(
            "", "{", "[]", "null", "\"off\"", """{"version":0}""", """{"version":-1}""", """{"version":"1"}""", """{"version":1.5}""",
            """{"version":null}""", "{} {}",
        )
        for (text in damaged) assertNull(ClusterSettingsCodec.parse(text), text)
    }

    @Test
    fun `depth and size are measured before the parser reads`() {
        val deep = 100_000
        assertNull(ClusterSettingsCodec.parse("""{"a":""" + "[".repeat(deep) + "]".repeat(deep) + "}"))
        assertNull(ClusterSettingsCodec.parse("""{"a":""" + "[".repeat(16) + "]".repeat(16) + "}"))
        assertNotNull(ClusterSettingsCodec.parse("""{"a":""" + "[".repeat(15) + "]".repeat(15) + "}"))
        assertNull(ClusterSettingsCodec.parse("""{"a":[""" + "1,".repeat(5_000) + "1]}"))
        assertNull(ClusterSettingsCodec.parse("""{"a":"${"x".repeat(ClusterSettingsCodec.MAX_CHARS)}"}"""))
    }
}
