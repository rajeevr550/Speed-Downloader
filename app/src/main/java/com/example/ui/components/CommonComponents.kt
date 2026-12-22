package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.model.DownloadSegment
import com.example.data.model.DownloadStatus
import com.example.data.model.FileCategory
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralError
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.VioletTorrent

@Composable
fun SpeedSparkline(
    downHistory: List<Long>,
    upHistory: List<Long>,
    modifier: Modifier = Modifier
) {
    val downColor = MaterialTheme.colorScheme.primary
    val upColor = MaterialTheme.colorScheme.secondary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Subtle horizontal baseline grid
        drawLine(gridColor, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth = 1f)
        drawLine(gridColor, Offset(0f, h - 1f), Offset(w, h - 1f), strokeWidth = 1f)

        val maxVal = maxOf(
            downHistory.maxOrNull() ?: 0L,
            upHistory.maxOrNull() ?: 0L,
            64L * 1024L
        ).toFloat()

        fun drawSeries(values: List<Long>, strokeColor: Color, withFill: Boolean) {
            if (values.size < 2) return
            val step = w / (values.size - 1).toFloat()
            val linePath = Path()
            val fillPath = Path()
            values.forEachIndexed { idx, v ->
                val x = idx * step
                val ratio = (v.toFloat() / maxVal).coerceIn(0f, 1f)
                val y = (h - 2f) - ratio * (h - 6f)
                if (idx == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, h)
                    fillPath.lineTo(x, y)
                } else {
                    val prevX = (idx - 1) * step
                    val midX = (prevX + x) * 0.5f
                    val prevRatio = (values[idx - 1].toFloat() / maxVal).coerceIn(0f, 1f)
                    val prevY = (h - 2f) - prevRatio * (h - 6f)
                    linePath.cubicTo(midX, prevY, midX, y, x, y)
                    fillPath.cubicTo(midX, prevY, midX, y, x, y)
                }
            }
            if (withFill) {
                fillPath.lineTo(w, h)
                fillPath.close()
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(strokeColor.copy(alpha = 0.28f), strokeColor.copy(alpha = 0.02f))
                    )
                )
            }
            drawPath(
                path = linePath,
                color = strokeColor,
                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        drawSeries(upHistory, upColor.copy(alpha = 0.85f), withFill = false)
        drawSeries(downHistory, downColor, withFill = true)
    }
}

/**
 * 1DM+-style multi-segment progress bar:
 * - For multi-threaded HTTP downloads: renders every parallel byte range individually.
 * - For BitTorrent downloads: renders live piece completion density from pieceBitmaskHex.
 * - Fallback: smooth single progress bar.
 */
@Composable
fun MultiSegmentProgressBar(
    progress: Float,
    isTorrent: Boolean,
    status: DownloadStatus,
    segments: List<DownloadSegment>,
    pieceBitmaskHex: String,
    height: Dp = 7.dp,
    modifier: Modifier = Modifier
) {
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val activeColor = when (status) {
        DownloadStatus.COMPLETED, DownloadStatus.SEEDING -> EmeraldSuccess
        DownloadStatus.PAUSED -> AmberWarning
        DownloadStatus.ERROR -> CoralError
        else -> if (isTorrent) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(4.dp))
            .background(trackColor)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val gap = 1.5.dp.toPx()

            when {
                isTorrent && pieceBitmaskHex.isNotEmpty() -> {
                    val count = pieceBitmaskHex.length
                    val cellW = (w / count.toFloat()).coerceAtLeast(1f)
                    for (i in 0 until count) {
                        val level = Character.digit(pieceBitmaskHex[i], 16).coerceIn(0, 15)
                        if (level > 0) {
                            val alpha = 0.25f + (level / 15f) * 0.75f
                            drawRect(
                                color = activeColor.copy(alpha = alpha),
                                topLeft = Offset(i * cellW, 0f),
                                size = Size(cellW + 0.5f, h)
                            )
                        }
                    }
                }
                !isTorrent && segments.size > 1 -> {
                    val count = segments.size
                    val segTotalW = (w - gap * (count - 1)) / count
                    segments.forEachIndexed { idx, seg ->
                        val startX = idx * (segTotalW + gap)
                        drawRoundRect(
                            color = trackColor.copy(alpha = 0.8f),
                            topLeft = Offset(startX, 0f),
                            size = Size(segTotalW.coerceAtLeast(1f), h),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                        )
                        val fillW = (segTotalW * seg.progressFraction).coerceIn(0f, segTotalW)
                        if (fillW > 0f) {
                            val segColor = when (seg.status) {
                                DownloadStatus.COMPLETED -> EmeraldSuccess
                                DownloadStatus.ERROR -> CoralError
                                DownloadStatus.PAUSED -> AmberWarning
                                else -> activeColor
                            }
                            drawRoundRect(
                                color = segColor,
                                topLeft = Offset(startX, 0f),
                                size = Size(fillW, h),
                                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                            )
                        }
                    }
                }
                else -> {
                    val fillW = (w * progress.coerceIn(0f, 1f))
                    if (fillW > 0f) {
                        drawRoundRect(
                            color = activeColor,
                            topLeft = Offset.Zero,
                            size = Size(fillW, h),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PieceMapGrid(
    pieceBitmaskHex: String,
    isCompleted: Boolean,
    modifier: Modifier = Modifier
) {
    val emptyColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val accent = if (isCompleted) EmeraldSuccess else MaterialTheme.colorScheme.secondary

    Canvas(modifier = modifier) {
        val cols = 16
        val rows = 8
        val gap = 3.dp.toPx()
        val cellW = (size.width - gap * (cols - 1)) / cols
        val cellH = (size.height - gap * (rows - 1)) / rows
        val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val idx = r * cols + c
                val level = when {
                    isCompleted -> 15
                    idx < pieceBitmaskHex.length -> Character.digit(pieceBitmaskHex[idx], 16).coerceIn(0, 15)
                    else -> 0
                }
                val color = if (level <= 0) emptyColor else accent.copy(alpha = 0.25f + (level / 15f) * 0.75f)
                drawRoundRect(
                    color = color,
                    topLeft = Offset(c * (cellW + gap), r * (cellH + gap)),
                    size = Size(cellW, cellH),
                    cornerRadius = radius
                )
            }
        }
    }
}

@Composable
fun CategoryIconBadge(
    category: FileCategory,
    isTorrent: Boolean,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier
) {
    val (icon, tint) = categoryIconAndColor(category, isTorrent)
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = category.label,
            tint = tint,
            modifier = Modifier.size(size * 0.52f)
        )
    }
}

fun categoryIconAndColor(category: FileCategory, isTorrent: Boolean = false): Pair<ImageVector, Color> {
    if (isTorrent || category == FileCategory.TORRENT) {
        return Icons.Filled.Hub to VioletTorrent
    }
    return when (category) {
        FileCategory.VIDEO -> Icons.Filled.Videocam to Color(0xFF00E5FF)
        FileCategory.AUDIO -> Icons.Filled.MusicNote to Color(0xFFFF6D9E)
        FileCategory.DOCUMENT -> Icons.Filled.Description to Color(0xFF42A5F5)
        FileCategory.ARCHIVE -> Icons.Filled.FolderZip to Color(0xFFFFB74D)
        FileCategory.APP -> Icons.Filled.Android to Color(0xFF00E676)
        FileCategory.IMAGE -> Icons.Filled.Image to Color(0xFFAB47BC)
        FileCategory.TORRENT -> Icons.Filled.Hub to VioletTorrent
        FileCategory.OTHER -> Icons.Filled.InsertDriveFile to Color(0xFF90A4AE)
    }
}

@Composable
fun StatusPill(
    status: DownloadStatus,
    modifier: Modifier = Modifier
) {
    val (label, color) = when (status) {
        DownloadStatus.DOWNLOADING -> "ACTIVE" to MaterialTheme.colorScheme.primary
        DownloadStatus.PROBING -> "PROBING" to MaterialTheme.colorScheme.primary
        DownloadStatus.MERGING -> "MERGING" to MaterialTheme.colorScheme.primary
        DownloadStatus.QUEUED -> "QUEUED" to MaterialTheme.colorScheme.onSurfaceVariant
        DownloadStatus.PAUSED -> "PAUSED" to AmberWarning
        DownloadStatus.SEEDING -> "SEEDING" to EmeraldSuccess
        DownloadStatus.COMPLETED -> "DONE" to EmeraldSuccess
        DownloadStatus.ERROR -> "ERROR" to CoralError
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}
