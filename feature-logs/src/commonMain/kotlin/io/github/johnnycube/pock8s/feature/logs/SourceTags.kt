package io.github.johnnycube.pock8s.feature.logs

import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.LogTarget

/**
 * Tags of log sources (spec: "Source chips per pod and container, each with a colour and a two-character
 * tag"). The tag carries the identity, so two sources that share a colour, or a reader who cannot tell the colours
 * apart, still tell the lines apart: the first character names the pod, the second the container within it.
 */
internal object SourceTags {
    private const val PODS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    private const val CONTAINERS = "123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"

    fun tag(podIndex: Int, containerIndex: Int): String =
        "${PODS[podIndex.mod(PODS.length)]}${CONTAINERS[containerIndex.mod(CONTAINERS.length)]}"

    /**
     * The shortest label that tells [sources] apart, for a chip on a phone: the container within one pod, the pod for
     * one container, both otherwise. Pods of one workload share their name up to the generated suffix, so the shared
     * part up to its last dash goes: `orders-7d9c8-x2k4q` and `orders-7d9c8-m5n7p` become `x2k4q` and `m5n7p`.
     */
    fun labels(sources: List<LogSource>): Map<LogSource, String> {
        val pods = sources.map { it.pod }.distinct()
        val onePod = pods.size <= 1
        val oneContainer = sources.map { it.container }.distinct().size <= 1
        val shared = if (onePod) "" else pods.reduce { prefix, pod -> prefix.commonPrefixWith(pod) }.substringBeforeLast('-', "")
        val cut = if (shared.isEmpty()) 0 else shared.length + 1
        return sources.associateWith { source ->
            val pod = source.pod.substring(cut).ifEmpty { source.pod }
            when {
                onePod -> source.container
                oneContainer -> pod
                else -> "$pod/${source.container}"
            }
        }
    }
}

/** The target as the header names it: `pod/name` with the container, or the workload. */
internal fun LogTarget.describe(): String = when (this) {
    is LogTarget.Container -> "${pod.label} · $container"
    is LogTarget.Pod -> pod.label
    is LogTarget.Workload -> workload.label
}
