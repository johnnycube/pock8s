// Stand-in for StateRestorationTester: its skiko implementation is a TODO in Compose Multiplatform 1.13.0
// (platformEncodeDecode throws NotImplementedError). Same mechanics: a SaveableStateRegistry is saved, the content is
// disposed and composed again from the saved values, as on rotation or process recreation.
package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotMutableState
import androidx.compose.ui.test.ComposeUiTest

class SaveRestoreTester(private val test: ComposeUiTest) {
    private var registry by mutableStateOf(SaveableStateRegistry(null, ::canBeSaved))
    private var emitContent by mutableStateOf(true)

    fun setContent(content: @Composable () -> Unit) {
        test.setContent {
            // Toggling instead of keying keeps the composite key hashes that saved values are stored under.
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                if (emitContent) content()
            }
        }
    }

    fun emulateSaveAndRestore() {
        val saved = test.runOnIdle { registry.performSave() }
        test.runOnIdle { emitContent = false }
        test.waitForIdle()
        test.runOnIdle {
            registry = SaveableStateRegistry(saved, ::canBeSaved)
            emitContent = true
        }
        test.waitForIdle()
    }

    /** What an Android Bundle takes, roughly: anything else would crash on a device and must fail here too. */
    private fun canBeSaved(value: Any): Boolean = when (value) {
        is String, is Boolean, is Int, is Long, is Float, is Double, is Char, is Short, is Byte -> true
        is List<*> -> value.all { it == null || canBeSaved(it) }
        // rememberSaveable { mutableStateOf(x) } saves the state object itself; Android accepts it when x fits a Bundle.
        is SnapshotMutableState<*> -> value.value.let { it == null || canBeSaved(it) }
        is Map<*, *> -> value.all { (k, v) -> k is String && (v == null || canBeSaved(v)) }
        else -> false
    }
}
