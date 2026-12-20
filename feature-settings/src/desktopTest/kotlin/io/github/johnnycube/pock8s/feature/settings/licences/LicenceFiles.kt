package io.github.johnnycube.pock8s.feature.settings.licences

import io.github.johnnycube.pock8s.domain.port.LicenceTexts
import io.github.johnnycube.pock8s.domain.usecase.settings.ReadLicenceFile
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * The licence folders of the repository, as the build packages them into the APK (`assets/licenses/`): the tests show the
 * real index and the real texts. Gradle runs a test in its module's directory.
 */
internal object LicenceFiles {
    val folders: List<File> = listOf(File("../ui-kit/licenses"), File("../app-android/licenses"))

    val texts = LicenceTexts { name -> folders.map { File(it, name) }.firstOrNull { it.isFile }?.readText() }

    val useCases = LicencesUseCases(ReadLicenceFile(texts))

    private val catalogue = LicenceCatalogue(ReadLicenceFile(texts))

    val entries: List<LicenceEntry> by lazy { runBlocking { catalogue.entries() } ?: error("index.json does not parse") }

    fun entry(id: String): LicenceEntry = entries.first { it.id == id }

    /** Every file of the folders, which the APK holds under the same name. */
    val files: List<File> by lazy { folders.flatMap { it.listFiles { file -> file.isFile }.orEmpty().toList() } }

    fun bytes(name: String): List<Byte> = files.first { it.name == name }.readBytes().toList()
}

/** A fixed list for the goldens: they should not change with every dependency the real index gains. */
internal val SampleEntries = listOf(
    LicenceEntry(
        "pock8s",
        LicenceGroup.APP,
        "pock8s",
        "Apache License 2.0",
        "The app itself.",
        listOf("Apache-2.0.txt", "pock8s-NOTICE.txt"),
    ),
    LicenceEntry(
        "atkinson-next",
        LicenceGroup.FONTS,
        "Atkinson Hyperlegible Next",
        "SIL Open Font License 1.1",
        "The text face of the app.",
        listOf("AtkinsonHyperlegibleNext-OFL.txt"),
    ),
    LicenceEntry(
        "atkinson-mono",
        LicenceGroup.FONTS,
        "Atkinson Hyperlegible Mono",
        "SIL Open Font License 1.1",
        "The monospace face of names, YAML and logs.",
        listOf("AtkinsonHyperlegibleMono-OFL.txt"),
    ),
    LicenceEntry(
        "kotlin",
        LicenceGroup.LIBRARIES,
        "Kotlin and kotlinx",
        "Apache License 2.0",
        "The language runtime and coroutines.",
        listOf("Apache-2.0.txt"),
    ),
    LicenceEntry(
        "okhttp",
        LicenceGroup.LIBRARIES,
        "OkHttp and Okio",
        "Apache License 2.0; Public Suffix List: Mozilla Public License 2.0",
        "HTTP and I/O. OkHttp carries the Public Suffix List.",
        listOf("Apache-2.0.txt", "MPL-2.0.txt"),
    ),
    LicenceEntry(
        "sqlcipher",
        LicenceGroup.LIBRARIES,
        "SQLCipher for Android",
        "BSD 3-Clause License",
        "Encrypts the local database.",
        listOf("SQLCipher-BSD-3-Clause.txt"),
    ),
)

internal fun sampleList(selected: String? = null) = LicencesState(LicenceList.Ready(LicenceCatalogue.sections(SampleEntries)), selected)

internal fun sampleText(id: String): LicenceTextState {
    val entry = SampleEntries.first { it.id == id }
    return LicenceTextState.Ready(
        entry,
        entry.texts.map {
            LicenceBody(it, LicenceFiles.files.first { file -> file.name == it }.readText())
        },
    )
}
