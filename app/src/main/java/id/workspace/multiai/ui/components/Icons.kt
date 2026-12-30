package id.workspace.multiai.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object AppIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply(block).build()

    val Account: ImageVector by lazy {
        icon("Account") {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero) {
                moveTo(12f, 12f)
                curveTo(14.21f, 12f, 16f, 10.21f, 16f, 8f)
                reflectiveCurveTo(14.21f, 4f, 12f, 4f)
                reflectiveCurveTo(8f, 5.79f, 8f, 8f)
                reflectiveCurveTo(9.79f, 12f, 12f, 12f)
                close()
                moveTo(12f, 14f)
                curveTo(9.33f, 14f, 4f, 15.34f, 4f, 18f)
                verticalLineTo(20f)
                horizontalLineTo(20f)
                verticalLineTo(18f)
                curveTo(20f, 15.34f, 14.67f, 14f, 12f, 14f)
                close()
            }
        }
    }

    val Monitor: ImageVector by lazy {
        icon("Monitor") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 13f)
                horizontalLineTo(7f)
                lineTo(10f, 6f)
                lineTo(14f, 18f)
                lineTo(17f, 11f)
                horizontalLineTo(21f)
                verticalLineTo(13f)
                horizontalLineTo(18.3f)
                lineTo(14f, 22f)
                lineTo(10f, 10f)
                lineTo(8.3f, 15f)
                horizontalLineTo(3f)
                close()
            }
        }
    }

    val Session: ImageVector by lazy {
        icon("Session") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(4f, 6f)
                horizontalLineTo(20f)
                verticalLineTo(10f)
                horizontalLineTo(4f)
                close()
                moveTo(4f, 14f)
                horizontalLineTo(20f)
                verticalLineTo(18f)
                horizontalLineTo(4f)
                close()
            }
        }
    }

    val Settings: ImageVector by lazy {
        icon("Settings") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 15.5f)
                curveTo(10.07f, 15.5f, 8.5f, 13.93f, 8.5f, 12f)
                reflectiveCurveTo(10.07f, 8.5f, 12f, 8.5f)
                reflectiveCurveTo(15.5f, 10.07f, 15.5f, 12f)
                reflectiveCurveTo(13.93f, 15.5f, 12f, 15.5f)
                close()
                moveTo(19.4f, 13f)
                lineTo(21f, 14.2f)
                lineTo(19f, 17.6f)
                lineTo(17.1f, 16.9f)
                lineTo(15.5f, 17.8f)
                lineTo(15.2f, 19.8f)
                horizontalLineTo(11.2f)
                lineTo(10.9f, 17.8f)
                lineTo(9.3f, 16.9f)
                lineTo(7.4f, 17.6f)
                lineTo(5.4f, 14.2f)
                lineTo(7f, 13f)
                verticalLineTo(11f)
                lineTo(5.4f, 9.8f)
                lineTo(7.4f, 6.4f)
                lineTo(9.3f, 7.1f)
                lineTo(10.9f, 6.2f)
                lineTo(11.2f, 4.2f)
                horizontalLineTo(15.2f)
                lineTo(15.5f, 6.2f)
                lineTo(17.1f, 7.1f)
                lineTo(19f, 6.4f)
                lineTo(21f, 9.8f)
                lineTo(19.4f, 11f)
                close()
            }
        }
    }

    val Add: ImageVector by lazy {
        icon("Add") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(19f, 13f)
                horizontalLineTo(13f)
                verticalLineTo(19f)
                horizontalLineTo(11f)
                verticalLineTo(13f)
                horizontalLineTo(5f)
                verticalLineTo(11f)
                horizontalLineTo(11f)
                verticalLineTo(5f)
                horizontalLineTo(13f)
                verticalLineTo(11f)
                horizontalLineTo(19f)
                close()
            }
        }
    }

    val MoreVert: ImageVector by lazy {
        icon("MoreVert") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 8f)
                curveTo(13.1f, 8f, 14f, 7.1f, 14f, 6f)
                reflectiveCurveTo(13.1f, 4f, 12f, 4f)
                reflectiveCurveTo(10f, 4.9f, 10f, 6f)
                reflectiveCurveTo(10.9f, 8f, 12f, 8f)
                close()
                moveTo(12f, 10f)
                curveTo(10.9f, 10f, 10f, 10.9f, 10f, 12f)
                reflectiveCurveTo(10.9f, 14f, 12f, 14f)
                reflectiveCurveTo(14f, 13.1f, 14f, 12f)
                reflectiveCurveTo(13.1f, 10f, 12f, 10f)
                close()
                moveTo(12f, 16f)
                curveTo(10.9f, 16f, 10f, 16.9f, 10f, 18f)
                reflectiveCurveTo(10.9f, 20f, 12f, 20f)
                reflectiveCurveTo(14f, 19.1f, 14f, 18f)
                reflectiveCurveTo(13.1f, 16f, 12f, 16f)
                close()
            }
        }
    }

    val Refresh: ImageVector by lazy {
        icon("Refresh") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(17.65f, 6.35f)
                curveTo(16.2f, 4.9f, 14.21f, 4f, 12f, 4f)
                curveTo(7.58f, 4f, 4.01f, 7.58f, 4.01f, 12f)
                reflectiveCurveTo(7.58f, 20f, 12f, 20f)
                curveTo(15.73f, 20f, 18.84f, 17.45f, 19.73f, 14f)
                horizontalLineTo(17.65f)
                curveTo(16.83f, 16.33f, 14.61f, 18f, 12f, 18f)
                curveTo(8.69f, 18f, 6f, 15.31f, 6f, 12f)
                reflectiveCurveTo(8.69f, 6f, 12f, 6f)
                curveTo(13.66f, 6f, 15.14f, 6.69f, 16.22f, 7.78f)
                lineTo(13f, 11f)
                horizontalLineTo(20f)
                verticalLineTo(4f)
                close()
            }
        }
    }

    val Close: ImageVector by lazy {
        icon("Close") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(19f, 6.41f)
                lineTo(17.59f, 5f)
                lineTo(12f, 10.59f)
                lineTo(6.41f, 5f)
                lineTo(5f, 6.41f)
                lineTo(10.59f, 12f)
                lineTo(5f, 17.59f)
                lineTo(6.41f, 19f)
                lineTo(12f, 13.41f)
                lineTo(17.59f, 19f)
                lineTo(19f, 17.59f)
                lineTo(13.41f, 12f)
                close()
            }
        }
    }

    val Desktop: ImageVector by lazy {
        icon("Desktop") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(21f, 2f)
                horizontalLineTo(3f)
                curveTo(1.9f, 2f, 1f, 2.9f, 1f, 4f)
                verticalLineTo(16f)
                curveTo(1f, 17.1f, 1.9f, 18f, 3f, 18f)
                horizontalLineTo(10f)
                verticalLineTo(20f)
                horizontalLineTo(8f)
                verticalLineTo(22f)
                horizontalLineTo(16f)
                verticalLineTo(20f)
                horizontalLineTo(14f)
                verticalLineTo(18f)
                horizontalLineTo(21f)
                curveTo(22.1f, 18f, 23f, 17.1f, 23f, 16f)
                verticalLineTo(4f)
                curveTo(23f, 2.9f, 22.1f, 2f, 21f, 2f)
                close()
                moveTo(21f, 16f)
                horizontalLineTo(3f)
                verticalLineTo(4f)
                horizontalLineTo(21f)
                close()
            }
        }
    }

    val Power: ImageVector by lazy {
        icon("Power") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(13f, 3f)
                horizontalLineTo(11f)
                verticalLineTo(13f)
                horizontalLineTo(13f)
                close()
                moveTo(17.83f, 5.17f)
                lineTo(16.41f, 6.59f)
                curveTo(17.99f, 7.86f, 19f, 9.81f, 19f, 12f)
                curveTo(19f, 15.87f, 15.87f, 19f, 12f, 19f)
                reflectiveCurveTo(5f, 15.87f, 5f, 12f)
                curveTo(5f, 9.81f, 6.01f, 7.86f, 7.58f, 6.58f)
                lineTo(6.17f, 5.17f)
                curveTo(4.23f, 6.82f, 3f, 9.26f, 3f, 12f)
                curveTo(3f, 16.97f, 7.03f, 21f, 12f, 21f)
                reflectiveCurveTo(21f, 16.97f, 21f, 12f)
                curveTo(21f, 9.26f, 19.77f, 6.82f, 17.83f, 5.17f)
                close()
            }
        }
    }

    val Grid: ImageVector by lazy {
        icon("Grid") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 3f)
                horizontalLineTo(11f)
                verticalLineTo(11f)
                horizontalLineTo(3f)
                close()
                moveTo(13f, 3f)
                horizontalLineTo(21f)
                verticalLineTo(11f)
                horizontalLineTo(13f)
                close()
                moveTo(3f, 13f)
                horizontalLineTo(11f)
                verticalLineTo(21f)
                horizontalLineTo(3f)
                close()
                moveTo(13f, 13f)
                horizontalLineTo(21f)
                verticalLineTo(21f)
                horizontalLineTo(13f)
                close()
            }
        }
    }

    val List: ImageVector by lazy {
        icon("List") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(4f, 6f)
                horizontalLineTo(20f)
                verticalLineTo(8f)
                horizontalLineTo(4f)
                close()
                moveTo(4f, 11f)
                horizontalLineTo(20f)
                verticalLineTo(13f)
                horizontalLineTo(4f)
                close()
                moveTo(4f, 16f)
                horizontalLineTo(20f)
                verticalLineTo(18f)
                horizontalLineTo(4f)
                close()
            }
        }
    }

    val Warning: ImageVector by lazy {
        icon("Warning") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(1f, 21f)
                horizontalLineTo(23f)
                lineTo(12f, 2f)
                close()
                moveTo(13f, 18f)
                horizontalLineTo(11f)
                verticalLineTo(16f)
                horizontalLineTo(13f)
                close()
                moveTo(13f, 14f)
                horizontalLineTo(11f)
                verticalLineTo(10f)
                horizontalLineTo(13f)
                close()
            }
        }
    }

    val Chat: ImageVector by lazy {
        icon("Chat") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(20f, 2f)
                horizontalLineTo(4f)
                curveTo(2.9f, 2f, 2f, 2.9f, 2f, 4f)
                verticalLineTo(22f)
                lineTo(6f, 18f)
                horizontalLineTo(20f)
                curveTo(21.1f, 18f, 22f, 17.1f, 22f, 16f)
                verticalLineTo(4f)
                curveTo(22f, 2.9f, 21.1f, 2f, 20f, 2f)
                close()
            }
        }
    }
}
