package com.localmind.app.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.localmind.app.core.ui.theme.LocalMindExtras
import com.localmind.app.core.ui.theme.MonoIdStyle
import com.localmind.app.core.ui.theme.MonoLogStyle
import com.localmind.app.core.ui.theme.MonoMetricStyle

/**
 * Crisp `L>_` (L-Frame Terminal Prompt) geometric brand mark drawn via Canvas
 * so it stays razor-sharp at any density with dual-tone foreground + accent.
 */
@Composable
fun LocalMindMark(
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    primaryColor: Color = MaterialTheme.colorScheme.onSurface,
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = w * 0.11f

        val frame = Path().apply {
            moveTo(w * 0.16f, h * 0.15f)
            lineTo(w * 0.16f, h * 0.84f)
            lineTo(w * 0.86f, h * 0.84f)
        }
        drawPath(
            path = frame,
            color = primaryColor,
            style = Stroke(width = stroke, cap = StrokeCap.Square, join = StrokeJoin.Miter),
        )

        val chevron = Path().apply {
            moveTo(w * 0.36f, h * 0.31f)
            lineTo(w * 0.56f, h * 0.50f)
            lineTo(w * 0.36f, h * 0.69f)
        }
        drawPath(
            path = chevron,
            color = primaryColor,
            style = Stroke(width = stroke, cap = StrokeCap.Square, join = StrokeJoin.Miter),
        )

        drawRect(
            color = accentColor,
            topLeft = Offset(w * 0.58f, h * 0.59f),
            size = Size(w * 0.28f, stroke * 0.95f),
        )
    }
}

/** Flat Technical Modernism card with crisp 1dp hairline border and zero shadow. */
@Composable
fun PanelCard(
    modifier: Modifier = Modifier,
    borderColor: Color = LocalMindExtras.current.border,
    backgroundColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        color = backgroundColor,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

/** Sharp rectangular monospace status badge (e.g. READY, RUNNING, APPROVAL, FAILED). */
@Composable
fun StatusBadge(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = MaterialTheme.shapes.extraSmall,
        modifier = modifier,
    ) {
        Text(
            text = text.uppercase(),
            style = MonoMetricStyle,
            color = color,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** Technical label + monospaced tabular value row. */
@Composable
fun KeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MonoMetricStyle,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        trailing?.invoke()
    }
}

/** Crisp 4dp progress bar track for RAM, context usage, and model load progress. */
@Composable
fun MetricBar(
    fraction: Float,
    color: Color = MaterialTheme.colorScheme.primary,
    height: Dp = 4.dp,
    modifier: Modifier = Modifier,
) {
    val clamped = fraction.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(LocalMindExtras.current.borderSubtle, RoundedCornerShape(2.dp)),
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .height(height)
                    .background(color, RoundedCornerShape(2.dp)),
            )
        }
    }
}

/** Recessed monospaced log/output well for tool output, errors, and previews. */
@Composable
fun LogConsoleBlock(
    text: String,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Surface(
        color = LocalMindExtras.current.codeBackground,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, LocalMindExtras.current.borderSubtle),
        modifier = modifier.fillMaxWidth(),
    ) {
        SelectionContainer {
            Text(
                text = text,
                style = MonoLogStyle,
                color = textColor,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

/** Compact segmented tab strip for switching Local/API or Activity filters. */
@Composable
fun SegmentedTabs(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extras = LocalMindExtras.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, extras.border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, label ->
                val active = index == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            else Color.Transparent,
                        )
                        .clickable { onSelect(index) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MonoIdStyle,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun TechnicalDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        thickness = 1.dp,
        color = LocalMindExtras.current.borderSubtle,
    )
}
