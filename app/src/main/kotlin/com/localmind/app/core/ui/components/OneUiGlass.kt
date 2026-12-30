package com.localmind.app.core.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.localmind.app.core.ui.theme.HeaderCollapsedStyle
import com.localmind.app.core.ui.theme.HeaderExtendedStyle
import com.localmind.app.core.ui.theme.LocalMindExtras
import com.localmind.app.core.ui.theme.MonoMetricStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight app-wide live activity state powering the One UI 7-inspired
 * [TechnicalNowBar] floating pill on non-Chat tabs.
 */
data class LiveActivityState(
    val title: String,
    val badge: String,
    val detail: String,
    val targetRoute: String,
    val actionLabel: String = "Stop",
    val isWarning: Boolean = false,
    val isSpinner: Boolean = true,
    val onStop: (() -> Unit)? = null,
)

class LiveActivityHub {
    private val _state = MutableStateFlow<LiveActivityState?>(null)
    val state: StateFlow<LiveActivityState?> = _state.asStateFlow()

    fun update(activity: LiveActivityState?) {
        _state.value = activity
    }
}

/**
 * Subtle atmospheric depth glow painted behind translucent glass cards
 * so frosted layers read clearly in both dark (#010101) and light (#F6F6F6) themes
 * without introducing heavy blur passes or neon clutter.
 */
@Composable
fun AmbientGlassBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val bg = MaterialTheme.colorScheme.background
    val extras = LocalMindExtras.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bg)
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(extras.ambientPrimary, Color.Transparent),
                        center = Offset(size.width * 0.88f, size.height * 0.08f),
                        radius = size.width * 0.82f,
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(extras.ambientSecondary, Color.Transparent),
                        center = Offset(size.width * 0.12f, size.height * 0.52f),
                        radius = size.width * 0.72f,
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(extras.ambientPrimary.copy(alpha = extras.ambientPrimary.alpha * 0.75f), Color.Transparent),
                        center = Offset(size.width * 0.82f, size.height * 0.88f),
                        radius = size.width * 0.80f,
                    ),
                )
            },
        content = content,
    )
}

/**
 * One UI-style scrolling scaffold with a large extended Light header (32.sp)
 * that smoothly cross-fades into a compact frosted sticky bar (19.sp SemiBold) on scroll.
 */
@Composable
fun OneUiCollapsingScaffold(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    bottomContentPadding: androidx.compose.ui.unit.Dp = 112.dp,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val listState = rememberLazyListState()
    val extras = LocalMindExtras.current

    val collapseFraction by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 160f).coerceIn(0f, 1f)
        }
    }
    val showStickyChrome = collapseFraction > 0.2f
    val compactAlpha = ((collapseFraction - 0.35f) / 0.65f).coerceIn(0f, 1f)

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = 0.dp,
                bottom = bottomContentPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "__oneui_header__") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(top = 56.dp, start = 6.dp, end = 6.dp, bottom = 14.dp)
                        .alpha(1f - collapseFraction * 0.85f),
                ) {
                    Text(
                        text = title,
                        style = HeaderExtendedStyle,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            content()
        }

        // Compact frosted sticky top bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (showStickyChrome) extras.glassBar else Color.Transparent)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(start = 20.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = HeaderCollapsedStyle,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .weight(1f)
                        .alpha(compactAlpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    content = actions,
                )
            }
            if (showStickyChrome) {
                HorizontalDivider(thickness = 1.dp, color = extras.borderSubtle)
            }
        }
    }
}

/** Clean One UI section label placed just above a 20.dp grouped card. */
@Composable
fun OneUiSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp),
    )
}

/**
 * One UI 7 Now Bar-inspired floating frosted pill for active operations.
 * Intended to be shown ONLY on non-Chat tabs while work is actively running.
 */
@Composable
fun TechnicalNowBar(
    activity: LiveActivityState,
    onOpenTarget: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extras = LocalMindExtras.current
    var expanded by remember(activity.title, activity.badge) { mutableStateOf(false) }
    val tone = if (activity.isWarning) extras.warning else MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(if (expanded) 20.dp else 999.dp)

    Surface(
        color = extras.glassComposer,
        shape = shape,
        border = BorderStroke(1.dp, extras.glassBorder),
        shadowElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(tween(200))
            .clickable { expanded = !expanded },
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (activity.isSpinner) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = tone,
                        trackColor = tone.copy(alpha = 0.2f),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .background(tone, CircleShape),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = activity.title,
                            style = MonoMetricStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            text = activity.badge,
                            style = MonoMetricStyle,
                            color = tone,
                            maxLines = 1,
                        )
                    }
                    if (expanded) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = activity.detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!expanded) {
                    Surface(
                        color = tone.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.clickable {
                            val stop = activity.onStop
                            if (stop != null) stop() else onOpenTarget(activity.targetRoute)
                        },
                    ) {
                        Text(
                            text = if (activity.onStop != null) activity.actionLabel else "Open",
                            style = MonoMetricStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = tone,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
            if (expanded) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onOpenTarget(activity.targetRoute) },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Open")
                    }
                    if (activity.onStop != null) {
                        Button(
                            onClick = { activity.onStop.invoke() },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Text(activity.actionLabel)
                        }
                    }
                }
            }
        }
    }
}
