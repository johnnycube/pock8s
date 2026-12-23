package io.github.johnnycube.pock8s.ui.descriptor

import androidx.compose.runtime.Composable
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_as_in_target
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_at_least_one
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_controls_the_cluster
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_could_not_read
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_count_range
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_document_not_mapping
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_duplicate
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_exactly_one_of
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_grants_rights
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_json_syntax
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_line
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_list_kind
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_malformed_placeholder
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_must_be
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_must_be_found
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_name_empty
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_name_hidden_characters
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_name_spaces
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_name_too_long
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_namespace_on_cluster_kind
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_no_versions
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_a_declared_kind
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_action_id
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_alias
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_allowed_for
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_boolean
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_dns_name
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_duration
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_group
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_json_pointer
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_kind
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_list
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_mapping
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_name_suffix
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_plain
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_not_version
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_one_primary
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_only_for_patch
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_descent
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_empty
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_empty_key
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_filter_at
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_filter_field
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_filter_form
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_filter_no_value
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_filter_value
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_missing_bracket
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_nested_filter
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_not_with
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_selector
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_unexpected
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_path_wildcards
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_placeholder_not_allowed
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_required
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_required_for
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_required_group
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_risk
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_secret_match
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_secret_target
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_target_not_match
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_text_invalid_character
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_text_too_large
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_too_deep
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_too_large_read
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_too_long
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_too_many
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_too_many_conditions
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_unknown_field
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_unknown_value
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_unknown_variable
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_yaml_duplicate_key
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_yaml_invalid_value
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_yaml_limit
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_yaml_syntax
import io.github.johnnycube.pock8s.ui.resources.descriptor_problem_yaml_unsupported
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A descriptor's problem in the screen's words: `line 12: spec.columns[1].as: is unknown. Use text, status, flag, age,
 * number`. The domain and the engine hold a code and its arguments only (A1 review, M4); the words are here. The field
 * and the arguments may hold the file's text (quoted, at most 40 characters), so show the result through `UntrustedText`.
 */
@Composable
fun descriptorProblemText(problem: DescriptorProblem): String {
    val reason = stringResource(descriptorProblemWords(problem.code), *problem.args.toTypedArray())
    val line = problem.line?.let { stringResource(Res.string.descriptor_problem_line, it) }
    return listOfNotNull(line, problem.field, reason).joinToString(": ")
}

internal fun descriptorProblemWords(code: Code): StringResource = when (code) {
    Code.TEXT_TOO_LARGE -> Res.string.descriptor_problem_text_too_large
    Code.TEXT_INVALID_CHARACTER -> Res.string.descriptor_problem_text_invalid_character
    Code.YAML_SYNTAX -> Res.string.descriptor_problem_yaml_syntax
    Code.YAML_LIMIT -> Res.string.descriptor_problem_yaml_limit
    Code.YAML_DUPLICATE_KEY -> Res.string.descriptor_problem_yaml_duplicate_key
    Code.YAML_UNSUPPORTED -> Res.string.descriptor_problem_yaml_unsupported
    Code.YAML_INVALID_VALUE -> Res.string.descriptor_problem_yaml_invalid_value
    Code.JSON_SYNTAX -> Res.string.descriptor_problem_json_syntax
    Code.DOCUMENT_NOT_MAPPING -> Res.string.descriptor_problem_document_not_mapping
    Code.TOO_LARGE_READ -> Res.string.descriptor_problem_too_large_read
    Code.TOO_DEEP -> Res.string.descriptor_problem_too_deep
    Code.COULD_NOT_READ -> Res.string.descriptor_problem_could_not_read
    Code.REQUIRED -> Res.string.descriptor_problem_required
    Code.REQUIRED_GROUP -> Res.string.descriptor_problem_required_group
    Code.MUST_BE -> Res.string.descriptor_problem_must_be
    Code.MUST_BE_FOUND -> Res.string.descriptor_problem_must_be_found
    Code.NOT_DNS_NAME -> Res.string.descriptor_problem_not_dns_name
    Code.NOT_GROUP -> Res.string.descriptor_problem_not_group
    Code.NOT_KIND -> Res.string.descriptor_problem_not_kind
    Code.NOT_A_DECLARED_KIND -> Res.string.descriptor_problem_not_a_declared_kind
    Code.NOT_NAME_SUFFIX -> Res.string.descriptor_problem_not_name_suffix
    Code.NOT_ALIAS -> Res.string.descriptor_problem_not_alias
    Code.NOT_VERSION -> Res.string.descriptor_problem_not_version
    Code.NO_VERSIONS -> Res.string.descriptor_problem_no_versions
    Code.NOT_DURATION -> Res.string.descriptor_problem_not_duration
    Code.SECRET_MATCH -> Res.string.descriptor_problem_secret_match
    Code.SECRET_TARGET -> Res.string.descriptor_problem_secret_target
    Code.GRANTS_RIGHTS -> Res.string.descriptor_problem_grants_rights
    Code.CONTROLS_THE_CLUSTER -> Res.string.descriptor_problem_controls_the_cluster
    Code.NAMESPACE_ON_CLUSTER_KIND -> Res.string.descriptor_problem_namespace_on_cluster_kind
    Code.LIST_KIND -> Res.string.descriptor_problem_list_kind
    Code.UNKNOWN_FIELD -> Res.string.descriptor_problem_unknown_field
    Code.UNKNOWN_VALUE -> Res.string.descriptor_problem_unknown_value
    Code.ONE_PRIMARY -> Res.string.descriptor_problem_one_primary
    Code.TOO_MANY_CONDITIONS -> Res.string.descriptor_problem_too_many_conditions
    Code.EXACTLY_ONE_OF -> Res.string.descriptor_problem_exactly_one_of
    Code.PATH_NOT_WITH -> Res.string.descriptor_problem_path_not_with
    Code.COUNT_RANGE -> Res.string.descriptor_problem_count_range
    Code.AT_LEAST_ONE -> Res.string.descriptor_problem_at_least_one
    Code.TOO_MANY -> Res.string.descriptor_problem_too_many
    Code.DUPLICATE -> Res.string.descriptor_problem_duplicate
    Code.NOT_ACTION_ID -> Res.string.descriptor_problem_not_action_id
    Code.ONLY_FOR_PATCH -> Res.string.descriptor_problem_only_for_patch
    Code.REQUIRED_FOR -> Res.string.descriptor_problem_required_for
    Code.NOT_ALLOWED_FOR -> Res.string.descriptor_problem_not_allowed_for
    Code.TARGET_NOT_MATCH -> Res.string.descriptor_problem_target_not_match
    Code.RISK -> Res.string.descriptor_problem_risk
    Code.AS_IN_TARGET -> Res.string.descriptor_problem_as_in_target
    Code.PLACEHOLDER_NOT_ALLOWED -> Res.string.descriptor_problem_placeholder_not_allowed
    Code.NOT_JSON_POINTER -> Res.string.descriptor_problem_not_json_pointer
    Code.UNKNOWN_VARIABLE -> Res.string.descriptor_problem_unknown_variable
    Code.MALFORMED_PLACEHOLDER -> Res.string.descriptor_problem_malformed_placeholder
    Code.TOO_LONG -> Res.string.descriptor_problem_too_long
    Code.NOT_MAPPING -> Res.string.descriptor_problem_not_mapping
    Code.NOT_LIST -> Res.string.descriptor_problem_not_list
    Code.NOT_PLAIN -> Res.string.descriptor_problem_not_plain
    Code.NOT_BOOLEAN -> Res.string.descriptor_problem_not_boolean
    Code.NAME_EMPTY -> Res.string.descriptor_problem_name_empty
    Code.NAME_SPACES -> Res.string.descriptor_problem_name_spaces
    Code.NAME_HIDDEN_CHARACTERS -> Res.string.descriptor_problem_name_hidden_characters
    Code.NAME_TOO_LONG -> Res.string.descriptor_problem_name_too_long
    Code.PATH_EMPTY -> Res.string.descriptor_problem_path_empty
    Code.PATH_WILDCARDS -> Res.string.descriptor_problem_path_wildcards
    Code.PATH_DESCENT -> Res.string.descriptor_problem_path_descent
    Code.PATH_UNEXPECTED -> Res.string.descriptor_problem_path_unexpected
    Code.PATH_EMPTY_KEY -> Res.string.descriptor_problem_path_empty_key
    Code.PATH_MISSING_BRACKET -> Res.string.descriptor_problem_path_missing_bracket
    Code.PATH_NESTED_FILTER -> Res.string.descriptor_problem_path_nested_filter
    Code.PATH_FILTER_FORM -> Res.string.descriptor_problem_path_filter_form
    Code.PATH_SELECTOR -> Res.string.descriptor_problem_path_selector
    Code.PATH_FILTER_AT -> Res.string.descriptor_problem_path_filter_at
    Code.PATH_FILTER_FIELD -> Res.string.descriptor_problem_path_filter_field
    Code.PATH_FILTER_NO_VALUE -> Res.string.descriptor_problem_path_filter_no_value
    Code.PATH_FILTER_VALUE -> Res.string.descriptor_problem_path_filter_value
}
