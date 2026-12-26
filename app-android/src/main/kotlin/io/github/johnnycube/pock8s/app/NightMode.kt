package io.github.johnnycube.pock8s.app

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import io.github.johnnycube.pock8s.domain.model.ThemeChoice

/** The night mode Android should know the app by: System leaves it to Android, the others fix it. */
fun applicationNightModeOf(choice: ThemeChoice): Int = when (choice) {
    ThemeChoice.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
    ThemeChoice.DARK, ThemeChoice.TRUE_BLACK -> UiModeManager.MODE_NIGHT_YES
    ThemeChoice.LIGHT -> UiModeManager.MODE_NIGHT_NO
}

/**
 * Tells Android (12 and later) the app's night mode, which it keeps across starts, so the splash screen it draws before
 * the app runs matches the chosen theme. Android 11 has no such call: there the splash follows the system's dark theme
 * and can flash in the other one for a moment. MainActivity stays when the call changes the night mode
 * (`configChanges` in the manifest), so a screen reader keeps its place.
 */
fun syncApplicationNightMode(context: Context, choice: ThemeChoice) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(applicationNightModeOf(choice))
}
