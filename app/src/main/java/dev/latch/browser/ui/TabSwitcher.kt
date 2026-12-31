@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package dev.latch.browser.ui

import android.os.Build
import dev.latch.browser.t

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.IconButton
import androidx.compose.animation.animateColorAsState
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.zIndex
import dev.latch.browser.browser.Browser
import dev.latch.browser.data.Prefs
import dev.latch.browser.data.Space
import dev.latch.browser.browser.Tab
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

/** Linear interpolation between two screen rectangles, for shared-element card transitions. */
internal fun lerpRect(a: Rect, b: Rect, t: Float): Rect {
    val p = t.coerceIn(0f, 1f)
    return Rect(
        a.left + (b.left - a.left) * p,
        a.top + (b.top - a.top) * p,
        a.right + (b.right - a.right) * p,
        a.bottom + (b.bottom - a.bottom) * p,
    )
}

/** A screenshot drawn as a floating card while it grows to or shrinks from the full page. */
@Composable
internal fun HeroOverlay(bitmap: ImageBitmap, rect: Rect, corner: Dp, elevation: Dp) {
    val density = LocalDensity.current
    val w = with(density) { rect.width.toDp() }
    val h = with(density) { rect.height.toDp() }
    val shape = RoundedCornerShape(corner)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                .size(w, h)
                .then(if (elevation > 0.dp) Modifier.shadow(elevation, shape) else Modifier)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
        }
    }
}

/** Reads the hero progress in its own small composition so the whole switcher never recomposes per frame. */
@Composable
private fun MorphHero(
    bitmap: ImageBitmap,
    from: Rect,
    to: Rect,
    progress: () -> Float,
    startCorner: Dp,
    endCorner: Dp,
    startElevation: Dp,
    endElevation: Dp,
) {
    val p = progress().coerceIn(0f, 1f)
    val rect = if (from == to) from else lerpRect(from, to, p)
    HeroOverlay(
        bitmap = bitmap,
        rect = rect,
        corner = startCorner + (endCorner - startCorner) * p,
        elevation = startElevation + (endElevation - startElevation) * p,
    )
}

@Composable
fun TabSwitcher(
    onClose: () -> Unit,
    onNewTab: (Boolean) -> Unit,
    onSettings: () -> Unit,
    onOpenTab: (Tab, ImageBitmap?, Rect, Boolean) -> Unit = { t, _, _, _ -> Browser.select(t, wake = false); onClose() },
    openHero: ImageBitmap? = null,
    heroTabId: Long? = null,
    heroStartRect: Rect = Rect.Zero,
    onHeroDone: () -> Unit = {},
    interactive: Boolean = false,
    interactiveProgress: () -> Float = { 1f },
) {
    val cs = MaterialTheme.colorScheme
    // The snapshot belongs to the tab it was captured from. If that tab is closed while the entrance
    // animation is still running, it must never be shown on whichever tab becomes current instead.
    val resolvedHeroTabId = heroTabId ?: Browser.currentId
    var privateMode by rememberSaveable { mutableStateOf(Browser.current?.private == true) }
    // Shared-element entrance: the page we came from shrinks into the focused card.
    val enter = remember { mutableFloatStateOf(if (openHero != null && !interactive) 0f else 1f) }
    var entering by remember { mutableStateOf(openHero != null && !interactive) }
    var enterHero by remember { mutableStateOf(if (interactive) null else openHero) }
    var focusedCardRect by remember { mutableStateOf<Rect?>(null) }
    var heroNeedsTarget by remember { mutableStateOf(openHero != null) }
    var interactiveSettled by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var newSpace by remember { mutableStateOf(false) }
    var editSpace by remember { mutableStateOf<Space?>(null) }
    var moveTab by remember { mutableStateOf<Tab?>(null) }
    val needle = query.trim()
    val spaceFilter = if (privateMode) 0L else Prefs.activeSpace
    val list = Browser.tabs.filter {
        it.profileId == Prefs.activeProfileId && it.private == privateMode && (spaceFilter == 0L || it.space == spaceFilter) &&
            (!searching || needle.isEmpty() || it.title.contains(needle, true) || it.url.contains(needle, true))
    }.let { tabs ->
        // Like Android Recents: oldest on the left, the tab used most recently on the far right.
        if (Prefs.tabSortRecent) tabs.sortedWith(compareBy<Tab> { it.lastUsed }.thenBy { it.id }) else tabs
    }
    fun spaceOf(t: Tab): Space? = Prefs.spaces.firstOrNull { it.id == t.space }

    // Pull a card down to open it: the card visual grows toward the full page under the finger.
    val pullScope = rememberCoroutineScope()
    var pullTab by remember { mutableStateOf<Tab?>(null) }
    var pullThumb by remember { mutableStateOf<ImageBitmap?>(null) }
    var pullFrom by remember { mutableStateOf(Rect.Zero) }
    val pullProgress = remember { mutableFloatStateOf(0f) }
    var pullJob by remember { mutableStateOf<Job?>(null) }
    fun beginPull(t: Tab, thumb: ImageBitmap?, from: Rect) {
        pullJob?.cancel()
        pullTab = t
        pullThumb = thumb
        pullFrom = from
        pullProgress.floatValue = 0f
    }
    fun movePull(progress: Float) {
        if (pullTab != null) pullProgress.floatValue = progress.coerceIn(0f, 1f)
    }
    fun endPull(open: Boolean) {
        val t = pullTab ?: return
        val bmp = pullThumb
        pullJob?.cancel()
        val from = pullProgress.floatValue
        val to = if (open) 1f else 0f
        val duration = (if (open) 250 - 100 * from else 160 * from + 90).roundToInt().coerceIn(90, 260)
        pullJob = pullScope.launch {
            animate(from, to, animationSpec = tween(duration, easing = FastOutSlowInEasing)) { value, _ ->
                pullProgress.floatValue = value
            }
            pullTab = null
            pullThumb = null
            pullFrom = Rect.Zero
            pullProgress.floatValue = 0f
            if (open) onOpenTab(t, bmp, heroStartRect, true)
        }
    }

    // Entrance transition: wait for the focused card to have bounds, then shrink the page snapshot into it
    // while the switcher backdrop and other cards fade in.
    LaunchedEffect(openHero, list.isEmpty(), interactive) {
        if (interactive) {
            enterHero = null
            entering = false
            enter.floatValue = 1f
            if (openHero == null || list.isEmpty() || list.none { it.id == resolvedHeroTabId }) {
                heroNeedsTarget = false
                interactiveSettled = true
                onHeroDone()
                return@LaunchedEffect
            }
            // The drag (or its settle animation) drives the hero; finish once it reaches the card.
            snapshotFlow { interactiveProgress().coerceIn(0f, 1f) }.filter { it >= 0.999f }.first()
            interactiveSettled = true
            heroNeedsTarget = false
            onHeroDone()
            return@LaunchedEffect
        }
        if (openHero == null) {
            enterHero = null
            entering = false
            heroNeedsTarget = false
            enter.floatValue = 1f
            return@LaunchedEffect
        }
        if (list.isEmpty() || list.none { it.id == resolvedHeroTabId }) {
            enterHero = null
            entering = false
            heroNeedsTarget = false
            enter.floatValue = 1f
            onHeroDone()
            return@LaunchedEffect
        }
        enterHero = openHero
        entering = true
        heroNeedsTarget = true
        enter.floatValue = 0f
        val target = withTimeoutOrNull(220) {
            androidx.compose.runtime.withFrameNanos { }
            snapshotFlow { focusedCardRect }.filterNotNull().first()
        }
        if (target == null) {
            enterHero = null
            entering = false
            heroNeedsTarget = false
            enter.floatValue = 1f
            onHeroDone()
            return@LaunchedEffect
        }
        animate(0f, 1f, animationSpec = tween(340, easing = FastOutSlowInEasing)) { value, _ ->
            enter.floatValue = value
        }
        enterHero = null
        entering = false
        heroNeedsTarget = false
        onHeroDone()
    }

    val dark = isAppDark()
    // The page behind the switcher, blurred and dimmed to make the cards read like an app switcher.
    val backdrop = remember { Browser.current?.let { dev.latch.browser.data.SessionStore.cachedThumb(it.id) } }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(cs.surface)
            .clickable(interactionSource = null, indication = null) {}
    ) {
        // Read the width in Latch's own density (BoxWithConstraints), not the system configuration, so the
        // deck stays centred and proportional at every UI scale.
        val screenW = maxWidth.value
        // Remembered between visits; until the user picks one, tablets get the grid and phones the cards.
        val grid = when (Prefs.tabView) { 1 -> false; 2 -> true; else -> screenW >= 600 }
        // Deferred alpha reads keep the backdrop and controls out of per-frame recomposition during the
        // entrance transition, and remove the offscreen layer once everything is settled.
        val entranceActive = if (interactive) !interactiveSettled else entering
        val pullActive = pullTab != null && pullThumb != null
        val entranceAlpha: () -> Float = if (interactive) {
            { interactiveProgress().coerceIn(0f, 1f) }
        } else {
            { enter.floatValue.coerceIn(0f, 1f) }
        }

        Box(
            Modifier.fillMaxSize().then(
                if (entranceActive) Modifier.graphicsLayer { alpha = entranceAlpha() } else Modifier,
            ),
        ) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(
                            if (privateMode) cs.tertiaryContainer else cs.primaryContainer.copy(alpha = 0.55f),
                            cs.surface,
                            if (privateMode) cs.tertiaryContainer.copy(alpha = 0.6f) else cs.secondaryContainer.copy(alpha = 0.5f),
                        )
                    )
                )
            )
            if (backdrop != null) {
                Image(
                    backdrop, null,
                    modifier = Modifier.fillMaxSize()
                        .graphicsLayer { scaleX = 1.25f; scaleY = 1.25f }
                        .then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(30.dp) else Modifier)
                        .alpha(0.5f),
                    contentScale = ContentScale.Crop,
                )
            }
            Box(
                Modifier.fillMaxSize().background(
                    if (dark) Color.Black.copy(alpha = 0.55f) else cs.surface.copy(alpha = 0.80f),
                )
            )
        }

        Column(
            Modifier
                .fillMaxSize()
                .then(
                    if (entranceActive || pullActive) Modifier.graphicsLayer {
                        val pull = pullProgress.floatValue
                        alpha = (if (entranceActive) entranceAlpha() else 1f) * (1f - 0.85f * pull)
                        val s = 1f - 0.05f * pull
                        scaleX = s; scaleY = s
                    } else Modifier,
                )
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Slim top controls over the backdrop; the cards get the rest of the screen, like a system recents view.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                    val profileTabs = Browser.tabs.filter { it.profileId == Prefs.activeProfileId }
                    val normalCount = profileTabs.count { !it.private }
                    val privCount = profileTabs.count { it.private }
                    ToggleButton(checked = !privateMode, onCheckedChange = { privateMode = false }, shapes = androidx.compose.material3.ButtonGroupDefaults.connectedLeadingButtonShapes()) {
                        Text("Tabs · $normalCount", maxLines = 1)
                    }
                    ToggleButton(checked = privateMode, onCheckedChange = { privateMode = true }, shapes = androidx.compose.material3.ButtonGroupDefaults.connectedTrailingButtonShapes()) {
                        Text("Private · $privCount", maxLines = 1)
                    }
                }
                val iconBtn = Modifier.size(40.dp)
                // Reopen the tab closed last (the full list is in History).
                if (!privateMode && Browser.closed.any { it.profileId == Prefs.activeProfileId }) {
                    IconButton(onClick = { Browser.reopenLast(); onClose() }, modifier = iconBtn) { MIcon(Sym.History, "Reopen closed tab", Modifier.size(22.dp)) }
                }
                // Spaces live behind a button when there are none yet; once created, their filter row appears below.
                if (Prefs.spaces.isEmpty()) {
                    IconButton(onClick = { newSpace = true }, modifier = iconBtn) { MIcon(Sym.FolderOpen, "New space", Modifier.size(22.dp)) }
                }
                IconButton(onClick = { searching = !searching; if (!searching) query = "" }, modifier = iconBtn) {
                    MIcon(if (searching) Sym.Close else Sym.Search, if (searching) "Stop searching tabs" else "Search tabs", Modifier.size(22.dp))
                }
                IconButton(onClick = onSettings, modifier = iconBtn) { MIcon(Sym.Settings, "Settings", Modifier.size(22.dp)) }
            }
            if (searching) {
                val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                androidx.compose.material3.OutlinedTextField(
                    query, { query = it }, placeholder = { Text("Search open tabs".t) }, singleLine = true, shape = CircleShape,
                    leadingIcon = { MIcon(Sym.Search, null) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 6.dp).focusRequester(focus),
                )
            }
            if (!privateMode && Prefs.spaces.isNotEmpty()) {
                SpaceRow(
                    spaces = Prefs.spaces,
                    active = Prefs.activeSpace,
                    onPick = { id -> Prefs.activeSpace = if (Prefs.activeSpace == id) 0L else id },
                    onEdit = { editSpace = it },
                    onNew = { newSpace = true },
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (list.isEmpty()) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = true,
                        enter = fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.94f),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.size(112.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(cs.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) { MIcon(Sym.Add, null, Modifier.size(44.dp), tint = cs.onPrimaryContainer) }
                            Spacer(Modifier.height(16.dp))
                            val nothingFound = searching && needle.isNotEmpty()
                            Text(if (nothingFound) "No tab matches" else if (privateMode) "No private tabs" else "No open tabs", style = MaterialTheme.typography.headlineSmall)
                            Text(if (nothingFound) "Try a word from its title or address" else "Tap + to start browsing", color = cs.onSurfaceVariant)
                        }
                    }
                } else if (grid || searching) {
                    LazyVerticalGrid(
                        GridCells.Adaptive(160.dp), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        items(list, key = { it.id }) { t ->
                            TabCard(
                                t, compact = true, modifier = Modifier.animateItem(),
                                onOpen = { thumb, bounds -> onOpenTab(t, thumb, bounds, false) },
                                onCloseTab = { Browser.close(t, wake = false) },
                                space = spaceOf(t),
                                onMoveSpace = if (Prefs.spaces.isEmpty()) null else ({ moveTab = t }),
                                onCardBounds = if (t.id == resolvedHeroTabId && heroNeedsTarget) ({ focusedCardRect = it }) else null,
                                heroPreview = if (t.id == resolvedHeroTabId) openHero else null,
                                onPullStart = { tt, bmp, from -> beginPull(tt, bmp, from) },
                                onPullMove = { p -> movePull(p) },
                                onPullEnd = { open -> endPull(open) },
                            )
                        }
                    }
                } else {
                    val currentIndex = list.indexOfFirst { it.id == Browser.currentId }.coerceAtLeast(0)
                    // Optional recents-style start: with left/right stacking, focus the second most recent tab
                    // when the overview opens, leaving the newest tab visible beside it.
                    val start = if (Prefs.centerSecondRecent && Prefs.tabStackOrder != 1 && list.size > 1) {
                        val second = list.sortedByDescending { it.lastUsed }.getOrNull(1) ?: list[currentIndex]
                        list.indexOf(second).coerceAtLeast(0)
                    } else currentIndex
                    val pager = rememberPagerState(initialPage = start) { list.size }
                    // The list can shrink under the pager (a swipe-to-close, Clear, Undo). With "Keep switcher
                    // position" on, stay on the card the user is looking at; otherwise (or when the current tab
                    // itself changed) slide to the current tab.
                    val ids = list.map { it.id }
                    var lastCurrent by remember { mutableStateOf(Browser.currentId) }
                    var previousIds by remember { mutableStateOf(ids) }
                    var firstPass by remember { mutableStateOf(true) }
                    LaunchedEffect(ids, Browser.currentId) {
                        if (ids.isEmpty()) { previousIds = ids; return@LaunchedEffect }
                        // Keep the opening page chosen above, even if "Keep switcher position" is off.
                        if (firstPass) { firstPass = false; previousIds = ids; lastCurrent = Browser.currentId; return@LaunchedEffect }
                        val target = ids.indexOf(Browser.currentId).coerceAtLeast(0)
                        val currentChanged = Browser.currentId != lastCurrent
                        lastCurrent = Browser.currentId
                        if (currentChanged || !Prefs.keepSwitcherPosition) {
                            if (pager.currentPage != target) {
                                pager.animateScrollToPage(target, animationSpec = tween(200, easing = FastOutSlowInEasing))
                            }
                        } else {
                            val shown = previousIds.getOrNull(pager.currentPage)
                            val keep = shown?.let { ids.indexOf(it) } ?: -1
                            val wanted = if (keep >= 0) keep else pager.currentPage.coerceIn(0, ids.lastIndex)
                            if (pager.currentPage != wanted) pager.scrollToPage(wanted)
                        }
                        previousIds = ids
                    }
                    // Stacked card deck: shorter phone-shaped cards overlap and tuck behind the focused card,
                    // with their outer edges peeking from both sides. A fling can cross any number of tabs.
                    val cardWidth = minOf(screenW * 0.72f, 420f).coerceAtLeast(200f)
                    val sidePad = ((screenW - cardWidth) / 2f).coerceAtLeast(0f)
                    val fling = PagerDefaults.flingBehavior(
                        state = pager,
                        pagerSnapDistance = PagerSnapDistance.atMost(list.size.coerceAtLeast(1)),
                        snapAnimationSpec = spring(dampingRatio = 1f, stiffness = 240f),
                    )
                    val stackMode = Prefs.tabStackOrder
                    val selectedOnTop = stackMode == 1
                    // A moving 4-card deck: the focused card, two older cards tucked to its left for
                    // rightmost-on-top (or one older card left of it), and one newer card beside it.
                    // Only this window is visible; as the finger moves, the window shifts and the gaps are
                    // recalculated for the new four cards. The far end of the fan is always the tightest.
                    val deckMode = !selectedOnTop && list.size > 1
                    val pageStep = cardWidth * 0.78f
                    val sideMargin = sidePad.coerceAtLeast(0f)
                    val nearGap = sideMargin * 0.60f
                    val farGap = sideMargin * 0.40f
                    val offscreenX = screenW * 0.5f + cardWidth
                    fun deckX(d: Float): Float = if (stackMode == 0) {
                        // Rightmost on top: visible window d in [-2, 1]; gaps grow toward the right.
                        when {
                            d <= -2f -> -(nearGap + farGap) + (d + 2f) * farGap
                            d <= -1f -> -nearGap + (d + 1f) * farGap
                            d <= 0f -> d * nearGap
                            else -> d * pageStep
                        }
                    } else {
                        // Leftmost on top: visible window d in [-1, 2]; gaps grow toward the left.
                        when {
                            d <= -1f -> -pageStep + (d + 1f) * pageStep
                            d <= 0f -> d * pageStep
                            d <= 1f -> d * nearGap
                            else -> nearGap + (d - 1f) * farGap
                        }
                    }
                    fun deckAlpha(d: Float): Float = if (stackMode == 0) {
                        when {
                            d < -2f -> ((d + 2.5f) / 0.5f).coerceIn(0f, 1f)
                            d > 1f -> ((1.5f - d) / 0.5f).coerceIn(0f, 1f)
                            else -> 1f
                        }
                    } else {
                        when {
                            d < -1f -> ((d + 1.5f) / 0.5f).coerceIn(0f, 1f)
                            d > 2f -> ((2.5f - d) / 0.5f).coerceIn(0f, 1f)
                            else -> 1f
                        }
                    }
                    HorizontalPager(
                        state = pager,
                        pageSize = PageSize.Fixed(cardWidth.dp),
                        contentPadding = PaddingValues(horizontal = sidePad.dp),
                        pageSpacing = (-cardWidth * 0.22f).dp,
                        beyondViewportPageCount = 2,
                        flingBehavior = fling,
                        modifier = Modifier.fillMaxSize(),
                        key = { list[it].id },
                    ) { page ->
                        val t = list[page]
                        // Deck order: rightmost on top, leftmost on top, or the selected card lifted highest.
                        val stackZ = when (stackMode) {
                            0 -> (page + 1).toFloat()
                            2 -> (list.size - page).toFloat()
                            else -> if (page == pager.currentPage) 2f else 0f
                        }
                        Box(
                            // The swipe position is read in the layer, not in composition: swiping only redraws the
                            // cards instead of recomposing every one of them on every frame.
                            Modifier.fillMaxSize()
                                .offset {
                                    if (!deckMode) IntOffset.Zero else {
                                        val focus = (pager.currentPage + pager.currentPageOffsetFraction)
                                            .coerceIn(0f, (list.size - 1).toFloat())
                                        val d = page - focus
                                        val a = deckAlpha(d)
                                        val target = if (a <= 0.001f) {
                                            if (d < 0f) -offscreenX else offscreenX
                                        } else deckX(d)
                                        val txDp = target - d * pageStep
                                        IntOffset((txDp * density).roundToInt(), 0)
                                    }
                                }
                                .zIndex(stackZ)
                                .graphicsLayer {
                                    if (selectedOnTop) {
                                        val offset = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                                        val s = 1f - 0.08f * offset
                                        scaleX = s; scaleY = s
                                        translationY = 8.dp.toPx() * offset
                                    } else if (deckMode) {
                                        val focus = (pager.currentPage + pager.currentPageOffsetFraction)
                                            .coerceIn(0f, (list.size - 1).toFloat())
                                        val d = page - focus
                                        alpha = deckAlpha(d)
                                        // The topmost end of the deck is the biggest card; every card behind
                                        // it shrinks by a tiny amount, so the newest rightmost card stands out.
                                        val steps = if (stackMode == 0) {
                                            val rightEdge = kotlin.math.min(1f, (list.size - 1) - focus)
                                            (rightEdge - d).coerceAtLeast(0f)
                                        } else {
                                            val leftEdge = kotlin.math.max(-1f, -focus)
                                            (d - leftEdge).coerceAtLeast(0f)
                                        }
                                        val s = (1f - 0.03f * steps).coerceIn(0.84f, 1f)
                                        scaleX = s; scaleY = s
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            TabCard(
                                t, compact = false,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                headerAlpha = if (deckMode) ({
                                    val focus = (pager.currentPage + pager.currentPageOffsetFraction)
                                        .coerceIn(0f, (list.size - 1).toFloat())
                                    (1f - (page - focus).absoluteValue * 1.8f).coerceIn(0f, 1f)
                                }) else ({ 1f }),
                                iconScale = if (deckMode) ({
                                    val focus = (pager.currentPage + pager.currentPageOffsetFraction)
                                        .coerceIn(0f, (list.size - 1).toFloat())
                                    val d = page - focus
                                    val s = if (stackMode == 0) {
                                        if (d < 0f) 1f + d * 0.2f else 1f
                                    } else {
                                        if (d > 0f) 1f - d * 0.2f else 1f
                                    }
                                    s.coerceIn(0.55f, 1f)
                                }) else ({ 1f }),
                                iconAtEnd = deckMode && stackMode == 2,
                                onOpen = { thumb, bounds -> onOpenTab(t, thumb, bounds, false) },
                                onCloseTab = { Browser.close(t, wake = false) },
                                space = spaceOf(t),
                                onMoveSpace = if (Prefs.spaces.isEmpty()) null else ({ moveTab = t }),
                                onCardBounds = if (t.id == resolvedHeroTabId && heroNeedsTarget) ({ focusedCardRect = it }) else null,
                                heroPreview = if (t.id == resolvedHeroTabId) openHero else null,
                                onPullStart = { tt, bmp, from -> beginPull(tt, bmp, from) },
                                onPullMove = { p -> movePull(p) },
                                onPullEnd = { open -> endPull(open) },
                            )
                        }
                    }
                }
            }

            // Bottom controls like a system app switcher: view mode centred in the left zone, clear-all in
            // the centre, new tab centred in the right zone (same rhythm as the browser's bottom bar).
            Row(
                Modifier.fillMaxWidth().height(LatchSwitcherFooter).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    SwitchCircleButton(
                        icon = if (grid) Sym.ViewCarousel else Sym.GridView,
                        desc = if (grid) "Card view" else "Grid view",
                    ) { Prefs.tabView = if (grid) 1 else 2 }
                }
                SwitchCircleButton(
                    icon = Sym.Close,
                    desc = "Clear all tabs",
                    size = 50.dp,
                    enabled = list.isNotEmpty(),
                ) { Browser.closeAll(privateMode) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    SwitchCircleButton(
                        icon = Sym.Add,
                        desc = "New tab",
                    ) { onNewTab(privateMode) }
                }
            }
        }

        // Page snapshot shrinking into the focused card during the entrance transition.
        if (interactive) {
            if (!interactiveSettled && openHero != null) {
                val target = focusedCardRect
                if (target != null) {
                    MorphHero(
                        bitmap = openHero,
                        from = heroStartRect,
                        to = target,
                        progress = interactiveProgress,
                        startCorner = 0.dp,
                        endCorner = latchCorner(28.dp),
                        startElevation = 0.dp,
                        endElevation = 12.dp,
                    )
                }
            }
        } else {
            val hero = enterHero
            if (hero != null) {
                val target = focusedCardRect
                MorphHero(
                    bitmap = hero,
                    from = heroStartRect,
                    to = target ?: heroStartRect,
                    progress = { enter.floatValue },
                    startCorner = 0.dp,
                    endCorner = latchCorner(28.dp),
                    startElevation = 0.dp,
                    endElevation = 12.dp,
                )
            }
        }
        // Pulled card growing toward the full page under the finger.
        val pulledBmp = pullThumb
        if (pullTab != null && pulledBmp != null) {
            MorphHero(
                bitmap = pulledBmp,
                from = pullFrom,
                to = heroStartRect,
                progress = { pullProgress.floatValue },
                startCorner = latchCorner(28.dp),
                endCorner = 0.dp,
                startElevation = 12.dp,
                endElevation = 0.dp,
            )
        }
    }

    if (newSpace) SpaceDialog(
        editing = null,
        onDismiss = { newSpace = false },
        onSave = { name, color, emoji -> Prefs.addSpace(name, color, emoji)?.let { Prefs.activeSpace = it.id }; newSpace = false },
    )
    editSpace?.let { sp ->
        SpaceDialog(
            editing = sp,
            onDismiss = { editSpace = null },
            onSave = { name, color, emoji -> Prefs.updateSpace(sp.copy(name = name, color = color, emoji = emoji.trim().take(4))); editSpace = null },
            onDelete = { Prefs.removeSpace(sp.id); editSpace = null },
        )
    }
    moveTab?.let { t ->
        AlertDialog(
            onDismissRequest = { moveTab = null },
            title = { Text("Move tab to…".t) },
            text = {
                Column {
                    TextButton(onClick = { t.space = 0L; Browser.save(); moveTab = null }) { Text("No space".t) }
                    Prefs.spaces.forEach { sp ->
                        TextButton(onClick = { t.space = sp.id; Browser.save(); moveTab = null }) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(SpaceColor(sp.color)))
                            Spacer(Modifier.width(10.dp))
                            Text(sp.name)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moveTab = null }) { Text("Done".t) } },
        )
    }
}

/** Round translucent control used along the bottom of the app-switcher style tab overview. */
@Composable
private fun SwitchCircleButton(
    icon: String,
    desc: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = cs.surfaceContainerHighest.copy(alpha = if (enabled) 0.92f else 0.5f),
        contentColor = cs.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.4f),
        modifier = modifier.size(size),
    ) {
        Box(contentAlignment = Alignment.Center) {
            MIcon(icon, desc, Modifier.size(if (size >= 48.dp) 24.dp else 21.dp))
        }
    }
}

private val SpacePalette = listOf(
    0xFF8E3F63, 0xFF2F6B5F, 0xFF3D5A96, 0xFF8A5A2B, 0xFF6B4E8E, 0xFF3F6B33,
)
private val SpaceColorNames = listOf("Rose", "Forest", "Ocean", "Amber", "Violet", "Leaf")

internal fun SpaceColor(index: Int): Color = Color(SpacePalette[index.coerceIn(0, SpacePalette.size - 1)])

@Composable
private fun SpaceRow(
    spaces: List<Space>,
    active: Long,
    onPick: (Long) -> Unit,
    onEdit: (Space) -> Unit,
    onNew: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    // Floats centred just below the top controls; adding a space shifts the row left. The + disappears at five.
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (spaces.isNotEmpty()) {
            Surface(
                onClick = { onPick(0L) },
                shape = CircleShape,
                color = if (active == 0L) cs.primaryContainer else cs.surfaceContainerHighest,
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("All".t, style = MaterialTheme.typography.labelSmall, color = if (active == 0L) cs.onPrimaryContainer else cs.onSurfaceVariant)
                }
            }
        }
        spaces.forEach { sp ->
            val selected = active == sp.id
            Box(
                Modifier.size(36.dp).clip(CircleShape)
                    .background(if (selected) SpaceColor(sp.color) else SpaceColor(sp.color).copy(alpha = 0.26f))
                    .combinedClickable(onClick = { onPick(sp.id) }, onLongClick = { onEdit(sp) }),
                contentAlignment = Alignment.Center,
            ) {
                if (sp.emoji.isNotBlank()) {
                    Text(sp.emoji, style = MaterialTheme.typography.titleSmall)
                } else {
                    Text(
                        sp.name.take(1).uppercase(),
                        style = MaterialTheme.typography.titleSmall,
                        color = if (selected) Color.White else cs.onSurface,
                    )
                }
            }
        }
        if (spaces.size < 5) Surface(
            onClick = onNew,
            shape = CircleShape,
            color = cs.surfaceContainerHighest,
            modifier = Modifier.size(36.dp),
        ) {
            Box(contentAlignment = Alignment.Center) { MIcon(Sym.Add, "New space", Modifier.size(18.dp), tint = cs.onSurfaceVariant) }
        }
    }
}

@Composable
private fun SpaceDialog(editing: Space?, onDismiss: () -> Unit, onSave: (String, Int, String) -> Unit, onDelete: (() -> Unit)? = null) {
    var name by remember { mutableStateOf(editing?.name ?: "") }
    var color by remember { mutableStateOf(editing?.color ?: 0) }
    var emoji by remember { mutableStateOf(editing?.emoji ?: "") }
    var picking by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (editing == null) "New space" else "Edit space") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Surface(
                    shape = RoundedCornerShape(latchCorner(24.dp)),
                    color = cs.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(52.dp).clip(CircleShape)
                                .background(SpaceColor(color))
                                .clickable(role = Role.Button) { picking = true }
                                .semantics { contentDescription = "Choose space emoji" },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (emoji.isNotBlank()) {
                                Text(emoji, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                            } else if (name.isNotBlank()) {
                                Text(name.trim().take(1).uppercase(), style = MaterialTheme.typography.titleLarge, color = Color.White)
                            } else {
                                MIcon(Sym.Add, "Choose space emoji", Modifier.size(22.dp), tint = Color.White)
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("SPACE PREVIEW".t, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            Spacer(Modifier.height(3.dp))
                            Text(
                                name.ifBlank { "Your space" },
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text("Tap icon to choose emoji".t, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        if (emoji.isNotBlank()) TextButton(onClick = { emoji = "" }) { Text("Clear".t) }
                    }
                }
                OutlinedTextField(
                    value = name, onValueChange = { if (it.length <= 24) name = it },
                    label = { Text("Name".t) }, placeholder = { Text("Work, Recipes…".t) }, singleLine = true,
                    shape = RoundedCornerShape(latchCorner(18.dp)),
                    supportingText = { Text("${name.length}/24", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("COLOR".t, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        Text(SpaceColorNames[color], style = MaterialTheme.typography.labelMedium, color = cs.primary)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        repeat(SpacePalette.size) { i ->
                            Box(
                                Modifier.size(34.dp).clip(CircleShape)
                                    .background(SpaceColor(i))
                                    .selectable(selected = color == i, role = Role.RadioButton) { color = i }
                                    .semantics { contentDescription = SpaceColorNames[i] },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (color == i) MIcon(Sym.Check, "Selected color", Modifier.size(18.dp), tint = Color.White)
                            }
                        }
                    }
                }
                Surface(shape = RoundedCornerShape(latchCorner(16.dp)), color = cs.surfaceContainerLow) {
                    Text("Spaces stay on this phone. Their tabs and pins are not synced.".t,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, color, emoji) }) { Text(if (editing == null) "Create" else "Save") } },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete".t, color = cs.error) }
                TextButton(onClick = onDismiss) { Text("Cancel".t) }
            }
        },
    )
    if (picking) EmojiPickerDialog(emoji, onDismiss = { picking = false }) { e -> emoji = e; picking = false }
}

/** One emoji at most: the first grapheme cluster, so ZWJ families and flags stay whole. */
private fun firstGrapheme(s: String): String {
    if (s.isEmpty()) return ""
    return runCatching {
        val it = java.text.BreakIterator.getCharacterInstance()
        it.setText(s)
        val end = it.next()
        if (end == java.text.BreakIterator.DONE) s else s.substring(0, end)
    }.getOrDefault(s.take(1))
}

/**
 * The phone's own emoji keyboard, not a hand-built grid: a focused text field opens the keyboard, and
 * its emoji key opens the picker the user already knows.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun EmojiPickerDialog(initial: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var typed by remember { mutableStateOf(firstGrapheme(initial)) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        delay(160)
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Space icon".t) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (typed.isBlank()) "🙂" else typed,
                        style = MaterialTheme.typography.displaySmall,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
                    )
                }
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = firstGrapheme(it) },
                    label = { Text("Emoji".t) },
                    placeholder = { Text("Tap the emoji key on your keyboard".t) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (typed.isNotBlank()) onPick(typed.trim()) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Spacer(Modifier.height(8.dp))
                Text("Use the emoji key on your keyboard, or type/paste one.".t,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = typed.isNotBlank(), onClick = { onPick(typed.trim()) }) { Text("Use".t) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel".t) } },
    )
}

@Composable
private fun TabCard(
    t: Tab,
    compact: Boolean,
    onOpen: (ImageBitmap?, Rect) -> Unit,
    onCloseTab: () -> Unit,
    modifier: Modifier = Modifier,
    headerAlpha: () -> Float = { 1f },
    iconScale: () -> Float = { 1f },
    iconAtEnd: Boolean = false,
    space: Space? = null,
    onMoveSpace: (() -> Unit)? = null,
    onCardBounds: ((Rect) -> Unit)? = null,
    heroPreview: ImageBitmap? = null,
    onPullStart: (Tab, ImageBitmap?, Rect) -> Unit = { _, _, _ -> },
    onPullMove: (Float) -> Unit = {},
    onPullEnd: (Boolean) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val drag = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme
    val density = LocalDensity.current
    val selected = t.id == Browser.currentId
    val borderColor by animateColorAsState(
        if (compact && selected) cs.primary else Color.Transparent,
        tween(160), label = "tabBorder",
    )
    val cardScale = animateFloatAsState(if (!compact || selected) 1f else 0.97f, tween(160), label = "tabScale")
    val pullDistance = with(density) { 220.dp.toPx() }
    val closeDistance = with(density) { (if (compact) 72.dp else 96.dp).toPx() }
    val cardBounds = remember { arrayOf(Rect.Zero) }
    // Previews live on disk and are read in when a card comes into view; only a handful stay decoded.
    val version = t.thumbVersion
    var thumb by remember(t.id) { mutableStateOf(dev.latch.browser.data.SessionStore.cachedThumb(t.id)) }
    androidx.compose.runtime.LaunchedEffect(t.id, version) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { dev.latch.browser.data.SessionStore.loadThumb(t.id) }?.let { thumb = it }
    }
    val shown: ImageBitmap? = heroPreview ?: thumb
    val openCurrent by androidx.compose.runtime.rememberUpdatedState(newValue = { onOpen(shown, cardBounds[0]) })
    val startPull by androidx.compose.runtime.rememberUpdatedState(newValue = { onPullStart(t, shown, cardBounds[0]) })
    val movePull by androidx.compose.runtime.rememberUpdatedState(onPullMove)
    val endPull by androidx.compose.runtime.rememberUpdatedState(onPullEnd)
    Column(
        modifier
            .offset { IntOffset(0, drag.value.coerceAtMost(0f).roundToInt()) }
            .graphicsLayer {
                alpha = 1f - (-drag.value / 900f).coerceIn(0f, 0.8f)
                val s = 1f - (-drag.value / 1400f).coerceIn(0f, 0.1f)
                scaleX = s; scaleY = s
            }
            .pointerInput(t.id, compact) {
                var dragAcc = 0f
                var pulling = false
                detectVerticalDragGestures(
                    onDragStart = { dragAcc = 0f; pulling = false; scope.launch { drag.snapTo(0f) } },
                    onDragEnd = {
                        if (pulling) {
                            pulling = false
                            endPull(dragAcc / pullDistance >= 0.28f)
                            scope.launch { drag.snapTo(0f) }
                        } else if (dragAcc < -closeDistance) {
                            // A short, deliberate throw upward closes the card.
                            scope.launch {
                                drag.animateTo(-1600f, tween(150, easing = FastOutLinearInEasing))
                                onCloseTab()
                            }
                        } else {
                            scope.launch { drag.animateTo(0f, motion.defaultSpatialSpec()) }
                        }
                    },
                    onDragCancel = {
                        if (pulling) { pulling = false; endPull(false) }
                        scope.launch { drag.animateTo(0f, motion.defaultSpatialSpec()) }
                    },
                ) { change, dy ->
                    change.consume()
                    dragAcc = (dragAcc + dy).coerceIn(-1400f, 1000f)
                    scope.launch { drag.snapTo(dragAcc) }
                    if (dragAcc > 0f) {
                        // Dragging down grows this card (even a side card) toward the full page.
                        if (!pulling) { pulling = true; startPull() }
                        movePull((dragAcc / pullDistance).coerceIn(0f, 1f))
                    } else if (pulling) {
                        pulling = false
                        endPull(false)
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (compact) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Favicon(t.favicon, t.host, 20.dp, container = cs.surfaceContainerHigh)
                Spacer(Modifier.width(8.dp))
                Text(
                    t.displayTitle, style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (t.asleep) MIcon(Sym.Bedtime, "Asleep", Modifier.padding(horizontal = 4.dp).size(14.dp), tint = cs.onSurfaceVariant)
                IconButton(onClick = onCloseTab, modifier = Modifier.size(44.dp)) { MIcon(Sym.Close, "Close tab", Modifier.size(18.dp), tint = cs.onSurfaceVariant) }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp, start = 2.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val icon = @Composable {
                    Favicon(t.favicon, t.host, 30.dp, container = cs.surfaceContainerHigh)
                }
                val scaledIcon = @Composable {
                    Box(
                        Modifier.graphicsLayer {
                            val s = iconScale()
                            scaleX = s; scaleY = s
                            transformOrigin = TransformOrigin(if (iconAtEnd) 1f else 0f, 0f)
                        }
                    ) { icon() }
                }
                val title = @Composable {
                    Text(
                        t.displayTitle, style = MaterialTheme.typography.titleLarge,
                        color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).graphicsLayer { alpha = headerAlpha() },
                    )
                }
                if (iconAtEnd) {
                    title()
                    if (t.asleep) MIcon(Sym.Bedtime, "Asleep", Modifier.padding(horizontal = 4.dp).size(16.dp).graphicsLayer { alpha = headerAlpha() }, tint = cs.onSurfaceVariant)
                    Spacer(Modifier.width(10.dp))
                    scaledIcon()
                } else {
                    scaledIcon()
                    Spacer(Modifier.width(10.dp))
                    title()
                    if (t.asleep) MIcon(Sym.Bedtime, "Asleep", Modifier.padding(horizontal = 4.dp).size(16.dp).graphicsLayer { alpha = headerAlpha() }, tint = cs.onSurfaceVariant)
                }
            }
        }
        val shape = RoundedCornerShape(latchCorner(if (compact) 20.dp else 28.dp))
        Box(
            (if (compact) Modifier.fillMaxWidth().aspectRatio(0.72f) else Modifier.fillMaxWidth().aspectRatio(0.54f))
                .onGloballyPositioned {
                    cardBounds[0] = it.boundsInRoot()
                    onCardBounds?.invoke(cardBounds[0])
                },
        ) {
        Surface(
            onClick = { openCurrent() }, shape = shape, color = cs.surfaceContainerHigh,
            // The grid keeps a focus outline; carousel cards rely on scale and shadow like an app switcher.
            border = androidx.compose.foundation.BorderStroke(if (compact) 3.dp else 0.dp, borderColor),
            modifier = Modifier.fillMaxSize()
                .then(if (compact) Modifier else Modifier.shadow(12.dp, shape, clip = false))
                // Apply the scale animation at the layer boundary; don't recompose the card contents each frame.
                .graphicsLayer { scaleX = cardScale.value; scaleY = cardScale.value }.semantics {
                contentDescription = "Open " + t.displayTitle
                customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction("Close tab") { onCloseTab(); true })
            },
        ) {
            Box(Modifier.fillMaxSize()) {
                if (shown != null) Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Favicon(t.favicon, t.host, if (compact) 44.dp else 72.dp, shape = MaterialShapes.Cookie9Sided.toShape(), container = cs.primaryContainer)
                        Spacer(Modifier.height(10.dp))
                        Text(t.host, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        // Space badge at the card's top-left, above the rounded thumbnail: emoji, or its colour.
        // Tapping it moves the tab, which is also the only place a space can be picked.
        if (onMoveSpace != null) {
            Box(
                Modifier.align(Alignment.TopStart).padding(8.dp)
                    .size(if (compact) 24.dp else 28.dp).clip(CircleShape)
                    .background(cs.surfaceContainerHighest.copy(alpha = 0.95f))
                    .clickable(onClick = onMoveSpace),
                contentAlignment = Alignment.Center,
            ) {
                if (!space?.emoji.isNullOrBlank()) Text(space.emoji, style = MaterialTheme.typography.labelMedium)
                else Box(
                    Modifier.size(if (compact) 11.dp else 13.dp).clip(CircleShape)
                        .background(space?.let { SpaceColor(it.color) } ?: cs.outline),
                )
            }
        }
        }
    }
}
