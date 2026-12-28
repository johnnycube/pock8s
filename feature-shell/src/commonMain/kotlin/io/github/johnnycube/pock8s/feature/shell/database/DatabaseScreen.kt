package io.github.johnnycube.pock8s.feature.shell.database

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.shell.readByKeys
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.database_failed_keystore
import io.github.johnnycube.pock8s.feature.shell.resources.database_failed_keystore_again
import io.github.johnnycube.pock8s.feature.shell.resources.database_failed_lasting
import io.github.johnnycube.pock8s.feature.shell.resources.database_failed_passing
import io.github.johnnycube.pock8s.feature.shell.resources.database_failed_passing_again
import io.github.johnnycube.pock8s.feature.shell.resources.database_failed_reset
import io.github.johnnycube.pock8s.feature.shell.resources.database_failed_title
import io.github.johnnycube.pock8s.feature.shell.resources.database_list_lost_body
import io.github.johnnycube.pock8s.feature.shell.resources.database_list_lost_continue
import io.github.johnnycube.pock8s.feature.shell.resources.database_list_lost_title
import io.github.johnnycube.pock8s.feature.shell.resources.database_nothing_deleted
import io.github.johnnycube.pock8s.feature.shell.resources.database_opening
import io.github.johnnycube.pock8s.feature.shell.resources.database_reset
import io.github.johnnycube.pock8s.feature.shell.resources.database_reset_body
import io.github.johnnycube.pock8s.feature.shell.resources.database_reset_keep
import io.github.johnnycube.pock8s.feature.shell.resources.database_reset_title
import io.github.johnnycube.pock8s.feature.shell.resources.database_try_again
import io.github.johnnycube.pock8s.feature.shell.resources.lock_cannot_run_title
import io.github.johnnycube.pock8s.ui.activity.ActivitySpinner
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.keys.focusBackAfter
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.overlay.ProvideSheetCover
import io.github.johnnycube.pock8s.ui.overlay.SheetRegion
import io.github.johnnycube.pock8s.ui.overlay.sheetTitle
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** Why the local database did not open, as the screen tells it. */
enum class DatabaseFailure(val offersReset: Boolean, val offersTry: Boolean = true) {
    /** The storage gave no answer. Nothing points at the file. */
    PASSING(offersReset = false),

    /** The same, [DatabaseState.Failed.TRIES_BEFORE_RESET] times in a row: a dead end must not need Android's Clear data. */
    PASSING_AGAIN(offersReset = true),

    /** The Keystore did not give the key. A lock of the phone and a strong unlock often cure it, so the text says that. */
    KEYSTORE_SILENT(offersReset = false),

    /** The same, as often as [PASSING_AGAIN] and across a lock of the phone. */
    KEYSTORE_STILL_SILENT(offersReset = true),

    /** The device has no secure hardware for the key: neither another try nor a new database gets any, so nothing is offered. */
    SOFTWARE_KEYS(offersReset = false, offersTry = false),

    /** The file is damaged, belongs to another key, or this version cannot convert it. */
    LASTING(offersReset = true),

    /** The last reset did not finish. */
    RESET_INCOMPLETE(offersReset = true),
    ;

    companion object {
        fun of(failed: DatabaseState.Failed): DatabaseFailure = when {
            failed.softwareKeys -> SOFTWARE_KEYS
            !failed.mayPass -> LASTING
            failed.keystore -> if (failed.offersReset) KEYSTORE_STILL_SILENT else KEYSTORE_SILENT
            failed.offersReset -> PASSING_AGAIN
            else -> PASSING
        }
    }
}

/**
 * [failure] is null while the database opens; then the screen shows only a line, and only after a moment. [trying]: a try or
 * a reset runs while the last failure still shows. [asking]: the question before the reset is open. [listLost]: the list was
 * lost with its key; shown alone with Continue once the database is open, or below a failure.
 */
@Immutable
data class DatabaseScreenState(
    val failure: DatabaseFailure? = null,
    val trying: Boolean = false,
    val asking: Boolean = false,
    val listLost: Boolean = false,
)

sealed interface DatabaseIntent {
    data object TryAgain : DatabaseIntent

    data object AskReset : DatabaseIntent

    data object KeepData : DatabaseIntent

    /** Confirmed: every cluster, its credentials and the logs go, and the database moves aside (`ResetLocalData`). */
    data object ConfirmReset : DatabaseIntent

    /** The user read that the list was lost. */
    data object Continue : DatabaseIntent
}

object DatabaseTags {
    const val SCREEN = "database-screen"
    const val TRY_AGAIN = "database-try-again"
    const val RESET = "database-reset"
    const val KEEP = "database-keep"
    const val CONFIRM_RESET = "database-confirm-reset"
    const val CONTINUE = "database-continue"
}

/**
 * Between the unlock and the shell (spec, "Persistence"), stateless: while the encrypted database opens, when it does
 * not, and once after its key was lost. It shows nothing that came from a cluster. Try again is first for every failure that
 * [DatabaseFailure.offersTry]; Reset local data comes below it only for one that [DatabaseFailure.offersReset], and asks
 * before it does anything.
 */
@Composable
fun DatabaseScreen(state: DatabaseScreenState, onIntent: (DatabaseIntent) -> Unit, modifier: Modifier = Modifier) {
    // Before the shell, which provides it for every other screen.
    ProvideSheetCover {
        Box(modifier.fillMaxSize().background(Pock8sTheme.colors.canvas).testTag(DatabaseTags.SCREEN)) {
            SheetRegion(Modifier.fillMaxSize()) { Content(state, onIntent) }
            if (state.asking && state.failure?.offersReset == true && !state.trying) ResetQuestion(onIntent)
        }
    }
}

@Composable
private fun Content(state: DatabaseScreenState, onIntent: (DatabaseIntent) -> Unit) {
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        val scroll = rememberScrollState()
        Column(
            Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .verticalScroll(scroll)
                .then(if (state.failure?.offersTry == false) Modifier.readByKeys(scroll) else Modifier)
                .padding(horizontal = 32.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val failure = state.failure
            when {
                failure != null -> Failed(failure, state, onIntent)
                state.listLost -> ListLost(onIntent)
                else -> Opening()
            }
        }
    }
}

@Composable
private fun Opening() {
    // Opening takes a moment too short to read; it is named only when it takes longer.
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(NAMED_AFTER_MILLIS)
        slow = true
    }
    if (slow) {
        Text(stringResource(Res.string.database_opening), style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
    }
}

@Composable
private fun Failed(failure: DatabaseFailure, state: DatabaseScreenState, onIntent: (DatabaseIntent) -> Unit) {
    val colors = Pock8sTheme.colors
    Text(
        stringResource(if (failure.offersTry) Res.string.database_failed_title else Res.string.lock_cannot_run_title),
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.semantics { heading() },
    )
    Text(
        when (failure) {
            DatabaseFailure.PASSING -> stringResource(Res.string.database_failed_passing)
            DatabaseFailure.PASSING_AGAIN -> stringResource(Res.string.database_failed_passing_again)
            DatabaseFailure.KEYSTORE_SILENT -> stringResource(Res.string.database_failed_keystore)
            DatabaseFailure.KEYSTORE_STILL_SILENT -> stringResource(Res.string.database_failed_keystore_again)
            DatabaseFailure.SOFTWARE_KEYS -> failureText(KubeFailure.SoftwareKeysOnly)
            DatabaseFailure.LASTING -> stringResource(Res.string.database_failed_lasting)
            DatabaseFailure.RESET_INCOMPLETE -> stringResource(Res.string.database_failed_reset)
        },
        style = MaterialTheme.typography.bodyMedium,
        color = if (failure in CURABLE) colors.text else colors.status(HealthState.FAILED),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (!failure.offersTry) {
        // A list that was lost before is told once a database opens: its text sends the user to the home screen.
        if (!state.listLost) {
            Text(stringResource(Res.string.database_nothing_deleted), style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    if (state.listLost) {
        Text(stringResource(Res.string.database_list_lost_body), style = MaterialTheme.typography.bodyMedium, color = colors.textMuted)
    }
    Button(
        onClick = { onIntent(DatabaseIntent.TryAgain) },
        enabled = !state.trying,
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Dimensions.MinTouchTarget + 4.dp)
            .testTag(DatabaseTags.TRY_AGAIN)
            .focusBackAfter(state.trying),
    ) {
        if (state.trying) {
            ActivitySpinner(Modifier.size(18.dp), color = colors.textMuted)
            Text(stringResource(Res.string.database_try_again), modifier = Modifier.padding(start = 10.dp))
        } else {
            Text(stringResource(Res.string.database_try_again))
        }
    }
    if (failure.offersReset) {
        OutlinedButton(
            onClick = { onIntent(DatabaseIntent.AskReset) },
            enabled = !state.trying,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.status(HealthState.FAILED)),
            modifier = Modifier.fillMaxWidth().heightIn(min = Dimensions.MinTouchTarget + 4.dp).testTag(DatabaseTags.RESET),
        ) { Text(stringResource(Res.string.database_reset)) }
    }
}

@Composable
private fun ListLost(onIntent: (DatabaseIntent) -> Unit) {
    val colors = Pock8sTheme.colors
    Text(
        stringResource(Res.string.database_list_lost_title),
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.semantics { heading() },
    )
    Text(
        stringResource(Res.string.database_list_lost_body),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    Button(
        onClick = { onIntent(DatabaseIntent.Continue) },
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
        modifier = Modifier.fillMaxWidth().heightIn(min = Dimensions.MinTouchTarget + 4.dp).testTag(DatabaseTags.CONTINUE),
    ) { Text(stringResource(Res.string.database_list_lost_continue)) }
}

/** Drawn in the window like every overlay: a bottom sheet on phones, a dialog on wider windows. */
@Composable
private fun ResetQuestion(onIntent: (DatabaseIntent) -> Unit) {
    val danger = Pock8sTheme.colors.status(HealthState.FAILED)
    val placement = if (LocalLayoutClass.current == LayoutClass.COMPACT) OverlayPlacement.BOTTOM_SHEET else OverlayPlacement.DIALOG
    Overlay(
        title = stringResource(Res.string.database_reset_title),
        placement = placement,
        onDismiss = { onIntent(DatabaseIntent.KeepData) },
        showTitle = false,
        heightFraction = 0.9f,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(Res.string.database_reset_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.sheetTitle(),
            )
            Text(stringResource(Res.string.database_reset_body), style = MaterialTheme.typography.bodyMedium)
            // Below each other when both do not fit, as at a large font size on a phone.
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextAction(
                    onClick = { onIntent(DatabaseIntent.KeepData) },
                    modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(DatabaseTags.KEEP),
                ) { Text(stringResource(Res.string.database_reset_keep)) }
                Button(
                    onClick = { onIntent(DatabaseIntent.ConfirmReset) },
                    colors = ButtonDefaults.buttonColors(containerColor = danger, contentColor = Pock8sTheme.colors.canvas),
                    modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(DatabaseTags.CONFIRM_RESET),
                ) { Text(stringResource(Res.string.database_reset)) }
            }
        }
    }
}

/** The failures that a next try may cure: told without the alarm colour. */
private val CURABLE = setOf(DatabaseFailure.PASSING, DatabaseFailure.KEYSTORE_SILENT)

private const val NAMED_AFTER_MILLIS = 500L
