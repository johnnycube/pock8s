package io.github.johnnycube.pock8s.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The app's own line icons on a 24 grid with a 1.8 stroke. Drawn here instead of taken from an icon font or the
 * Material icons artifact: the set is small, it never falls back to an emoji on any platform, and the stroke weight
 * matches the Atkinson type. Icons are tinted by `Icon`, so the colour comes from the theme.
 */
object Pock8sIcons {
    val Home: ImageVector by lazy { outline("home", "M4 11 L12 4 L20 11", "M6 9.5 V20 H18 V9.5") }
    val Lock: ImageVector by lazy { outline("lock", "M5.5 11 H18.5 V20.5 H5.5 Z", "M8.5 11 V8 A3.5 3.5 0 0 1 15.5 8 V11", "M12 14.5 V17") }
    val LockOpen: ImageVector by lazy { outline("lock-open", "M5.5 11 H18.5 V20.5 H5.5 Z", "M8.5 11 V8 A3.5 3.5 0 0 1 15.2 6.6") }
    val Search: ImageVector by lazy { outline("search", "M10.5 4.5 A6 6 0 1 0 10.5 16.5 A6 6 0 1 0 10.5 4.5 Z", "M15 15 L20 20") }
    val Close: ImageVector by lazy { outline("close", "M6 6 L18 18", "M18 6 L6 18") }
    val Back: ImageVector by lazy { outline("back", "M15 5 L8 12 L15 19") }
    val ChevronRight: ImageVector by lazy { outline("chevron-right", "M9.5 5.5 L16 12 L9.5 18.5") }
    val ChevronDown: ImageVector by lazy { outline("chevron-down", "M6.5 9.5 L12 15 L17.5 9.5") }
    val ChevronUp: ImageVector by lazy { outline("chevron-up", "M6.5 14.5 L12 9 L17.5 14.5") }
    val Star: ImageVector by lazy { outline("star", STAR) }
    val StarFilled: ImageVector by lazy { filled("star-filled", STAR) }
    val History: ImageVector by lazy { outline("history", "M4.6 13 A7.5 7.5 0 1 0 6.7 6.7", "M4.5 4.2 V8.4 H8.7", "M12 8 V12.2 L15 14") }
    val Refresh: ImageVector by lazy { outline("refresh", "M19.4 13 A7.5 7.5 0 1 1 17.3 6.7", "M19.5 4.2 V8.4 H15.3") }
    val Activity: ImageVector by lazy { outline("activity", "M3 12 H7 L9.5 6 L14 18 L16.5 12 H21") }

    /** Three sliders: values set by hand, as in the manual entry of a cluster. Not the app's settings, see [Settings]. */
    val Sliders: ImageVector by lazy { outline("sliders", "M4 7 H13", "M17 7 H20", "M15 5 V9", "M4 17 H7", "M11 17 H20", "M9 15 V19") }

    /** A gear, the app's settings: three sliders beside Manage and Add on Home read as a cluster filter. */
    val Settings: ImageVector by lazy { outline("settings", GEAR, "M12 9.2 A2.8 2.8 0 1 0 12 14.8 A2.8 2.8 0 1 0 12 9.2 Z") }
    val Insecure: ImageVector by lazy {
        outline("insecure", "M12 3 L19 6 V11.5 C19 16 15.8 19.4 12 21 C8.2 19.4 5 16 5 11.5 V6 Z", "M12 8 V12.5", "M12 15.6 V15.7")
    }
    val Key: ImageVector by lazy {
        outline("key", "M7.5 10 A3.5 3.5 0 1 0 7.5 17 A3.5 3.5 0 1 0 7.5 10 Z", "M11 13.5 H20", "M17 13.5 V16.5", "M20 13.5 V16")
    }
    val Cluster: ImageVector by lazy {
        outline("cluster", "M12 3.5 L20 7.8 L12 12 L4 7.8 Z", "M4 12.2 L12 16.5 L20 12.2", "M4 16.5 L12 20.8 L20 16.5")
    }
    val Namespace: ImageVector by lazy {
        outline(
            "namespace",
            "M9 4 C7.2 4 7 5 7 7 V10 C7 11.2 6.2 12 5 12 C6.2 12 7 12.8 7 14 V17 C7 19 7.2 20 9 20",
            "M15 4 C16.8 4 17 5 17 7 V10 C17 11.2 17.8 12 19 12 C17.8 12 17 12.8 17 14 V17 C17 19 16.8 20 15 20",
        )
    }
    val Kind: ImageVector by lazy {
        outline("kind", "M4 4 H10 V10 H4 Z", "M17 4 A3 3 0 1 0 17 10 A3 3 0 1 0 17 4 Z", "M7 13.5 L10.5 20 H3.5 Z", "M14 14 H20 V20 H14 Z")
    }
    val Add: ImageVector by lazy { outline("add", "M12 5 V19", "M5 12 H19") }

    /** A change, as a delta: a status of an object whose dry run changes it (M4-8), beside the plus of a new one. */
    val Delta: ImageVector by lazy { outline("delta", "M12 5 L19.5 18.5 H4.5 Z") }

    /** More actions of a screen, in a menu. */
    val More: ImageVector by lazy { outline("more", "M12 5.4 V5.6", "M12 11.9 V12.1", "M12 18.4 V18.6") }

    /** The info zone of a list row: opens the detail. */
    val Info: ImageVector by lazy {
        outline("info", "M12 3.8 A8.2 8.2 0 1 0 12 20.2 A8.2 8.2 0 1 0 12 3.8 Z", "M12 11 V16.5", "M12 7.6 V7.7")
    }
    val Blocked: ImageVector by lazy { outline("blocked", "M12 4 A8 8 0 1 0 12 20 A8 8 0 1 0 12 4 Z", "M6.4 6.4 L17.6 17.6") }

    /** Scan a QR code: three finder patterns and a few modules, the same as poctos's. */
    val QrCode: ImageVector by lazy {
        outline(
            "qr-code",
            "M4 4 H10 V10 H4 Z",
            "M14 4 H20 V10 H14 Z",
            "M4 14 H10 V20 H4 Z",
            "M14 14 V16.5",
            "M17.5 14 H20",
            "M20 17.5 V20",
            "M14 20 H16.5",
            "M17 17 V17.1",
        )
    }

    /** The search-suggestion arrow, pointing up into the field: puts a suggestion into the input to continue from there. */
    val InsertIntoField: ImageVector by lazy { outline("insert-into-field", "M17.5 17.5 L7 7", "M7 14.5 V7 H14.5") }

    /** Eight teeth between radii 6.7 and 8.9 around the centre, the root joined by arcs. */
    private const val GEAR =
        "M10.27 5.53 L10.61 3.21 L13.39 3.21 L13.73 5.53 A6.7 6.7 0 0 1 15.35 6.2 L17.23 4.8 L19.2 6.77 L17.8 8.65 " +
            "A6.7 6.7 0 0 1 18.47 10.27 L20.79 10.61 L20.79 13.39 L18.47 13.73 A6.7 6.7 0 0 1 17.8 15.35 L19.2 17.23 L17.23 19.2 L15.35 " +
            "17.8 " +
            "A6.7 6.7 0 0 1 13.73 18.47 L13.39 20.79 L10.61 20.79 L10.27 18.47 A6.7 6.7 0 0 1 8.65 17.8 L6.77 19.2 L4.8 17.23 L6.2 15.35 " +
            "A6.7 6.7 0 0 1 5.53 13.73 L3.21 13.39 L3.21 10.61 L5.53 10.27 A6.7 6.7 0 0 1 6.2 8.65 L4.8 6.77 L6.77 4.8 L8.65 6.2 " +
            "A6.7 6.7 0 0 1 10.27 5.53 Z"

    private const val STAR = "M12 3.5 L14.6 9 L20.5 9.6 L16 13.6 L17.3 19.5 L12 16.5 L6.7 19.5 L8 13.6 L3.5 9.6 L9.4 9 Z"

    private fun outline(name: String, vararg paths: String): ImageVector = build(name) { builder ->
        paths.forEach { data ->
            builder.addPath(
                pathData = addPathNodes(data),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }

    private fun filled(name: String, vararg paths: String): ImageVector = build(name) { builder ->
        paths.forEach { data ->
            builder.addPath(
                pathData = addPathNodes(data),
                fill = SolidColor(Color.Black),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }

    private inline fun build(name: String, block: (ImageVector.Builder) -> Unit): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        block(builder)
        return builder.build()
    }
}
