package com.dostup.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val PsiphonRed = Color(0xFFE84248)

@Composable
internal fun Chevron(modifier: Modifier, color: Color) {
    Canvas(modifier.size(18.dp)) {
        val u = size.width / 18
        drawLine(color, Offset(4*u, 7*u), Offset(9*u, 12*u), 1.8f*u, StrokeCap.Round)
        drawLine(color, Offset(9*u, 12*u), Offset(14*u, 7*u), 1.8f*u, StrokeCap.Round)
    }
}

@Composable
internal fun ProviderMark(provider: Provider, sizeDp: Dp) {
    Canvas(Modifier.size(sizeDp)) {
        scale(size.width / 26, pivot = Offset.Zero) {
            when (provider) {
                Provider.WARP -> {
                    drawPath(Path().apply {
                        moveTo(4.5f, 20f)
                        cubicTo(-1.3f, 20f, -1.5f, 11.6f, 4.8f, 11.2f)
                        cubicTo(6.6f, 3.2f, 17.3f, 3.2f, 19.3f, 11.1f)
                        lineTo(17.5f, 15.8f)
                        lineTo(9f, 16.9f)
                        lineTo(16.9f, 17.4f)
                        lineTo(16f, 20f)
                        close()
                    }, Color(0xFFFF8929))
                    drawPath(Path().apply {
                        moveTo(18f, 20f)
                        lineTo(21f, 11.4f)
                        cubicTo(27.5f, 11.4f, 27.1f, 20f, 22f, 20f)
                        close()
                    }, Color(0xFFFFBC54))
                }
                Provider.PSIPHON -> {
                    drawCircle(PsiphonRed, 12f, Offset(13f, 13f))
                    drawPath(Path().apply {
                        moveTo(10f, 20.5f)
                        lineTo(10f, 6.7f)
                        lineTo(14.1f, 6.7f)
                        cubicTo(20.5f, 6.7f, 20.5f, 15.3f, 14.1f, 15.3f)
                        lineTo(10f, 15.3f)
                    }, Color.White, style = Stroke(width = 3.1f))
                }
            }
        }
    }
}

/** Single 30 × 20 viewport for all flags, independent of the installed emoji font. */
@Composable
internal fun Flag(location: ExitLocation) {
    if (location == ExitLocation.AUTO) {
        Canvas(Modifier.size(25.dp)) {
            val stroke = Stroke(1.65f * size.width / 25)
            drawCircle(Palette.brand, size.width * .43f, style = stroke)
            drawOval(Palette.brand, Offset(size.width * .31f, size.height * .07f),
                Size(size.width * .38f, size.height * .86f), style = stroke)
            drawLine(Palette.brand, Offset(size.width * .07f, center.y),
                Offset(size.width * .93f, center.y), stroke.width)
        }
        return
    }
    val shape = RoundedCornerShape(4.dp)
    Canvas(Modifier.size(30.dp, 20.dp).clip(shape).border(.5.dp, Color.White.copy(alpha = .14f), shape)) {
        scale(size.width / 30, size.height / 20, pivot = Offset.Zero) {
            drawFlag(location)
        }
    }
}

private val red = Color(0xFFEB3143)
private val navy = Color(0xFF173C84)

private fun DrawScope.drawFlag(location: ExitLocation) {
    fun rect(color: Color, x: Float = 0f, y: Float = 0f, w: Float = 30f, h: Float = 20f) =
        drawRect(color, Offset(x, y), Size(w, h))
    val white = Color.White
    rect(white)
    when (location) {
        ExitLocation.AUTO -> Unit
        ExitLocation.AT, ExitLocation.NL, ExitLocation.DE -> {
            rect(if (location == ExitLocation.DE) Color(0xFF161619) else red, h = 20f / 3)
            if (location == ExitLocation.DE) rect(red, y = 20f / 3, h = 20f / 3)
            val bottom = when (location) {
                ExitLocation.DE -> Color(0xFFFFCA22)
                ExitLocation.NL -> navy
                else -> red
            }
            rect(bottom, y = 40f / 3, h = 20f / 3)
        }
        ExitLocation.FR -> {
            rect(navy, w = 10f)
            rect(red, x = 20f, w = 10f)
        }
        ExitLocation.FI, ExitLocation.SE -> {
            val sweden = location == ExitLocation.SE
            if (sweden) rect(Color(0xFF006FA7))
            val cross = if (sweden) Color(0xFFFFD137) else navy
            rect(cross, x = 8f, w = 4.5f)
            rect(cross, y = 7.75f, h = 4.5f)
        }
        ExitLocation.CH -> {
            rect(red)
            rect(white, x = 12.9f, y = 3.5f, w = 4.2f, h = 13f)
            rect(white, x = 8.5f, y = 7.9f, w = 13f, h = 4.2f)
        }
        ExitLocation.JP -> drawCircle(Color(0xFFC81B3C), 6f, Offset(15f, 10f))
        ExitLocation.CA -> {
            rect(red, w = 7f)
            rect(red, x = 23f, w = 7f)
            drawPath(Path().apply {
                moveTo(15f, 2.4f)
                lineTo(16.6f, 5.8f); lineTo(18.5f, 4.9f); lineTo(17.5f, 9.4f)
                lineTo(20f, 7.4f); lineTo(20.2f, 8.9f); lineTo(22f, 8.7f)
                lineTo(21.3f, 11f); lineTo(22f, 11.6f); lineTo(18f, 14.5f)
                lineTo(18.5f, 15.6f); lineTo(15.5f, 15.1f); lineTo(15.5f, 18f)
                lineTo(14.5f, 18f); lineTo(14.5f, 15.1f); lineTo(11.5f, 15.6f)
                lineTo(12f, 14.5f); lineTo(8f, 11.6f); lineTo(8.7f, 11f)
                lineTo(8f, 8.7f); lineTo(9.8f, 8.9f); lineTo(10f, 7.4f)
                lineTo(12.5f, 9.4f); lineTo(11.5f, 4.9f); lineTo(13.4f, 5.8f)
                close()
            }, red)
        }
        ExitLocation.GB -> {
            rect(navy)
            for ((color, width) in listOf(white to 4f, red to 1.6f)) {
                drawLine(color, Offset.Zero, Offset(30f, 20f), width)
                drawLine(color, Offset(0f, 20f), Offset(30f, 0f), width)
            }
            rect(white, x = 11.5f, w = 7f)
            rect(white, y = 6.5f, h = 7f)
            rect(red, x = 13f, w = 4f)
            rect(red, y = 8f, h = 4f)
        }
        ExitLocation.SG -> {
            rect(red, h = 10f)
            drawCircle(white, 3.9f, Offset(6f, 5f))
            drawCircle(red, 3.6f, Offset(7.5f, 5f))
            for (star in listOf(7.8f to 2.9f, 5.8f to 4.5f, 9.8f to 4.5f, 6.6f to 6.9f, 9f to 6.9f)) {
                drawCircle(white, .68f, Offset(star.first, star.second))
            }
        }
        ExitLocation.US -> {
            repeat(7) { rect(Color(0xFFC63246), y = it * 40f / 13, h = 20f / 13) }
            rect(navy, w = 13.5f, h = 140f / 13)
            repeat(9) { row ->
                repeat(6 - row % 2) { col ->
                    drawCircle(white, .4f, Offset(1.25f + col * 2.2f + row % 2 * 1.1f, 1f + row * 1.1f))
                }
            }
        }
    }
}
