package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.guard_call_body
import io.github.johnnycube.pock8s.ui.resources.guard_call_cluster_wide
import io.github.johnnycube.pock8s.ui.resources.guard_call_content_type
import io.github.johnnycube.pock8s.ui.resources.guard_call_kind
import io.github.johnnycube.pock8s.ui.resources.guard_call_namespace
import io.github.johnnycube.pock8s.ui.resources.guard_call_no_body
import io.github.johnnycube.pock8s.ui.resources.guard_call_object
import io.github.johnnycube.pock8s.ui.resources.guard_call_subresource
import io.github.johnnycube.pock8s.ui.resources.guard_call_title
import io.github.johnnycube.pock8s.ui.resources.guard_call_verb
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/** The Call block of a confirmation; its body carries [CALL_BODY_TAG]. */
const val CALL_BLOCK_TAG: String = "call-block"

/** The body of the call, exactly as it is sent. */
const val CALL_BODY_TAG: String = "call-body"

/**
 * The one call a built-in pack's action makes (0.5 design, section 5; step A4b), on every run, not only the first: the
 * verb, the kind with its API group, the object, the namespace or "cluster-wide", the subresource, the content type and
 * the body. Everything here is [call] and nothing else, and [call] is `CallPreview.of(request)` of the very request the
 * dry run sent and the send sends, so what is shown is what goes out. The body is drawn whole, byte for byte, never
 * reformatted or cut: `PrepareDescriptorAction` refuses a body longer than [CallPreview.MAX_BODY_LENGTH], so every body
 * that reaches the block fits it whole. Only an invisible or control character shows as its marker, as everywhere the app
 * draws text it did not write.
 */
@Composable
fun CallBlock(call: CallPreview, modifier: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    Surface(modifier.fillMaxWidth().testTag(CALL_BLOCK_TAG), shape = RoundedCornerShape(8.dp), color = colors.raised) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(Res.string.guard_call_title), style = MaterialTheme.typography.titleSmall)
            CallLine(stringResource(Res.string.guard_call_verb), verbWord(call.verb))
            val kind = if (call.target.group.isEmpty()) call.target.kind else "${call.target.kind}.${call.target.group}"
            CallLine(stringResource(Res.string.guard_call_kind), kind)
            call.name?.let { CallLine(stringResource(Res.string.guard_call_object), it) }
            CallLine(stringResource(Res.string.guard_call_namespace), call.namespace ?: stringResource(Res.string.guard_call_cluster_wide))
            call.subresource?.let { CallLine(stringResource(Res.string.guard_call_subresource), it) }
            contentType(call)?.let { CallLine(stringResource(Res.string.guard_call_content_type), it) }
            Text(stringResource(Res.string.guard_call_body), style = MaterialTheme.typography.labelMedium, color = colors.textMuted)
            val body = call.body
            if (body == null) {
                Text(stringResource(Res.string.guard_call_no_body), style = MaterialTheme.typography.bodySmall)
            } else {
                UntrustedText(
                    body,
                    modifier = Modifier.fillMaxWidth().testTag(CALL_BODY_TAG),
                    style = Pock8sTheme.type.monoSmall,
                    maxLength = MAX_BODY,
                    maxLines = Int.MAX_VALUE,
                    overflow = TextOverflow.Clip,
                    allowLineBreaks = true,
                    softBreakAfter = ",{:",
                )
            }
        }
    }
}

@Composable
private fun CallLine(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.textMuted)
        WholeUntrustedText(value, style = Pock8sTheme.type.mono, softBreakAfter = "./")
    }
}

/** The verb as the API server gets it: a scale is a patch of `scale`, which the subresource line names. */
private fun verbWord(verb: ActionVerb): String = when (verb) {
    ActionVerb.PATCH, ActionVerb.SCALE -> "PATCH"
    ActionVerb.CREATE -> "POST"
    ActionVerb.DELETE -> "DELETE"
    else -> verb.name
}

/** The content type of the body, as the request declares it. */
private fun contentType(call: CallPreview): String? = when (call.patchType) {
    PatchType.MERGE -> "application/merge-patch+json"
    PatchType.JSON -> "application/json-patch+json"
    PatchType.STRATEGIC -> "application/strategic-merge-patch+json"
    null -> if (call.body != null) "application/json" else null
}

/** Whole, never cut: the domain refuses a longer body before it is shown (UntrustedString counts code points). */
private const val MAX_BODY = CallPreview.MAX_BODY_LENGTH
