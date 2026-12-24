package io.github.johnnycube.pock8s.ui.text

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics

/**
 * Marks a text that may be a secret and is on screen because the user asked for it (a Secret's shown value, a Helm release's
 * values): one node under the platform's rule for passwords, read only when the user moves to it and never announced. On
 * Android 14 and later only services that declare themselves accessibility tools, as TalkBack does, get it at all.
 */
fun Modifier.sensitiveValue(): Modifier = semantics(mergeDescendants = true) {
    password()
    isSensitiveData = true
}
