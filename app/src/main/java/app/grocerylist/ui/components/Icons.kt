package app.grocerylist.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** One line-icon set: 24x24, stroke 1.6, round caps and joins, no fill. Tinted by the caller. */
private fun lineIcon(name: String, vararg paths: String, autoMirror: Boolean = false): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = autoMirror).apply {
        paths.forEach { data ->
            addPath(
                pathData = addPathNodes(data),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

val ListIcon: ImageVector = lineIcon(
    "List",
    "M3.7 7a1.3 1.3 0 1 0 2.6 0a1.3 1.3 0 1 0-2.6 0",
    "M3.7 12a1.3 1.3 0 1 0 2.6 0a1.3 1.3 0 1 0-2.6 0",
    "M3.7 17a1.3 1.3 0 1 0 2.6 0a1.3 1.3 0 1 0-2.6 0",
    "M9 7h11M9 12h11M9 17h11",
)

val HomeIcon: ImageVector = lineIcon("Home", "M4 10.5L12 4l8 6.5V20a1 1 0 0 1-1 1h-4.5v-5.5h-5V21H5a1 1 0 0 1-1-1z")

val SettingsIcon: ImageVector = lineIcon(
    "Settings",
    "M18.31 10.07L20.86 10.44L20.86 13.56L18.31 13.93L17.83 15.10L19.37 17.16L17.16 19.37L15.10 17.83L13.93 18.31L13.56 20.86L10.44 20.86L10.07 18.31L8.90 17.83L6.84 19.37L4.63 17.16L6.17 15.10L5.69 13.93L3.14 13.56L3.14 10.44L5.69 10.07L6.17 8.90L4.63 6.84L6.84 4.63L8.90 6.17L10.07 5.69L10.44 3.14L13.56 3.14L13.93 5.69L15.10 6.17L17.16 4.63L19.37 6.84L17.83 8.90Z",
    "M14.8 12A2.8 2.8 0 1 1 9.2 12A2.8 2.8 0 1 1 14.8 12Z",
)

val BackIcon: ImageVector = lineIcon("Back", "M19 12H5M11 18l-6-6 6-6", autoMirror = true)
val ChevronRightIcon: ImageVector = lineIcon("ChevronRight", "M9 6l6 6-6 6", autoMirror = true)
val CheckIcon: ImageVector = lineIcon("Check", "M5 12.5l4.5 4.5L19 7.5")
val TrashIcon: ImageVector = lineIcon("Trash", "M4 7h16", "M9 7V4.5h6V7", "M6 7l1 13h10l1-13")
val SearchIcon: ImageVector = lineIcon("Search", "M4 10.5a6.5 6.5 0 1 0 13 0a6.5 6.5 0 1 0-13 0", "M15.2 15.2L20 20")
val CloseIcon: ImageVector = lineIcon("Close", "M6 6l12 12M18 6L6 18")
val HelpIcon: ImageVector = lineIcon(
    "Help",
    "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0",
    "M9.5 9.5a2.5 2.5 0 1 1 3.5 2.3c-.6.3-1 .8-1 1.5v.7",
    "M12 17h.01",
)
val RefreshIcon: ImageVector = lineIcon(
    "Refresh",
    "M3 12a9 9 0 0 1 15.5-6.2L21 8",
    "M21 3v5h-5",
    "M21 12a9 9 0 0 1-15.5 6.2L3 16",
    "M3 21v-5h5",
)
/** Arrow up out of a tray: share and export are the same action here. */
val ShareIcon: ImageVector = lineIcon("Share", "M12 3v12M8 7l4-4 4 4", "M5 12v7h14v-7")
val ExportIcon: ImageVector = lineIcon("Export", "M12 15V4M8 8l4-4 4 4", "M5 14v5h14v-5")
val ImportIcon: ImageVector = lineIcon("Import", "M12 4v11M8 11l4 4 4-4", "M5 14v5h14v-5")
/** Six dots in two columns of three. */
val GripIcon: ImageVector = lineIcon("Grip", "M9 6h.01M15 6h.01M9 12h.01M15 12h.01M9 18h.01M15 18h.01")
val MinusIcon: ImageVector = lineIcon("Minus", "M5 12h14")
val PlusIcon: ImageVector = lineIcon("Plus", "M12 5v14M5 12h14")
val BasketIcon: ImageVector = lineIcon("Basket", "M4 10h16l-1.6 9H5.6L4 10z", "M8 10l4-6 4 6")
val SyncIcon: ImageVector = lineIcon(
    "Sync",
    "M4 12a8 8 0 0 1 14-5.3L20 9",
    "M20 4v5h-5",
    "M20 12a8 8 0 0 1-14 5.3L4 15",
    "M4 20v-5h5",
)
val MenuIcon: ImageVector = lineIcon("Menu", "M4 7h16M4 12h16M4 17h16")
