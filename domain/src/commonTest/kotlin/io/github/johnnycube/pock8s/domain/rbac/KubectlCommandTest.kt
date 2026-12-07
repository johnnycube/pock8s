package io.github.johnnycube.pock8s.domain.rbac

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KubectlCommandTest {
    /** Names the API server accepted for Roles on k3s v1.37, and a few more a shell or a terminal would act on. */
    private val hostile = listOf(
        "x;id", "a b $(id) `id`", "q'uote", "-rf", "--server=https:evil.example", "line\nbreak", "ctrl\u0003c", "tab\there",
        "a|b", "a&b", "a>b", "a<b", "\"quoted\"", "back\\slash", "~root", "#comment", "!history", "glob*", "what?", "{a,b}",
        "@splat", ".hidden", ":colon", "caf\u00e9", "\u202Eevil", "zero\u200Bwidth", "", " ", "a/b", "k=v", "100%",
    )

    @Test
    fun aPlainWordIsWhatKubernetesNamesAreMadeOf() {
        for (word in listOf("api", "api-7d9f8-x2k4q", "kube-system", "system:controller:node", "ada@example.com", "v1.apps", "a_b", "0")) {
            assertTrue(KubectlCommand.isPlain(word), word)
        }
        for (word in hostile) assertFalse(KubectlCommand.isPlain(word), "'$word'")
        assertTrue(KubectlCommand.isPlain("a".repeat(253)))
        assertFalse(KubectlCommand.isPlain("a".repeat(254)))
    }

    private val ada = AccessSubject("ada@example.com", listOf("platform", "system:authenticated"))
    private val viewer = AccessSubject(
        "system:serviceaccount:shop:viewer",
        listOf("system:serviceaccounts", "system:serviceaccounts:shop", "system:authenticated"),
    )

    @Test
    fun buildsTheCommandsFromPlainWords() {
        val scale = AccessQuery("patch", "apps", "deployments", subresource = "scale", name = "api")
        assertEquals(
            "kubectl auth can-i patch deployments.apps/api --subresource=scale -n shop --as=ada@example.com --as-group=platform",
            KubectlCommand.canI(scale, "shop", ada),
        )
        assertEquals(
            "kubectl auth can-i list nodes -A --as=system:serviceaccount:shop:viewer",
            KubectlCommand.canI(AccessQuery("list", "", "nodes"), null, viewer),
        )
        assertEquals("kubectl auth can-i --list -n shop --as=ada@example.com --as-group=platform", KubectlCommand.canIList("shop", ada))
        assertEquals("kubectl get deployment api -n shop", KubectlCommand.get("Deployment", "api", "shop"))
        assertEquals("kubectl get node worker-1", KubectlCommand.get("Node", "worker-1", null))
    }

    /**
     * The fewest flags that make the server answer as it answers the subject itself. Seen on k3s v1.37 with `kubectl
     * auth whoami --as`: `system:authenticated` is always added; a service account gets its two groups when no group is
     * given and only the given ones otherwise; any other user gets exactly the groups given.
     */
    @Test
    fun theSubjectIsImpersonatedWithTheFewestFlagsThatGiveItsAnswer() {
        fun flags(username: String, vararg groups: String) =
            KubectlCommand.canIList("shop", AccessSubject(username, groups.toList()))?.removePrefix("kubectl auth can-i --list -n shop ")
        val sa = "system:serviceaccount:shop:viewer"
        assertEquals("--as=$sa", flags(sa, "system:serviceaccounts", "system:serviceaccounts:shop", "system:authenticated"))
        // One more group, and the two the server would have added must be spelled out with it.
        assertEquals(
            "--as=$sa --as-group=system:serviceaccounts --as-group=system:serviceaccounts:shop --as-group=team",
            flags(sa, "system:serviceaccounts", "system:serviceaccounts:shop", "team", "system:authenticated"),
        )
        // Groups of another namespace are not the ones the server adds for this account.
        assertEquals(
            "--as=$sa --as-group=system:serviceaccounts --as-group=system:serviceaccounts:other",
            flags(sa, "system:serviceaccounts", "system:serviceaccounts:other", "system:authenticated"),
        )
        assertEquals("--as=ada@example.com", flags("ada@example.com", "system:authenticated"))
        assertEquals(
            "--as=oidc:ada@example.com --as-group=oidc:platform --as-group=oidc:oncall",
            flags("oidc:ada@example.com", "oidc:platform", "system:authenticated", "oidc:oncall"),
        )
        assertEquals("--as=system:admin --as-group=system:masters", flags("system:admin", "system:masters", "system:authenticated"))
        assertEquals("--as=system:anonymous --as-group=system:unauthenticated", flags("system:anonymous", "system:unauthenticated"))
        // Not a service account name: nothing is implied.
        assertEquals(
            "--as=system:serviceaccount:shop --as-group=system:serviceaccounts",
            flags("system:serviceaccount:shop", "system:serviceaccounts", "system:authenticated"),
        )
    }

    /** A command without `--as` would answer for whoever pastes it. Without a subject there is none. */
    @Test
    fun thereIsNoCommandWithoutASubjectOrWhenOneOfItsWordsIsNotPlain() {
        val listPods = AccessQuery("list", "", "pods")
        assertNull(KubectlCommand.canI(listPods, "shop", null))
        assertNull(KubectlCommand.canIList("shop", null))
        assertNull(MissingPermission(listPods, "shop").kubectl())
        for (word in hostile + "https://issuer.example#sub") {
            assertNull(KubectlCommand.canI(listPods, "shop", AccessSubject(word, listOf("system:authenticated"))), "user '$word'")
            assertNull(KubectlCommand.canI(listPods, "shop", ada.copy(groups = ada.groups + word)), "group '$word'")
            assertNull(KubectlCommand.canIList("shop", ada.copy(groups = listOf(word, "system:authenticated"))), "group '$word'")
        }
        // The server adds `system:authenticated` to whoever is impersonated: a subject without it cannot be asked for.
        assertNull(KubectlCommand.canI(listPods, "shop", AccessSubject("ada@example.com", listOf("platform"))))
        assertNull(KubectlCommand.canI(listPods, "shop", AccessSubject("ada@example.com")))
    }

    /** One rule for every copied command: a word of the cluster that is not plain means there is no command. */
    @Test
    fun thereIsNoCommandWhenAWordOfTheClusterIsNotPlain() {
        for (word in hostile) {
            assertNull(KubectlCommand.get("Role", word, "shop"), "name '$word'")
            assertNull(KubectlCommand.get("Role", "reader", word), "namespace '$word'")
            assertNull(KubectlCommand.get(word, "reader", "shop"), "kind '$word'")
            assertNull(KubectlCommand.canIList(word, ada), "namespace '$word'")
            assertNull(KubectlCommand.canI(AccessQuery("get", "", "roles", name = word), "shop", ada), "name '$word'")
            assertNull(KubectlCommand.canI(AccessQuery("get", "", "roles"), word, ada), "namespace '$word'")
            assertNull(KubectlCommand.canI(AccessQuery("get", "", word), "shop", ada), "resource '$word'")
            assertNull(KubectlCommand.canI(AccessQuery("get", "", "pods", subresource = word), "shop", ada), "subresource '$word'")
            assertNull(MissingPermission(AccessQuery("get", "", "roles", name = word), "shop", ada).kubectl())
        }
        assertNull(KubectlCommand.canI(AccessQuery("get", "evil;group", "roles"), "shop", ada))
        assertNull(AccessListing.kubectl("shop; id", ada))
    }

    /**
     * Lowercasing folds letters outside ASCII into plain ones: the Kelvin sign becomes `k`. The kind is the cluster's
     * word (a CRD names it), so it is judged as it came and lowercased only afterwards.
     */
    @Test
    fun aKindIsJudgedBeforeItIsLowercased() {
        assertNull(KubectlCommand.get("\u212Aind", "api", "shop"))
        assertNull(KubectlCommand.get("\u0130ngress", "api", "shop"))
        assertEquals("kubectl get widget api -n shop", KubectlCommand.get("Widget", "api", "shop"))
    }

    /**
     * The screens show a command whole and Copy copies what is shown. A subject with dozens of groups makes a line
     * longer than that; it gets no command rather than one that is cut on screen.
     */
    @Test
    fun aCommandLongerThanWhatIsShownWholeIsNotOffered() {
        fun member(groups: Int) = AccessSubject("ada@example.com", (1..groups).map { "oidc:platform-team-$it" } + "system:authenticated")
        val query = AccessQuery("list", "", "pods")
        val few = KubectlCommand.canI(query, "shop", member(8))!!
        assertTrue(few.length in 257..KubectlCommand.MAX_LENGTH, "${few.length}")
        assertTrue(few.endsWith(" --as-group=oidc:platform-team-8"))
        assertNull(KubectlCommand.canI(query, "shop", member(40)))
        assertNull(KubectlCommand.canIList("shop", member(40)))

        val longest = "a".repeat(253)
        assertNull(KubectlCommand.canI(AccessQuery("list", longest, longest, longest, longest), longest, ada))
    }
}
