package io.github.johnnycube.pock8s.descriptors

/**
 * Every key the descriptor format knows, by the place it may stand. The parser refuses any other key with its line, so
 * a typo such as `colums` is never read as "no columns". The published JSON schema (`descriptors/schema`) names the
 * same keys under the same names in its `$defs`, each with `additionalProperties: false`; `DescriptorSchemaTest` keeps
 * the two equal. A health mapping's keys are the states ([HEALTH]); a body is free-form and checked by the template
 * rules instead.
 */
object DescriptorKeys {
    const val DESCRIPTOR = "descriptor"
    const val METADATA = "metadata"
    const val SPEC = "spec"
    const val MATCH = "match"
    const val COLUMN = "column"
    const val HEALTH = "health"
    const val CONDITION = "condition"
    const val RELATION = "relation"
    const val RELATION_KIND = "relationKind"
    const val SECTION = "section"
    const val SECTION_FIELD = "sectionField"
    const val DRILL = "drill"
    const val OWNED_BY = "ownedBy"
    const val ACTION = "action"
    const val CALL = "call"
    const val TARGET = "target"
    const val JSON_PATCH_OPERATION = "jsonPatchOperation"

    val TABLE: Map<String, List<String>> = mapOf(
        DESCRIPTOR to listOf("apiVersion", "kind", "metadata", "spec"),
        METADATA to listOf("name"),
        SPEC to listOf("match", "aliases", "columns", "health", "relations", "sections", "drill", "actions"),
        MATCH to listOf("group", "kind", "versions"),
        COLUMN to listOf("name", "path", "as", "replaces", "primary"),
        HEALTH to listOf("suspended", "paused", "failed", "progressing", "warning", "healthy"),
        CONDITION to listOf("path", "equals", "notEquals", "exists", "in", "within", "notWithin", "allOf", "anyOf"),
        RELATION to listOf("name", "ref", "refs", "byName", "fluxInventory", "kinds", "defaultKind", "suffix"),
        RELATION_KIND to listOf("group", "kind"),
        SECTION to listOf("name", "fields"),
        SECTION_FIELD to listOf("label", "path", "as"),
        DRILL to listOf("podsByLabel", "inventory", "ownedBy"),
        OWNED_BY to listOf("group", "kind"),
        ACTION to listOf("id", "label", "when", "call", "target", "risk", "body"),
        CALL to listOf("verb", "type", "subresource"),
        TARGET to listOf("group", "version", "kind", "scope"),
        JSON_PATCH_OPERATION to listOf("op", "path", "value"),
    )

    /** The words a column's or a section field's `as` takes. */
    val FORMATS: List<String> = ColumnFormat.entries.map { it.name.lowercase() }
}
