package io.github.johnnycube.pock8s.ui.descriptor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.descriptor_broken
import io.github.johnnycube.pock8s.ui.resources.descriptor_built_in
import io.github.johnnycube.pock8s.ui.resources.descriptor_generic_view
import io.github.johnnycube.pock8s.ui.resources.descriptor_in_use
import io.github.johnnycube.pock8s.ui.resources.descriptor_mismatch
import io.github.johnnycube.pock8s.ui.resources.descriptor_mismatch_detail
import io.github.johnnycube.pock8s.ui.resources.descriptor_replaces
import io.github.johnnycube.pock8s.ui.resources.descriptor_yours
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * Which descriptor is at work on a kind (0.5 design, section 6): its name and where it comes from, whether it replaces
 * the built-in one, or why none is used (broken, or written for other versions than the cluster serves) and that the
 * generic view is shown instead. Words carry
 * every state; the glyph only repeats it, so colour is never alone. A descriptor's name, its source and a problem's
 * text are the user's or a file's words and go through [UntrustedText]. Nothing is drawn for [KindComfort.None].
 */
@Composable
fun DescriptorBadge(comfort: KindComfort, modifier: Modifier = Modifier) {
    when (comfort) {
        KindComfort.None -> Unit
        is KindComfort.Applied -> Applied(comfort.entry, modifier)
        is KindComfort.Broken -> Problem(
            state = HealthState.FAILED,
            title = stringResource(Res.string.descriptor_broken),
            name = comfort.descriptor.name,
            detail = descriptorProblemText(comfort.descriptor.problem),
            source = comfort.descriptor.source,
            modifier = modifier,
        )
        is KindComfort.Mismatch -> Problem(
            state = HealthState.WARNING,
            title = stringResource(Res.string.descriptor_mismatch),
            name = comfort.entry.name,
            detail = stringResource(
                Res.string.descriptor_mismatch_detail,
                comfort.entry.versions.sorted().joinToString(", "),
                comfort.served,
            ),
            source = comfort.entry.source,
            modifier = modifier,
        )
    }
}

@Composable
private fun Applied(entry: ComfortEntry, modifier: Modifier) {
    val title = stringResource(Res.string.descriptor_in_use)
    val origin = stringResource(if (entry.origin == DescriptorOrigin.USER) Res.string.descriptor_yours else Res.string.descriptor_built_in)
    Row(
        modifier.semantics(mergeDescendants = true) { stateDescription = title },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            Pock8sIcons.Kind,
            contentDescription = null,
            tint = Pock8sTheme.colors.textMuted,
            modifier = Modifier.size(16.dp.scaledLikeText()),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.text)
                UntrustedText(entry.name, style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.text)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(origin, style = MaterialTheme.typography.labelSmall, color = Pock8sTheme.colors.textMuted)
                UntrustedText(sourceText(entry.source), style = MaterialTheme.typography.labelSmall, color = Pock8sTheme.colors.textMuted)
            }
            entry.replacesBuiltIn?.let { replaced ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(Res.string.descriptor_replaces),
                        style = MaterialTheme.typography.labelSmall,
                        color = Pock8sTheme.colors.textMuted,
                    )
                    UntrustedText(replaced, style = MaterialTheme.typography.labelSmall, color = Pock8sTheme.colors.textMuted)
                }
            }
        }
    }
}

@Composable
private fun Problem(state: HealthState, title: String, name: String?, detail: String, source: String, modifier: Modifier) {
    Row(
        modifier.semantics(mergeDescendants = true) { stateDescription = title },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        StatusGlyph(state)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.text)
                if (name != null) UntrustedText(name, style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.text)
            }
            UntrustedText(sourceText(source), style = MaterialTheme.typography.labelSmall, color = Pock8sTheme.colors.textMuted)
            UntrustedText(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            // Its own line, so no long problem can cut it off: the list below is the generic one (A1 review, L2).
            Text(
                stringResource(Res.string.descriptor_generic_view),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.text,
            )
        }
    }
}

private const val HASH_PREFIX = "sha256:"
private const val HASH_DIGITS = 64
private const val SHOWN_DIGITS = 16

/**
 * A source as the badge shows it. A user's file is named in the catalog by its whole SHA-256, which everything matches
 * on (M6-4); the badge shows its first 16 digits, as Settings › Descriptors does. Any other source is shown as it is.
 */
internal fun sourceText(source: String): String {
    val digits = source.removePrefix(HASH_PREFIX)
    val wholeHash = source.startsWith(HASH_PREFIX) && digits.length == HASH_DIGITS && digits.all { it in '0'..'9' || it in 'a'..'f' }
    return if (wholeHash) source.take(HASH_PREFIX.length + SHOWN_DIGITS) else source
}
