package io.github.johnnycube.pock8s.ui.access

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.johnnycube.pock8s.domain.rbac.KubectlCommand
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.copy_check
import io.github.johnnycube.pock8s.ui.resources.copy_check_for_admin
import io.github.johnnycube.pock8s.ui.resources.copy_check_for_admin_of
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * A command the app offers to copy, as every screen shows it: whole, because Copy copies all of it and what is pasted
 * into a shell must be readable first, and breaking at spaces only, because a line that ends inside `--as-group=ops`
 * reads as two words. [KubectlCommand] builds no command longer than what is shown here.
 *
 * Its words are the cluster's, so it is drawn as untrusted text like everything else from there.
 */
@Composable
fun CommandText(command: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    WholeUntrustedText(
        command,
        modifier,
        style = Pock8sTheme.type.monoSmall,
        color = color,
        maxLength = KubectlCommand.MAX_LENGTH,
        breakAtSpacesOnly = true,
    )
}

/**
 * The label of the button that copies a `kubectl auth can-i … --as` line. The line is a check for the cluster admin to
 * run, not a command for the user, and the label says so; "Copy command" read as "the command of this action" next to
 * "Copy kubectl command".
 *
 * [short] is for a button beside a permission in a row, where the full label would cost the permission a line on a
 * phone: it shows "Copy check", and screen readers still hear the full label. [of] is what the check is for, said after it
 * where several stand below each other.
 */
@Composable
fun CopyCheckLabel(short: Boolean = false, of: String? = null) {
    val label = stringResource(Res.string.copy_check_for_admin)
    val full = if (of == null) label else stringResource(Res.string.copy_check_for_admin_of, label, of)
    if (short) {
        Text(stringResource(Res.string.copy_check), Modifier.semantics { contentDescription = full })
    } else {
        Text(full)
    }
}
