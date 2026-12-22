package com.alfred.wearbridge.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Semantic 24dp crisp vector icon set for WearBridge 2.0 (zero emojis).
 *
 * Every top-level tab and feature domain gets a unique, unmistakable icon built on a
 * 24x24 grid with 1.8dp rounded strokes (or solid fill for active bottom nav states).
 */
object WearBridgeIcons {

    private fun strokeIcon(
        name: String,
        strokeWidth: Float = 1.85f,
        block: ImageVector.Builder.(stroke: SolidColor, width: Float) -> Unit,
    ): ImageVector {
        val stroke = SolidColor(Color.Black)
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            block(stroke, strokeWidth)
        }.build()
    }

    /** Tab 1: Watch cockpit dial (outline). */
    val WatchCockpit: ImageVector by lazy {
        strokeIcon("WatchCockpit") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(9f, 2.5f)
                lineTo(15f, 2.5f)
                moveTo(9f, 21.5f)
                lineTo(15f, 21.5f)
                moveTo(9.5f, 2.5f)
                lineTo(8.5f, 6.2f)
                moveTo(14.5f, 2.5f)
                lineTo(15.5f, 6.2f)
                moveTo(8.5f, 17.8f)
                lineTo(9.5f, 21.5f)
                moveTo(15.5f, 17.8f)
                lineTo(14.5f, 21.5f)
            }
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 5.5f)
                arcToRelative(6.5f, 6.5f, 0f, true, true, 0f, 13f)
                arcToRelative(6.5f, 6.5f, 0f, true, true, 0f, -13f)
                close()
            }
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 9f)
                lineTo(12f, 12f)
                lineTo(14.5f, 13.5f)
            }
        }
    }

    /** Tab 1: Watch cockpit dial (filled active state). */
    val WatchCockpitFilled: ImageVector by lazy {
        val fill = SolidColor(Color.Black)
        ImageVector.Builder(
            name = "WatchCockpitFilled",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(stroke = fill, strokeLineWidth = 2.0f, strokeLineCap = StrokeCap.Round) {
                moveTo(9.2f, 3f)
                lineTo(14.8f, 3f)
                moveTo(9.2f, 21f)
                lineTo(14.8f, 21f)
            }
            path(fill = fill, pathFillType = PathFillType.EvenOdd) {
                moveTo(12f, 5f)
                arcToRelative(7f, 7f, 0f, true, true, 0f, 14f)
                arcToRelative(7f, 7f, 0f, true, true, 0f, -14f)
                close()
                moveTo(11.1f, 8.6f)
                verticalLineTo(12.4f)
                lineTo(14.3f, 14.2f)
                lineTo(15.2f, 12.7f)
                lineTo(12.8f, 11.4f)
                verticalLineTo(8.6f)
                close()
            }
        }.build()
    }

    /** Tab 2: Bidirectional sync arrows. */
    val SyncBidirectional: ImageVector by lazy {
        strokeIcon("SyncBidirectional") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4.5f, 8.5f)
                lineTo(19.5f, 8.5f)
                moveTo(15.5f, 4.5f)
                lineTo(19.5f, 8.5f)
                lineTo(15.5f, 12.5f)
                moveTo(19.5f, 15.5f)
                lineTo(4.5f, 15.5f)
                moveTo(8.5f, 11.5f)
                lineTo(4.5f, 15.5f)
                lineTo(8.5f, 19.5f)
            }
        }
    }

    /** Tab 2: Bidirectional sync arrows (bold active state). */
    val SyncBidirectionalFilled: ImageVector by lazy {
        strokeIcon("SyncBidirectionalFilled", strokeWidth = 2.4f) { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4.5f, 8.2f)
                lineTo(19.5f, 8.2f)
                moveTo(15.2f, 4.2f)
                lineTo(19.5f, 8.2f)
                lineTo(15.2f, 12.2f)
                moveTo(19.5f, 15.8f)
                lineTo(4.5f, 15.8f)
                moveTo(8.8f, 11.8f)
                lineTo(4.5f, 15.8f)
                lineTo(8.8f, 19.8f)
            }
        }
    }

    /** Tab 3: Ecosystem modular four-node hub (outline). */
    val EcosystemHub: ImageVector by lazy {
        strokeIcon("EcosystemHub") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 6f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                horizontalLineTo(9f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(9f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(6f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                close()
                moveTo(13f, 15f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                horizontalLineTo(18f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(18f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(15f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                close()
                moveTo(4f, 15f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                horizontalLineTo(9f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(18f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(6f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                close()
            }
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(16.5f, 4f)
                lineTo(16.5f, 11f)
                moveTo(13f, 7.5f)
                lineTo(20f, 7.5f)
            }
        }
    }

    /** Tab 3: Ecosystem hub (filled active state). */
    val EcosystemHubFilled: ImageVector by lazy {
        val fill = SolidColor(Color.Black)
        ImageVector.Builder(
            name = "EcosystemHubFilled",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = fill) {
                moveTo(3.5f, 6f)
                arcToRelative(2.5f, 2.5f, 0f, false, true, 2.5f, -2.5f)
                horizontalLineTo(9f)
                arcToRelative(2.5f, 2.5f, 0f, false, true, 2.5f, 2.5f)
                verticalLineTo(9f)
                arcToRelative(2.5f, 2.5f, 0f, false, true, -2.5f, 2.5f)
                horizontalLineTo(6f)
                arcToRelative(2.5f, 2.5f, 0f, false, true, -2.5f, -2.5f)
                close()
                moveTo(12.5f, 15f)
                arcToRelative(2.5f, 2.5f, 0f, false, true, 2.5f, -2.5f)
                horizontalLineTo(18f)
                arcToRelative(2.5f, 2.5f, 0f, false, true, 2.5f, 2.5f)
                verticalLineTo(18f)
                arcToRelative(2.5f, 2.5f, 0f, false, true, -2.5f, 2.5f)
                horizontalLineTo(15f)
                arcToRelative(2.5f, 2.5f, 0f, false, true, -2.5f, -2.5f)
                close()
                moveTo(3.5f, 15f)
                arcToRelative(2.5f, 2.5f, 0f, false, true, 2.5f, -2.5f)
                horizontalLineTo(9f)
                arcToRelative(2.5f, 2.5f, 0f, false, true, 2.5f, 2.5f)
                verticalLineTo(18f)
                arcToRelative(2.5f, 2.5f, 0f, false, true, -2.5f, 2.5f)
                horizontalLineTo(6f)
                arcToRelative(2.5f, 2.5f, 0f, false, true, -2.5f, -2.5f)
                close()
            }
            path(stroke = fill, strokeLineWidth = 2.4f, strokeLineCap = StrokeCap.Round) {
                moveTo(16.5f, 4f)
                lineTo(16.5f, 11f)
                moveTo(13f, 7.5f)
                lineTo(20f, 7.5f)
            }
        }.build()
    }

    /** Dashboard TopBar right action: Environment & permission shield check. */
    val ShieldCheck: ImageVector by lazy {
        strokeIcon("ShieldCheck") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3f)
                lineTo(19f, 6f)
                verticalLineTo(11.5f)
                curveTo(19f, 16.2f, 15.9f, 19.8f, 12f, 21f)
                curveTo(8.1f, 19.8f, 5f, 16.2f, 5f, 11.5f)
                verticalLineTo(6f)
                close()
            }
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(9f, 12.2f)
                lineTo(11.2f, 14.4f)
                lineTo(15.5f, 9.8f)
            }
        }
    }

    /** DND & Sleep crescent moon icon. */
    val MoonSleep: ImageVector by lazy {
        strokeIcon("MoonSleep") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(19.5f, 14.5f)
                arcToRelative(7.5f, 7.5f, 0f, true, true, -10f, -10f)
                arcToRelative(6f, 6f, 0f, false, false, 10f, 10f)
                close()
            }
        }
    }

    /** Theater & wearing auto-mute icon. */
    val TheaterVolumeOff: ImageVector by lazy {
        strokeIcon("TheaterVolumeOff") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(11f, 5.5f)
                lineTo(6.5f, 9f)
                horizontalLineTo(3.5f)
                verticalLineTo(15f)
                horizontalLineTo(6.5f)
                lineTo(11f, 18.5f)
                close()
                moveTo(15.5f, 9.5f)
                lineTo(20.5f, 14.5f)
                moveTo(20.5f, 9.5f)
                lineTo(15.5f, 14.5f)
            }
        }
    }

    /** Timer, world clock & calendar icon. */
    val TimerCalendar: ImageVector by lazy {
        strokeIcon("TimerCalendar") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4.5f, 6.5f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                horizontalLineTo(17.5f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(18f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(6.5f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                close()
                moveTo(8f, 2.8f)
                verticalLineTo(5.8f)
                moveTo(16f, 2.8f)
                verticalLineTo(5.8f)
                moveTo(4.5f, 9.2f)
                horizontalLineTo(19.5f)
                moveTo(12f, 12.2f)
                verticalLineTo(14.8f)
                lineTo(14f, 16f)
            }
        }
    }

    /** Health Bridge pulse icon. */
    val HeartPulse: ImageVector by lazy {
        strokeIcon("HeartPulse") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(3.5f, 12.5f)
                horizontalLineTo(7f)
                lineTo(9.2f, 7.2f)
                lineTo(12.2f, 17f)
                lineTo(14.8f, 10.5f)
                lineTo(16.6f, 12.5f)
                horizontalLineTo(20.5f)
            }
        }
    }

    /** Watch APK push package install icon. */
    val PackageInstall: ImageVector by lazy {
        strokeIcon("PackageInstall") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4.5f, 8.5f)
                lineTo(12f, 4f)
                lineTo(19.5f, 8.5f)
                verticalLineTo(15.5f)
                lineTo(12f, 20f)
                lineTo(4.5f, 15.5f)
                close()
                moveTo(12f, 9f)
                verticalLineTo(15.5f)
                moveTo(9.5f, 13f)
                lineTo(12f, 15.5f)
                lineTo(14.5f, 13f)
            }
        }
    }

    /** Voice recorder enhancement mic icon. */
    val MicWave: ImageVector by lazy {
        strokeIcon("MicWave") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3.5f)
                arcToRelative(3f, 3f, 0f, false, true, 3f, 3f)
                verticalLineTo(11f)
                arcToRelative(3f, 3f, 0f, false, true, -6f, 0f)
                verticalLineTo(6.5f)
                arcToRelative(3f, 3f, 0f, false, true, 3f, -3f)
                close()
                moveTo(6.5f, 11f)
                arcToRelative(5.5f, 5.5f, 0f, false, false, 11f, 0f)
                moveTo(12f, 16.5f)
                verticalLineTo(20.5f)
                moveTo(9f, 20.5f)
                horizontalLineTo(15f)
            }
        }
    }

    /** Remote camera controller shutter icon. */
    val CameraShutter: ImageVector by lazy {
        strokeIcon("CameraShutter") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 8.5f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                horizontalLineTo(8.2f)
                lineTo(9.8f, 4.5f)
                horizontalLineTo(14.2f)
                lineTo(15.8f, 6.5f)
                horizontalLineTo(18f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(17.5f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(6f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                close()
            }
            path(stroke = s, strokeLineWidth = w) {
                moveTo(12f, 9.5f)
                arcToRelative(3.5f, 3.5f, 0f, true, true, 0f, 7f)
                arcToRelative(3.5f, 3.5f, 0f, true, true, 0f, -7f)
                close()
            }
        }
    }

    /** DirtyFrag watch plugin terminal icon. */
    val WatchTerminal: ImageVector by lazy {
        strokeIcon("WatchTerminal") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 6f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                horizontalLineTo(18f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(18f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(6f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                close()
                moveTo(8f, 9.5f)
                lineTo(11f, 12f)
                lineTo(8f, 14.5f)
                moveTo(13f, 14.5f)
                horizontalLineTo(16.5f)
            }
        }
    }

    /** Hook compatibility & environment diagnostic shield icon. */
    val HookShieldScan: ImageVector by lazy {
        strokeIcon("HookShieldScan") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3f)
                lineTo(19f, 6f)
                verticalLineTo(11.5f)
                curveTo(19f, 16.2f, 15.9f, 19.8f, 12f, 21f)
                curveTo(8.1f, 19.8f, 5f, 16.2f, 5f, 11.5f)
                verticalLineTo(6f)
                close()
                moveTo(9.5f, 11.5f)
                horizontalLineTo(14.5f)
                moveTo(12f, 9f)
                verticalLineTo(14f)
            }
        }
    }

    /** Root process keep-alive guard icon. */
    val ProcessGuard: ImageVector by lazy {
        strokeIcon("ProcessGuard") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3f)
                lineTo(19f, 6f)
                verticalLineTo(11.5f)
                curveTo(19f, 16.2f, 15.9f, 19.8f, 12f, 21f)
                curveTo(8.1f, 19.8f, 5f, 16.2f, 5f, 11.5f)
                verticalLineTo(6f)
                close()
                moveTo(12.8f, 8f)
                lineTo(9.8f, 12.2f)
                horizontalLineTo(12.2f)
                lineTo(11.2f, 16f)
                lineTo(14.2f, 11.8f)
                horizontalLineTo(11.8f)
                close()
            }
        }
    }

    /** Battery telemetry bolt icon. */
    val BatteryBolt: ImageVector by lazy {
        strokeIcon("BatteryBolt") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(13.2f, 3.5f)
                lineTo(6.5f, 13f)
                horizontalLineTo(11.8f)
                lineTo(10.8f, 20.5f)
                lineTo(17.5f, 11f)
                horizontalLineTo(12.2f)
                close()
            }
        }
    }

    /** Bluetooth telemetry link icon. */
    val BluetoothPulse: ImageVector by lazy {
        strokeIcon("BluetoothPulse") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(7f, 7.5f)
                lineTo(17f, 16.5f)
                lineTo(12f, 20.5f)
                verticalLineTo(3.5f)
                lineTo(17f, 7.5f)
                lineTo(7f, 16.5f)
            }
        }
    }

    /** Root Wi-Fi password sync icon. */
    val WifiSync: ImageVector by lazy {
        strokeIcon("WifiSync") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(3.5f, 9.2f)
                curveTo(8.2f, 4.8f, 15.8f, 4.8f, 20.5f, 9.2f)
                moveTo(6.8f, 12.8f)
                curveTo(9.7f, 10.1f, 14.3f, 10.1f, 17.2f, 12.8f)
                moveTo(10f, 16.2f)
                curveTo(11.1f, 15.2f, 12.9f, 15.2f, 14f, 16.2f)
            }
            path(fill = s) {
                moveTo(12f, 18.2f)
                arcToRelative(1.3f, 1.3f, 0f, true, true, 0f, 2.6f)
                arcToRelative(1.3f, 1.3f, 0f, true, true, 0f, -2.6f)
                close()
            }
        }
    }

    /** Appearance & theme palette swatch icon. */
    val PaletteSwatch: ImageVector by lazy {
        strokeIcon("PaletteSwatch") { s, w ->
            path(stroke = s, strokeLineWidth = w, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3.5f)
                arcToRelative(8.5f, 8.5f, 0f, true, false, 0f, 17f)
                horizontalLineTo(13.5f)
                arcToRelative(2f, 2f, 0f, false, false, 1.5f, -3.3f)
                arcToRelative(1.8f, 1.8f, 0f, false, true, 1.3f, -3f)
                horizontalLineTo(18f)
                arcToRelative(2.5f, 2.5f, 0f, false, false, 2.5f, -2.5f)
                curveTo(20.5f, 7.1f, 16.7f, 3.5f, 12f, 3.5f)
                close()
            }
            path(fill = s) {
                moveTo(8f, 10.2f)
                arcToRelative(1.1f, 1.1f, 0f, true, true, 0f, 2.2f)
                arcToRelative(1.1f, 1.1f, 0f, true, true, 0f, -2.2f)
                close()
                moveTo(11.5f, 7.2f)
                arcToRelative(1.1f, 1.1f, 0f, true, true, 0f, 2.2f)
                arcToRelative(1.1f, 1.1f, 0f, true, true, 0f, -2.2f)
                close()
                moveTo(15.3f, 8.7f)
                arcToRelative(1.1f, 1.1f, 0f, true, true, 0f, 2.2f)
                arcToRelative(1.1f, 1.1f, 0f, true, true, 0f, -2.2f)
                close()
            }
        }
    }
}
