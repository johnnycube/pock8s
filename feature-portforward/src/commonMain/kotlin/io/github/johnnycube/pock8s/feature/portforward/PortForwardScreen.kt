package io.github.johnnycube.pock8s.feature.portforward

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortChoice
import io.github.johnnycube.pock8s.feature.portforward.generated.Res
import io.github.johnnycube.pock8s.feature.portforward.generated.confirm_action
import io.github.johnnycube.pock8s.feature.portforward.generated.confirm_consequence
import io.github.johnnycube.pock8s.feature.portforward.generated.open_no_app
import io.github.johnnycube.pock8s.feature.portforward.generated.start_active
import io.github.johnnycube.pock8s.feature.portforward.generated.start_active_spoken
import io.github.johnnycube.pock8s.feature.portforward.generated.start_again
import io.github.johnnycube.pock8s.feature.portforward.generated.start_back
import io.github.johnnycube.pock8s.feature.portforward.generated.start_button
import io.github.johnnycube.pock8s.feature.portforward.generated.start_checking_access
import io.github.johnnycube.pock8s.feature.portforward.generated.start_connecting
import io.github.johnnycube.pock8s.feature.portforward.generated.start_local_port_hint
import io.github.johnnycube.pock8s.feature.portforward.generated.start_local_port_label
import io.github.johnnycube.pock8s.feature.portforward.generated.start_lock_hint
import io.github.johnnycube.pock8s.feature.portforward.generated.start_missing_permission
import io.github.johnnycube.pock8s.feature.portforward.generated.start_no_ports
import io.github.johnnycube.pock8s.feature.portforward.generated.start_planning
import io.github.johnnycube.pock8s.feature.portforward.generated.start_pod
import io.github.johnnycube.pock8s.feature.portforward.generated.start_pod_ports
import io.github.johnnycube.pock8s.feature.portforward.generated.start_port_custom
import io.github.johnnycube.pock8s.feature.portforward.generated.start_port_custom_label
import io.github.johnnycube.pock8s.feature.portforward.generated.start_port_invalid
import io.github.johnnycube.pock8s.feature.portforward.generated.start_port_not_tcp
import io.github.johnnycube.pock8s.feature.portforward.generated.start_port_unresolved
import io.github.johnnycube.pock8s.feature.portforward.generated.start_resolving
import io.github.johnnycube.pock8s.feature.portforward.generated.start_show_activity
import io.github.johnnycube.pock8s.feature.portforward.generated.start_title
import io.github.johnnycube.pock8s.feature.portforward.generated.start_via
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_copy
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_failed
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_open
import io.github.johnnycube.pock8s.feature.portforward.generated.tray_stop
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.access.missingPermissionText
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.ButtonProgress
import io.github.johnnycube.pock8s.ui.chips.RowAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.failure.FailureAction
import io.github.johnnycube.pock8s.ui.guard.ObscuredTouchGuard
import io.github.johnnycube.pock8s.ui.guard.ReadOnlyNotice
import io.github.johnnycube.pock8s.ui.guard.WriteConfirmation
import io.github.johnnycube.pock8s.ui.input.rememberFieldText
import io.github.johnnycube.pock8s.ui.keys.focusBackAfter
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.overlay.FocusOnStep
import io.github.johnnycube.pock8s.ui.overlay.stepTitle
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

internal const val START_TAG = "portforward-start"
internal const val STOP_TAG = "portforward-stop"
internal const val CUSTOM_PORT_TAG = "portforward-custom-port"
internal const val LOCAL_PORT_TAG = "portforward-local-port"
internal fun portTag(index: Int) = "portforward-port-$index"

/** How long a write window lasts, as the read-only notice says. */
private const val WINDOW_MINUTES = 10

/**
 * The start screen. Names (pod, service, port names, containers) come from the cluster and are drawn as untrusted
 * text. [onCopy] copies the local address, which holds no secret; [onOpen] hands it to the browser; [unopened] is the
 * address no app could open ([AddressOpener]). What became of the forward is announced in the app's own words: the state,
 * the address, a failure. Of a failure that carries the server's words only "Failed" is announced.
 */
@Composable
fun PortForwardScreen(
    state: PortForwardScreenState,
    onIntent: (PortForwardIntent) -> Unit,
    modifier: Modifier = Modifier,
    onCopy: (String) -> Unit = {},
    onOpen: (String) -> Unit = {},
    unopened: String? = null,
    keyboard: WindowInsets = WindowInsets.ime,
) {
    val horizontal = if (LocalLayoutClass.current == LayoutClass.COMPACT) 16.dp else 24.dp
    Column(modifier.fillMaxSize().aboveKeyboard(keyboard)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 8.dp)) {
            Text(
                stringResource(Res.string.start_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics {
                    heading()
                },
            )
            UntrustedText(
                "${state.ref.namespace.orEmpty()} · ${state.ref.kind.kind} ${state.ref.name}",
                style = MaterialTheme.typography.bodyMedium,
                color = Pock8sTheme.colors.textMuted,
                maxLines = 2,
            )
        }
        val loading = state.choices == ChoicesState.Loading
        ActivityBar(loading, if (loading) stringResource(Res.string.start_resolving) else null)
        FocusOnStep(shownStep(state.step))
        HorizontalDivider(color = Pock8sTheme.colors.line)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = horizontal, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (val choices = state.choices) {
                    ChoicesState.Loading -> Unit
                    is ChoicesState.Failed -> Failure(
                        resolveFailureText(choices.reason),
                        choices.reason.saysTheServersWords(),
                        onIntent,
                        retry = true,
                        resolve = toResolve(choices.reason),
                    )
                    is ChoicesState.Ready -> Ready(state, choices, onIntent, onCopy, onOpen, unopened)
                }
            }
        }
    }
}

/**
 * The step for [FocusOnStep]; null while a forward is planned or opened. The form stays in view then and is no new step when
 * the start fails: its button has the focus again ([focusBackAfter]). After a question it is one.
 */
@Composable
private fun shownStep(step: StartStep): String? {
    val last = remember { ShownStep() }
    val shown = when (step) {
        StartStep.Planning, StartStep.Connecting -> return FORM.takeIf { last.name == FORM }
        StartStep.Editing, is StartStep.Failed -> FORM
        is StartStep.Confirm -> "confirm"
        is StartStep.NeedsWindow -> "needs window"
        is StartStep.Started -> "started"
    }
    last.name = shown
    return shown
}

/** No state of Compose: it is written while composing, and nothing is drawn from it. */
private class ShownStep(var name: String? = null)

private const val FORM = "form"

@Composable
private fun Ready(
    state: PortForwardScreenState,
    choices: ChoicesState.Ready,
    onIntent: (PortForwardIntent) -> Unit,
    onCopy: (String) -> Unit,
    onOpen: (String) -> Unit,
    unopened: String?,
) {
    val step = state.step
    when (step) {
        is StartStep.Confirm -> {
            Card(Modifier.fillMaxWidth()) {
                WriteConfirmation(
                    target = step.target,
                    consequence = stringResource(Res.string.confirm_consequence, step.forward.podPort),
                    action = stringResource(Res.string.confirm_action, step.forward.podPort, step.forward.pod.name),
                    friction = step.friction,
                    onConfirm = { onIntent(PortForwardIntent.Confirm(it)) },
                    onCancel = { onIntent(PortForwardIntent.CancelConfirm) },
                )
            }
            return
        }
        is StartStep.NeedsWindow -> {
            Card(Modifier.fillMaxWidth()) {
                ReadOnlyNotice(
                    step.target,
                    WINDOW_MINUTES,
                    onOpenWindow = { onIntent(PortForwardIntent.OpenWriteWindow) },
                    onCancel = { onIntent(PortForwardIntent.CancelConfirm) },
                )
            }
            return
        }
        is StartStep.Started -> Started(step, onIntent, onCopy, onOpen, unopened)
        else -> Unit
    }
    val pod = choices.pod.name
    WholeUntrustedText(
        if (choices.via != null) stringResource(Res.string.start_via, choices.via.name, pod) else stringResource(Res.string.start_pod, pod),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        stringResource(Res.string.start_pod_ports),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.semantics {
            heading()
        },
    )
    val editable = step.idle
    Column(Modifier.selectableGroup()) {
        if (choices.ports.isEmpty()) {
            Text(
                stringResource(Res.string.start_no_ports),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
        }
        choices.ports.forEachIndexed { index, port ->
            PortRow(port, selected = state.selected == index, enabled = editable && port.forwardable, Modifier.testTag(portTag(index))) {
                onIntent(PortForwardIntent.SelectPort(index))
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(
                min = Dimensions.MinTouchTarget,
            ).selectable(state.selected == null, enabled = editable, role = Role.RadioButton) {
                onIntent(PortForwardIntent.SelectPort(null))
            }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = state.selected == null, onClick = null, enabled = editable)
            Text(stringResource(Res.string.start_port_custom), Modifier.padding(start = 8.dp))
        }
    }
    if (state.selected == null) {
        PortField(
            state.customPort,
            state.typed,
            stringResource(Res.string.start_port_custom_label),
            invalid = state.customPortInvalid,
            enabled = editable,
            modifier = Modifier.testTag(CUSTOM_PORT_TAG),
        ) { text, edit -> onIntent(PortForwardIntent.CustomPort(text, edit)) }
    }
    PortField(
        state.localPort,
        state.typed,
        stringResource(Res.string.start_local_port_label),
        invalid = state.localPortInvalid,
        enabled = editable,
        modifier = Modifier.testTag(LOCAL_PORT_TAG),
    ) { text, edit -> onIntent(PortForwardIntent.LocalPort(text, edit)) }
    Text(stringResource(Res.string.start_local_port_hint), style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
    Text(stringResource(Res.string.start_lock_hint), style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
    when (val access = state.access) {
        AccessState.Checking -> Text(
            stringResource(Res.string.start_checking_access),
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
        )
        is AccessState.Missing -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(Res.string.start_missing_permission), style = MaterialTheme.typography.labelMedium)
                WholeUntrustedText(missingPermissionText(access.missing), style = MaterialTheme.typography.bodySmall)
            }
            access.missing.kubectl()?.let { command -> RowAction(onClick = { onCopy(command) }) { CopyCheckLabel(short = true) } }
        }
        AccessState.Unknown -> Unit
    }
    if (step is StartStep.Failed) {
        Failure(
            startFailureText(step.failure),
            step.failure.saysTheServersWords(),
            onIntent,
            retry = false,
            resolve = toResolve(step.failure),
        )
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        TextAction(onClick = { onIntent(PortForwardIntent.Back) }) { Text(stringResource(Res.string.start_back)) }
        val busy = step == StartStep.Planning || step == StartStep.Connecting
        // Off production the forward starts with this tap, without a sheet after it.
        ObscuredTouchGuard(horizontalAlignment = Alignment.End) {
            Button(
                onClick = { onIntent(PortForwardIntent.Start) },
                enabled = state.canStart,
                modifier = Modifier.focusBackAfter(busy).testTag(START_TAG),
            ) { ButtonProgress(busy) { Text(stringResource(Res.string.start_button)) } }
        }
    }
    if (step == StartStep.Planning || step == StartStep.Connecting) {
        Text(
            stringResource(if (step == StartStep.Planning) Res.string.start_planning else Res.string.start_connecting),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
        )
    }
}

@Composable
private fun PortRow(port: PortChoice, selected: Boolean, enabled: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = Dimensions.MinTouchTarget).selectable(
            selected,
            enabled = enabled,
            role = Role.RadioButton,
            onClick = onSelect,
        ).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = 8.dp)) {
            val label = listOfNotNull(
                port.podPort?.toString() ?: port.servicePort?.toString(),
                port.name,
                port.container?.let { "($it)" },
            ).joinToString(" ")
            UntrustedText(label, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
            val why = when {
                port.podPort == null -> stringResource(Res.string.start_port_unresolved, port.name ?: port.servicePort.toString())
                port.protocol != PortChoice.TCP -> stringResource(Res.string.start_port_not_tcp, port.protocol)
                else -> null
            }
            why?.let { UntrustedText(it, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted, maxLines = 2) }
        }
    }
}

@Composable
private fun PortField(
    value: String,
    typed: Int,
    label: String,
    invalid: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onChange: (String, Int) -> Unit,
) {
    val text = rememberFieldText(value, typed, clean = ::cleanPort, onChange = onChange)
    OutlinedTextField(
        value = text.value,
        onValueChange = text::change,
        label = { Text(label) },
        isError = invalid,
        enabled = enabled,
        singleLine = true,
        // Also spoken when it appears, for someone whose focus is still in the field.
        supportingText = if (invalid) {
            { Text(stringResource(Res.string.start_port_invalid), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun Started(
    step: StartStep.Started,
    onIntent: (PortForwardIntent) -> Unit,
    onCopy: (String) -> Unit,
    onOpen: (String) -> Unit,
    unopened: String?,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val url = step.url
            val end = endText(step.state)
            val serversWords = (step.state as? PortForwardState.Failed)?.failure?.saysTheServersWords() == true
            // One stop for a screen reader from the start of the forward to its end, so each change of it is said.
            Column(
                Modifier.stepTitle(heading = false).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusGlyph(step.state.health())
                    // The count of open connections changes with every request of the browser: shown, not said each time.
                    val word = stateWord(step.state)
                    val spoken = if (step.state is PortForwardState.Active) stringResource(Res.string.start_active_spoken) else word
                    Text(
                        word,
                        Modifier.clearAndSetSemantics {
                            text = AnnotatedString(spoken)
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                if (url != null) {
                    Text(stringResource(Res.string.start_active, url, step.podPort), style = MaterialTheme.typography.bodyLarge)
                }
                if (!serversWords) end?.let { WholeUntrustedText(it, style = MaterialTheme.typography.bodyMedium) }
            }
            // The state's word above says that it failed; the server's words are read when the user reaches them.
            if (serversWords) end?.let { WholeUntrustedText(it, style = MaterialTheme.typography.bodyMedium) }
            if (url != null && url == unopened) Unopened()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (url != null) {
                    OutlinedButton(onClick = { onCopy(url) }) { Text(stringResource(Res.string.tray_copy)) }
                    OutlinedButton(onClick = { onOpen(url) }) { Text(stringResource(Res.string.tray_open)) }
                }
                if (step.running) {
                    OutlinedButton(onClick = { onIntent(PortForwardIntent.Stop) }, modifier = Modifier.testTag(STOP_TAG)) {
                        Text(stringResource(Res.string.tray_stop))
                    }
                }
                TextAction(onClick = { onIntent(PortForwardIntent.ShowActivity) }) { Text(stringResource(Res.string.start_show_activity)) }
            }
        }
    }
}

/** Android has no app for the address, or none it lets pock8s open: said where Open was tapped. */
@Composable
internal fun Unopened() = Text(
    stringResource(Res.string.open_no_app),
    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    style = MaterialTheme.typography.bodySmall,
)

/** A failure, announced as it comes. With [serversWords] in it only "Failed" is: the mark says it, the text waits to be read. */
@Composable
private fun Failure(
    text: String,
    serversWords: Boolean,
    onIntent: (PortForwardIntent) -> Unit,
    retry: Boolean,
    resolve: KubeFailure? = null,
) {
    val failed = stringResource(Res.string.tray_failed)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            if (serversWords) Modifier else Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusGlyph(
                HealthState.FAILED,
                if (serversWords) {
                    Modifier.semantics {
                        contentDescription = failed
                        liveRegion = LiveRegionMode.Polite
                    }
                } else {
                    Modifier
                },
            )
            WholeUntrustedText(text, style = MaterialTheme.typography.bodyMedium)
        }
        if (resolve != null) FailureAction(resolve, onRetry = {}, onResolve = { onIntent(PortForwardIntent.Resolve(resolve)) })
        if (retry) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextAction(onClick = { onIntent(PortForwardIntent.Back) }) { Text(stringResource(Res.string.start_back)) }
                OutlinedButton(onClick = { onIntent(PortForwardIntent.Retry) }) { Text(stringResource(Res.string.start_again)) }
            }
        }
    }
}
