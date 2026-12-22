package io.github.johnnycube.pock8s.data.helm

import io.github.johnnycube.pock8s.domain.model.HelmOwner

/**
 * Who applies a release, from the labels and annotations of the objects of its sealed manifest (M7-5):
 * Flux's helm-controller labels every object it renders with `helm.toolkit.fluxcd.io/name` and `/namespace`;
 * Argo CD tracks its objects by the annotation `argocd.argoproj.io/tracking-id` or the label `argocd.argoproj.io/instance`.
 *
 * A scan of lines, not a YAML parser: a key counts only within the object's own `labels:` or `annotations:`, a direct child
 * of `metadata:` at the start of a line, and a value only when it is a checked name. The text of a block scalar (`|`, `>`,
 * a ConfigMap's embedded file) is skipped, so a manifest quoted in a value names nothing. Helm renders block YAML; a chart
 * written in flow style names no owner here. The
 * text is the sealed manifest, whose Secret values are tokens, so no value of a Secret can pass for an owner. Two owners
 * that disagree name none: the relation is a comfort, never a guess.
 */
internal object HelmOwners {
    private const val FLUX_NAME = "helm.toolkit.fluxcd.io/name"
    private const val FLUX_NAMESPACE = "helm.toolkit.fluxcd.io/namespace"
    private const val ARGO_TRACKING = "argocd.argoproj.io/tracking-id"
    private const val ARGO_INSTANCE = "argocd.argoproj.io/instance"

    /** A DNS-1123 label: lower-case letters, digits and inner dashes, 1 to 63 characters. No regex: a scan of the characters. */
    private fun isLabel(text: String): Boolean = text.length in 1..63 &&
        text.all { it in 'a'..'z' || it in '0'..'9' || it == '-' } && text.first() != '-' && text.last() != '-'

    /** A DNS-1123 subdomain: labels joined by dots, at most 253 characters. */
    private fun isSubdomain(text: String): Boolean = text.length in 1..253 && text.split('.').all(::isLabel)

    /** The most lines read; a sealed manifest is at most 512 KiB, so this is a second fence, not the first. */
    private const val MAX_LINES = 100_000

    fun of(manifest: String): HelmOwner? {
        val found = LinkedHashSet<HelmOwner>()
        // The object's own metadata: true between a line `metadata:` at the start of a line and the next line there.
        var inMetadata = false
        var metadataChild = -1
        var block = -1
        var blockIsLabels = false
        // A block scalar's key; every deeper line is its text, not YAML.
        var scalar = -1
        var fluxName: String? = null
        var fluxNamespace: String? = null
        fun closeObject() {
            val name = fluxName
            val namespace = fluxNamespace
            if (name != null && namespace != null) found += HelmOwner.Flux(namespace, name)
            fluxName = null
            fluxNamespace = null
        }
        for ((index, raw) in manifest.lineSequence().withIndex()) {
            if (index >= MAX_LINES) return null
            val line = raw.trimEnd()
            val indent = line.length - line.trimStart(' ').length
            val text = line.trimStart(' ')
            if (text.isEmpty()) continue
            if (scalar >= 0) {
                if (indent > scalar) continue
                scalar = -1
            }
            if (indent == 0 && (text == "---" || text.startsWith("--- "))) {
                closeObject()
                inMetadata = false
                block = -1
                continue
            }
            if (text.startsWith("#")) continue
            if (opensBlockScalar(text)) scalar = indent
            if (block >= 0 && indent <= block) block = -1
            if (indent == 0) {
                inMetadata = text == "metadata:"
                metadataChild = -1
                continue
            }
            if (!inMetadata) continue
            if (metadataChild < 0) metadataChild = indent
            if (indent == metadataChild) {
                if (text == "labels:" || text == "annotations:") {
                    block = indent
                    blockIsLabels = text == "labels:"
                }
                continue
            }
            if (block < 0 || scalar == indent) continue
            val colon = text.indexOf(": ")
            if (colon <= 0) continue
            val key = text.substring(0, colon).unquoted()
            val value = text.substring(colon + 2).trim().unquoted()
            when {
                blockIsLabels && key == FLUX_NAME -> fluxName = value.takeIf(::isSubdomain)
                blockIsLabels && key == FLUX_NAMESPACE -> fluxNamespace = value.takeIf(::isLabel)
                blockIsLabels && key == ARGO_INSTANCE -> argo(value)?.let(found::add)
                !blockIsLabels && key == ARGO_TRACKING -> argo(value.substringBefore(':'))?.let(found::add)
            }
        }
        closeObject()
        return found.singleOrNull()
    }

    /** A line whose value is a block scalar: `key: |`, `key: >-`, `- |2`, with an optional comment after it. */
    private fun opensBlockScalar(text: String): Boolean {
        val value = when {
            text.startsWith("- ") -> text.substring(2).trimStart().let { item -> if (": " in item) item.substringAfter(": ") else item }
            ": " in text -> text.substringAfter(": ")
            else -> return false
        }.substringBefore(" #").trim()
        return value.isNotEmpty() && (value[0] == '|' || value[0] == '>') && value.drop(1).all { it == '-' || it == '+' || it in '1'..'9' }
    }

    /** An Argo CD application name, `<namespace>_<name>` when it lives outside Argo CD's own namespace. */
    private fun argo(value: String): HelmOwner? {
        val namespace = value.substringBefore('_', "").takeIf { it.isNotEmpty() }
        val name = value.substringAfter('_')
        if (!isSubdomain(name)) return null
        if (namespace != null && !isLabel(namespace)) return null
        return HelmOwner.ArgoCd(name, namespace)
    }

    private fun String.unquoted(): String =
        if (length >= 2 && ((first() == '"' && last() == '"') || (first() == '\'' && last() == '\''))) substring(1, length - 1) else this
}
