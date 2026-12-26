package io.github.johnnycube.pock8s.app.guard

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.ui.action.ActionFlowHost
import io.github.johnnycube.pock8s.ui.action.ActionFlowState
import io.github.johnnycube.pock8s.ui.action.ActionStep
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

/**
 * The box that says what a write acts on, on Android: an earlier layout asked for the height it needs before it was laid out,
 * and got less than a name takes that wraps within itself. The name then stood past the box's edge, or not at all, and was not
 * told either. On the desktop the two agree, so the sweep over names is here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], qualifiers = "w840dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TargetNameTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theNameInTheTargetBoxIsDrawnAndTold() = theNameIsThere { ref, target ->
        ActionStep.ReadOnly(ref, StandardAction.RESTART, target)
    }

    /** The sheet with the button to hold, and with the field for the name above it: less room, and more that scrolls. */
    @Test
    fun theNameInAConfirmationToHoldIsDrawnAndTold() = theNameIsThere { ref, target ->
        ActionStep.Confirm(ref, StandardAction.DELETE, target, FACTS, Friction.ConfirmSheet(holdToConfirm = true))
    }

    @Test
    fun theNameInAConfirmationToTypeIsDrawnAndTold() = theNameIsThere { ref, target ->
        val typed = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, ref.name, showOwnedObjectCounts = true)
        ActionStep.Confirm(ref, StandardAction.DELETE, target, FACTS, Friction.ConfirmSheet(holdToConfirm = true, typed))
    }

    private fun theNameIsThere(stepOf: (ObjectRef, WriteTarget) -> ActionStep) {
        var width by mutableStateOf(411)
        var scale by mutableStateOf(1f)
        var target by mutableStateOf(target("Pod", NAMES.first()))
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                Pock8sTheme(ThemeVariant.DARK) {
                    Box(Modifier.width(width.dp).fillMaxHeight()) {
                        val step = stepOf(ObjectRef(GroupKind.POD, "w3-shop", target.names.single()), target)
                        val layout = if (width < TABLET) LayoutClass.COMPACT else LayoutClass.MEDIUM
                        ActionFlowHost(ActionFlowState(step), layout, onEvent = {}, keyboard = WindowInsets())
                    }
                }
            }
        }
        val missing = mutableListOf<String>()
        val shown = listOf(320, 360, 411, 412, TABLET).flatMap { dp -> listOf(1f, 1.3f, 2f).map { dp to it } }
        val named = listOf("Pod", "Deployment").flatMap { kind -> NAMES.map { kind to it } }
        shown.flatMap { one -> named.map { one to it } }.forEach { (size, what) ->
            val (dp, font) = size
            val (kind, name) = what
            width = dp
            scale = font
            target = target(kind, name)
            compose.waitForIdle()
            val box = compose.onNode(hasText("PRD") and hasText(kind)).fetchSemanticsNode()
            val drawn = compose.onAllNodes(hasText(name), useUnmergedTree = true).fetchSemanticsNodes()
            val told = box.config[SemanticsProperties.Text].any { it.text == name }
            // The field to type it in may show the name once more, outside the box.
            val whole = drawn.any {
                it.size.width > 0 && it.size.height > 0 && it.positionInRoot.x >= box.positionInRoot.x &&
                    it.positionInRoot.y >= box.positionInRoot.y &&
                    it.positionInRoot.x + it.size.width <= box.positionInRoot.x + box.size.width &&
                    it.positionInRoot.y + it.size.height <= box.positionInRoot.y + box.size.height
            }
            if (!told || !whole) missing += "$kind $name at $dp dp, font $font: told $told, drawn $whole"
        }
        assertEquals(emptyList(), missing)
    }

    private fun target(kind: String, name: String) =
        WriteTarget("PRD", "prod-eu-1", Environment.PRODUCTION, "w3-shop", kind, listOf(name))

    private companion object {
        const val TABLET = 700
        val FACTS = ActionFacts(StandardAction.DELETE)

        /** From one that stands beside its kind to one that wraps within itself. */
        val NAMES = "checkout-payment-reconciliation-worker-7d94db84f4-gr6xr".let { name -> (12..name.length step 2).map { name.take(it) } }
    }
}
