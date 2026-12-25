package io.github.johnnycube.pock8s.ui.input

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * The name of a field that has a placeholder and no label, for the field's `suffix`. The placeholder names it while it is
 * empty and goes with the first letter; from then on a screen reader reads this name after the typed text. It is not a
 * description of the field itself: Android reads that in place of what was typed.
 */
fun fieldName(name: String, text: String): @Composable () -> Unit = {
    // The slot is always there: Material's field does not take one up that comes with the first letter.
    if (text.isNotEmpty()) Spacer(Modifier.size(1.dp).semantics { contentDescription = name })
}
