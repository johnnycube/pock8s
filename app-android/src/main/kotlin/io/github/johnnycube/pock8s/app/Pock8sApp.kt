package io.github.johnnycube.pock8s.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.johnnycube.pock8s.app.lock.LockGate
import io.github.johnnycube.pock8s.data.vault.KeySecurityLevel
import io.github.johnnycube.pock8s.feature.palette.PaletteEffect
import io.github.johnnycube.pock8s.feature.palette.PaletteIntent
import io.github.johnnycube.pock8s.feature.palette.PaletteScreen
import io.github.johnnycube.pock8s.feature.palette.PaletteViewModel
import io.github.johnnycube.pock8s.feature.shell.PaletteRequest
import io.github.johnnycube.pock8s.feature.shell.ShellIntent
import io.github.johnnycube.pock8s.feature.shell.ShellScreen
import io.github.johnnycube.pock8s.feature.shell.ShellViewModel
import io.github.johnnycube.pock8s.ui.layout.AdaptiveLayout
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlinx.coroutines.launch

/**
 * The composition root of the UI. It owns what no feature may know: which ViewModels exist, that the palette drives the
 * shell's navigator, and that the app lock hides everything behind the lock screen.
 *
 * [LockGate] composes the shell only while [AppLock][io.github.johnnycube.pock8s.app.lock.AppLock] says unlocked, so
 * the shell's ViewModels are created after the first unlock and nothing of a cluster is drawn before it. The ViewModels
 * belong to the activity's store, so rotation, resizing and split screen keep them; what must outlive the process is in
 * their `SavedStateHandle`. [AdaptiveLayout] measures the window, not the screen, so a split-screen half gets the
 * layout of its own width.
 */
@Composable
fun Pock8sApp(graph: AppGraph) {
    Pock8sTheme(ThemeVariant.DARK) {
        AdaptiveLayout {
            val lock = graph.appLock
            val state by lock.state.collectAsStateWithLifecycle()
            val keyLevel by graph.credentialVault.securityLevel.collectAsStateWithLifecycle()
            val scope = rememberCoroutineScope()
            // The canvas and the content colour every screen expects at the root (`Themed` in ui-testing does the same).
            // Test tags double as resource ids so the instrumented tests can tell the lock screen from the shell.
            Surface(
                modifier = Modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
                color = Pock8sTheme.colors.canvas,
                contentColor = Pock8sTheme.colors.text,
            ) {
                LockGate(
                    state = state,
                    softwareKeys = keyLevel == KeySecurityLevel.SOFTWARE,
                    onUnlock = lock::unlock,
                    onResume = lock::unlockOnResume,
                    onResetVault = {
                        scope.launch {
                            graph.credentialVault.reset()
                            lock.unlock()
                        }
                    },
                ) {
                    Box(Modifier.fillMaxSize().testTag(APP_CONTENT_TAG)) { Unlocked(graph) }
                }
            }
        }
    }
}

@Composable
private fun Unlocked(graph: AppGraph) {
    val shell = viewModel { ShellViewModel(createSavedStateHandle(), graph.shellUseCases) }
    val palette = viewModel { PaletteViewModel(createSavedStateHandle(), graph.paletteUseCases, shell.navigator) }
    val state by shell.state.collectAsStateWithLifecycle()
    BackHandler(enabled = state.consumesBack) { shell.back() }
    ShellScreen(
        state = state,
        onIntent = shell::onIntent,
        palette = { state.palette?.let { PaletteHost(palette, it, shell::onIntent) } },
    )
}

/** Connects the palette to the shell: the shell says when it opens, the palette says when it is done. */
@Composable
private fun PaletteHost(palette: PaletteViewModel, request: PaletteRequest, onShellIntent: (ShellIntent) -> Unit) {
    LaunchedEffect(request.id) { palette.onIntent(PaletteIntent.Open(request.id, request.prefill)) }
    LaunchedEffect(palette) {
        palette.effects.collect { effect ->
            when (effect) {
                PaletteEffect.Close -> onShellIntent(ShellIntent.ClosePalette)
                is PaletteEffect.OpenPicker -> onShellIntent(ShellIntent.OpenPicker(effect.slot))
            }
        }
    }
    val state by palette.state.collectAsStateWithLifecycle()
    PaletteScreen(state, palette::onIntent)
}

/** The root of everything the lock hides. */
const val APP_CONTENT_TAG: String = "app-content"
