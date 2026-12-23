package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** A problem with a descriptor, with the field it concerns and, where the source tells, the line. */
internal class DescriptorException(val field: String?, val why: Why, val line: Int? = null) :
    IllegalArgumentException(listOfNotNull(line?.let { "line $it" }, field, why.toString()).joinToString(": ")) {
    fun problem(): DescriptorProblem = DescriptorProblem(why.code, field, line, why.args)
}

/**
 * A place in a descriptor: the [field] as the user reads it (`spec.columns[1].as`) and its RFC 6901 [pointer]
 * (`/spec/columns/1/as`), by which the text's lines are found. A key from the file is shown through [Texts.quote].
 */
internal class At private constructor(val field: String?, val pointer: String) {
    fun key(name: String): At = At(
        if (field ==
            null
        ) {
            Texts.quote(name)
        } else {
            "$field.${Texts.quote(name)}"
        },
        "$pointer/${JsonPointer.escape(name)}",
    )

    fun index(index: Int): At = At("${field.orEmpty()}[$index]", "$pointer/$index")

    companion object {
        val ROOT: At = At(null, "")
    }
}

/**
 * Reads a descriptor from its JSON tree and enforces every rule a descriptor must follow. A broken descriptor never
 * loads half way. [lines] holds the line of each value by JSON pointer, as `DescriptorTree.lines` gives it; every
 * problem carries the line of its field, or of the nearest field above it that has one (a missing key is reported at the
 * line of the mapping it is missing from).
 *
 * One parser per document: it remembers the [name] and [match] it read, so a document that fails later still says which
 * kind it was meant for.
 */
internal class DescriptorParser(private val lines: Map<String, Int> = emptyMap()) {
    var name: String? = null
        private set
    var match: GroupKind? = null
        private set
    private var conditions = 0

    fun read(root: JsonObject, origin: DescriptorOrigin): ResourceDescriptor {
        checkDepth(root)
        val apiVersion = root.text("apiVersion", At.ROOT)
        if (apiVersion != API_VERSION) {
            if (apiVersion ==
                null
            ) {
                fail(At.ROOT.key("apiVersion"), Code.MUST_BE, API_VERSION)
            } else {
                fail(At.ROOT.key("apiVersion"), Code.MUST_BE_FOUND, API_VERSION, Texts.quote(apiVersion))
            }
        }
        if (root.text("kind", At.ROOT) != KIND) fail(At.ROOT.key("kind"), Code.MUST_BE, KIND)
        val metadataAt = At.ROOT.key("metadata")
        val metadata = root.mapping("metadata", At.ROOT) ?: fail(metadataAt, Code.REQUIRED)
        val nameAt = metadataAt.key("name")
        val descriptorName = metadata.text("name", metadataAt) ?: fail(nameAt, Code.REQUIRED)
        if (!NAME.matches(descriptorName)) fail(nameAt, Code.NOT_DNS_NAME)
        name = descriptorName
        val specAt = At.ROOT.key("spec")
        val spec = root.mapping("spec", At.ROOT) ?: fail(specAt, Code.REQUIRED)
        // The match first, so a document that fails further down still names its kind.
        val kind = match(spec.mapping("match", specAt) ?: fail(specAt.key("match"), Code.REQUIRED), specAt.key("match"))
        keys(root, At.ROOT, DescriptorKeys.DESCRIPTOR)
        keys(metadata, metadataAt, DescriptorKeys.METADATA)
        keys(spec, specAt, DescriptorKeys.SPEC)

        val aliasesAt = specAt.key("aliases")
        val aliases = spec.list("aliases", specAt, DescriptorLimits.MAX_ALIASES).mapIndexed { index, element ->
            val at = aliasesAt.index(index)
            element.primitive(at).also { if (!ALIAS.matches(it)) fail(at, Code.NOT_ALIAS) }
        }
        unique(aliases, aliasesAt)
        val columns = columns(spec, specAt)
        val health = health(spec, specAt)
        val relationsAt = specAt.key("relations")
        val relations = spec.list("relations", specAt, DescriptorLimits.MAX_RELATIONS).mapIndexed { index, element ->
            relation(element.obj(relationsAt.index(index)), relationsAt.index(index))
        }
        unique(relations.map { it.name }, relationsAt, "name")
        val sections = sections(spec, specAt)
        val drill = spec["drill"]?.let { drill(it, specAt.key("drill")) }
        val actionsAt = specAt.key("actions")
        val actions = actions(spec.list("actions", specAt, DescriptorLimits.MAX_ACTIONS), actionsAt, kind)

        return ResourceDescriptor(
            name = descriptorName,
            match = kind,
            origin = origin,
            versions = versions,
            aliases = aliases,
            columns = columns,
            health = health,
            relations = relations,
            sections = sections,
            drill = drill,
            actions = if (origin == DescriptorOrigin.BUILT_IN) actions else emptyList(),
            // An imported descriptor's actions are checked like any other and kept as data that cannot run.
            inertActions = if (origin == DescriptorOrigin.USER) actions.map(::inert) else emptyList(),
        )
    }

    private var versions: Set<String> = emptySet()

    private fun match(json: JsonObject, at: At): GroupKind {
        val group = group(json, at)
        val kind = kind(json, at)
        val versionsAt = at.key("versions")
        versions = json.list("versions", at, DescriptorLimits.MAX_VERSIONS).mapIndexed { index, element ->
            element.primitive(versionsAt.index(index)).also { if (!VERSION.matches(it)) fail(versionsAt.index(index), Code.NOT_VERSION) }
        }.also { unique(it, versionsAt) }.toSet()
        if (json["versions"] != null && versions.isEmpty()) fail(versionsAt, Code.NO_VERSIONS)
        val groupKind = GroupKind(group, kind)
        // `core`, `Core` and `""` are the same group, and kinds compare without case here: no spelling reaches a Secret.
        if (groupKind.isCore && groupKind.kind.equals(GroupKind.SECRET.kind, ignoreCase = true)) {
            fail(at, Code.SECRET_MATCH)
        }
        match = groupKind
        keys(json, at, DescriptorKeys.MATCH)
        return groupKind
    }

    /**
     * An API group: `""` or `core` for the core group, else a DNS name of at most 253 characters, so neither a
     * long text nor an invisible character reaches a problem, the catalog or a request (A1 review, M2).
     */
    private fun group(json: JsonObject, at: At): String {
        val group = json.text("group", at) ?: fail(at.key("group"), Code.REQUIRED_GROUP)
        // Case carries no meaning in a DNS name; GroupKind lowers it and reads `core` as "". ASCII first, so no sign that
        // lowers to a letter (the Kelvin sign to k) passes as one.
        if (group != "" && !(group.all { it.code < 0x80 } && NAME.matches(group.lowercase()))) fail(at.key("group"), Code.NOT_GROUP)
        return group
    }

    /** A kind: a visible name of at most 63 characters, letters and digits only, starting with a letter, not a list. */
    private fun kind(json: JsonObject, at: At): String {
        val kindAt = at.key("kind")
        val kind = json.text("kind", at) ?: fail(kindAt, Code.REQUIRED)
        Texts.nameProblem(kind, max = MAX_KIND)?.let { fail(kindAt, it) }
        if (!kind[0].isAsciiLetter() || !kind.all { it.isAsciiLetter() || it in '0'..'9' }) fail(kindAt, Code.NOT_KIND)
        // `List` and the `<Kind>List` kinds wrap other objects, a Secret among them (A1 review, L4).
        if (kind.endsWith(LIST)) fail(kindAt, Code.LIST_KIND)
        return kind
    }

    private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

    private fun columns(spec: JsonObject, specAt: At): List<ColumnSpec> {
        val at = specAt.key("columns")
        val columns = spec.list("columns", specAt, DescriptorLimits.MAX_COLUMNS).mapIndexed { index, element ->
            column(element.obj(at.index(index)), at.index(index))
        }
        unique(columns.map { it.name }, at, "name")
        unique(columns.map { it.replaces }, at, "replaces")
        val primaries = columns.withIndex().filter { it.value.primary }
        if (primaries.size > 1) fail(at.index(primaries[1].index).key("primary"), Code.ONE_PRIMARY)
        return columns
    }

    private fun column(json: JsonObject, at: At): ColumnSpec {
        keys(json, at, DescriptorKeys.COLUMN)
        return ColumnSpec(
            name = displayName(json, "name", at),
            path = path(json, "path", at),
            format = format(json, at),
            replaces = json.text("replaces", at)?.also { replaced ->
                Texts.nameProblem(replaced)?.let { fail(at.key("replaces"), it) }
            },
            primary = json.boolean("primary", at) ?: false,
        )
    }

    private fun format(json: JsonObject, at: At): ColumnFormat = json.text("as", at)?.let { value ->
        ColumnFormat.entries.firstOrNull { it.name.lowercase() == value }
            ?: fail(at.key("as"), Code.UNKNOWN_VALUE, DescriptorKeys.FORMATS.joinToString())
    } ?: ColumnFormat.TEXT

    private fun health(spec: JsonObject, specAt: At): List<HealthRule> {
        val at = specAt.key("health")
        val json = spec.mapping("health", specAt) ?: return emptyList()
        keys(json, at, DescriptorKeys.HEALTH)
        val rules = json.map { (key, value) -> HealthRule(HEALTH_STATES.getValue(key), condition(value.obj(at.key(key)), at.key(key))) }
        // Evaluation order is fixed, whatever the order in the file: the state that needs attention first wins.
        return rules.sortedByDescending { it.state.evaluationRank }
    }

    private fun condition(json: JsonObject, at: At): Condition {
        if (++conditions > DescriptorLimits.MAX_CONDITIONS) fail(at, Code.TOO_MANY_CONDITIONS, "${DescriptorLimits.MAX_CONDITIONS}")
        keys(json, at, DescriptorKeys.CONDITION)
        val operators = OPERATORS.filter { it in json }
        if (operators.size != 1) fail(at, Code.EXACTLY_ONE_OF, OPERATORS.joinToString())
        val operator = operators.single()
        if (operator == "allOf" || operator == "anyOf") {
            if ("path" in json) fail(at.key("path"), Code.PATH_NOT_WITH, operator)
            val list = conditions(json.getValue(operator), at.key(operator))
            return if (operator == "allOf") Condition.AllOf(list) else Condition.AnyOf(list)
        }
        val path = path(json, "path", at)
        val valueAt = at.key(operator)
        val value = json.getValue(operator)
        return when (operator) {
            "equals" -> Condition.Equals(path, value.primitive(valueAt))
            "notEquals" -> Condition.NotEquals(path, value.primitive(valueAt))
            "exists" -> Condition.Exists(path, value.booleanValue(valueAt))
            "within" -> Condition.Within(path, duration(value, valueAt))
            "notWithin" -> Condition.NotWithin(path, duration(value, valueAt))
            else -> {
                val values = value.array(valueAt)
                if (values.isEmpty() || values.size > DescriptorLimits.MAX_IN_VALUES) {
                    fail(valueAt, Code.COUNT_RANGE, "1", "${DescriptorLimits.MAX_IN_VALUES}")
                }
                Condition.In(path, values.mapIndexed { index, element -> element.primitive(valueAt.index(index)) }.toSet())
            }
        }
    }

    /** Whole seconds, minutes, hours or days: `0s`, `90m`, `360h`, `15d`, at most [MAX_DURATION_DAYS] days. */
    private fun duration(value: JsonElement, at: At): Duration {
        val text = value.primitive(at)
        val match = DURATION.matchEntire(text) ?: fail(at, Code.NOT_DURATION)
        val amount = match.groupValues[1].toLong()
        val duration = when (match.groupValues[2]) {
            "s" -> amount.seconds
            "m" -> amount.minutes
            "h" -> amount.hours
            else -> amount.days
        }
        if (duration > MAX_DURATION_DAYS.days) fail(at, Code.NOT_DURATION)
        return duration
    }

    private fun conditions(list: JsonElement, at: At): List<Condition> {
        val array = list.array(at)
        if (array.isEmpty()) fail(at, Code.AT_LEAST_ONE)
        return array.mapIndexed { index, element -> condition(element.obj(at.index(index)), at.index(index)) }
    }

    private fun relation(json: JsonObject, at: At): RelationSpec {
        keys(json, at, DescriptorKeys.RELATION)
        val name = displayName(json, "name", at)
        val shapes = RELATION_SHAPES.filter { it in json }
        if (shapes.size != 1) fail(at, Code.EXACTLY_ONE_OF, RELATION_SHAPES.joinToString(", "))
        val path = path(json, shapes.single(), at)
        val source = when (shapes.single()) {
            "ref" -> RelationSource.Ref(path)
            "refs" -> RelationSource.Refs(path)
            "byName" -> RelationSource.ByName(path, suffix(json, at))
            else -> RelationSource.FluxInventory(path)
        }
        // The kinds the references may name, declared: a kind the cluster's data names is matched against them only.
        val kindsAt = at.key("kinds")
        if ("kinds" !in json) fail(kindsAt, Code.REQUIRED)
        val kinds = json.list("kinds", at, DescriptorLimits.MAX_RELATION_KINDS).mapIndexed { index, element ->
            val kindAt = kindsAt.index(index)
            val kindJson = element.obj(kindAt)
            keys(kindJson, kindAt, DescriptorKeys.RELATION_KIND)
            GroupKind(group(kindJson, kindAt), kind(kindJson, kindAt))
        }
        if (kinds.isEmpty()) fail(kindsAt, Code.AT_LEAST_ONE)
        // A bare name says no kind: the relation's one declared kind is the only one it can be.
        if (source is RelationSource.ByName && kinds.size > 1) fail(kindsAt, Code.TOO_MANY, "1")
        if ("suffix" in json && source !is RelationSource.ByName) fail(at.key("suffix"), Code.NOT_ALLOWED_FOR, shapes.single())
        unique(kinds.map { it.toString() }, kindsAt)
        // The kind of a reference that names none, as cert-manager reads an issuerRef without a kind as an Issuer: one of
        // the declared kinds, and only for the shapes that read a reference's kind.
        val defaultKindAt = at.key("defaultKind")
        val defaultKind = json["defaultKind"]?.let { element ->
            if (source is RelationSource.ByName || source is RelationSource.FluxInventory) {
                fail(defaultKindAt, Code.NOT_ALLOWED_FOR, shapes.single())
            }
            val kindJson = element.obj(defaultKindAt)
            keys(kindJson, defaultKindAt, DescriptorKeys.RELATION_KIND)
            GroupKind(group(kindJson, defaultKindAt), kind(kindJson, defaultKindAt))
        }
        if (defaultKind != null && defaultKind !in kinds) fail(defaultKindAt, Code.NOT_A_DECLARED_KIND)
        return RelationSpec(name, source, kinds, defaultKind)
    }

    private fun sections(spec: JsonObject, specAt: At): List<SectionSpec> {
        val at = specAt.key("sections")
        val sections = spec.list("sections", specAt, DescriptorLimits.MAX_SECTIONS).mapIndexed { index, element ->
            val sectionAt = at.index(index)
            val json = element.obj(sectionAt)
            keys(json, sectionAt, DescriptorKeys.SECTION)
            val name = displayName(json, "name", sectionAt)
            val fieldsAt = sectionAt.key("fields")
            if ("fields" !in json) fail(fieldsAt, Code.REQUIRED)
            val fields = json.list("fields", sectionAt, DescriptorLimits.MAX_SECTION_FIELDS).mapIndexed { fieldIndex, field ->
                val fieldAt = fieldsAt.index(fieldIndex)
                val fieldJson = field.obj(fieldAt)
                keys(fieldJson, fieldAt, DescriptorKeys.SECTION_FIELD)
                SectionFieldSpec(displayName(fieldJson, "label", fieldAt), path(fieldJson, "path", fieldAt), format(fieldJson, fieldAt))
            }
            if (fields.isEmpty()) fail(fieldsAt, Code.AT_LEAST_ONE)
            unique(fields.map { it.label }, fieldsAt, "label")
            SectionSpec(name, fields)
        }
        unique(sections.map { it.name }, at, "name")
        return sections
    }

    private fun drill(value: JsonElement, at: At): DescriptorDrill {
        if (value is JsonPrimitive) {
            return when (value.primitive(at)) {
                "pods" -> DescriptorDrill.Fixed(DrillTarget.PodsBySelector)
                "jobs" -> DescriptorDrill.Fixed(DrillTarget.OwnedJobs)
                "managedObjects" -> DescriptorDrill.Fixed(DrillTarget.ManagedObjects)
                "none" -> DescriptorDrill.Fixed(DrillTarget.None)
                else -> fail(at, Code.UNKNOWN_VALUE, "pods, jobs, managedObjects, none, podsByLabel, inventory, ownedBy")
            }
        }
        val json = value.obj(at)
        keys(json, at, DescriptorKeys.DRILL)
        if (json.size != 1) fail(at, Code.EXACTLY_ONE_OF, "podsByLabel, inventory, ownedBy")
        return when (json.keys.single()) {
            "podsByLabel" -> DescriptorDrill.PodsByLabel(path(json, "podsByLabel", at))
            "inventory" -> DescriptorDrill.Inventory(path(json, "inventory", at))
            else -> {
                val ownedAt = at.key("ownedBy")
                val owned = json.getValue("ownedBy").obj(ownedAt)
                keys(owned, ownedAt, DescriptorKeys.OWNED_BY)
                DescriptorDrill.OwnedBy(GroupKind(group(owned, ownedAt), kind(owned, ownedAt)))
            }
        }
    }

    private fun actions(elements: List<JsonElement>, at: At, match: GroupKind): List<ActionSpec> {
        val actions = elements.mapIndexed { index, element -> action(element.obj(at.index(index)), at.index(index), match) }
        val duplicate = actions.withIndex().groupBy { it.value.id }.values.firstOrNull { it.size > 1 }
        if (duplicate != null) fail(at.index(duplicate[1].index).key("id"), Code.DUPLICATE)
        return actions
    }

    private fun action(json: JsonObject, at: At, match: GroupKind): ActionSpec {
        keys(json, at, DescriptorKeys.ACTION)
        val idAt = at.key("id")
        val id = json.text("id", at) ?: fail(idAt, Code.REQUIRED)
        if (!ACTION_ID.matches(id)) fail(idAt, Code.NOT_ACTION_ID)
        val label = displayName(json, "label", at, MAX_LABEL)
        val callAt = at.key("call")
        val call = json.mapping("call", at) ?: fail(callAt, Code.REQUIRED)
        keys(call, callAt, DescriptorKeys.CALL)
        val verb = call.text("verb", callAt)?.let { value ->
            ApiCallSpec.Verb.entries.firstOrNull { it.name.lowercase() == value }
                ?: fail(callAt.key("verb"), Code.UNKNOWN_VALUE, "patch, create, delete")
        } ?: fail(callAt.key("verb"), Code.REQUIRED)
        val patchType = call.text("type", callAt)?.let { value ->
            PatchType.entries.firstOrNull { it.name.lowercase() == value }
                ?: fail(callAt.key("type"), Code.UNKNOWN_VALUE, "merge, json, strategic")
        }
        if (verb == ApiCallSpec.Verb.PATCH && patchType == null) fail(callAt.key("type"), Code.REQUIRED_FOR, "patch")
        if (verb != ApiCallSpec.Verb.PATCH && patchType != null) fail(callAt.key("type"), Code.ONLY_FOR_PATCH)
        val subresource = call.text("subresource", callAt)
        if (subresource != null) {
            if (subresource !in ApiCallSpec.ALLOWED_SUBRESOURCES) {
                fail(callAt.key("subresource"), Code.UNKNOWN_VALUE, ApiCallSpec.ALLOWED_SUBRESOURCES.joinToString())
            }
            if (verb != ApiCallSpec.Verb.PATCH) fail(callAt.key("subresource"), Code.ONLY_FOR_PATCH)
        }
        val targetAt = at.key("target")
        val target = json.mapping("target", at)?.let { target(it, targetAt) }
        // No action writes a kind that grants rights or holds credentials: not as a create's target, not as the matched
        // kind a patch or a delete writes (0.5 design, section 5). The domain and the guard refuse it again.
        if ((target?.groupKind ?: match) in RiskClassifier.grantKinds) fail(if (target != null) targetAt else at, Code.GRANTS_RIGHTS)
        // Nor a kind that changes how the cluster works for everyone: a webhook, an admission policy, an APIService, a CRD, a
        // CSR (0.5 A4a review).
        if (RiskClassifier.controlsTheCluster(target?.groupKind ?: match)) {
            fail(if (target != null) targetAt else at, Code.CONTROLS_THE_CLUSTER)
        }
        when {
            verb == ApiCallSpec.Verb.CREATE && target == null -> fail(targetAt, Code.REQUIRED_FOR, "create")
            verb != ApiCallSpec.Verb.CREATE && target != null && target.groupKind != match ->
                fail(targetAt, Code.TARGET_NOT_MATCH, verb.name.lowercase())
        }
        val risk = json.text("risk", at)?.let { value ->
            when (value) {
                "T1" -> RiskTier.T1_REVERSIBLE
                "T2" -> RiskTier.T2_DESTRUCTIVE_SMALL
                "T3" -> RiskTier.T3_DESTRUCTIVE_WIDE
                else -> fail(at.key("risk"), Code.RISK)
            }
        }
        val bodyAt = at.key("body")
        val body = json["body"]
        if (verb == ApiCallSpec.Verb.DELETE && body != null) fail(bodyAt, Code.NOT_ALLOWED_FOR, "delete")
        if (verb != ApiCallSpec.Verb.DELETE) {
            if (body == null || body is JsonNull) fail(bodyAt, Code.REQUIRED_FOR, verb.name.lowercase())
            checkBody(body, verb, patchType, target, bodyAt)
        }
        return ActionSpec(
            id = id,
            label = label,
            call = ApiCallSpec(verb, patchType, subresource),
            whenCondition = json.mapping("when", at)?.let { condition(it, at.key("when")) }
                ?: if ("when" in json) fail(at.key("when"), Code.NOT_MAPPING) else null,
            target = target,
            risk = risk,
            body = body,
        )
    }

    private fun inert(action: ActionSpec): InertAction {
        val call = action.call
        val head = listOfNotNull(
            call.verb.name,
            call.patchType?.name?.lowercase(),
            call.subresource,
            action.target?.let { "${it.apiVersion} ${it.groupKind.kind}" },
        ).joinToString(" ")
        return InertAction(action.id, action.bodyTemplate?.let { "$head: $it" } ?: head)
    }

    private fun target(json: JsonObject, at: At): TargetKind {
        keys(json, at, DescriptorKeys.TARGET)
        val group = group(json, at)
        val targetVersion = json.text("version", at) ?: fail(at.key("version"), Code.REQUIRED)
        if (!VERSION.matches(targetVersion)) fail(at.key("version"), Code.NOT_VERSION)
        val kind = kind(json, at)
        val groupKind = GroupKind(group, kind)
        if (groupKind.isCore && groupKind.kind.equals(GroupKind.SECRET.kind, ignoreCase = true)) fail(at, Code.SECRET_TARGET)
        val clusterScoped = when (json.text("scope", at)) {
            null, "Namespaced" -> false
            "Cluster" -> true
            else -> fail(at.key("scope"), Code.UNKNOWN_VALUE, "Namespaced, Cluster")
        }
        return TargetKind(groupKind, targetVersion, clusterScoped)
    }

    private fun checkBody(body: JsonElement, verb: ApiCallSpec.Verb, patchType: PatchType?, target: TargetKind?, at: At) {
        when {
            patchType == PatchType.JSON -> checkJsonPatch(body.array(at), at)
            verb == ApiCallSpec.Verb.CREATE -> {
                val json = body.obj(at)
                checkTemplate(json, at)
                val expected = target!!
                if (json.text("apiVersion", at) != expected.apiVersion) fail(at.key("apiVersion"), Code.AS_IN_TARGET, expected.apiVersion)
                if (json.text("kind", at) != expected.groupKind.kind) fail(at.key("kind"), Code.AS_IN_TARGET, expected.groupKind.kind)
                // A cluster-scoped object has no namespace: one in the body is a mistake the server would refuse late.
                val metadata = json["metadata"] as? JsonObject
                if (expected.clusterScoped && metadata != null && "namespace" in metadata) {
                    fail(at.key("metadata").key("namespace"), Code.NAMESPACE_ON_CLUSTER_KIND)
                }
            }
            else -> checkTemplate(body.obj(at), at)
        }
    }

    private fun checkJsonPatch(operations: JsonArray, at: At) {
        if (operations.isEmpty() || operations.size > DescriptorLimits.MAX_JSON_PATCH_OPERATIONS) {
            fail(at, Code.COUNT_RANGE, "1", "${DescriptorLimits.MAX_JSON_PATCH_OPERATIONS}")
        }
        operations.forEachIndexed { index, element ->
            val opAt = at.index(index)
            val operation = element.obj(opAt)
            keys(operation, opAt, DescriptorKeys.JSON_PATCH_OPERATION)
            val op = operation.text("op", opAt) ?: fail(opAt.key("op"), Code.REQUIRED)
            val path = operation.text("path", opAt) ?: fail(opAt.key("path"), Code.REQUIRED)
            // The location and the kind of change are what review approves. They must be literal.
            if (Templates.hasPlaceholder(op)) fail(opAt.key("op"), Code.PLACEHOLDER_NOT_ALLOWED)
            if (Templates.hasPlaceholder(path)) fail(opAt.key("path"), Code.PLACEHOLDER_NOT_ALLOWED)
            if (op !in JSON_PATCH_OPERATIONS) fail(opAt.key("op"), Code.UNKNOWN_VALUE, JSON_PATCH_OPERATIONS.joinToString())
            if (JsonPointer.decode(path) == null) fail(opAt.key("path"), Code.NOT_JSON_POINTER)
            val value = operation["value"]
            if (op == "remove" && value != null) fail(opAt.key("value"), Code.NOT_ALLOWED_FOR, "remove")
            if (op != "remove" && value == null) fail(opAt.key("value"), Code.REQUIRED_FOR, op)
            value?.let { checkTemplate(it, opAt.key("value")) }
        }
    }

    /** Placeholders only in string values, never in keys, and only the fixed variables. */
    private fun checkTemplate(element: JsonElement, at: At) {
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                if (Templates.hasPlaceholder(key)) fail(at.key(key), Code.PLACEHOLDER_NOT_ALLOWED)
                checkTemplate(value, at.key(key))
            }
            is JsonArray -> element.forEachIndexed { index, value -> checkTemplate(value, at.index(index)) }
            is JsonNull -> Unit
            is JsonPrimitive -> if (element.isString) Templates.problem(element.content)?.let { fail(at, it) }
        }
    }

    private fun path(json: JsonObject, key: String, at: At): JsonPath {
        val pathAt = at.key(key)
        val expression = json.text(key, at) ?: fail(pathAt, Code.REQUIRED)
        if (expression.length > DescriptorLimits.MAX_PATH_LENGTH) fail(pathAt, Code.TOO_LONG, "${DescriptorLimits.MAX_PATH_LENGTH}")
        return try {
            JsonPath.parse(expression)
        } catch (problem: JsonPathException) {
            fail(pathAt, problem.why)
        }
    }

    /**
     * A `byName` relation's fixed end of the name: lower case letters, digits, `-` and `.`, at most 63, so the name read
     * and the suffix together are still checked as one object name when the object is read. Empty when there is none.
     */
    private fun suffix(json: JsonObject, at: At): String {
        if ("suffix" !in json) return ""
        val suffixAt = at.key("suffix")
        val suffix = json.text("suffix", at) ?: fail(suffixAt, Code.REQUIRED)
        if (!SUFFIX.matches(suffix)) fail(suffixAt, Code.NOT_NAME_SUFFIX)
        return suffix
    }

    private fun displayName(json: JsonObject, key: String, at: At, max: Int = Texts.MAX_NAME): String {
        val name = json.text(key, at) ?: fail(at.key(key), Code.REQUIRED)
        Texts.nameProblem(name, max)?.let { fail(at.key(key), it) }
        return name
    }

    /** Refuses the first value that repeats an earlier one, at its own entry (and [key] in it); nulls are skipped. */
    private fun unique(values: List<String?>, at: At, key: String? = null) {
        val seen = HashSet<String>()
        values.forEachIndexed { index, value ->
            if (value != null && !seen.add(value)) fail(at.index(index).let { if (key == null) it else it.key(key) }, Code.DUPLICATE)
        }
    }

    /** The first key of [json] that [place] does not know, refused at its own line. */
    private fun keys(json: JsonObject, at: At, place: String) {
        val known = DescriptorKeys.TABLE.getValue(place)
        val unknown = json.keys.firstOrNull { it !in known } ?: return
        fail(at.key(unknown), Code.UNKNOWN_FIELD, known.joinToString())
    }

    /** Iterative, so a tree too deep for recursion is reported instead of overflowing the stack. */
    private fun checkDepth(root: JsonElement) {
        val stack = ArrayDeque<Pair<JsonElement, Int>>()
        stack.addLast(root to 1)
        while (stack.isNotEmpty()) {
            val (element, depth) = stack.removeLast()
            if (depth > DescriptorLimits.MAX_DEPTH) throw DescriptorException(null, Why(Code.TOO_DEEP, "${DescriptorLimits.MAX_DEPTH}"))
            when (element) {
                is JsonObject -> element.values.forEach { stack.addLast(it to depth + 1) }
                is JsonArray -> element.forEach { stack.addLast(it to depth + 1) }
                else -> Unit
            }
        }
    }

    private fun fail(at: At, why: Why): Nothing = throw DescriptorException(at.field, why, DescriptorLoader.lineAt(lines, at.pointer))

    private fun fail(at: At, code: Code, vararg args: String): Nothing = fail(at, Why(code, args.toList()))

    /** A plain value of [key] as text, null when missing or null; a mapping or a list there is refused. */
    private fun JsonObject.text(key: String, at: At): String? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        return value.primitive(at.key(key))
    }

    private fun JsonObject.mapping(key: String, at: At): JsonObject? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        return value.obj(at.key(key))
    }

    private fun JsonObject.boolean(key: String, at: At): Boolean? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        return value.booleanValue(at.key(key))
    }

    private fun JsonObject.list(key: String, at: At, max: Int): List<JsonElement> {
        val value = this[key] ?: return emptyList()
        if (value is JsonNull) return emptyList()
        val list = value.array(at.key(key))
        if (list.size > max) fail(at.key(key), Code.TOO_MANY, "$max")
        return list
    }

    private fun JsonElement.obj(at: At): JsonObject = this as? JsonObject ?: fail(at, Code.NOT_MAPPING)

    private fun JsonElement.array(at: At): JsonArray = this as? JsonArray ?: fail(at, Code.NOT_LIST)

    private fun JsonElement.primitive(at: At): String =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: fail(at, Code.NOT_PLAIN)

    /** `true` or `false`, as a boolean or as that exact text; anything else is refused, never read as false. */
    private fun JsonElement.booleanValue(at: At): Boolean = when ((this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content) {
        "true" -> true
        "false" -> false
        else -> fail(at, Code.NOT_BOOLEAN)
    }

    private val HealthState.evaluationRank: Int
        get() = when (this) {
            HealthState.SUSPENDED -> 5
            HealthState.FAILED -> 4
            HealthState.PROGRESSING -> 3
            HealthState.WARNING -> 2
            HealthState.HEALTHY -> 1
            HealthState.UNKNOWN -> 0
        }

    companion object {
        const val API_VERSION = "descriptors.pock8s.johnnycube.github.io/v1alpha1"
        const val KIND = "ResourceDescriptor"

        private val NAME = Regex("^[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])?$")
        private val ALIAS = Regex("^[a-z][a-z0-9-]{0,31}$")
        private val ACTION_ID = Regex("^[a-z][a-z0-9-]{0,62}$")
        private val VERSION = Regex("^v[0-9]+((alpha|beta)[0-9]+)?$")
        private val JSON_PATCH_OPERATIONS = setOf("add", "remove", "replace", "test")
        private val OPERATORS = listOf("equals", "notEquals", "exists", "in", "within", "notWithin", "allOf", "anyOf")
        private val RELATION_SHAPES = listOf("ref", "refs", "byName", "fluxInventory")

        /** A `byName` relation's suffix: the end of an object name, never a placeholder, a `/` or a space. */
        private val SUFFIX = Regex("^[a-z0-9.-]{1,63}$")
        private val DURATION = Regex("^(0|[1-9][0-9]{0,5})([smhd])$")
        private const val MAX_DURATION_DAYS = 3660
        private const val MAX_LABEL = 64
        private const val MAX_KIND = 63
        private const val LIST = "List"

        val HEALTH_STATES: Map<String, HealthState> = mapOf(
            "suspended" to HealthState.SUSPENDED,
            "paused" to HealthState.SUSPENDED,
            "failed" to HealthState.FAILED,
            "progressing" to HealthState.PROGRESSING,
            "warning" to HealthState.WARNING,
            "healthy" to HealthState.HEALTHY,
        )

        /** For tests and callers with a tree and no lines. */
        fun parse(root: JsonObject, origin: DescriptorOrigin): ResourceDescriptor = DescriptorParser().read(root, origin)
    }
}
