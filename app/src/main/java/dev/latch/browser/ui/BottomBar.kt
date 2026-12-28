@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package dev.latch.browser.ui

import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntOffset
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import kotlinx.coroutines.Job
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import dev.latch.browser.browser.Tab
import dev.latch.browser.data.Prefs
import kotlin.math.abs

@Composable
fun BottomBar(
    tab: Tab?,
    tabCount: Int,
    onTabs: () -> Unit,
    onTabsLong: () -> Unit,
    onNew: () -> Unit,
    onNewLong: () -> Unit,
    onMenu: () -> Unit,
    onSwipeDrag: (Float) -> Unit = {},
    onSwipeEnd: (Float, Float) -> Unit = { _, _ -> },
    onSwipeCancel: () -> Unit = {},
    onUpDrag: (Float) -> Unit = {},
    onUpEnd: (Float, Float) -> Unit = { _, _ -> },
    onUpCancel: () -> Unit = {},
    hidden: () -> Float = { 0f },
    onBarHeight: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val private = tab?.private == true
    val solid = if (private) cs.tertiaryContainer else cs.surfaceContainer
    // The bar's callbacks are read at gesture time, so a changed setting takes effect without restarting the gesture.
    val menuAction by androidx.compose.runtime.rememberUpdatedState(onMenu)
    val dragAction by androidx.compose.runtime.rememberUpdatedState(onSwipeDrag)
    val endAction by androidx.compose.runtime.rememberUpdatedState(onSwipeEnd)
    val cancelAction by androidx.compose.runtime.rememberUpdatedState(onSwipeCancel)
    val upDragAction by androidx.compose.runtime.rememberUpdatedState(onUpDrag)
    val upEndAction by androidx.compose.runtime.rememberUpdatedState(onUpEnd)
    val upCancelAction by androidx.compose.runtime.rememberUpdatedState(onUpCancel)
    val nudge = remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    var nudgeJob by remember { mutableStateOf<Job?>(null) }
    // Below 100% the bar shows the accent tint through it (the page sits behind a solid window here,
    // so blending toward the accent is what makes the slider visible and useful).
    val target = solid.copy(alpha = Prefs.barOpacity.coerceIn(0.45f, 1f)).compositeOver(cs.primaryContainer)
    val bg = animateColorAsState(target, label = "bar")
    Column(
        modifier
            .fillMaxWidth()
            // The bar's tint animates independently; keep each frame in the draw phase instead of
            // recomposing its buttons and progress indicator for every intermediate color.
            .drawBehind { drawRect(bg.value) }
            .pointerInput(Unit) {
                var dx = 0f; var dy = 0f; var axis = 0
                var lastTime = 0L; var lastDx = 0f; var lastDy = 0f; var vx = 0f; var vy = 0f
                fun settleNudge() {
                    nudgeJob?.cancel()
                    nudgeJob = scope.launch {
                        animate(nudge.floatValue, 0f, animationSpec = spring(dampingRatio = 0.8f, stiffness = 400f)) { v, _ ->
                            nudge.floatValue = v
                        }
                    }
                }
                detectDragGestures(
                    onDragStart = {
                        nudgeJob?.cancel(); nudgeJob = null
                        dx = 0f; dy = 0f; axis = 0; lastDx = 0f; lastDy = 0f; vx = 0f; vy = 0f; lastTime = System.nanoTime()
                    },
                    onDragEnd = {
                        val now = System.nanoTime()
                        if ((now - lastTime) / 1_000_000L > 90L) { vx = 0f; vy = 0f }
                        if (axis == 1) {
                            endAction(dx, vx)
                            settleNudge()
                        } else if (axis == 2) {
                            upEndAction(dy, vy)
                        }
                    },
                    onDragCancel = {
                        if (axis == 1) {
                            cancelAction()
                            settleNudge()
                        } else if (axis == 2) {
                            upCancelAction()
                        }
                    },
                ) { change, drag ->
                    change.consume()
                    dx += drag.x; dy += drag.y
                    if (axis == 0 && (abs(dx) > 1f || abs(dy) > 1f)) axis = if (abs(dx) >= abs(dy)) 1 else 2
                    if (axis == 1) {
                        // Track the finger live: the page follows the swipe and the tabs glyph moves with it.
                        val now = System.nanoTime()
                        val dtMs = ((now - lastTime).coerceAtLeast(1_000_000L)) / 1_000_000f
                        vx = (dx - lastDx) * 1000f / dtMs
                        lastDx = dx; lastTime = now
                        dragAction(dx)
                        nudge.floatValue = (dx * 0.25f).coerceIn(-22f * density, 22f * density)
                    } else if (axis == 2) {
                        // Track the vertical swipe live as well, so the tab overview can follow the finger.
                        val now = System.nanoTime()
                        val dtMs = ((now - lastTime).coerceAtLeast(1_000_000L)) / 1_000_000f
                        vy = (dy - lastDy) * 1000f / dtMs
                        lastDy = dy; lastTime = now
                        upDragAction(dy)
                    }
                }
            }
    ) {
      // Slides down behind the navigation bar as `hidden` goes 0 → 1: the bar is laid out at full height and
      // this box reports (and clips to) only the part still showing.
      Box(
        Modifier
            .clipToBounds()
            .layout { m, c ->
                val p = m.measure(c.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                val visible = (p.height * (1f - hidden().coerceIn(0f, 1f))).roundToInt()
                layout(p.width, visible) { p.place(0, 0) }
            }
      ) {
       // The navigation-bar inset is part of the sliding content, so when the bar is fully hidden neither
       // its buttons nor its background leave a strip behind.
       Column(Modifier.navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().onSizeChanged { onBarHeight(it.height) }) {
        // Top edge: an expressive wavy progress bar, only while the page is loading. It floats over the
        // row's top margin, so the buttons stay vertically centred in the bar.
        Box(Modifier.fillMaxWidth().height(10.dp).align(Alignment.TopCenter), contentAlignment = Alignment.Center) {
            androidx.compose.animation.AnimatedVisibility(visible = tab?.loading == true, enter = fadeIn(), exit = fadeOut()) {
                if (tab != null) LinearWavyProgressIndicator(
                    progress = { (tab.progress / 100f).coerceIn(0.05f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    color = if (private) cs.onTertiaryContainer else cs.primary,
                )
            }
        }
        // Three equal zones: the tabs and menu buttons sit centred in the space on either side of the
        // new-tab pill instead of being pushed out to the screen edges.
        Row(
            Modifier.fillMaxWidth().height(LatchBarHeight).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Tabs button: tap for the switcher, long-press to close, swipe sideways to flick through tabs
            // (the whole bar follows the finger; the glyph shifts slightly with the drag).
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .combinedClickable(onClickLabel = "Show tabs", onLongClickLabel = "Close this tab", onClick = onTabs, onLongClick = onTabsLong)
                        .clearAndSetSemantics {
                            role = androidx.compose.ui.semantics.Role.Button
                            contentDescription = if (tabCount == 1) "Tabs, 1 open" else "Tabs, $tabCount open"
                            onClick("Show tabs") { onTabs(); true }
                            onLongClick("Close this tab") { onTabsLong(); true }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    TabsGlyph(
                        tabCount, tint = if (private) cs.onTertiaryContainer else cs.onSurfaceVariant,
                        modifier = Modifier.offset { IntOffset(nudge.floatValue.roundToInt(), 0) },
                    )
                }
            }

            Box(
                Modifier
                    .width(96.dp).height(48.dp)
                    .clip(CircleShape)
                    .background(if (private) cs.tertiary else cs.surfaceContainerHighest)
                    .combinedClickable(onClickLabel = "New tab", onLongClickLabel = "New private tab", onClick = onNew, onLongClick = onNewLong),
                contentAlignment = Alignment.Center,
            ) { MIcon(Sym.Add, "New tab", Modifier.size(26.dp), tint = if (private) cs.onTertiary else cs.onSurface) }

            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).combinedClickable(onClick = { menuAction() }),
                    contentAlignment = Alignment.Center,
                ) { MIcon(Sym.KeyboardArrowUp, "Menu", Modifier.size(28.dp), tint = if (private) cs.onTertiaryContainer else cs.onSurfaceVariant) }
            }
        }
       }
       }
      }
    }
}
