package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.DryRunReceipt
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.activity.ActivitySpinner
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.PrivateKeyboard
import io.github.johnnycube.pock8s.ui.layout.keepsReach
import io.github.johnnycube.pock8s.ui.layout.onKeyboardOpenings
import io.github.johnnycube.pock8s.ui.overlay.HoldsKeys
import io.github.johnnycube.pock8s.ui.overlay.stepTitle
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.guard_cancel
import io.github.johnnycube.pock8s.ui.resources.guard_dry_run
import io.github.johnnycube.pock8s.ui.resources.guard_dry_run_accepted
import io.github.johnnycube.pock8s.ui.resources.guard_dry_run_count
import io.github.johnnycube.pock8s.ui.resources.guard_dry_run_refused
import io.github.johnnycube.pock8s.ui.resources.guard_dry_run_running
import io.github.johnnycube.pock8s.ui.resources.guard_dry_run_unanswered
import io.github.johnnycube.pock8s.ui.resources.guard_type_container
import io.github.johnnycube.pock8s.ui.resources.guard_type_count
import io.github.johnnycube.pock8s.ui.resources.guard_type_label
import io.github.johnnycube.pock8s.ui.resources.guard_type_name
import io.github.johnnycube.pock8s.ui.resources.guard_type_port
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds

/** The scrolling part of a [DiffConfirmation]: everything above its buttons. */
const val DIFF_CONFIRMATION_BODY_TAG: String = "diff-confirmation-body"

/** The field where a typed confirmation is typed. */
const val TYPED_CONFIRMATION_TAG: String = "typed-confirmation"

/** The server's answer to a dry run of the request, shown above the confirmation. */
@Immutable
sealed interface DryRunState {
    data object Running : DryRunState

    /** The server accepted the dry run. [counts] are the objects it would touch, by kind, for example `Pod` to 3. */
    data class Accepted(val counts: List<Pair<String, Int>>) : DryRunState

    /** The server refused it; [reason] is already a sentence from the failure texts. */
    data class Refused(val reason: String) : DryRunState

    /** No answer came back, which says nothing about the request; [onDryRun] asks again. */
    data object Unanswered : DryRunState

    /**
     * Not the server's answer but the app's: the guard stopped the dry run, or one that was accepted no longer holds
     * (a lock, the background, ten minutes). [message] is a whole sentence; nothing was changed.
     */
    data class Stopped(val message: String) : DryRunState
}

/**
 * The confirmation of a write whose friction asks for no sheet (T0, and T1 outside production): the tap that started it
 * is the user's answer, as the Implicit button of [WriteConfirmation] would be, so the control it was on stands inside
 * [ObscuredTouchGuard] like that button. Null for every other friction, which needs the sheet. It lives here because
 * only this file makes [Confirmation] values: the compiler keeps them in `ui-kit`, whose build file alone opts in to
 * their constructors, and `WriteGateArchitectureTest` keeps them in this file. `WriteGate` decides again on the stored
 * profile, so an implicit answer for a plan that went stale is refused there.
 */
fun confirmationWithoutSheet(friction: Friction): Confirmation? = when (friction) {
    Friction.None, Friction.UndoSnackbar -> Confirmation.Implicit()
    is Friction.ConfirmSheet, is Friction.DiffConfirm, is Friction.TypedConfirmation -> null
}

/**
 * The confirmation every write shows before [Confirmation] goes to `WriteGate` (spec, "Production guard rails"). It
 * names the cluster with its colour and code, the namespace, the object and the [consequence], and labels the button
 * with the outcome ([action], for example "Delete pod"), never "OK".
 *
 * [friction] is the guard's, from `PlanWrite`: a sheet, a sheet held for a second, or the object's name typed. A sheet
 * that carries a text in place of its hold (the cluster's settings ask for it) shows the same field and no hold. The
 * typed field takes the exact text only, so a name that differs by case or a trailing space does not confirm, and a
 * blank name (which the guard refuses anyway) is never confirmed by an empty field. A [dryRun] preview with its counts
 * shows when the screen asked the server first ([onDryRun]). With [typingOpen] false the typed field stays closed: a
 * standard action at T3 opens it only once the server accepted the dry run (spec, "The standard actions"). A text typed
 * for a hold waits for no dry run, as the hold does not.
 *
 * [action] and [consequence] may carry the cluster's names ("Delete pod web-1"), and the dry run's kinds and reasons
 * come from the server: all of them are drawn as untrusted text, on the buttons and in what a screen reader hears too,
 * so a right-to-left override or an invisible character cannot make the button say something else.
 *
 * A built-in pack's action shows its one [call] between the consequence and the dry run, made from the request that the
 * dry run sent and the send will send ([CallBlock]). Its button stays disabled until the server accepted that dry run
 * ([confirmOpen] false), and its confirmation carries the dry run's [receipt] where there is one (a create).
 */

@Composable
fun WriteConfirmation(
    target: WriteTarget,
    consequence: String,
    action: String,
    friction: Friction,
    onConfirm: (Confirmation) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    dryRun: DryRunState? = null,
    onDryRun: (() -> Unit)? = null,
    typingOpen: Boolean = true,
    call: CallPreview? = null,
    receipt: DryRunReceipt? = null,
    confirmOpen: Boolean = true,
    dryRunLabel: String? = null,
    keyboard: WindowInsets = WindowInsets.ime,
) {
    HoldsKeys()
    Column(modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        WholeUntrustedText(action, Modifier.stepTitle(), style = MaterialTheme.typography.titleLarge)
        WriteTargetHeader(target)
        WholeUntrustedText(consequence, style = MaterialTheme.typography.bodyMedium)
        if (call != null) CallBlock(call)
        if (dryRun != null) DryRunPreview(dryRun)
        val dryRunButton = dryRunLabel ?: stringResource(Res.string.guard_dry_run)
        val forHold = friction.typedInstead()
        val asked = forHold ?: friction as? Friction.TypedConfirmation
        if (asked != null) {
            TypedConfirmation(
                asked,
                action,
                destructive,
                onConfirm,
                onCancel,
                onDryRun,
                open = confirmOpen && (forHold != null || typingOpen),
                receipt,
                dryRunLabel = dryRunButton,
                keyboard = keyboard,
            )
            return@Column
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            TextAction(onClick = onCancel) { Text(stringResource(Res.string.guard_cancel)) }
            if (onDryRun != null) OutlinedButton(onClick = onDryRun) { Text(dryRunButton) }
            when {
                // Before the dry run was accepted nothing confirms: a plain button that cannot be pressed or held.
                !confirmOpen -> ActionButton(action, destructive, enabled = false) {}
                friction is Friction.ConfirmSheet -> if (friction.holdToConfirm) {
                    HoldToConfirmButton(action, onConfirmed = { onConfirm(Confirmation.Sheet(held = true)) }, destructive = destructive)
                } else {
                    ActionButton(action, destructive) { onConfirm(Confirmation.Sheet(held = false)) }
                }
                friction is Friction.DiffConfirm -> if (friction.holdToConfirm) {
                    HoldToConfirmButton(action, onConfirmed = {
                        onConfirm(Confirmation.DiffAccepted(receipt, held = true))
                    }, destructive = destructive)
                } else {
                    ActionButton(action, destructive) { onConfirm(Confirmation.DiffAccepted(receipt)) }
                }
                friction == Friction.UndoSnackbar || friction == Friction.None ->
                    ActionButton(action, destructive) { onConfirm(Confirmation.Implicit()) }
                else -> Unit
            }
        }
    }
}

/**
 * The confirmation of an edit or an apply: the diff of the accepted dry run is what the user confirms, so [diff] stands
 * between the target and the buttons, and the [receipt] of that dry run goes into the confirmation. The guard confirms
 * only with the receipt it gave for exactly these bytes, at most ten minutes ago and with no lock since; a screen that
 * shows another diff, or none, cannot make one that holds.
 *
 * [friction] is the guard's for the edit: the diff with a plain button, the button held for a second on production or
 * behind a window ([Friction.DiffConfirm]), or, at T3, the object's name typed below the diff
 * ([Friction.TypedConfirmation]) or where the cluster's settings ask for the text in place of the hold; the dry run has
 * already happened, so the field is open. The guard asks no other friction of an edit; for one it shows Cancel only.
 * [action] names the outcome ("Save deployment web") and is drawn as untrusted text, as in [WriteConfirmation].
 *
 * The diff can be long, so the confirmation takes the height it is given: [lead], the target and the diff scroll, and
 * the buttons, with the typed name where one is asked, stay at the bottom (Save stays in reach). Where they would take
 * more than half the height (a large font, a phone held sideways, the keyboard up), everything scrolls as one, the diff
 * first.
 * [cancelLabel] names what cancelling does where "Cancel" would say too little: on the edit screen it keeps the draft.
 */
@Composable
fun DiffConfirmation(
    target: WriteTarget,
    action: String,
    friction: Friction,
    receipt: DryRunReceipt,
    onConfirm: (Confirmation) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    consequence: String? = null,
    destructive: Boolean = false,
    cancelLabel: String? = null,
    keyboard: WindowInsets = WindowInsets.ime,
    lead: @Composable ColumnScope.() -> Unit = {},
    diff: @Composable ColumnScope.() -> Unit,
) {
    val cancel = cancelLabel ?: stringResource(Res.string.guard_cancel)
    val body: @Composable ColumnScope.() -> Unit = {
        lead()
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            WholeUntrustedText(action, Modifier.stepTitle(), style = MaterialTheme.typography.titleLarge)
            WriteTargetHeader(target)
            if (consequence != null) WholeUntrustedText(consequence, style = MaterialTheme.typography.bodyMedium)
            diff()
        }
    }
    val footer: @Composable () -> Unit = {
        HorizontalDivider(color = Pock8sTheme.colors.line)
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            val asked = friction.typedInstead() ?: friction as? Friction.TypedConfirmation
            if (asked != null) {
                TypedConfirmation(
                    asked,
                    action,
                    destructive,
                    onConfirm,
                    onCancel,
                    onDryRun = null,
                    open = true,
                    receipt,
                    cancel,
                    keyboard = keyboard,
                )
            } else {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    TextAction(onClick = onCancel) { Text(cancel) }
                    if (friction is Friction.DiffConfirm) {
                        if (friction.holdToConfirm) {
                            HoldToConfirmButton(
                                action,
                                onConfirmed = { onConfirm(Confirmation.DiffAccepted(receipt, held = true)) },
                                destructive = destructive,
                            )
                        } else {
                            ActionButton(action, destructive) { onConfirm(Confirmation.DiffAccepted(receipt)) }
                        }
                    }
                }
            }
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // The footer (a typed name above all) can take nearly the whole height and leave the diff a sliver: at a large
        // font, on a phone held sideways, with the keyboard up. Then the diff and the footer scroll as one, the diff
        // first, so what is confirmed is always reachable above the confirmation. Both ways are one tree, only their
        // modifiers differ: the name being typed keeps its text and focus when the height changes.
        var footerHeight by remember { mutableIntStateOf(0) }
        val height = constraints.maxHeight
        val oneScroll = constraints.hasBoundedHeight && footerHeight > height * ONE_SCROLL_FOOTER_SHARE
        val whole = rememberScrollState()
        val part = rememberScrollState()
        Column(
            Modifier.fillMaxSize()
                .then(if (oneScroll) Modifier.verticalScroll(whole).testTag(DIFF_CONFIRMATION_BODY_TAG) else Modifier),
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .then(if (oneScroll) Modifier else Modifier.weight(1f).verticalScroll(part).testTag(DIFF_CONFIRMATION_BODY_TAG)),
            ) {
                body()
            }
            Column(Modifier.fillMaxWidth().keepsReach().onSizeChanged { footerHeight = it.height }) { footer() }
        }
    }
}

/**
 * The text that is typed here in place of the hold, or null where the button is held or only pressed. Drawn with the guard's
 * friction as the plan returned it; one that carries a text without asking for a hold is a plain button, as the guard takes
 * no text for it.
 */
private fun Friction.typedInstead(): Friction.TypedConfirmation? = when (this) {
    is Friction.ConfirmSheet -> typed.takeIf { holdToConfirm }
    is Friction.DiffConfirm -> typed.takeIf { holdToConfirm }
    Friction.None, Friction.UndoSnackbar, is Friction.TypedConfirmation -> null
}

/** The share of the height above which the pinned footer of [DiffConfirmation] would leave its diff too little. */
private const val ONE_SCROLL_FOOTER_SHARE = 0.5f

/**
 * Longer than the second tap of a double tap takes, shorter than reading a line: what has just come under a finger takes no
 * tap for this long.
 */
internal val SECOND_TAP = 500.milliseconds

/** A window lower than this leaves no room above its keyboard for a typed name with the buttons below it. */
private val LOW_WINDOW = 480.dp

/** The same for a large font, for each step of its scale: at twice the font size a small phone in portrait is as low. */
private val LOW_WINDOW_BY_FONT = 340.dp

/** Whether the confirming button of a typed name stands beside the field, known before anything is typed. */
@Composable
private fun lowWindow(): Boolean {
    val density = LocalDensity.current
    val height = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    return height < maxOf(LOW_WINDOW, LOW_WINDOW_BY_FONT * density.fontScale)
}

/** What the place of the confirming button hangs on: a new value means that it moved, or is about to. */
private data class ButtonPlace(val besideField: Boolean, val window: IntSize, val keyboard: Int, val scrolls: Int)

@Composable
private fun TypedConfirmation(
    friction: Friction.TypedConfirmation,
    action: String,
    destructive: Boolean,
    onConfirm: (Confirmation) -> Unit,
    onCancel: () -> Unit,
    onDryRun: (() -> Unit)?,
    open: Boolean,
    receipt: DryRunReceipt?,
    cancel: String? = null,
    dryRunLabel: String? = null,
    keyboard: WindowInsets,
) {
    var typed by rememberSaveable(friction.text) { mutableStateOf("") }
    val prompt = when (friction.expected) {
        Friction.TypedConfirmation.Expected.OBJECT_NAME -> Res.string.guard_type_name
        Friction.TypedConfirmation.Expected.OBJECT_COUNT -> Res.string.guard_type_count
        Friction.TypedConfirmation.Expected.CONTAINER_NAME -> Res.string.guard_type_container
        Friction.TypedConfirmation.Expected.PORT -> Res.string.guard_type_port
    }
    // Digits only for a count and a port; names, the container's included, need letters.
    val numeric = friction.expected == Friction.TypedConfirmation.Expected.OBJECT_COUNT ||
        friction.expected == Friction.TypedConfirmation.Expected.PORT
    // The keyboard takes the room the buttons had: with the field they scroll into what is left above it, so what ends the
    // confirmation is not behind the keyboard. Once each time it opens: who scrolls up to read the target again while
    // the field has the focus stays there.
    val shown = remember { BringIntoViewRequester() }
    val fieldLine = remember { BringIntoViewRequester() }
    var block by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // Too little room for the field and the buttons: the confirming one stands beside the field, so that both are seen. The
    // window says so before anything is typed; a keyboard that leaves less than it promised still moves the button there,
    // and there it stays.
    val low = lowWindow()
    var tight by remember(low) { mutableStateOf(low) }
    var typing by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    // With the text typed in full, a button that moved takes no tap until the finger on its new place has gone: not after
    // the keyboard opened, the window turned, or this came back with its text.
    var scrolls by remember { mutableIntStateOf(0) }
    val place = ButtonPlace(tight, LocalWindowInfo.current.containerSize, keyboard.getBottom(density), scrolls)
    val matches = friction.text.isNotBlank() && typed == friction.text
    var settled by remember { mutableStateOf(place.takeIf { !matches }) }
    LaunchedEffect(place) {
        // The screen may still scroll after what moved it: it has to stand still for the whole interval.
        fun where() = block?.takeIf { it.isAttached }?.positionInWindow()
        while (matches) {
            val before = where()
            delay(SECOND_TAP)
            if (where() == before) break
        }
        settled = place
    }
    LaunchedEffect(typing, keyboard, density) {
        if (!typing) return@LaunchedEffect
        fun clipped() = block?.let { it.isAttached && it.boundsInWindow().height < it.size.height - 1 } == true
        suspend fun show() {
            if (!clipped()) return
            scrolls++
            shown.bringIntoView()
            withFrameNanos { }
            if (clipped()) {
                tight = true
                withFrameNanos { }
                fieldLine.bringIntoView()
            }
            scrolls++
        }
        onKeyboardOpenings({ keyboard.getBottom(density) }) { show() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(prompt), style = MaterialTheme.typography.bodyMedium)
        // Whole on as many lines as it takes: what has to be typed is read from here.
        WholeUntrustedText(friction.text, style = Pock8sTheme.type.mono)
        val confirm = @Composable {
            ActionButton(action, destructive, enabled = open && matches && settled == place) {
                onConfirm(Confirmation.Typed(typed, receipt))
            }
        }
        Column(
            Modifier.bringIntoViewRequester(shown).onGloballyPositioned { block = it },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.bringIntoViewRequester(fieldLine),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    // The name typed is an object's, maybe a Secret's: the keyboard is asked not to learn it.
                    PrivateKeyboard {
                        OutlinedTextField(
                            value = typed,
                            onValueChange = { typed = it },
                            label = { Text(stringResource(Res.string.guard_type_label)) },
                            enabled = open,
                            singleLine = true,
                            textStyle = Pock8sTheme.type.mono,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                autoCorrectEnabled = false,
                                keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Ascii,
                            ),
                            modifier = Modifier.fillMaxWidth().testTag(TYPED_CONFIRMATION_TAG).onFocusChanged { typing = it.isFocused },
                        )
                    }
                }
                if (tight) Box(Modifier.weight(1f, fill = false)) { confirm() }
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextAction(onClick = onCancel) { Text(cancel ?: stringResource(Res.string.guard_cancel)) }
                if (onDryRun != null) OutlinedButton(onClick = onDryRun) { Text(dryRunLabel ?: stringResource(Res.string.guard_dry_run)) }
                if (!tight) confirm()
            }
        }
    }
}

/** The confirming button; it refuses a touch while another app's window covers the screen, and says why. */
@Composable
private fun ActionButton(label: String, destructive: Boolean, enabled: Boolean = true, onClick: () -> Unit) = ObscuredTouchGuard(
    horizontalAlignment = Alignment.End,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = if (destructive) {
            ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)
        } else {
            ButtonDefaults.buttonColors()
        },
    ) { WholeUntrustedText(label) }
}

/** The dry run's answer: running, the counts the server would touch, or why it refused. Announced when it changes. */
@Composable
fun DryRunPreview(state: DryRunState, modifier: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    Surface(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(8.dp),
        color = colors.raised,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (state) {
                DryRunState.Running -> Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActivitySpinner(Modifier.size(16.dp), color = colors.accent)
                    Text(stringResource(Res.string.guard_dry_run_running), style = MaterialTheme.typography.bodyMedium)
                }
                is DryRunState.Accepted -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Pock8sIcons.Info, contentDescription = null, Modifier.size(16.dp), tint = colors.status(HealthState.HEALTHY))
                        val accepted = stringResource(Res.string.guard_dry_run_accepted)
                        Text(accepted, Modifier.spokenInRow(accepted), style = MaterialTheme.typography.bodyMedium)
                    }
                    state.counts.forEach { (kind, count) ->
                        WholeUntrustedText(stringResource(Res.string.guard_dry_run_count, kind, count), style = Pock8sTheme.type.mono)
                    }
                }
                is DryRunState.Refused -> Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Pock8sIcons.Blocked, contentDescription = null, Modifier.size(16.dp), tint = colors.status(HealthState.FAILED))
                    WholeUntrustedText(
                        stringResource(Res.string.guard_dry_run_refused, state.reason),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                is DryRunState.Stopped -> Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Pock8sIcons.Blocked, contentDescription = null, Modifier.size(16.dp), tint = colors.status(HealthState.UNKNOWN))
                    WholeUntrustedText(state.message, style = MaterialTheme.typography.bodyMedium)
                }
                DryRunState.Unanswered -> Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Pock8sIcons.Info, contentDescription = null, Modifier.size(16.dp), tint = colors.status(HealthState.UNKNOWN))
                    Text(stringResource(Res.string.guard_dry_run_unanswered), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
