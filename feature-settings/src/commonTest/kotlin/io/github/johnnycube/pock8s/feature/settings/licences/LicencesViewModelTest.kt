package io.github.johnnycube.pock8s.feature.settings.licences

import io.github.johnnycube.pock8s.domain.testing.FakeLicenceTexts
import io.github.johnnycube.pock8s.domain.usecase.settings.ReadLicenceFile
import io.github.johnnycube.pock8s.feature.settings.StackNavigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class LicencesViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val navigator = StackNavigator()
    private val texts = FakeLicenceTexts(
        mutableMapOf(
            "index.json" to """
                {"entries": [
                  {"id": "pock8s", "group": "app", "name": "pock8s", "licence": "Apache License 2.0", "texts": ["Apache-2.0.txt", "NOTICE.txt"]},
                  {"id": "mono", "group": "fonts", "name": "Mono", "licence": "OFL", "note": "A typeface.", "texts": ["Mono-OFL.txt"]},
                  {"id": "kotlin", "group": "libraries", "name": "Kotlin", "licence": "Apache License 2.0", "texts": ["Apache-2.0.txt"], "modules": ["org.jetbrains.kotlin:*"]}
                ]}
            """.trimIndent(),
            "Apache-2.0.txt" to "Apache License\nVersion 2.0\n",
            "NOTICE.txt" to "pock8s\n",
            "Mono-OFL.txt" to "Copyright (c) Mono\n",
        ),
    )
    private val useCases = LicencesUseCases(ReadLicenceFile(texts))

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.list(): LicencesViewModel {
        val viewModel = useCases.viewModel(navigator, backgroundScope)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    private fun TestScope.text(id: String): LicenceTextViewModel = useCases.textViewModel(id, navigator, backgroundScope)

    private fun start() {
        navigator.navigate(Route.Settings)
        navigator.drill(Route.Licences)
    }

    @Test
    fun `the list is the index of the package by group and nothing is selected`() = runTest(dispatcher) {
        start()
        val state = list().state.value
        val ready = assertIs<LicenceList.Ready>(state.list)
        assertEquals(listOf(LicenceGroup.APP, LicenceGroup.FONTS, LicenceGroup.LIBRARIES), ready.sections.map { it.group })
        assertNull(state.selected)
    }

    @Test
    fun `a package without an index says so and reads it again on Retry`() = runTest(dispatcher) {
        val index = texts.files.remove("index.json")!!
        val licences = list()
        assertEquals(LicenceList.Unavailable, licences.state.value.list)
        texts.files["index.json"] = index
        licences.onIntent(LicencesIntent.Retry)
        assertIs<LicenceList.Ready>(licences.state.value.list)
    }

    @Test
    fun `opening an entry goes one level deeper and the list shows it selected`() = runTest(dispatcher) {
        start()
        val licences = list()
        licences.onIntent(LicencesIntent.Open("mono"))
        assertEquals(Route.LicenceText("mono"), navigator.stack.value.top)
        assertEquals(listOf(Route.Settings, Route.Licences, Route.LicenceText("mono")), navigator.stack.value.routes)
        assertEquals("mono", licences.state.value.selected)
    }

    /** Beside the list a tap on another entry replaces the text: Back then leaves the text, not every text read so far. */
    @Test
    fun `opening another entry replaces the open text and Back leaves it in one step`() = runTest(dispatcher) {
        start()
        val licences = list()
        licences.onIntent(LicencesIntent.Open("mono"))
        licences.onIntent(LicencesIntent.Open("kotlin"))
        assertEquals(listOf(Route.Settings, Route.Licences, Route.LicenceText("kotlin")), navigator.stack.value.routes)
        licences.onIntent(LicencesIntent.Open("kotlin"))
        assertEquals(3, navigator.stack.value.routes.size, "the same entry again changes nothing")
        navigator.back()
        assertEquals(Route.Licences, navigator.stack.value.top)
        assertNull(licences.state.value.selected)
    }

    @Test
    fun `Back follows the stack to the settings`() = runTest(dispatcher) {
        start()
        list().onIntent(LicencesIntent.Back)
        assertEquals(Route.Settings, navigator.stack.value.top)
    }

    @Test
    fun `the texts of an entry are its files whole and a file the package lacks is null`() = runTest(dispatcher) {
        texts.files.remove("NOTICE.txt")
        val state = assertIs<LicenceTextState.Ready>(text("pock8s").state.value)
        assertEquals("pock8s", state.entry.name)
        assertEquals(listOf(LicenceBody("Apache-2.0.txt", "Apache License\nVersion 2.0\n"), LicenceBody("NOTICE.txt", null)), state.bodies)
    }

    @Test
    fun `an id the index lacks is unknown and a package without an index is unavailable`() = runTest(dispatcher) {
        assertEquals(LicenceTextState.Unknown, text("gone").state.value)
        texts.files.remove("index.json")
        assertEquals(LicenceTextState.Unavailable, text("mono").state.value)
    }

    @Test
    fun `Retry reads a missing text again`() = runTest(dispatcher) {
        val notice = texts.files.remove("NOTICE.txt")!!
        val licences = text("pock8s")
        texts.files["NOTICE.txt"] = notice
        licences.onIntent(LicenceTextIntent.Retry)
        val state = assertIs<LicenceTextState.Ready>(licences.state.value)
        assertEquals(LicenceBody("NOTICE.txt", "pock8s\n"), state.bodies.last())
    }

    @Test
    fun `Back from a text pops one level and from nowhere it opens the list`() = runTest(dispatcher) {
        start()
        navigator.drill(Route.LicenceText("mono"))
        text("mono").onIntent(LicenceTextIntent.Back)
        assertEquals(Route.Licences, navigator.stack.value.top)
        navigator.navigate(Route.LicenceText("mono"))
        text("mono").onIntent(LicenceTextIntent.Back)
        assertEquals(Route.Licences, navigator.stack.value.top)
    }
}
