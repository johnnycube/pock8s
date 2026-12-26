package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.RawResponse
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.KubeTable
import io.github.johnnycube.kubekmp.core.TableColumn
import io.github.johnnycube.kubekmp.core.TableRow
import io.github.johnnycube.kubekmp.core.TableWatchEvent
import io.github.johnnycube.kubekmp.core.WatchEvent
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What stays in memory of a Secret that nobody revealed: no object reachable from the session (its informers, shared
 * flows and coroutines included), from the states it gave or from the documents it stored for the database holds the
 * value. Looked for by walking the objects, because a state's text would not show what an informer behind it keeps.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SecretMemoryTest {
    private val secrets = GroupVersionResource("", "v1", "secrets")
    private val inNamespace = NamespaceScope.Named("team-a")
    private val db = ObjectRef(GroupKind.SECRET, "team-a", "db")

    private class Documents : ApiDocumentCache {
        val stored = mutableListOf<ApiDocument>()

        override suspend fun get(cluster: ClusterId, path: String): ApiDocument? = null

        override suspend fun put(cluster: ClusterId, path: String, etag: String?, body: ByteArray) {
            stored += ApiDocument(etag, body)
        }
    }

    private class Rig(private val test: TestScope, watchable: Boolean = true) {
        val client = FakeKubeClient().apply {
            setRaw("/api", RawResponse(200, "application/json", core(watchable).encodeToByteArray()))
            setRaw("/apis", RawResponse(200, "application/json", GROUPS.encodeToByteArray()))
        }
        val documents = Documents()
        private val scope = CoroutineScope(test.backgroundScope.coroutineContext)
        val session = KubeClusterSession(
            ClusterId("lab"),
            ClientHolder { client },
            documents,
            TestTime(),
            AuthContext.None,
            scope,
            KubeWriteChannels.forTests(TestWriteAuthority().guard),
            masking = KubeFixtures.editMasking(),
        )

        init {
            open(session.discovery.catalog())
            assertTrue(documents.stored.isNotEmpty(), "discovery is stored, so the store is the one the session uses")
        }

        /** Every state [flow] gave, collected until the test ends, as a screen does. */
        fun <T> open(flow: Flow<T>): List<T> = mutableListOf<T>().also { states ->
            scope.launch { flow.collect { states += it } }
            test.runCurrent()
        }

        fun assertNoValue(vararg more: Any?) {
            test.runCurrent()
            assertNull(pathToValue(listOf(session, documents, more.toList())))
        }
    }

    /** The server's Table: metadata only, with the annotations in it. */
    private fun metadataRow(version: String = "7", name: String = "db") = TableRow(
        listOf(JsonPrimitive(name), JsonPrimitive("Opaque"), JsonPrimitive(1)),
        KubeObject(JsonObject(mapOf("metadata" to secret(name, version).raw.getValue("metadata")))),
    )

    private fun FakeKubeClient.serveTable(scope: NamespaceScope = inNamespace) = setTable(
        KubeResourcePort.collection(KubeFixtures.SECRETS, scope),
        KubeTable(COLUMNS, listOf(metadataRow()), resourceVersion = "10"),
    )

    @Test
    fun aListOfSecretsHoldsNoValueThroughListAndWatch() = runTest {
        val rig = Rig(this)
        rig.client.serveTable()
        val states = rig.open(rig.session.resources.watchTable(KubeFixtures.SECRETS, inNamespace, keep = setOf(ObjectPath.of("metadata"))))
        val row = assertIs<ListState.Ready>(states.last()).table.rows.single()
        assertEquals(db, row.ref)
        assertEquals("uid-db", row.uid)
        assertEquals("7", row.resourceVersion)
        assertEquals(mapOf("app" to "db"), row.labels)
        assertEquals("shop", row.owners.single().ref.name)
        assertNotNull(row.createdAt)
        rig.assertNoValue(states)

        val watch = rig.client.awaitTableWatch()
        watch.send(TableWatchEvent(COLUMNS, WatchEvent.Modified(metadataRow(version = "11"))))
        watch.send(TableWatchEvent(COLUMNS, WatchEvent.Added(metadataRow(version = "12", name = "tls"))))
        runCurrent()
        val changed = assertIs<ListState.Ready>(states.last()).table.rows
        assertEquals(listOf("db" to "11", "tls" to "12"), changed.map { it.ref.name to it.resourceVersion })
        rig.assertNoValue(states)

        watch.send(TableWatchEvent(COLUMNS, WatchEvent.Deleted(metadataRow(version = "13"))))
        runCurrent()
        assertEquals(listOf("tls"), assertIs<ListState.Ready>(states.last()).table.rows.map { it.ref.name })
        rig.assertNoValue(states)
    }

    /** A server that renders no Table answers with whole Secrets, in the list and in the watch. */
    @Test
    fun aPlainListOfWholeSecretsHoldsNoValue() = runTest {
        val rig = Rig(this)
        rig.client.put(secrets, secret())
        val states = rig.open(rig.session.resources.watchTable(KubeFixtures.SECRETS, inNamespace))
        assertEquals(db, assertIs<ListState.Ready>(states.last()).table.rows.single().ref)
        rig.client.awaitTableWatch().send(
            TableWatchEvent(KubeTable.SYNTHESIZED_COLUMNS, WatchEvent.Modified(KubeTable.synthesizeRow(secret(version = "11"))), false),
        )
        runCurrent()
        assertEquals("11", assertIs<ListState.Ready>(states.last()).table.rows.single().resourceVersion)
        rig.assertNoValue(states)
    }

    @Test
    fun aListThatIsPolledHoldsNoValue() = runTest {
        val rig = Rig(this, watchable = false)
        rig.client.serveTable()
        val type = KubeFixtures.SECRETS.copy(verbs = setOf("get", "list"))
        val states = rig.open(rig.session.resources.watchTable(type, inNamespace))
        assertNotNull(assertIs<ListState.Ready>(states.last()).refreshEvery)
        rig.assertNoValue(states)
    }

    /** The search reads the names of an open list and one page across all namespaces, whose metadata has the annotation. */
    @Test
    fun theSearchHoldsNoValue() = runTest {
        val rig = Rig(this)
        rig.client.serveTable(NamespaceScope.All)
        val states = rig.open(rig.session.resources.watchTable(KubeFixtures.SECRETS, NamespaceScope.All))
        val page = assertIs<Outcome.Success<*>>(rig.session.names.names(GroupKind.SECRET, null, 200)).value
        val cached = rig.session.names.cached(setOf(GroupKind.SECRET))
        assertEquals(listOf(db), cached)
        rig.assertNoValue(states, page, cached)
    }

    @Test
    fun aSecretsDetailHoldsKeysAndSizesButNoValue() = runTest {
        val rig = Rig(this)
        rig.client.put(secrets, secret())
        val states = rig.open(rig.session.resources.observe(db))
        val detail = assertIs<ObjectState.Ready>(states.last()).detail
        assertEquals(FieldNode.Masked(SecretMasking.sizeOf("data", VALUE)), detail.content.at("data", "password"))
        assertEquals(FieldNode.Masked(VALUE.length), detail.content.at("metadata", "annotations", "tool.example.com/note"))
        assertEquals(setOf(SecretMasking.LAST_APPLIED, "kapp.k14s.io/original", "tool.example.com/note"), detail.annotations.keys)
        rig.assertNoValue(states)

        val watch = rig.client.awaitWatch()
        watch.send(WatchEvent.Modified(secret(version = "11")))
        runCurrent()
        assertEquals("11", assertIs<ObjectState.Ready>(states.last()).detail.resourceVersion)
        rig.assertNoValue(states)

        watch.send(WatchEvent.Deleted(secret(version = "12")))
        runCurrent()
        assertEquals("11", assertIs<ObjectState.Deleted>(states.last()).lastKnown?.resourceVersion)
        rig.assertNoValue(states)
    }

    @Test
    fun aSecretsDetailThatIsPolledHoldsNoValue() = runTest {
        val rig = Rig(this, watchable = false)
        rig.client.put(secrets, secret())
        val states = rig.open(rig.session.resources.observe(db))
        assertEquals("7", assertIs<ObjectState.Ready>(states.last()).detail.resourceVersion)
        rig.assertNoValue(states)
    }

    /** The YAML view reads the whole Secret; once its masked text is there, nothing keeps what was read. */
    @Test
    fun theYamlViewLeavesNoValueBehind() = runTest {
        val rig = Rig(this)
        rig.client.put(secrets, secret())
        val yaml = assertIs<Outcome.Success<String>>(rig.session.resources.yaml(db, SecretMasking.policyFor(GroupKind.SECRET))).value
        assertTrue("password" in yaml, yaml)
        assertTrue("kapp.k14s.io/original" in yaml && "tool.example.com/note" in yaml, "the keys stay visible: $yaml")
        rig.assertNoValue(yaml)
    }

    /** The editor's text holds a token for each value; the values are read again when the edit is checked. */
    @Test
    fun anOpenedEditHoldsNoValue() = runTest {
        val rig = Rig(this)
        rig.client.put(secrets, secret())
        val base = assertIs<Outcome.Success<EditBase>>(rig.session.edits.open(db, TestWriteAuthority().edits)).value
        assertTrue("tool.example.com/note" in base.text, base.text)
        rig.assertNoValue(base)
    }

    /** The walk is not blind: a label is kept, for the row shows it, and is found through the session alone. */
    @Test
    fun theWalkFindsWhatAnInformerHolds() = runTest {
        val rig = Rig(this)
        rig.client.put(secrets, KubeObject(json("""{"metadata":{"name":"db","namespace":"team-a","labels":{"x":"$VALUE"}}}""")))
        rig.open(rig.session.resources.watchTable(KubeFixtures.SECRETS, inNamespace))
        assertNotNull(pathToValue(rig.session))
    }

    /** What a test holds itself is no finding, whatever the test is called: its frames are known by where they stand. */
    @Test
    fun noTestsOwnFrameCountsAsHeld() = runTest {
        val held = secret()
        val frame: suspend () -> KubeObject = { held }
        assertNull(pathToValue(frame))
        assertNotNull(pathToValue(listOf(frame, held)), "the same Secret outside a frame is found")
    }

    private companion object {
        const val VALUE = "Q0FOQVJZLXZhbHVlLW9mLWEtc2VjcmV0"
        const val APPLIED = """{\"data\":{\"password\":\"$VALUE\"}}"""
        const val KUBECTL = """"kubectl.kubernetes.io/last-applied-configuration":"$APPLIED""""

        /** kubectl's copy, kapp's, and an annotation of a tool nobody listed. */
        const val EVERY_TOOL = """$KUBECTL,"kapp.k14s.io/original":"$APPLIED","tool.example.com/note":"$VALUE""""
        val COLUMNS = listOf(
            TableColumn("Name", "string", "name"),
            TableColumn("Type", "string"),
            TableColumn("Data", "string"),
        )
        const val GROUPS = """{"kind":"APIGroupDiscoveryList","apiVersion":"apidiscovery.k8s.io/v2","items":[]}"""

        fun core(watchable: Boolean) =
            """{"kind":"APIGroupDiscoveryList","apiVersion":"apidiscovery.k8s.io/v2","items":[{"metadata":{},"versions":[
              {"version":"v1","resources":[{"resource":"secrets","responseKind":{"kind":"Secret"},"scope":"Namespaced",
              "singularResource":"secret","verbs":["get","list","update"${if (watchable) ",\"watch\"" else ""}]}]}]}]}"""

        fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

        /** A Secret with its value in every place one can be: its data, the copies tools keep, and a field set's value. */
        fun secret(name: String = "db", version: String = "7") = KubeObject(
            json(
                """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"$name","namespace":"team-a","uid":"uid-$name",
                  "resourceVersion":"$version","creationTimestamp":"2026-12-01T08:00:00Z","labels":{"app":"db"},
                  "ownerReferences":[{"apiVersion":"example.com/v1","kind":"Shop","name":"shop","uid":"uid-shop"}],
                  "annotations":{$EVERY_TOOL},
                  "managedFields":[{"manager":"kubectl","fieldsV1":{"f:metadata":{"f:finalizers":{"v:$VALUE":{}}}}}]},
                  "type":"Opaque","data":{"password":"$VALUE"},"stringData":{"token":"$VALUE"}}""",
            ),
        )

        /**
         * The way to an object that holds [VALUE] from [root], or null. Follows every field, element and map entry, but not
         * the fake server and this test's own frames, which hold the Secret on purpose, nor the inside of the JDK's classes.
         */
        fun pathToValue(root: Any): String? {
            val from = IdentityHashMap<Any, Pair<Any?, String>>()
            val next = ArrayDeque<Any>()
            fun visit(value: Any?, parent: Any?, step: String) {
                if (value == null || value in from || skipped(value.javaClass)) return
                from[value] = parent to step
                next += value
            }
            visit(root, null, "root")
            while (next.isNotEmpty()) {
                val at = next.removeFirst()
                if (holdsValue(at)) {
                    return generateSequence(at) { from[it]?.first }.toList().asReversed()
                        .joinToString(" > ") { "${from[it]?.second}: ${it.javaClass.name.substringAfterLast('.')}" }
                }
                when (at) {
                    is String, is ByteArray, is CharArray -> Unit
                    is Array<*> -> at.forEach { visit(it, at, "[]") }
                    is Map<*, *> -> at.entries.toList().forEach { (key, value) ->
                        visit(key, at, "key")
                        visit(value, at, "value")
                    }
                    is Collection<*> -> at.toList().forEach { visit(it, at, "[]") }
                    is AtomicReference<*> -> visit(at.get(), at, "get")
                    else -> fields(at).forEach { (name, value) -> visit(value, at, name) }
                }
            }
            return null
        }

        private fun holdsValue(value: Any): Boolean = when (value) {
            is String -> VALUE in value
            is ByteArray -> VALUE in value.decodeToString()
            is CharArray -> VALUE in value.concatToString()
            else -> false
        }

        /** The fake server, this test and the coroutines written in its methods; not those of [Rig], which are a screen's. */
        private fun skipped(type: Class<*>) = type.name.startsWith("io.github.johnnycube.kubekmp.testing.") ||
            generateSequence(type) { it.enclosingMethod?.declaringClass }.any { it == SecretMemoryTest::class.java }

        private fun fields(of: Any): List<Pair<String, Any?>> = generateSequence<Class<*>>(of.javaClass) { it.superclass }
            .takeWhile { !it.name.startsWith("java.") && !it.name.startsWith("jdk.") && !it.name.startsWith("sun.") }
            .flatMap { it.declaredFields.asSequence() }
            .filter { !it.type.isPrimitive && !Modifier.isStatic(it.modifiers) }
            .map { field ->
                field.isAccessible = true
                field.name to field.get(of)
            }.toList()
    }
}
