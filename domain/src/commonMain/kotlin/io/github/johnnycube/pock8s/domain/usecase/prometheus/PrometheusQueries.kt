package io.github.johnnycube.pock8s.domain.usecase.prometheus

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.Names
import io.github.johnnycube.pock8s.domain.model.PrometheusMeasure
import io.github.johnnycube.pock8s.domain.model.PrometheusResultType
import io.github.johnnycube.pock8s.domain.model.UsageTarget

/** One built-in query: what it measures, its PromQL and whether it is read over the range or at one instant. */
data class BuiltInQuery(val measure: PrometheusMeasure, val promql: String, val type: PrometheusResultType)

/**
 * The built-in queries of the Prometheus charts (M7-4). There is no typed PromQL in 1.0: these are the only queries the app
 * sends. They read cAdvisor's container metrics, which every Prometheus that scrapes the kubelets has, and for restarts
 * kube-state-metrics's counter; without kube-state-metrics that chart is empty.
 *
 * The only words from the cluster in a query are names of the object shown, each checked first: a namespace is a DNS-1123
 * label, a pod or node name a DNS-1123 subdomain (`a-z`, `0-9`, `-` and `.`). None of them can close the quoted label value
 * or hold a regular expression's meta character except `.`, which a workload's pattern writes as `[.]`. A name that is not
 * one of them gets no query at all.
 *
 * A workload's pods are matched by the names its controller gives them: a Deployment's `<name>-<hash>-<suffix>`, a
 * StatefulSet's `<name>-<ordinal>`, a ReplicaSet's, DaemonSet's or Job's `<name>-<suffix>`, an Indexed Job's
 * `<name>-<index>-<suffix>`. The API server cuts the part before the 5-character suffix to 58 characters, so a long name
 * gets that form as well. A pod of another owner with a name of that pattern is counted too; the guide says so.
 */
object PrometheusQueries {
    private val subdomain = Regex("[a-z0-9]([-a-z0-9.]*[a-z0-9])?")
    private const val MAX_NAME = 253

    /** The queries for [target], or null when a name in it may not go into a query. A list has none. */
    fun of(target: UsageTarget): List<BuiltInQuery>? = when (target) {
        is UsageTarget.Node -> target.name.takeIf(::isName)?.let(::node)
        is UsageTarget.Pod -> if (Names.isDns1123Label(target.namespace) && isName(target.name)) {
            pod(target.namespace, """pod="${target.name}"""")
        } else {
            null
        }
        is UsageTarget.Workload -> {
            val namespace = target.ref.namespace
            val pattern = podPattern(target.ref.kind, target.ref.name)
            if (namespace != null && Names.isDns1123Label(namespace) && isName(target.ref.name) && pattern != null) {
                pod(namespace, """pod=~"$pattern"""") + restarts(namespace, """pod=~"$pattern"""")
            } else {
                null
            }
        }
        UsageTarget.Nodes, is UsageTarget.Pods -> null
    }

    fun isName(name: String): Boolean = name.length <= MAX_NAME && subdomain.matches(name)

    /**
     * The pattern of the names [kind]'s controller gives its pods, or null for a kind without one. Pods of a Deployment,
     * ReplicaSet, DaemonSet or Job are named by the API server from a prefix (`generateName`): the prefix cut to
     * [GENERATED_PREFIX] characters, then [SUFFIX]. A Deployment's prefix is `<name>-<template hash>-`, an Indexed Job's
     * `<name>-<index>-`, the others' `<name>-`; where it can be longer than [GENERATED_PREFIX], the cut form is matched too.
     */
    fun podPattern(kind: GroupKind, name: String): String? {
        val quoted = quote(name)
        val alternatives = when (kind) {
            GroupKind.DEPLOYMENT -> listOf("$quoted-$HASH-$SUFFIX") + cut(name, "[a-z0-9]", MAX_HASH + 1)
            GroupKind.STATEFUL_SET -> return "$quoted-[0-9]+"
            GroupKind.REPLICA_SET, GroupKind.DAEMON_SET -> listOf("$quoted-$SUFFIX") + cut(name, "", 0)
            GroupKind.JOB -> listOf("$quoted-$SUFFIX", "$quoted-[0-9]+-$SUFFIX") + cut(name, "[0-9]", MAX_INDEX_DIGITS + 1)
            else -> return null
        }
        return alternatives.distinct().joinToString("|")
    }

    /**
     * The pod names of a prefix `<name>-<middle>` (middle at most [middleMax] characters of [middle]'s class) that the API
     * server cut to [GENERATED_PREFIX] characters: none when it is never that long.
     */
    private fun cut(name: String, middle: String, middleMax: Int): List<String> {
        val fixed = name.length + 1
        return when {
            fixed >= GENERATED_PREFIX -> listOf(quote("$name-".take(GENERATED_PREFIX)) + SUFFIX)
            fixed + middleMax > GENERATED_PREFIX -> listOf("${quote(name)}-$middle{${GENERATED_PREFIX - fixed}}$SUFFIX")
            else -> emptyList()
        }
    }

    /** A name in a regular expression: `.` is the only character of a DNS subdomain that means more than itself. */
    private fun quote(name: String): String = name.replace(".", "[.]")

    /** The longest prefix the API server keeps of a `generateName` (63 characters less the suffix). */
    private const val GENERATED_PREFIX = 58
    private const val SUFFIX = "[a-z0-9]{5}"
    private const val HASH = "[a-z0-9]{1,10}"
    private const val MAX_HASH = 10

    /** An Indexed Job has at most 100,000 completions, so an index has at most 5 digits; one more for safety. */
    private const val MAX_INDEX_DIGITS = 6

    private fun pod(namespace: String, pod: String): List<BuiltInQuery> {
        val selector = """namespace="$namespace",$pod,container!="",container!="POD""""
        return listOf(
            BuiltInQuery(
                PrometheusMeasure.CPU,
                "sum(rate(container_cpu_usage_seconds_total{$selector}[5m]))",
                PrometheusResultType.MATRIX,
            ),
            BuiltInQuery(PrometheusMeasure.MEMORY, "sum(container_memory_working_set_bytes{$selector})", PrometheusResultType.MATRIX),
        )
    }

    private fun restarts(namespace: String, pod: String): BuiltInQuery = BuiltInQuery(
        PrometheusMeasure.RESTARTS,
        """sum(increase(kube_pod_container_status_restarts_total{namespace="$namespace",$pod}[1h]))""",
        PrometheusResultType.VECTOR,
    )

    /**
     * A node's values, from the first source that has them (`or` keeps the first of equal label sets, so one sum):
     * 1. cAdvisor's root cgroup (`id="/"`) by the `node` label, as a scrape of the kubelets through the operator writes it,
     * 2. the same by the `instance` label, the node's name in the prometheus-community chart's kubelet scrape,
     * 3. node-exporter by a `node` label, as the prometheus-community chart writes it,
     * 4. node-exporter joined by namespace and pod to kube-state-metrics's `kube_pod_info` whose `node` is the node's name,
     *    the kube-prometheus mixin's join, for kube-prometheus-stack, which drops cAdvisor's root cgroup by default and
     *    labels node-exporter by address and pod only; `max by` keeps one series per pod where kube-state-metrics runs twice,
     * 5. node-exporter joined by job and instance to its `node_uname_info` whose `nodename` is the node's name, for a
     *    Prometheus without kube-state-metrics. It is last because a node's name need not be its host's: a kubelet's
     *    `--hostname-override`, k3s's `--node-name` or a node registered under its FQDN on a host with a short name.
     * node-exporter's CPU is the time not idle, not waiting for I/O and not stolen; its memory is total less available.
     */
    private fun node(name: String): List<BuiltInQuery> {
        val busy = """mode!="idle",mode!="iowait",mode!="steal""""
        val byPod = """ * on(namespace, pod) group_left() max by(namespace, pod) (kube_pod_info{node="$name"})"""
        val uname = """ * on(job, instance) group_left() node_uname_info{nodename="$name"}"""
        val cpu = listOf(
            """sum(rate(container_cpu_usage_seconds_total{id="/",node="$name"}[5m]))""",
            """sum(rate(container_cpu_usage_seconds_total{id="/",instance="$name"}[5m]))""",
            """sum(rate(node_cpu_seconds_total{$busy,node="$name"}[5m]))""",
            """sum(rate(node_cpu_seconds_total{$busy}[5m])$byPod)""",
            """sum(rate(node_cpu_seconds_total{$busy}[5m])$uname)""",
        )
        val memory = listOf(
            """sum(container_memory_working_set_bytes{id="/",node="$name"})""",
            """sum(container_memory_working_set_bytes{id="/",instance="$name"})""",
            """sum(node_memory_MemTotal_bytes{node="$name"} - node_memory_MemAvailable_bytes{node="$name"})""",
            """sum((node_memory_MemTotal_bytes - node_memory_MemAvailable_bytes)$byPod)""",
            """sum((node_memory_MemTotal_bytes - node_memory_MemAvailable_bytes)$uname)""",
        )
        return listOf(
            BuiltInQuery(PrometheusMeasure.CPU, cpu.joinToString(" or "), PrometheusResultType.MATRIX),
            BuiltInQuery(PrometheusMeasure.MEMORY, memory.joinToString(" or "), PrometheusResultType.MATRIX),
        )
    }
}
