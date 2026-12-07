package io.github.johnnycube.pock8s.feature.access

import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailureException
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.rbac.NonResourceRule
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Screen states produced by the real ViewModel over fakes. */
object AccessFixtures {
    private fun state(
        harness: AccessHarness,
        namespace: String = AccessHarness.NAMESPACE,
        then: (AccessViewModel) -> Unit = {},
    ): AccessScreenState {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val viewModel = harness.viewModel(Dispatchers.Unconfined, namespace, viewModelScope = scope)
            scope.launch { viewModel.state.collect {} }
            then(viewModel)
            return viewModel.state.value
        } finally {
            scope.cancel()
        }
    }

    /** One of the three roles of the acceptance tests (`AccessRoles`). */
    fun of(role: AccessRole): AccessScreenState = state(AccessHarness(role))

    /** An OIDC user behind a webhook authorizer: some rules, and the server says the list is not all of them. */
    fun incomplete(): AccessScreenState {
        val harness = AccessHarness(AccessRoles.narrow)
        harness.session.access.subject = AccessSubject("ada@example.com", listOf("platform", "oncall", "system:authenticated"))
        val rules = AccessRoles.narrow.rules.copy(incomplete = true, evaluationError = AccessHarness.WEBHOOK_REASON)
        harness.session.access.rules["shop"] = rules
        return state(harness)
    }

    /**
     * Names as long as clusters make them: an OIDC user named by e-mail with prefixed groups, a namespace near the
     * 63 characters a label allows, CRDs with long API groups, permissions limited to named objects, and a long URL.
     * For the wrapping: lines break after a dot, a slash, a colon or the at sign before they break inside a word.
     */
    fun longNames(): AccessScreenState {
        val harness = AccessHarness()
        harness.session.access.subject = AccessSubject(
            "ada.lovelace@platform-engineering.example.com",
            listOf("oidc:platform-engineering-oncall", "oidc:payments-processing-readers", "system:authenticated"),
        )
        val read = setOf("get", "list", "watch")
        harness.session.access.rules[LONG_NAMESPACE] = AccessRules(
            rules = listOf(
                ResourceRule(read, setOf(""), setOf("pods", "pods/log", "configmaps")),
                ResourceRule(setOf("get", "patch", "delete"), setOf(""), setOf("configmaps"), setOf("payments-gateway-feature-flags")),
                ResourceRule(setOf("get"), setOf(""), setOf("secrets"), setOf("payments-gateway-tls", "registry-pull")),
                ResourceRule(read, setOf("cert-manager.io"), setOf("certificaterequests", "certificates")),
                ResourceRule(
                    setOf("get", "patch"),
                    setOf("postgresql.cnpg.platform-engineering.example.com"),
                    setOf("scheduledbackups/status"),
                    setOf("payments-ledger-nightly-backup-eu-central-1"),
                ),
                ResourceRule(setOf("create"), setOf("authorization.k8s.io"), setOf("selfsubjectaccessreviews", "selfsubjectrulesreviews")),
            ),
            nonResourceRules = listOf(NonResourceRule(setOf("get"), setOf("/apis/metrics.platform-engineering.example.com/v1beta1"))),
        )
        return state(harness, LONG_NAMESPACE)
    }

    const val LONG_NAMESPACE: String = "payments-processing-production-eu-central-1"

    fun loading(): AccessScreenState {
        val harness = AccessHarness(AccessRoles.namespaceViewer)
        harness.session.access.gate = CompletableDeferred()
        return state(harness)
    }

    /** The viewer's rules while a Refresh waits for the server. */
    fun refreshing(): AccessScreenState {
        val harness = AccessHarness(AccessRoles.namespaceViewer)
        return state(harness) { viewModel: AccessViewModel ->
            harness.session.access.gate = CompletableDeferred()
            viewModel.onIntent(AccessIntent.Refresh)
        }
    }

    fun failed(): AccessScreenState {
        val harness = AccessHarness()
        harness.session.access.failure = KubeFailureException(KubeFailure.Server(500, "etcdserver: request timed out"))
        return state(harness)
    }

    fun loginRequired(): AccessScreenState {
        val harness = AccessHarness()
        harness.sessions.failures[harness.cluster] = KubeFailure.LoginRequired(IdentityId("ada"))
        return state(harness)
    }

    /** A role that grants nothing at all, not even the reviews every authenticated user has. */
    fun empty(): AccessScreenState {
        val harness = AccessHarness()
        harness.session.access.subject = AccessSubject(
            "system:serviceaccount:shop:idle",
            listOf("system:serviceaccounts", "system:serviceaccounts:shop", "system:authenticated"),
        )
        harness.session.access.rules["shop"] = AccessRoles.narrow.rules.copy(rules = emptyList(), nonResourceRules = emptyList())
        return state(harness)
    }
}
