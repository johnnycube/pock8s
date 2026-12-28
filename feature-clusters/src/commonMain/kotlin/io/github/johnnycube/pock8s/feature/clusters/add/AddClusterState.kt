package io.github.johnnycube.pock8s.feature.clusters.add

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ImportRejection
import io.github.johnnycube.pock8s.domain.model.InsecureOptIn
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigLimits
import io.github.johnnycube.pock8s.feature.clusters.PickResult
import io.github.johnnycube.pock8s.feature.clusters.SecretText

enum class AddStep { CHOOSE, PASTE, MANUAL, REVIEW, DONE }

/** Where a kubeconfig came from. File and QR need the platform ([io.github.johnnycube.pock8s.feature.clusters.KubeconfigPickers]). */
enum class SourceKind { FILE, PASTE, QR, MANUAL }

/** A message about the last step. Problems with one context show on its row instead. */
sealed interface AddNotice {
    data object TooLarge : AddNotice

    data object NotText : AddNotice

    data object Unreadable : AddNotice

    /** The app that holds the file did not deliver it within 30 seconds (a cloud file offline, a provider that hangs). */
    data object FileTimedOut : AddNotice

    /** Earlier files whose apps never answered still hold every read; closing pock8s ends them, or the user pastes. */
    data object FileBusy : AddNotice

    /** pock8s locked while the file was read; what was read is dropped, and the user opens it again. */
    data object FileInterrupted : AddNotice

    /** Refused; choosing the QR code again asks once more. */
    data object CameraDenied : AddNotice

    /** Refused for good: Android no longer asks, so the notice offers the app's settings. */
    data object CameraSettings : AddNotice

    data object CameraUnavailable : AddNotice

    /** The QR code is one of a series: a kubeconfig is read from a single code only. */
    data object ScanTooLarge : AddNotice

    /** The QR code holds no kubeconfig. What it holds is never shown. */
    data object ScanNotKubeconfig : AddNotice

    data object SourceUnavailable : AddNotice

    /** The text is not a kubeconfig. The reader's reason is not shown: a parser message may quote the text. */
    data object NotKubeconfig : AddNotice

    data object NoContexts : AddNotice

    /** The review was dropped: the vault locked or the app restarted. The file is never kept, so it has to be loaded again. */
    data object ReviewLost : AddNotice

    /** The manual cluster was refused by the import rules. */
    data class Rejected(val rejection: ImportRejection) : AddNotice

    /** Adding a credential again: the kubeconfig has none of the cluster's kind for its server. */
    data object NoMatchingContext : AddNotice

    /** Adding a credential again: the vault has one that can be used, and it stays. */
    data object CredentialStillThere : AddNotice

    data class Failed(val failure: KubeFailure) : AddNotice
}

/**
 * The paste field. The text is secret and untrusted; the screen masks it and shows only its size. One over the limit is
 * [tooLarge] and nothing of it is kept: its start alone could still read as a kubeconfig, with clusters missing.
 */
@Immutable
data class PasteState(val text: SecretText = SecretText(), val tooLarge: Boolean = false) {
    val lines: Int get() = if (text.isEmpty) 0 else text.value.count { it == '\n' } + 1

    companion object {
        fun of(text: String): PasteState =
            if (text.length > KubeconfigLimits.MAX_CHARS) PasteState(tooLarge = true) else PasteState(SecretText(text))
    }
}

/** One line of the result: a stored cluster with its next steps, or a context that was refused. */
@Immutable
sealed interface ResultRow {
    data class Imported(
        val id: ClusterId,
        val name: String,
        val code: String,
        val environment: Environment,
        val server: String,
        /** Verified TLS: the next step is confirming the server's CA. */
        val needsTrust: Boolean,
        /** An OIDC cluster: the next step is the login. */
        val needsLogin: Boolean,
        val insecure: Boolean,
    ) : ResultRow

    data class Rejected(val contextName: String, val rejection: ImportRejection) : ResultRow
}

@Immutable
data class AddClusterState(
    val step: AddStep = AddStep.CHOOSE,
    /** The source of the review on screen, so Back returns to it. */
    val source: SourceKind? = null,
    val busy: Boolean = false,
    val notice: AddNotice? = null,
    val paste: PasteState = PasteState(),
    val manual: ManualForm = ManualForm(),
    /** Shown after the first attempt to add, so an untouched form is not covered in errors. */
    val manualErrors: Set<ManualError> = emptySet(),
    val review: ReviewState? = null,
    val result: List<ResultRow> = emptyList(),
    /** Contexts of the file that were deselected or blocked, for the result's summary. */
    val dropped: Int = 0,
    /** The last change of any text field that this state knows of (`rememberFieldText`). */
    val typed: Int = 0,
    /** The demo cluster is not there, so the first step offers it. False until the clusters are read. */
    val demoOffered: Boolean = false,
    /** The user asked for the demo cluster and it could not be added. */
    val demoFailed: Boolean = false,
) {
    /** True on the steps where system Back goes to the previous step; on the first step and the result it leaves. */
    val backStaysInFlow: Boolean get() = step == AddStep.PASTE || step == AddStep.MANUAL || step == AddStep.REVIEW
}

sealed interface AddClusterIntent {
    data class Choose(val source: SourceKind) : AddClusterIntent

    /** Adds the demo cluster and opens it. */
    data object TryDemo : AddClusterIntent

    /** The platform picker or scanner returned. Sent by the ViewModel itself after [Choose]; public for tests. */
    data class Picked(val source: SourceKind, val result: PickResult) : AddClusterIntent

    /** [edit] is the field's number of the change, as in every intent of a text field below. */
    data class Paste(val text: String, val edit: Int = 0) : AddClusterIntent

    data object SubmitPaste : AddClusterIntent

    data class EditManual(val field: ManualField, val value: String, val edit: Int = 0) : AddClusterIntent

    data class EditSecret(val field: SecretField, val value: String, val edit: Int = 0) : AddClusterIntent

    data class ManualEnvironment(val environment: Environment) : AddClusterIntent

    data class ManualTlsChoice(val tls: ManualTls) : AddClusterIntent

    data class ManualAuthChoice(val auth: ManualAuth) : AddClusterIntent

    data class AcknowledgeHomelab(val acknowledged: Boolean) : AddClusterIntent

    data object SubmitManual : AddClusterIntent

    data class Select(val contextName: String, val selected: Boolean) : AddClusterIntent

    data class Rename(val contextName: String, val name: String, val edit: Int = 0) : AddClusterIntent

    data class Recode(val contextName: String, val code: String, val edit: Int = 0) : AddClusterIntent

    data class SetEnvironment(val contextName: String, val environment: Environment) : AddClusterIntent

    data class SetOptIn(val contextName: String, val optIn: InsecureOptIn, val enabled: Boolean) : AddClusterIntent

    data class Share(val contextName: String, val share: Boolean) : AddClusterIntent

    data object Import : AddClusterIntent

    data class OpenTrust(val id: ClusterId) : AddClusterIntent

    data class OpenLogin(val id: ClusterId) : AddClusterIntent

    /** Leaves the flow from the result. */
    data object Finish : AddClusterIntent

    /** The screen's own back arrow: one step back inside the flow, then out of it. */
    data object Back : AddClusterIntent

    data object DismissNotice : AddClusterIntent

    /** The notice's Open settings, after Android stopped asking for the camera. */
    data object OpenCameraSettings : AddClusterIntent
}
