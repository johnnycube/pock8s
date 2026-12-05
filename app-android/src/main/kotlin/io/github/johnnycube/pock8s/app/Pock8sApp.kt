package io.github.johnnycube.pock8s.app

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.feature.palette.PaletteEffect
import io.github.johnnycube.pock8s.feature.palette.PaletteIntent
import io.github.johnnycube.pock8s.feature.palette.PaletteScreen
import io.github.johnnycube.pock8s.feature.palette.PaletteViewModel
import io.github.johnnycube.pock8s.feature.shell.PaletteRequest
import io.github.johnnycube.pock8s.feature.shell.ShellIntent
import io.github.johnnycube.pock8s.feature.shell.ShellScreen
import io.github.johnnycube.pock8s.feature.shell.ShellViewModel
import io.github.johnnycube.pock8s.feature.shell.lock.LockScreen
import io.github.johnnycube.pock8s.feature.shell.lock.LockViewModel
import io.github.johnnycube.pock8s.ui.layout.AdaptiveLayout
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant

/**
 * The composition root of the UI. It owns what no feature may know: which ViewModels exist, that the palette drives the
 * shell's navigator, and that a locked vault hides everything behind the lock screen.
 *
 * The ViewModels belong to the activity's store, so rotation, resizing and split screen keep them; what must outlive
 * the process is in their `SavedStateHandle`. [AdaptiveLayout] measures the window, not the screen, so a split-screen
 * half gets the layout of its own width.
 */
@Composable
fun Pock8sApp(graph: AppGraph) {
    Pock8sTheme(ThemeVariant.DARK) {
        AdaptiveLayout {
            val vault by graph.credentialVault.state.collectAsStateWithLifecycle()
            if (vault == VaultState.Locked) {
                val lock = viewModel { LockViewModel(graph.unlockApp) }
                val state by lock.state.collectAsStateWithLifecycle()
                LockScreen(state, lock::onIntent)
            } else {
                Unlocked(graph)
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
