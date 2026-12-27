package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BrowseModelTest {
    private val a = ClusterId("a")
    private val b = ClusterId("b")

    @Test
    fun selectionRemembersThePreviousCluster() {
        val selection = ClusterSelection().select(a).select(b)
        assertEquals(ClusterSelection(b, a), selection)
        assertEquals(selection, selection.select(b))
        assertEquals(ClusterSelection(a, null), selection.forget(b))
        assertEquals(ClusterSelection(b, null), selection.forget(a))
    }

    @Test
    fun myAccessOfAllNamespacesFallsBackLikeKubectlWithoutANamespace() {
        // A rules review describes one namespace; `kubectl auth can-i --list` without `-n` uses the context's.
        val lab = Fixtures.cluster(defaultNamespace = "team-a")
        assertEquals("shop", BrowseContext(lab, NamespaceScope.Named("shop"), GroupKind.POD).accessNamespace)
        assertEquals("team-a", BrowseContext(lab, NamespaceScope.All, GroupKind.POD).accessNamespace)
        assertEquals("default", BrowseContext(Fixtures.cluster(), NamespaceScope.All, GroupKind.POD).accessNamespace)
    }

    @Test
    fun navStateShiftsPreviousValues() {
        val state = ClusterNavState()
            .withNamespace(NamespaceScope.Named("shop"))
            .withNamespace(NamespaceScope.All)
            .withKind(GroupKind.POD)
            .withKind(GroupKind.DEPLOYMENT)
        assertEquals(NamespaceScope.All, state.namespace)
        assertEquals(NamespaceScope.Named("shop"), state.previousNamespace)
        assertEquals(GroupKind.POD, state.previousKind)
        assertEquals(state, state.withKind(GroupKind.DEPLOYMENT))
    }

    @Test
    fun namespaceNamesAreValidatedWhereUsersTypeThem() {
        assertEquals(NamespaceScope.Named("payments"), NamespaceScope.named(" payments "))
        assertNull(NamespaceScope.named("Payments"))
        assertNull(NamespaceScope.named("-x"))
        assertNull(NamespaceScope.named("a".repeat(64)))
    }

    @Test
    fun rowViewFiltersByTextAndQuickFilters() {
        val table = Fixtures.podTable(
            Fixtures.podRow("api-1"),
            Fixtures.podRow("api-2", state = HealthState.FAILED, reason = "CrashLoopBackOff"),
            Fixtures.podRow("web-1", state = HealthState.WARNING, reason = "NotReady"),
        )
        fun names(prefs: ListPrefs) = RowView.apply(table, prefs).map { it.ref.name }
        assertEquals(listOf("api-1", "api-2"), names(ListPrefs(text = ListFilter.Text("api"))))
        assertEquals(listOf("web-1"), names(ListPrefs(text = ListFilter.Text("api", inverse = true))))
        assertEquals(listOf("api-2"), names(ListPrefs(text = ListFilter.Text("crash"))))
        assertEquals(listOf("api-2"), names(ListPrefs(quickFilters = setOf(QuickFilter.FAILING))))
        assertEquals(listOf("api-2", "web-1"), names(ListPrefs(quickFilters = setOf(QuickFilter.WARNINGS))))
        // An invalid regex is matched literally instead of emptying the list.
        assertEquals(emptyList(), names(ListPrefs(text = ListFilter.Text("["))))
    }

    /** An event has no health: Warnings is about its Type, and Failing could only say 0. */
    @Test
    fun theWarningsOfAListOfEventsAreThoseOfTypeWarning() {
        val newer = Fixtures.events.copy(gvk = GroupVersionKind(GroupKind("events.k8s.io", "Event"), "v1"))
        for (type in listOf(Fixtures.events, newer)) {
            val table = Fixtures.eventTable("pulled" to "Normal", "backoff" to "Warning", type = type)
            val filters = QuickFilters(type.groupKind, table)
            assertEquals(setOf(QuickFilter.WARNINGS), filters.offered)
            assertEquals(1, filters.count(QuickFilter.WARNINGS))
            assertEquals(0, filters.count(QuickFilter.FAILING))
            fun names(vararg quick: QuickFilter) = RowView.apply(table, ListPrefs(quickFilters = quick.toSet())).map { it.ref.name }
            assertEquals(listOf("backoff"), names(QuickFilter.WARNINGS))
            assertEquals(listOf("backoff", "pulled"), names(QuickFilter.FAILING), "saved by an older version, with no chip to turn it off")
            val without = table.copy(columns = table.columns.map { if (it.name == "Type") it.copy(name = "Kind") else it })
            assertEquals(emptySet(), QuickFilters(type.groupKind, without).offered, "a server that does not say the type")
        }
        assertEquals(QuickFilter.entries.toSet(), QuickFilters(GroupKind.POD, Fixtures.podTable()).offered)
    }

    @Test
    fun rowViewSortsNumbersAsNumbersAndHealthByAttention() {
        val table = Fixtures.podTable(
            Fixtures.podRow("a", restarts = 10),
            Fixtures.podRow("b", restarts = 9, state = HealthState.FAILED),
            Fixtures.podRow("c", restarts = 100, state = HealthState.WARNING),
        )
        assertEquals(listOf("b", "a", "c"), RowView.sort(table, table.rows, SortOrder(SortKey.Column("Restarts"))).map { it.ref.name })
        assertEquals(listOf("b", "c", "a"), RowView.sort(table, table.rows, SortOrder(SortKey.Health)).map { it.ref.name })
        assertEquals(listOf("c", "b", "a"), RowView.sort(table, table.rows, SortOrder(SortKey.Name, descending = true)).map { it.ref.name })
    }

    @Test
    fun aSortByUsageKeepsPodsWithoutAValueLastAndEqualOnesByName() {
        val table = Fixtures.podTable(
            Fixtures.podRow("none-2"),
            Fixtures.podRow("same-b"),
            Fixtures.podRow("big"),
            Fixtures.podRow("same-a"),
            Fixtures.podRow("none-1"),
        )
        fun key(name: String) = UsageKey(GroupKind.POD, table.rows.first { it.ref.name == name }.ref.namespace, name)
        val usage = mapOf(key("big") to Usage(900, 1), key("same-a") to Usage(5, 70), key("same-b") to Usage(5, 70))
        fun names(key: SortKey, descending: Boolean, values: Map<UsageKey, Usage>? = usage) =
            RowView.sort(table, table.rows, SortOrder(key, descending), values).map { it.ref.name }

        assertEquals(listOf("big", "same-a", "same-b", "none-1", "none-2"), names(SortKey.Cpu, descending = true))
        assertEquals(listOf("same-a", "same-b", "big", "none-1", "none-2"), names(SortKey.Cpu, descending = false))
        assertEquals(listOf("same-a", "same-b", "big", "none-1", "none-2"), names(SortKey.Memory, descending = true))
        assertEquals(listOf("big", "none-1", "none-2", "same-a", "same-b"), names(SortKey.Memory, descending = true, values = null))
    }

    @Test
    fun labelSelectorsFromWorkloadsAndServices() {
        assertEquals("app=api,tier in (web)", LabelSelectors.fromLabelSelector(Fixtures.deploymentDetail().content.at("spec", "selector")))
        assertEquals("app=api", LabelSelectors.fromMap(Fixtures.serviceDetail().content.at("spec", "selector")))
        val exists = Fixtures.fields(
            "matchExpressions" to FieldNode.Items(
                listOf(
                    Fixtures.fields("key" to Fixtures.text("a"), "operator" to Fixtures.text("Exists")),
                    Fixtures.fields("key" to Fixtures.text("b"), "operator" to Fixtures.text("DoesNotExist")),
                    Fixtures.fields(
                        "key" to Fixtures.text("c"),
                        "operator" to Fixtures.text("NotIn"),
                        "values" to FieldNode.Items(listOf(Fixtures.text("x"), Fixtures.text("y"))),
                    ),
                ),
            ),
        )
        assertEquals("a,!b,c notin (x,y)", LabelSelectors.fromLabelSelector(exists))
        // An empty selector selects everything, so it is no selector for a drill.
        assertNull(LabelSelectors.fromLabelSelector(Fixtures.fields()))
        assertNull(LabelSelectors.fromMap(null))
    }

    @Test
    fun eventsGroupByObjectReasonAndType() {
        val older = Fixtures.Now - kotlin.time.Duration.parse("10m")
        val events = listOf(
            Fixtures.event("BackOff", type = EventType.WARNING, count = 3, lastSeen = older, message = "old"),
            Fixtures.event("BackOff", type = EventType.WARNING, count = 2, lastSeen = Fixtures.Now, message = "new"),
            Fixtures.event("Pulled", lastSeen = older),
        )
        val groups = EventGrouping.group(events)
        assertEquals(2, groups.size)
        assertEquals(EventGroup(events[0].involved, "BackOff", EventType.WARNING, 5, Fixtures.Now, "new"), groups[0])
        assertEquals("Pulled", groups[1].reason)
    }

    @Test
    fun secretsAreMaskedButTheirKeysStayVisible() {
        val masked = SecretMasking.mask(Fixtures.secretDetail())
        val data = masked.content["data"] as FieldNode.Fields
        assertEquals(listOf("password"), data.entries.map { it.name })
        // The size of the value, not the length of its base64 text.
        assertEquals(FieldNode.Masked("hunter2".length), data["password"])
        assertEquals(FieldNode.Fields(listOf(Field("user", FieldNode.Masked(5)))), masked.content["stringData"])
        assertEquals(SecretMasking.MASK, masked.annotations[SecretMasking.LAST_APPLIED])
        val metadata = masked.content["metadata"] as FieldNode.Fields
        assertNull(metadata["managedFields"])
        assertEquals(FieldNode.Masked(), metadata.at("annotations", SecretMasking.LAST_APPLIED))
        assertEquals(Fixtures.text("Opaque"), masked.content["type"])
    }

    /** Any tool may keep a copy of the object in an annotation of its own, so no list of known ones decides. */
    @Test
    fun everyAnnotationValueOfASecretIsMaskedAndOfNoOtherKind() {
        val annotations = mapOf("kapp.k14s.io/original" to "{\"data\":{}}", "tool.example.com/note" to "größ")
        val written = FieldNode.Fields(annotations.map { (key, value) -> Field(key, Fixtures.text(value)) })
        val content = Fixtures.fields("metadata" to Fixtures.fields("annotations" to written))
        val secret = SecretMasking.mask(Fixtures.secretDetail().copy(annotations = annotations, content = content))
        assertEquals(annotations.mapValues { SecretMasking.MASK }, secret.annotations)
        assertEquals(FieldNode.Masked(11), secret.content.at("metadata", "annotations", "kapp.k14s.io/original"))
        assertEquals(FieldNode.Masked(6), secret.content.at("metadata", "annotations", "tool.example.com/note"))
        val configMap = ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings")
        val other = SecretMasking.mask(Fixtures.secretDetail().copy(ref = configMap, annotations = annotations, content = content))
        assertEquals(annotations, other.annotations)
        assertEquals(content, other.content)
    }

    @Test
    fun lastAppliedIsMaskedOnEveryKindButDataOnlyOnSecrets() {
        val policy = SecretMasking.policyFor(GroupKind.CONFIG_MAP)
        assertEquals(emptySet(), policy.maskedFields)
        assertEquals(setOf(SecretMasking.LAST_APPLIED), policy.maskedAnnotations)
        assertEquals(setOf("data", "stringData"), SecretMasking.policyFor(GroupKind.SECRET).maskedFields)
    }

    /**
     * Masking twice keeps what the first masking found: an edit's preview masks the dry run's answer again, and a lost
     * fingerprint of `last-applied-configuration` would show every object applied with `kubectl apply` as changed by the
     * server.
     */
    @Test
    fun maskingAgainKeepsTheFingerprints() {
        val once = FieldNode.Fields(
            listOf(
                Field(
                    "metadata",
                    FieldNode.Fields(
                        listOf(
                            Field("annotations", FieldNode.Fields(listOf(Field(SecretMasking.LAST_APPLIED, FieldNode.Masked(40, "f1"))))),
                        ),
                    ),
                ),
                Field("data", FieldNode.Fields(listOf(Field("password", FieldNode.Masked(8, "f2"))))),
            ),
        )
        assertEquals(once, SecretMasking.mask(once, SecretMasking.policyFor(GroupKind.SECRET)))
        val configMap = FieldNode.Fields(once.entries.take(1))
        assertEquals(configMap, SecretMasking.mask(configMap, SecretMasking.policyFor(GroupKind.CONFIG_MAP)))
    }

    /** `data` is counted decoded, with and without padding, `stringData` in UTF-8, what is no base64 as it stands. */
    @Test
    fun aHiddenValueSaysItsSizeInBytes() {
        fun size(field: String, value: String): Int? {
            val secret = FieldNode.Fields(listOf(Field(field, FieldNode.Fields(listOf(Field("key", Fixtures.text(value)))))))
            val masked = SecretMasking.mask(secret, SecretMasking.policyFor(GroupKind.SECRET)) as FieldNode.Fields
            return (masked.at(field, "key") as FieldNode.Masked).length
        }
        assertEquals(listOf<Int?>(0, 1, 2, 3, 4), listOf("", "YQ==", "YWI=", "YWJj", "YWJjZA==").map { size("data", it) })
        assertEquals(3, size("data", "YW\nJj"), "line breaks in base64 are no bytes")
        assertEquals(4, size("data", "n*t!"))
        assertEquals(6, size("stringData", "größ"))
    }
}
