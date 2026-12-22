package io.github.johnnycube.pock8s.feature.settings.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorIssue
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptors
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test

/** Settings › Descriptors (M6-4): the list, the trust prompt and a refused file, in the matrix and with large text. */
class DescriptorsScreenshotTest {

    @Test
    fun list() = ScreenshotMatrix.capture("descriptors") {
        DescriptorsScreen(DescriptorsState(UserDescriptors.Listed(DescriptorsSamples.files)), onIntent = {}, onImport = {})
    }

    @Test
    fun empty() = ScreenshotMatrix.capture("descriptors-empty", sizes = listOf(ScreenshotSize.COMPACT)) {
        DescriptorsScreen(DescriptorsState(UserDescriptors.Listed(emptyList())), onIntent = {}, onImport = {})
    }

    /** A removal waiting for its confirmation, after an import that was refused as a file twice in use. */
    @Test
    fun removing() = ScreenshotMatrix.capture("descriptors-removing", sizes = listOf(ScreenshotSize.COMPACT)) {
        DescriptorsScreen(
            DescriptorsState(
                UserDescriptors.Listed(DescriptorsSamples.files),
                removing = DescriptorsSamples.files.first(),
                notice = DescriptorsNotice.AlreadyInUse("sha256:3fa2c1d04b7e8a91"),
            ),
            onIntent = {},
            onImport = {},
        )
    }

    /** The trust prompt of a file that replaces a built-in descriptor and an earlier file, with inert actions. */
    @Test
    fun trustPrompt() = ScreenshotMatrix.capture("descriptors-trust") {
        DescriptorsScreen(DescriptorsState(prompt = DescriptorPrompt.Trust(DescriptorsSamples.review)), onIntent = {}, onImport = {})
    }

    @Test
    fun trustPromptChanged() = ScreenshotMatrix.capture("descriptors-trust-changed", sizes = listOf(ScreenshotSize.COMPACT)) {
        DescriptorsScreen(DescriptorsState(prompt = DescriptorPrompt.Trust(DescriptorsSamples.review, changed = true)), onIntent = {
        }, onImport = {})
    }

    @Test
    fun refused() = ScreenshotMatrix.capture("descriptors-refused", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        val issues = listOf(
            DescriptorIssue(
                DescriptorProblem(DescriptorProblem.Code.UNKNOWN_FIELD, "spec.colums", 9, listOf("match, columns, health, sections")),
                0,
                "my-widget",
                GroupKind("example.com", "Widget"),
            ),
            DescriptorIssue(DescriptorProblem(DescriptorProblem.Code.SECRET_MATCH, "spec.match", 23), 1, "peek", GroupKind("", "Secret")),
        )
        DescriptorsScreen(DescriptorsState(prompt = DescriptorPrompt.Refused(issues)), onIntent = {}, onImport = {})
    }

    @Test
    fun largeFontList() = ScreenshotMatrix.captureLargeFont("descriptors", height = 2400) {
        DescriptorsScreen(DescriptorsState(UserDescriptors.Listed(DescriptorsSamples.files)), onIntent = {}, onImport = {})
    }

    @Test
    fun largeFontTrust() = ScreenshotMatrix.captureLargeFont("descriptors-trust", height = 4200) {
        DescriptorsScreen(DescriptorsState(prompt = DescriptorPrompt.Trust(DescriptorsSamples.review)), onIntent = {}, onImport = {})
    }
}
