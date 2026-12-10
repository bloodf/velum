package dev.velum.app.ui.brand

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * First-party provider brand marks and bespoke Velum AI vector icons.
 *
 * Defined as pure Compose [ImageVector]s (matching Vezuna's brand SVG path geometry) so they
 * render identically across Android, iOS, Desktop, and Robolectric tests with zero runtime
 * resource-loader I/O.
 */
object VelumBrandIcons {
    /** Official OpenAI / ChatGPT hexagonal blossom knot. */
    val ChatGptMark: ImageVector by lazy {
        filledIcon(
            name = "ChatGptMark",
            pathData = "M22.282,9.821a5.985,5.985 0 0,0 -0.516,-4.91 6.046,6.046 0 0,0 -6.51,-2.9A6.065,6.065 0 0,0 4.981,4.182a5.985,5.985 0 0,0 -3.998,2.9 6.046,6.046 0 0,0 0.743,7.097 5.98,5.98 0 0,0 0.51,4.911 6.051,6.051 0 0,0 6.515,2.9A5.985,5.985 0 0,0 13.26,24a6.056,6.056 0 0,0 5.772,-4.206 5.99,5.99 0 0,0 3.997,-2.9 6.056,6.056 0 0,0 -0.747,-7.073zM13.26,22.43a4.476,4.476 0 0,1 -2.876,-1.04l0.141,-0.081 4.779,-2.758a0.795,0.795 0 0,0 0.392,-0.681v-6.737l2.02,1.168a0.071,0.071 0 0,1 0.038,0.052v5.583a4.504,4.504 0 0,1 -4.494,4.494zM3.6,18.304a4.47,4.47 0 0,1 -0.535,-3.014l0.142,0.085 4.783,2.759a0.771,0.771 0 0,0 0.78,0l5.843,-3.369v2.332a0.08,0.08 0 0,1 -0.033,0.062L9.74,19.95a4.5,4.5 0 0,1 -6.14,-1.646zM2.34,7.896a4.485,4.485 0 0,1 2.366,-1.973V11.6a0.766,0.766 0 0,0 0.388,0.676l5.815,3.355 -2.02,1.168a0.076,0.076 0 0,1 -0.071,0L4.02,14.032A4.504,4.504 0 0,1 2.34,7.896zM18.937,11.751l-5.843,-3.369 2.02,-1.168a0.076,0.076 0 0,1 0.071,0l4.83,2.791a4.494,4.494 0 0,1 -0.676,8.105v-5.678a0.79,0.79 0 0,0 -0.402,-0.681zM20.948,8.725l-0.142,-0.085 -4.774,-2.782a0.776,0.776 0 0,0 -0.785,0L9.409,9.23V6.897a0.066,0.066 0 0,1 0.028,-0.061l4.83,-2.787a4.5,4.5 0 0,1 6.68,4.66zM8.306,12.863l-2.02,-1.164a0.08,0.08 0 0,1 -0.038,-0.057V6.075a4.5,4.5 0 0,1 7.375,-3.453l-0.142,0.08L8.704,5.46a0.795,0.795 0 0,0 -0.393,0.681zm1.097,-2.365l2.602,-1.5 2.607,1.5v2.999l-2.597,1.5 -2.607,-1.5z",
        )
    }

    /** Official Anthropic / Claude 8-ray starburst mark. */
    val ClaudeMark: ImageVector by lazy {
        filledIcon(
            name = "ClaudeMark",
            pathData = "M11.1,2.5h1.8v6.2l4.4,-4.4 1.3,1.3 -4.4,4.4h6.3v1.8h-6.3l4.4,4.4 -1.3,1.3 -4.4,-4.4v6.4h-1.8v-6.4l-4.4,4.4 -1.3,-1.3 4.4,-4.4H2.5v-1.8h6.3L4.4,5.6 5.7,4.3l4.4,4.4V2.5z",
        )
    }

    /** Official Google Gemini smooth 4-point star mark. */
    val GeminiMark: ImageVector by lazy {
        filledIcon(
            name = "GeminiMark",
            pathData = "M12,2C12,7.52 7.52,12 2,12C7.52,12 12,16.48 12,22C12,16.48 16.48,12 22,12C16.48,12 12,7.52 12,2Z",
        )
    }

    /** On-device / custom silicon chip mark for local models and custom endpoints. */
    val Chip: ImageVector by lazy {
        val stroke = SolidColor(Color.Black)
        ImageVector.Builder(
            name = "Chip",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            addPath(
                pathData = PathParser()
                    .parsePathString("M 8 6 H 16 A 2 2 0 0 1 18 8 V 16 A 2 2 0 0 1 16 18 H 8 A 2 2 0 0 1 6 16 V 8 A 2 2 0 0 1 8 6 Z")
                    .toNodes(),
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            addPath(
                pathData = PathParser()
                    .parsePathString("M 9 2 v 4 M 15 2 v 4 M 9 18 v 4 M 15 18 v 4 M 2 9 h 4 M 2 15 h 4 M 18 9 h 4 M 18 15 h 4 M 10 10 h 4 v 4 h -4 Z")
                    .toNodes(),
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
    }

    /** Bespoke Velum AI icon: smooth cubic-Bezier 4-point neural star + two orbital accent sparkles. */
    val VelumAi: ImageVector by lazy {
        val fill = SolidColor(Color.Black)
        ImageVector.Builder(
            name = "VelumAi",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            addPath(
                pathData = PathParser()
                    .parsePathString("M10.2,3.4C10.2,8.1 7.6,10.7 2.9,10.7C7.6,10.7 10.2,13.3 10.2,18.0C10.2,13.3 12.8,10.7 17.5,10.7C12.8,10.7 10.2,8.1 10.2,3.4Z")
                    .toNodes(),
                fill = fill,
            )
            addPath(
                pathData = PathParser()
                    .parsePathString("M18.6,2.2C18.6,4.2 17.5,5.3 15.5,5.3C17.5,5.3 18.6,6.4 18.6,8.4C18.6,6.4 19.7,5.3 21.7,5.3C19.7,5.3 18.6,4.2 18.6,2.2Z")
                    .toNodes(),
                fill = fill,
            )
            addPath(
                pathData = PathParser()
                    .parsePathString("M17.8,15.6C17.8,17.0 17.0,17.8 15.6,17.8C17.0,17.8 17.8,18.6 17.8,20.0C17.8,18.6 18.6,17.8 20.0,17.8C18.6,17.8 17.8,17.0 17.8,15.6Z")
                    .toNodes(),
                fill = fill,
            )
        }.build()
    }

    private fun filledIcon(name: String, pathData: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            addPath(
                pathData = PathParser().parsePathString(pathData).toNodes(),
                fill = SolidColor(Color.Black),
            )
        }.build()
}
