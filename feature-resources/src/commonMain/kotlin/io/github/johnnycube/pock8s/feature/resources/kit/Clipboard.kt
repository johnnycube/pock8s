// Stand-in until the design system lands in ui-kit: moves to ui-kit (one clipboard helper for plain text).
package io.github.johnnycube.pock8s.feature.resources.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString

/**
 * Copies plain text. The suspend `Clipboard` API has no common way to build a text entry yet, so this uses the older
 * manager, which every target implements. Callers copy names, commands and masked YAML only, never Secret values.
 */
@Suppress("DEPRECATION")
@Composable
internal fun rememberCopyText(): (String) -> Unit {
    val clipboard = LocalClipboardManager.current
    return remember(clipboard) { { text -> clipboard.setText(AnnotatedString(text)) } }
}
