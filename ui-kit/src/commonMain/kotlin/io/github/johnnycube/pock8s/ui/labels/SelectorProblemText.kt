package io.github.johnnycube.pock8s.ui.labels

import androidx.compose.runtime.Composable
import io.github.johnnycube.pock8s.domain.model.KeyProblem
import io.github.johnnycube.pock8s.domain.model.SelectorPart
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.model.ValueProblem
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.selector_empty
import io.github.johnnycube.pock8s.ui.resources.selector_expected_end
import io.github.johnnycube.pock8s.ui.resources.selector_expected_found
import io.github.johnnycube.pock8s.ui.resources.selector_key_name_characters
import io.github.johnnycube.pock8s.ui.resources.selector_key_name_empty
import io.github.johnnycube.pock8s.ui.resources.selector_key_name_too_long
import io.github.johnnycube.pock8s.ui.resources.selector_key_prefix_characters
import io.github.johnnycube.pock8s.ui.resources.selector_key_prefix_empty
import io.github.johnnycube.pock8s.ui.resources.selector_key_prefix_too_long
import io.github.johnnycube.pock8s.ui.resources.selector_key_slashes
import io.github.johnnycube.pock8s.ui.resources.selector_more_than_one
import io.github.johnnycube.pock8s.ui.resources.selector_not_an_integer
import io.github.johnnycube.pock8s.ui.resources.selector_part_close
import io.github.johnnycube.pock8s.ui.resources.selector_part_comma
import io.github.johnnycube.pock8s.ui.resources.selector_part_key
import io.github.johnnycube.pock8s.ui.resources.selector_part_open
import io.github.johnnycube.pock8s.ui.resources.selector_part_operator
import io.github.johnnycube.pock8s.ui.resources.selector_part_value
import io.github.johnnycube.pock8s.ui.resources.selector_value_characters
import io.github.johnnycube.pock8s.ui.resources.selector_value_too_long
import org.jetbrains.compose.resources.stringResource

/**
 * Why a typed label selector was refused, in one sentence, the same in the filter field and the palette. The quoted
 * parts are what the user typed or pasted, so the result is drawn with `UntrustedText`.
 */
@Composable
fun selectorProblemText(problem: SelectorProblem): String = when (problem) {
    SelectorProblem.Empty -> stringResource(Res.string.selector_empty)
    SelectorProblem.MoreThanOne -> stringResource(Res.string.selector_more_than_one)
    is SelectorProblem.Expected -> {
        val part = stringResource(
            when (problem.what) {
                SelectorPart.KEY -> Res.string.selector_part_key
                SelectorPart.OPERATOR -> Res.string.selector_part_operator
                SelectorPart.OPEN_PARENTHESIS -> Res.string.selector_part_open
                SelectorPart.VALUE -> Res.string.selector_part_value
                SelectorPart.VALUE_OR_CLOSE -> Res.string.selector_part_close
                SelectorPart.COMMA -> Res.string.selector_part_comma
            },
        )
        problem.found?.let { stringResource(Res.string.selector_expected_found, part, it) }
            ?: stringResource(Res.string.selector_expected_end, part)
    }
    is SelectorProblem.InvalidKey -> stringResource(
        when (problem.reason) {
            KeyProblem.NAME_EMPTY -> Res.string.selector_key_name_empty
            KeyProblem.NAME_TOO_LONG -> Res.string.selector_key_name_too_long
            KeyProblem.NAME_CHARACTERS -> Res.string.selector_key_name_characters
            KeyProblem.PREFIX_EMPTY -> Res.string.selector_key_prefix_empty
            KeyProblem.PREFIX_TOO_LONG -> Res.string.selector_key_prefix_too_long
            KeyProblem.PREFIX_CHARACTERS -> Res.string.selector_key_prefix_characters
            KeyProblem.SLASHES -> Res.string.selector_key_slashes
        },
        problem.key,
    )
    is SelectorProblem.InvalidValue -> stringResource(
        when (problem.reason) {
            ValueProblem.TOO_LONG -> Res.string.selector_value_too_long
            ValueProblem.CHARACTERS -> Res.string.selector_value_characters
        },
        problem.value,
    )
    is SelectorProblem.NotAnInteger -> stringResource(Res.string.selector_not_an_integer, problem.value)
}
