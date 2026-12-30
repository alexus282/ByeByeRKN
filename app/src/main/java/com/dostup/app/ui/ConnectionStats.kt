package com.dostup.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dostup.app.R
import com.dostup.app.vpn.ResponseLevel
import com.dostup.app.vpn.VpnController
import com.dostup.app.vpn.VpnStatus
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

@Composable
internal fun ConnectionStats(vpn: VpnController, session: VpnStatus.Connected) = key(session) {
    val traffic by vpn.traffic.collectAsStateWithLifecycle()
    val response by remember(vpn) { vpn.responseTimes(session) }.collectAsStateWithLifecycle(initialValue = null)
    val level = ResponseLevel.of(response)
    val latency = response?.let { formatLatency(it) } ?: "—"
    val down = rate(traffic.rxPerSecond)
    val up = rate(traffic.txPerSecond)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 300.dp * LocalDensity.current.fontScale
        val responseTitle = stringResource(R.string.stat_response)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (compact) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .metricTileSurface()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Signal(level)
                    Text(responseTitle, color = Palette.textTertiary, fontSize = 12.sp)
                    MetricValue(latency)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!compact) {
                    Metric(responseTitle, latency, Modifier.weight(1f)) { Signal(level) }
                }
                Metric(stringResource(R.string.stat_download), down, Modifier.weight(1f)) {
                    Arrow(download = true)
                }
                Metric(stringResource(R.string.stat_upload), up, Modifier.weight(1f)) {
                    Arrow(download = false)
                }
            }
        }
    }
}

/** Crisp symmetrically shaded recessed tile harmonized with tvSculptedSurface (no blur). */
private fun Modifier.metricTileSurface(): Modifier =
    this
        .clip(RoundedCornerShape(14.dp))
        .drawWithCache {
            val radiusPx = 14.dp.toPx()
            val radius = CornerRadius(radiusPx)
            val hair = 1.dp.toPx()
            val bottom = Offset(0f, size.height)
            val fill = Brush.linearGradient(
                listOf(Color(0xFF17171C), Color(0xFF111115)),
                Offset.Zero,
                bottom,
            )
            val rim = Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = 0.08f),
                    Color.White.copy(alpha = 0.11f),
                    Color.White.copy(alpha = 0.15f),
                ),
                Offset.Zero,
                bottom,
            )
            onDrawBehind {
                drawRoundRect(fill, Offset.Zero, size, radius)
                drawRoundRect(
                    brush = rim,
                    topLeft = Offset(hair / 2f, hair / 2f),
                    size = Size(size.width - hair, size.height - hair),
                    cornerRadius = CornerRadius(radiusPx - hair / 2f),
                    style = Stroke(hair),
                )
            }
        }

@Composable
private fun Metric(
    label: String, value: String, modifier: Modifier, icon: @Composable () -> Unit,
) {
    Column(
        modifier
            .metricTileSurface()
            .padding(horizontal = 8.dp, vertical = 11.dp)
            .semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon()
            Text(label, color = Palette.textTertiary, fontSize = 12.sp, lineHeight = 14.sp)
        }
        Spacer(Modifier.height(6.dp))
        MetricValue(value)
    }
}

@Composable
private fun MetricValue(value: String) {
    Text(
        ltr(value),
        color = Palette.textPrimary,
        fontSize = 16.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        style = MiuixTheme.textStyles.main.copy(baselineShift = BaselineShift.None),
    )
}

@Composable
private fun Signal(level: ResponseLevel) {
    val (target, description) = when (level) {
        ResponseLevel.GOOD -> Color(0xFF4ADE80) to R.string.response_good
        ResponseLevel.FAIR -> Color(0xFFFACC15) to R.string.response_fair
        ResponseLevel.SLOW -> Palette.danger to R.string.response_slow
        ResponseLevel.UNKNOWN -> Palette.bgPanel to R.string.response_unknown
    }
    val color by animateColorAsState(target, tween(180), label = "response")
    val label = stringResource(description)
    Canvas(Modifier.size(14.dp).semantics { contentDescription = label }) {
        val unit = size.width / 14f
        val baseline = 12f * unit
        repeat(3) { i ->
            val height = (4f + 3f * i) * unit
            drawRoundRect(
                if (i < level.bars) color else Palette.bgPanel,
                Offset((1f + i * 4.4f) * unit, baseline - height),
                Size(3.1f * unit, height), CornerRadius(1f * unit),
            )
        }
    }
}

@Composable
private fun Arrow(download: Boolean) {
    Canvas(Modifier.size(14.dp)) {
        val unit = size.width / 14f
        val color = Palette.brand
        val direction = if (download) 1 else -1
        val tip = center + Offset(0f, direction * 4.8f * unit)
        fun line(from: Offset) = drawLine(color, from, tip, 1.6f * unit, StrokeCap.Round)
        line(center - Offset(0f, direction * 4.8f * unit))
        line(tip + Offset(-3.3f * unit, -direction * 3.3f * unit))
        line(tip + Offset(3.3f * unit, -direction * 3.3f * unit))
    }
}

// Keep the number before its unit in RTL layouts.
private fun ltr(value: String) = "\u2066$value\u2069"

@Composable
private fun formatLatency(ms: Long): String {
    val unit = stringResource(R.string.unit_ms, 0)
    // Use Latin digits whenever the unit itself is Latin (e.g. "ms" in English and Persian).
    return if (unit.any { it in 'a'..'z' || it in 'A'..'Z' }) String.format(Locale.US, "%d ms", ms)
    else stringResource(R.string.unit_ms, ms)
}

@Composable
private fun rate(bytes: Long?) = bytes?.let { stringResource(R.string.stat_rate, formatBytes(it)) } ?: "—"

@Composable
private fun formatBytes(bytes: Long): String {
    val sample = stringResource(R.string.size_bytes, 0)
    if (sample.any { it in 'a'..'z' || it in 'A'..'Z' }) {
        return when {
            bytes < 1024 -> String.format(Locale.US, "%d B", bytes)
            bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
        }
    }
    return when {
        bytes < 1024 -> stringResource(R.string.size_bytes, bytes)
        bytes < 1024 * 1024 -> stringResource(R.string.size_kb, bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> stringResource(R.string.size_mb, bytes / (1024.0 * 1024))
        else -> stringResource(R.string.size_gb, bytes / (1024.0 * 1024 * 1024))
    }
}
