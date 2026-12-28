package io.github.johnnycube.pock8s.feature.shell.lock

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.shell.readByKeys
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.lock_body
import io.github.johnnycube.pock8s.feature.shell.resources.lock_cannot_run_title
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_cancelled
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_damaged
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_file
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_file_again
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_invalidated
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_keystore
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_keystore_again
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_no_screen_lock
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_prompt_closed
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_reset
import io.github.johnnycube.pock8s.feature.shell.resources.lock_failed_tries
import io.github.johnnycube.pock8s.feature.shell.resources.lock_obscured
import io.github.johnnycube.pock8s.feature.shell.resources.lock_reset_vault
import io.github.johnnycube.pock8s.feature.shell.resources.lock_software_keys
import io.github.johnnycube.pock8s.feature.shell.resources.lock_title
import io.github.johnnycube.pock8s.feature.shell.resources.lock_unlock
import io.github.johnnycube.pock8s.feature.shell.resources.lock_unlocking
import io.github.johnnycube.pock8s.ui.activity.ActivitySpinner
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.guard.HoldToConfirmButton
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.focusBackAfter
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * Why the last unlock did not open the vault. Each has its own message, because each needs a different next step. Unlock is
 * the first button for all of them that another try can get over ([offersUnlock]); [offersReset] adds Reset vault below it,
 * which is held to confirm, never tapped.
 *
 * Reset is offered only where the vault itself may be lost or a reset is the only way on. A cancel, a lockout after wrong
 * fingers, a prompt that timed out and a missing screen lock say nothing about the vault, and anyone who holds the phone can
 * bring them about: they never offer it.
 */
enum class LockFailure(val offersReset: Boolean, val offersUnlock: Boolean = true) {
    CANCELLED(offersReset = false),
    NO_SCREEN_LOCK(offersReset = false),
    TOO_MANY_TRIES(offersReset = false),
    PROMPT_CLOSED(offersReset = false),

    /** The file gave no answer. That says nothing about the vault, so it must not suggest a reset, not at first. */
    FILE_UNAVAILABLE(offersReset = false),

    /**
     * The file gave no answer [FILE_TRIES_BEFORE_RESET] times in a row. It may still pass, but a file that is broken for good
     * (a storage fault, wrong ownership after a restore) must not be a dead end that only clearing the app's data ends.
     */
    FILE_STILL_UNAVAILABLE(offersReset = true),

    /**
     * The Keystore did not give the vault's key, which is most likely intact: Android 12 to 14 refuses it after a weak face
     * unlock until the phone is locked and unlocked in a strong way. The text says so, and nothing suggests a reset.
     */
    KEYSTORE_SILENT(offersReset = false),

    /**
     * The same, in a row across [DEVICE_LOCKS_BEFORE_RESET] locks of the phone: a dead end needs a way out. The app cannot tell
     * whether the phone was unlocked in a strong way, so the text still asks for that first.
     */
    KEYSTORE_STILL_SILENT(offersReset = true),

    /**
     * The device has no secure hardware for keys, and neither a try nor a reset gives it any. So the screen says why and offers
     * nothing. The lock still asks once each time it comes to the front, as after every lock.
     */
    SOFTWARE_KEYS(offersReset = false, offersUnlock = false),
    KEY_INVALIDATED(offersReset = true),
    DAMAGED(offersReset = true),
    RESET_INCOMPLETE(offersReset = true),

    /** It may pass. If it never does, a reset is the only way back into the app. */
    FAILED(offersReset = true),
    ;

    companion object {
        /** How many unlocks in a row the vault file may give no answer before the lock screen offers the reset. */
        const val FILE_TRIES_BEFORE_RESET: Int = 3

        /**
         * How many times the phone was locked and the Keystore did not give the key after it either, before the reset is
         * offered. One is not enough: who unlocks the phone by face does so again by habit, and the key is intact.
         */
        const val DEVICE_LOCKS_BEFORE_RESET: Int = 2

        /**
         * The failure of `UnlockApp` as the lock screen tells it; [inARow] counts the same failure in a row, this one included,
         * and [deviceLocks] after how many of them the phone was locked before the next one.
         */
        fun of(failure: KubeFailure, inARow: Int = 1, deviceLocks: Int = 0): LockFailure = when (failure) {
            KubeFailure.AuthenticationCancelled -> CANCELLED
            KubeFailure.NoScreenLock -> NO_SCREEN_LOCK
            KubeFailure.TooManyTries -> TOO_MANY_TRIES
            KubeFailure.PromptClosed -> PROMPT_CLOSED
            KubeFailure.VaultFileUnavailable -> if (inARow >= FILE_TRIES_BEFORE_RESET) FILE_STILL_UNAVAILABLE else FILE_UNAVAILABLE
            KubeFailure.KeystoreUnavailable ->
                if (deviceLocks >= DEVICE_LOCKS_BEFORE_RESET) KEYSTORE_STILL_SILENT else KEYSTORE_SILENT
            KubeFailure.SoftwareKeysOnly -> SOFTWARE_KEYS
            KubeFailure.VaultKeyInvalidated -> KEY_INVALIDATED
            KubeFailure.VaultDamaged -> DAMAGED
            KubeFailure.ResetIncomplete -> RESET_INCOMPLETE
            else -> FAILED
        }
    }
}

/**
 * [softwareKeys] says the vault key is not in secure hardware, which only a debuggable build accepts (the emulator);
 * the screen then warns not to add real credentials. [obscured] says a tap was refused because another app drew over
 * the window.
 */
@Immutable
data class LockScreenState(
    val unlocking: Boolean = false,
    val failure: LockFailure? = null,
    val softwareKeys: Boolean = false,
    val obscured: Boolean = false,
) {
    val offersUnlock: Boolean get() = failure?.offersUnlock != false
}

sealed interface LockIntent {
    data object Unlock : LockIntent

    /** After a failure that [LockFailure.offersReset], held: delete the stored credentials, keep the clusters, unlock anew. */
    data object ResetVault : LockIntent
}

object LockTags {
    const val SCREEN = "lock-screen"
    const val UNLOCK = "lock-unlock"
    const val RESET_VAULT = "lock-reset-vault"
}

/**
 * The app lock screen, stateless. It shows nothing that came from a cluster: no names, no codes, no environment colour,
 * so a locked phone on a desk gives nothing away. The mechanism (when to lock, the biometric prompt, the vault) belongs
 * to the app's lock; this is only the look and the intents.
 *
 * [actionModifier] goes on every button: the Android app passes its tapjacking defence there, which drops taps while
 * another app's window covers the screen.
 */
@Composable
fun LockScreen(
    state: LockScreenState,
    onIntent: (LockIntent) -> Unit,
    modifier: Modifier = Modifier,
    actionModifier: Modifier = Modifier,
) {
    val colors = Pock8sTheme.colors
    Box(
        modifier.fillMaxSize().background(colors.canvas).safeDrawingPadding().testTag(LockTags.SCREEN),
        contentAlignment = Alignment.Center,
    ) {
        val scroll = rememberScrollState()
        Column(
            Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .verticalScroll(scroll)
                .then(if (state.offersUnlock) Modifier else Modifier.readByKeys(scroll))
                .padding(horizontal = 32.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Surface(shape = CircleShape, color = colors.raised, border = BorderStroke(1.dp, colors.line), modifier = Modifier.size(64.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Pock8sIcons.Lock, contentDescription = null, tint = colors.text, modifier = Modifier.size(30.dp))
                }
            }
            Text(
                stringResource(if (state.offersUnlock) Res.string.lock_title else Res.string.lock_cannot_run_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            // How to unlock, unless nothing unlocks here.
            if (state.offersUnlock) {
                Text(stringResource(Res.string.lock_body), style = MaterialTheme.typography.bodyMedium, color = colors.textMuted)
            }
            state.failure?.let { failure ->
                Text(
                    when (failure) {
                        LockFailure.CANCELLED -> stringResource(Res.string.lock_failed_cancelled)
                        LockFailure.NO_SCREEN_LOCK -> stringResource(Res.string.lock_failed_no_screen_lock)
                        LockFailure.TOO_MANY_TRIES -> stringResource(Res.string.lock_failed_tries)
                        LockFailure.PROMPT_CLOSED -> stringResource(Res.string.lock_failed_prompt_closed)
                        LockFailure.FILE_UNAVAILABLE -> stringResource(Res.string.lock_failed_file)
                        LockFailure.FILE_STILL_UNAVAILABLE -> stringResource(Res.string.lock_failed_file_again)
                        LockFailure.KEYSTORE_SILENT -> stringResource(Res.string.lock_failed_keystore)
                        LockFailure.KEYSTORE_STILL_SILENT -> stringResource(Res.string.lock_failed_keystore_again)
                        LockFailure.SOFTWARE_KEYS -> failureText(KubeFailure.SoftwareKeysOnly)
                        LockFailure.KEY_INVALIDATED -> stringResource(Res.string.lock_failed_invalidated)
                        LockFailure.DAMAGED -> stringResource(Res.string.lock_failed_damaged)
                        LockFailure.RESET_INCOMPLETE -> stringResource(Res.string.lock_failed_reset)
                        LockFailure.FAILED -> stringResource(Res.string.lock_failed)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (failure == LockFailure.CANCELLED) colors.text else colors.status(HealthState.FAILED),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (state.obscured && state.offersUnlock) {
                Text(
                    stringResource(Res.string.lock_obscured),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.status(HealthState.FAILED),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            // Unlock stays first after every failure that a try can get over: a Keystore that did not answer, or a damage that
            // was not, may pass on the next one. Reset vault comes second, below it, and is held to confirm: it deletes what
            // may still be intact, and one stray tap must not. Gone while the prompt is up, as no failure shows then.
            if (state.offersUnlock) UnlockButton(state.unlocking, onIntent, actionModifier)
            if (state.failure?.offersReset == true && !state.unlocking) {
                HoldToConfirmButton(
                    label = stringResource(Res.string.lock_reset_vault),
                    onConfirmed = { onIntent(LockIntent.ResetVault) },
                    modifier = actionModifier.fillMaxWidth().heightIn(min = Dimensions.MinTouchTarget + 4.dp).testTag(LockTags.RESET_VAULT),
                )
            }
            if (state.softwareKeys) SoftwareKeysWarning()
        }
    }
}

@Composable
private fun UnlockButton(unlocking: Boolean, onIntent: (LockIntent) -> Unit, actionModifier: Modifier) {
    val colors = Pock8sTheme.colors
    Button(
        onClick = { onIntent(LockIntent.Unlock) },
        enabled = !unlocking,
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
        modifier = actionModifier
            .fillMaxWidth()
            .heightIn(min = Dimensions.MinTouchTarget + 4.dp)
            .testTag(LockTags.UNLOCK)
            .focusBackAfter(unlocking),
    ) {
        if (unlocking) {
            ActivitySpinner(Modifier.size(18.dp), color = colors.textMuted)
            Text(stringResource(Res.string.lock_unlocking), modifier = Modifier.padding(start = 10.dp))
        } else {
            Icon(Pock8sIcons.Key, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(Res.string.lock_unlock), modifier = Modifier.padding(start = 10.dp))
        }
    }
}

/** Debug builds on an emulator only: release builds refuse software keys, so they never show this. */
@Composable
private fun SoftwareKeysWarning() {
    val colors = Pock8sTheme.colors
    val warning = colors.status(HealthState.WARNING)
    Surface(shape = MaterialTheme.shapes.small, color = colors.raised, border = BorderStroke(1.dp, warning)) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Pock8sIcons.Insecure, contentDescription = null, tint = warning, modifier = Modifier.size(18.dp))
            Text(stringResource(Res.string.lock_software_keys), style = MaterialTheme.typography.bodySmall, color = colors.text)
        }
    }
}
