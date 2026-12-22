package io.github.johnnycube.pock8s.feature.settings.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorIssue
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescriptorReview
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptorFile
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptors
import io.github.johnnycube.pock8s.ui.input.FilePickFailure
import io.github.johnnycube.pock8s.ui.input.TextFilePicker
import io.github.johnnycube.pock8s.ui.input.TextRefusal

/**
 * Settings › Descriptors (M6-4): the user's imported files with their trust, the import, the trust prompt and the
 * removal. Nothing of a file's text or of an open prompt is kept in saved state: the files are in the database, and a
 * prompt that a new process lost is opened again from the list ("Review").
 */
data class DescriptorsState(
    val list: UserDescriptors = UserDescriptors.Loading,
    val prompt: DescriptorPrompt? = null,
    /** The file whose removal waits for its confirmation. */
    val removing: UserDescriptorFile? = null,
    /** An import, a trust or a removal is under way: the actions take no taps. */
    val busy: Boolean = false,
    /** The picked file is being read. */
    val readingFile: Boolean = false,
    val notice: DescriptorsNotice? = null,
)

/** The sheet over the list. */
sealed interface DescriptorPrompt {
    /**
     * The trust prompt of a stored, not yet trusted file: "Use descriptor" or "Cancel". [changed]: what the file would do
     * changed since the prompt opened. [settling]: it changed a moment ago, and "Use descriptor" waits a second, so a tap
     * meant for the old prompt does not confirm the new one.
     */
    data class Trust(val review: DescriptorReview, val changed: Boolean = false, val settling: Boolean = false) : DescriptorPrompt

    /** The picked file did not pass and was not stored: every problem, with its line. */
    data class Refused(val issues: List<DescriptorIssue>) : DescriptorPrompt

    /** A stored file no longer passes this version's parser: it can only be removed. */
    data class NoLongerValid(val file: UserDescriptorFile, val issues: List<DescriptorIssue>) : DescriptorPrompt
}

sealed interface DescriptorsNotice {
    data class FileRefused(val reason: TextRefusal) : DescriptorsNotice

    data class FileFailed(val reason: FilePickFailure) : DescriptorsNotice

    data class AlreadyInUse(val label: String) : DescriptorsNotice

    data class TooMany(val limit: Int) : DescriptorsNotice

    data class Trusted(val label: String) : DescriptorsNotice

    data class Removed(val label: String) : DescriptorsNotice

    /** The file was removed or decided meanwhile, in another window of the app. */
    data object Gone : DescriptorsNotice

    /** The database or the security log failed; nothing changed. */
    data object Failed : DescriptorsNotice
}

sealed interface DescriptorsIntent {
    class Import(val picker: TextFilePicker) : DescriptorsIntent

    /** Opens the trust prompt of a pending file again. */
    data class Review(val id: Long) : DescriptorsIntent

    /** "Use descriptor" in the trust prompt. */
    data object Trust : DescriptorsIntent

    /** "Cancel" in the trust prompt: the pending file is removed. */
    data object Discard : DescriptorsIntent

    /** Closes a sheet; a pending file stays pending, listed as not trusted. */
    data object ClosePrompt : DescriptorsIntent

    data class AskRemove(val id: Long) : DescriptorsIntent

    data object ConfirmRemove : DescriptorsIntent

    data object CancelRemove : DescriptorsIntent

    data object DismissNotice : DescriptorsIntent

    data object Back : DescriptorsIntent
}
