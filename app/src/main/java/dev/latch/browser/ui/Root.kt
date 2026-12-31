@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)

package dev.latch.browser.ui

import android.graphics.Bitmap
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import dev.latch.browser.MainActivity
import dev.latch.browser.browser.Browser
import dev.latch.browser.browser.Downloads
import dev.latch.browser.browser.Req
import dev.latch.browser.browser.Tab
import dev.latch.browser.data.Prefs
import org.mozilla.geckoview.GeckoView

sealed interface Sheet {
    data class Search(val prefill: String = "", val private: Boolean = false, val newTab: Boolean = true) : Sheet
    data object Menu : Sheet
    data object Summary : Sheet
    data object Translate : Sheet
    data object Site : Sheet
}

/** One animated bottom-bar tab switch. */
private data class TabSwitch(val direction: Int, val key: Int, val oldThumb: ImageBitmap?, val durationMs: Int = 240)

/** A card growing into the full page (or a page shrinking into the focused card). */
private data class CloseHero(val bitmap: ImageBitmap, val from: Rect, val to: Rect, val allowRounded: Boolean = true)

/** The outgoing-page snapshot is kept for a future cross-fade; the shipped swipe is the clean slide/fade. */
private const val SHOW_OLD_PAGE_GHOST = false

/**
 * Whether a fresh process opens Search by itself (Settings › Sites › "When Latch starts").
 * "Auto-open keyboard" is the user's word on this: off means the launch never raises the keyboard, so a
 * startup mode that would need Search leaves the last tab or the home screen instead. "Homepage" only
 * means Search when no page is set to load (Latch's own or the blank home), and never when the switch is off.
 */
fun opensSearchOnLaunch(startupMode: Int, autoKeyboard: Boolean, hasHomepage: Boolean, hasTab: Boolean): Boolean =
    when (startupMode) {
        1 -> autoKeyboard
        2 -> !hasHomepage && autoKeyboard
        else -> autoKeyboard && !hasTab
    }

@Composable
fun LatchRoot(activity: MainActivity) {
    val cs = MaterialTheme.colorScheme
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var lastSheet by remember { mutableStateOf<Sheet?>(null) }
    var screen by remember { mutableStateOf(Screen.None) }
    // True when the current page was opened from Settings, so Back returns there.
    var settingsChild by remember { mutableStateOf(false) }
    var settingsCategory by remember { mutableStateOf<SettingsCategory?>(null) }
    var switcher by remember { mutableStateOf(false) }
    var switcherHero by remember { mutableStateOf<ImageBitmap?>(null) }
    var switcherHeroTabId by remember { mutableStateOf<Long?>(null) }
    val pageRect = remember { mutableStateOf(Rect.Zero) }
    var closeHero by remember { mutableStateOf<CloseHero?>(null) }
    val closeHeroProgress = remember { mutableFloatStateOf(0f) }
    var closeHeroJob by remember { mutableStateOf<Job?>(null) }
    // Interactive swipe-up from the bottom bar: the overview hero follows the finger while dragging.
    val swipeUpProgress = remember { mutableFloatStateOf(0f) }
    var interactiveSwitcher by remember { mutableStateOf(false) }
    var swipeUpStarted by remember { mutableStateOf(false) }
    var swipeUpSettleJob by remember { mutableStateOf<Job?>(null) }
    val settingsScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(settingsCategory) {
        if (screen == Screen.Settings) settingsScroll.scrollToItem(0)
    }
    var finding by remember { mutableStateOf(false) }
    var gecko by remember { mutableStateOf<GeckoView?>(null) }
    val tab = Browser.current
    val dark = isAppDark()
    val ime = WindowInsets.isImeVisible
    val imeSource = WindowInsets.imeAnimationSource
    val imeTarget = WindowInsets.imeAnimationTarget
    // The keyboard belongs to the webpage only when no Compose text field owns it (search sheet/URL bar,
    // find bar, tab switcher, settings). Only then may the page end at the keyboard (see
    // Modifier.settledImePadding); for Latch's own fields the page behind them must not resize at all.
    val pageKeyboard = ime && sheet == null && screen == Screen.None && !switcher && !finding &&
        !Browser.fullscreen && !MainActivity.inPip
    // Read by the GeckoView insets listener (Components.installHalvedSettledKeyboardHeight) on the UI
    // thread, outside composition: mirrors pageKeyboard so halving only applies to webpage keyboards.
    val kbActiveState = remember { mutableStateOf(false) }
    SideEffect { kbActiveState.value = pageKeyboard }
    val snackHost = remember { SnackbarHostState() }
    if (sheet != null) lastSheet = sheet

    // Intents asking for the search sheet (launcher shortcut, assist, widget, …). Whatever was on top
    // (the tab switcher, a settings screen, find) must go, so the page the query opens is actually shown.
    // The counter makes a repeated request act even when its prefill is the same as the last one.
    LaunchedEffect(MainActivity.pendingSearch, MainActivity.searchRequests) {
        MainActivity.pendingSearch?.let {
            switcher = false; screen = Screen.None; settingsChild = false; finding = false
            sheet = if (it == "\u0000private") Sheet.Search(private = true) else Sheet.Search(it)
            MainActivity.pendingSearch = null
        }
    }
    // "Update available" notification → Settings, where the update card lives.
    LaunchedEffect(MainActivity.pendingUpdate) {
        if (MainActivity.pendingUpdate) { sheet = null; switcher = false; settingsChild = false; settingsCategory = null; screen = Screen.Settings; MainActivity.pendingUpdate = false }
    }
    // A download notification → the Downloads screen.
    LaunchedEffect(MainActivity.pendingDownloads) {
        if (MainActivity.pendingDownloads) { sheet = null; switcher = false; settingsChild = false; screen = Screen.Downloads; MainActivity.pendingDownloads = false }
    }
    // Fix a mistyped address: the search sheet with the failed address in it, loading in the same tab.
    fun editFailed(t: dev.latch.browser.browser.Tab) {
        t.editOffered = true
        switcher = false; screen = Screen.None; finding = false
        sheet = Sheet.Search(t.failedUri ?: t.url, t.private, newTab = false)
    }
    // "Edit address" on an error page.
    LaunchedEffect(Browser.editRequest) {
        val id = Browser.editRequest ?: return@LaunchedEffect
        Browser.editRequest = null
        Browser.tabs.firstOrNull { it.id == id }?.takeIf { it.id == Browser.currentId }?.let { editFailed(it) }
    }
    // New tab: Arc's search sheet, or the homepage when one is set (Settings › Home › Homepage).
    fun openNew(private: Boolean) {
        val home = homepageUrl()
        if (home != null) { sheet = null; Browser.newTab(home, private) } else sheet = Sheet.Search(private = private)
    }
    // Fresh process: apply Settings › Sites › "When Latch starts". A link, search or update intent wins over it.
    // Captured during composition because the intent effects below may clear these flags before this effect runs.
    val startupIntent = remember {
        MainActivity.pendingSearch != null || MainActivity.pendingUpdate || MainActivity.pendingDownloads || MainActivity.launchedWithLink
    }
    LaunchedEffect(MainActivity.coldStart) {
        if (!MainActivity.coldStart) return@LaunchedEffect
        MainActivity.coldStart = false
        MainActivity.launchedWithLink = false
        if (startupIntent || sheet != null) return@LaunchedEffect
        val home = homepageUrl()
        if (Prefs.startupMode == 2 && home != null) {
            // Reuse a restored homepage tab: opening a fresh one on every launch would pile them up.
            val existing = Browser.tabs.firstOrNull { it.profileId == Prefs.activeProfileId && it.url.trimEnd('/') == home.trimEnd('/') }
            if (existing != null) Browser.select(existing) else Browser.newTab(home)
        } else if (opensSearchOnLaunch(Prefs.startupMode, Prefs.autoKeyboard, home != null, Browser.current != null)) {
            sheet = Sheet.Search()
        }
    }
    // A link from another app opened a tab: show it, not whatever sheet or screen was on top.
    LaunchedEffect(MainActivity.openedFromIntent) {
        if (MainActivity.openedFromIntent > 0) { sheet = null; switcher = false; screen = Screen.None; finding = false }
    }
    // With a homepage set there's no empty home screen: show the page whenever no tab is open.
    LaunchedEffect(Browser.current == null, switcher, Prefs.homeMode, Prefs.homeUrl, Browser.restoringBackup) {
        if (Browser.restoringBackup) return@LaunchedEffect
        val home = homepageUrl()
        if (Browser.current == null && !switcher && home != null) Browser.newTab(home)
    }

    LaunchedEffect(MainActivity.snack) {
        val s = MainActivity.snack ?: return@LaunchedEffect
        snackHost.currentSnackbarData?.dismiss()
        var actioned = false
        try {
            // Material's short duration (4 s) for every note, with or without a button: the long one (10 s) lingers
            // too much for "Closed tab". Going through SnackbarDuration also applies the system's accessibility
            // timeout, for people who need longer to reach the button.
            val res = snackHost.showSnackbar(s.message, s.action, withDismissAction = false, duration = SnackbarDuration.Short)
            if (res == SnackbarResult.ActionPerformed) {
                actioned = true
                s.onAction?.invoke()
            }
        } finally {
            // Also runs when another snack replaces this one: its Undo is gone, so release retained data.
            if (!actioned) s.onDismiss?.invoke()
            if (MainActivity.snack?.id == s.id) MainActivity.snack = null
        }
    }
    LaunchedEffect(Downloads.active.size) { if (Downloads.active.isNotEmpty()) activity.askNotificationsOnce() }

    val statusColor = if (tab != null && screen == Screen.None && !switcher && !tab.reader) tab.themeColor ?: cs.surfaceContainer else cs.surface
    SideEffect {
        val c = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        c.isAppearanceLightStatusBars = if (switcher || screen != Screen.None || tab == null) !dark else statusColor.luminance() > 0.5f
        c.isAppearanceLightNavigationBars = !dark
    }

    // The switcher only moves focus; the page behind it must not open a sleeping session for a card the user is
    // still browsing. Once the switcher is gone, open whatever card ended up focused.
    LaunchedEffect(switcher) {
        if (!switcher) {
            swipeUpSettleJob?.cancel(); swipeUpSettleJob = null
            swipeUpStarted = false
            interactiveSwitcher = false
            swipeUpProgress.floatValue = 0f
            switcherHero = null
            Browser.wakeCurrent()
        }
    }

    // Live bottom-bar tab swipe: while dragging, the page follows the finger; on release it either
    // springs back or slides in the neighbouring tab with a speed-matched animation.
    val swipeOffset = remember { mutableFloatStateOf(0f) }
    var swipeActive by remember { mutableStateOf(false) }
    val swipeScope = rememberCoroutineScope()
    var swipeSettle by remember { mutableStateOf<Job?>(null) }
    var tabSwitch by remember { mutableStateOf<TabSwitch?>(null) }
    var switching by remember { mutableStateOf(false) }
    val switchProgress = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(tabSwitch?.key) {
        val sw = tabSwitch ?: return@LaunchedEffect
        switching = true
        animate(1f, 0f, animationSpec = tween(sw.durationMs, easing = FastOutSlowInEasing)) { value, _ ->
            switchProgress.floatValue = value
        }
        switching = false
    }
    fun settleSwipeBack() {
        swipeSettle?.cancel()
        swipeSettle = swipeScope.launch {
            animate(swipeOffset.floatValue, 0f, animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f)) { value, _ ->
                swipeOffset.floatValue = value
            }
            swipeActive = false
        }
    }
    fun captureThen(captured: (ImageBitmap?) -> Unit = {}, next: () -> Unit = {}) {
        val gv = gecko; val t = Browser.current
        if (gv == null || t == null || gv.session == null) { captured(null); next(); return }
        // The tap that asked for the picture always goes through: once, and after 160 ms at the latest. A page
        // that can't be captured (still blank, crashed, its compositor paused) never answers, and waiting on
        // it is what made the tabs button and many transitions feel unresponsive.
        var done = false
        fun go(hero: ImageBitmap?) {
            if (!done) {
                done = true
                captured(hero ?: dev.latch.browser.data.SessionStore.cachedThumb(t.id))
                next()
            }
        }
        gv.postDelayed({ go(null) }, 160)
        runCatching {
            gv.capturePixels().accept({ bmp: Bitmap? ->
                if (bmp != null) {
                    // Shrink and write a copy off the main thread; the full bitmap is the hero image shown
                    // during the shrink-to-card transition, so it stays alive until that finishes.
                    val copy = runCatching { bmp.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                    if (copy != null) {
                        dev.latch.browser.data.SessionStore.storeThumb(t.id, copy, persist = !t.private && !Prefs.forget) { t.thumbVersion++ }
                    }
                    go(bmp.asImageBitmap())
                } else go(null)
            }, { go(null) })
        }.onFailure { go(null) }
    }

    fun saveCurrentThumb() {
        val gv = gecko ?: return
        val t = Browser.current ?: return
        if (gv.session == null) return
        val id = t.id
        runCatching {
            gv.capturePixels().accept({ bmp: Bitmap? ->
                if (bmp != null && Browser.tabs.any { it.id == id }) {
                    val copy = runCatching { bmp.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return@accept
                    dev.latch.browser.data.SessionStore.storeThumb(id, copy, persist = !t.private && !Prefs.forget) {
                        if (t.id == id) t.thumbVersion++
                    }
                }
            }, {})
        }
    }

    // Keep a preview for every tab as it is shown, not only for the foreground tab when the overview opens.
    LaunchedEffect(tab?.id, tab?.loading, tab?.located, switcher, screen, sheet) {
        val t = tab ?: return@LaunchedEffect
        if (t.loading || !t.located || switcher || screen != Screen.None || sheet != null) return@LaunchedEffect
        kotlinx.coroutines.delay(550)
        if (Browser.current?.id == t.id && !switcher && screen == Screen.None && sheet == null && !t.loading) saveCurrentThumb()
    }

    fun startCloseHero(bitmap: ImageBitmap, from: Rect, alreadyFullPage: Boolean = false) {
        val to = pageRect.value
        if (to.width <= 0f || from.width <= 0f) return
        closeHeroJob?.cancel()
        // A card pulled down has already grown to the full page; keep its snapshot as a flat full-page
        // cover, without the rounded card corners it just animated away.
        closeHero = CloseHero(bitmap, if (alreadyFullPage) to else from, to, allowRounded = !alreadyFullPage)
        closeHeroProgress.floatValue = 0f
        closeHeroJob = swipeScope.launch {
            animate(0f, 1f, animationSpec = tween(340, easing = FastOutSlowInEasing)) { value, _ ->
                closeHeroProgress.floatValue = value
            }
            closeHero = null
        }
    }

    fun openSwitcher() {
        dev.latch.browser.Perf.mark("switcherTap")
        swipeUpSettleJob?.cancel(); swipeUpSettleJob = null
        swipeUpStarted = false
        interactiveSwitcher = false
        swipeUpProgress.floatValue = 0f
        switcherHeroTabId = Browser.currentId
        captureThen({ bitmap ->
            switcherHero = bitmap
            switcher = true
            dev.latch.browser.Perf.mark("switcherOpen")
        })
    }

    fun settleInteractiveSwipe(open: Boolean) {
        swipeUpSettleJob?.cancel()
        val from = swipeUpProgress.floatValue.coerceIn(0f, 1f)
        val to = if (open) 1f else 0f
        val duration = (if (open) 260 - 100 * from else 190 * (0.55f + from)).roundToInt().coerceIn(110, 280)
        swipeUpSettleJob = swipeScope.launch {
            animate(from, to, animationSpec = tween(duration, easing = FastOutSlowInEasing)) { value, _ ->
                swipeUpProgress.floatValue = value
            }
            swipeUpStarted = false
            if (!open) {
                switcher = false
                switcherHero = null
                interactiveSwitcher = false
                swipeUpProgress.floatValue = 0f
            }
        }
    }

    fun menuAction(a: MenuAction) {
        val t = Browser.current
        when (a) {
            MenuAction.EditUrl -> sheet = Sheet.Search(t?.let { dev.latch.browser.browser.Search.queryOf(it.url) ?: it.url } ?: "", t?.private == true, newTab = t == null)
            MenuAction.Summarize -> sheet = if (t != null) Sheet.Summary else null
            MenuAction.Find -> { sheet = null; finding = t != null }
            MenuAction.Translate -> sheet = if (t != null) Sheet.Translate else null
            MenuAction.SiteSettings -> sheet = if (t != null) Sheet.Site else null
            MenuAction.History -> { sheet = null; settingsChild = false; screen = Screen.History }
            MenuAction.Downloads -> { sheet = null; settingsChild = false; screen = Screen.Downloads }
            MenuAction.Extensions -> { sheet = null; settingsChild = false; screen = Screen.Extensions }
            MenuAction.Settings -> { sheet = null; settingsChild = false; settingsCategory = null; screen = Screen.Settings }
            MenuAction.PrivateTab -> sheet = Sheet.Search(private = true)
            MenuAction.HomeScreen -> { sheet = null; t?.let { activity.addToHomeScreen(it.url, it.displayTitle, it.favicon) } }
            MenuAction.InstallApp -> { sheet = null; t?.let { activity.installPwa(it) } }
            MenuAction.Pdf -> {
                sheet = null
                t?.session?.saveAsPdf()?.accept({ stream ->
                    if (stream != null) Downloads.saveStream(activity, stream, (t.displayTitle.take(60).replace(Regex("[\\\\/:*?\"<>|]"), "_")) + ".pdf", "application/pdf", -1, t.url, t.private)
                }, { e -> Browser.host?.snack("Couldn't save PDF: ${e?.message}") })
            }
            MenuAction.Print -> { sheet = null; runCatching { t?.session?.printPageContent() }.onFailure { Browser.host?.snack("Printing isn't available") } }
            MenuAction.Reader -> { sheet = null; t?.let { Browser.toggleReader(it, cs.surface.toArgb(), cs.onSurface.toArgb(), cs.primary.toArgb()) } }
            MenuAction.Hide -> { sheet = null; t?.let { Browser.pickElement(it, cs.inverseSurface.toArgb(), cs.inverseOnSurface.toArgb(), cs.primary.toArgb(), cs.onPrimary.toArgb()) } }
            MenuAction.Duplicate -> { sheet = null; t?.let { Browser.duplicate(it) } }
            MenuAction.Reopen -> { sheet = null; Browser.reopenLast() }
        }
    }

    BackHandler {
        val t = Browser.current
        when {
            sheet != null -> sheet = null
            screen != Screen.None -> screen = Screen.None
            switcher -> switcher = false
            finding -> finding = false
            Browser.fullscreen -> t?.session?.exitFullScreen()
            t != null && t.picking -> Browser.pickElement(t)
            t != null && t.reader -> Browser.toggleReader(t, cs.surface.toArgb(), cs.onSurface.toArgb(), cs.primary.toArgb())
            // A page that failed to load with nowhere to go back to: Back returns to the address bar to fix it.
            t != null && t.failedUri != null && !t.canBack && !t.editOffered -> editFailed(t)
            t != null && t.canBack -> t.session?.goBack()
            t != null && t.parentId != null && Browser.tabs.any { it.id == t.parentId } -> Browser.close(t, undoable = false)
            // Opened from another app (a link in Gemini, a share sheet, a widget): leave Latch and hand the
            // screen back to that app instead of moving the task behind the Home screen.
            activity.openedFromOtherApp -> if (activity.isTaskRoot) activity.finishAndRemoveTask() else activity.finish()
            else -> activity.moveTaskToBack(true)
        }
    }

    // Settings › Appearance › "Hide bar while scrolling": the page runs underneath the bottom bar (GeckoView's
    // dynamic toolbar), and the bar slides away as you scroll down and comes back when you scroll up.
    // Reading mode has its own controls in the page, so the browser bar stays out of the way entirely.
    val reading = tab?.reader == true
    // Leaving reader (✕, Back, or navigating to another page) brings the browser bar back.
    LaunchedEffect(reading) { if (!reading) Browser.showBar() }
    val barShown = !Browser.fullscreen && !MainActivity.inPip && !reading
    // The keyboard must not enter this: toggling it reset GeckoView's dynamic-toolbar/clipping state (a
    // surface resize) on every keyboard show/hide, and the bar is behind the keyboard then anyway, so
    // there is nothing to gain by forcing it shown. The bar simply stays as it is, under the keyboard.
    val collapsible = Prefs.autoHideBar && barShown
    val density = LocalDensity.current
    val barPx = remember(density) { mutableIntStateOf(with(density) { LatchBarHeight.roundToPx() }) }
    val navBarInsets = WindowInsets.navigationBars
    val navInsetPx = remember(density) { navBarInsets.getBottom(density) }
    val reservedBarPx = if (barShown) barPx.intValue + navInsetPx else 0
    val hide = animateFloatAsState(
        if (collapsible && tab != null && Browser.barHidden && sheet == null && !finding && !switcher && screen == Screen.None) 1f else 0f,
        MaterialTheme.motionScheme.defaultEffectsSpec(), label = "barHide",
    )
    LaunchedEffect(gecko, collapsible, reservedBarPx) {
        val gv = gecko ?: return@LaunchedEffect
        gv.setDynamicToolbarMaxHeight(if (collapsible) reservedBarPx else 0)
        if (!collapsible) { gv.setVerticalClipping(0); return@LaunchedEffect }
        snapshotFlow { (reservedBarPx * hide.value.coerceIn(0f, 1f)).roundToInt() }.collect { gv.setVerticalClipping(-it) }
    }

    androidx.compose.material3.Surface(color = cs.surface, contentColor = cs.onSurface, modifier = Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize()) {
        // Only a webpage-owned keyboard ends the page, and only once it has settled (see
        // Modifier.settledImePadding in Components.kt): GeckoView pans to a newly focused field on its
        // own, but a field the user scrolled under the keyboard would stay there — Gecko scrolls the
        // caret to the bottom of the full-height layout viewport when typing resumes. Following the
        // animated IME inset instead resizes GeckoView's surface every frame (choppy), so the page
        // keeps its size while the keyboard slides in and takes the settled height in one resize.
        // Latch's own fields (search sheet, find bar, settings) never resize the page. The bottom bar
        // stays pinned to the bottom of the window, composed and rendered, covered by the keyboard.
        Column(Modifier.fillMaxSize()) {
            if (!Browser.fullscreen && !MainActivity.inPip) Box(Modifier.fillMaxWidth().background(statusColor).windowInsetsTopHeight(WindowInsets.statusBars))
            Box(
                Modifier.weight(1f).fillMaxWidth().settledImePadding(imeSource, imeTarget, pageKeyboard, density)
            ) {
                val epoch = Browser.viewEpoch
                // An add-on's panel is a page of its own: only one page is ever on screen at a time.
                val coverUp = switcher || screen != Screen.None || dev.latch.browser.browser.AddonActions.panel != null
                val coverColor = cs.surface.toArgb()
                val density = androidx.compose.ui.platform.LocalDensity.current
                val pullTrigger = with(density) { 72.dp.toPx() }
                var pull by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
                var refreshing by remember { mutableStateOf(false) }
                val pageModifier = if (switching || swipeActive) {
                    Modifier.fillMaxSize().graphicsLayer {
                        val p = switchProgress.floatValue
                        val dir = tabSwitch?.direction ?: 0
                        val drag = swipeOffset.floatValue
                        val w = size.width.coerceAtLeast(1f)
                        translationX = dir * p * 120.dp.toPx() + drag
                        alpha = ((1f - 0.35f * p) * (1f - 0.45f * abs(drag) / w)).coerceIn(0.25f, 1f)
                    }
                } else Modifier.fillMaxSize()
                AndroidView(
                    factory = { ctx ->
                        PullGeckoView(ctx).also {
                            it.installHalvedSettledKeyboardHeight(imeSource, imeTarget) { kbActiveState.value }
                            it.coverUntilFirstPaint(coverColor)
                            it.onPull = { d -> pull = d }
                            it.onRelease = { d ->
                                pull = 0f
                                val t = Browser.current
                                if (d >= pullTrigger && t?.session != null) { refreshing = true; t.session?.reload() }
                            }
                            // Android autofill: password managers (Google, Bitwarden, 1Password…) can fill pages.
                            it.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
                            it.autofillEnabled = Prefs.systemAutofill
                            gecko = it
                        }
                    },
                    update = { v ->
                        @Suppress("UNUSED_EXPRESSION") epoch
                        if (v.autofillEnabled != Prefs.systemAutofill) v.autofillEnabled = Prefs.systemAutofill
                        val s = Browser.current?.session
                        if (s != null && s.isOpen && !coverUp) {
                            if (v.session !== s) { if (v.session != null) v.releaseSession(); v.setSession(s) }
                            v.visibility = View.VISIBLE
                        } else {
                            if (v.session != null && (s == null || !s.isOpen || v.session !== s)) v.releaseSession()
                            v.visibility = View.INVISIBLE
                        }
                    },
                    // While the bar can hide, GeckoView keeps one constant size reaching under the bar (no reflow
                    // per animation frame); the part the bar covers is reported through vertical clipping.
                    // The layer is only attached while a tab swipe is animating. Keeping a graphicsLayer on the
                    // GeckoView permanently forces an extra compositing pass and made scrolling feel heavy.
                    modifier = pageModifier.layout { m, c ->
                        // Settled webpage keyboard: the surface must end at the keyboard top, so no
                        // extra height reaching under the (hidden-behind-keyboard) bar either.
                        val kbBottom = if (pageKeyboard) settledImeBottomPx(imeSource, imeTarget, density) else 0
                        val extra = if (collapsible && kbBottom == 0) (reservedBarPx * (1f - hide.value.coerceIn(0f, 1f))).roundToInt() else 0
                        val h = c.maxHeight + extra
                        val p = m.measure(c.copy(minHeight = h, maxHeight = h))
                        layout(c.maxWidth, c.maxHeight) { p.place(0, 0) }
                    }.onGloballyPositioned { pageRect.value = it.boundsInRoot() },
                )
                // The page we just left slides away over the new one, so the switch shows website content
                // leaving instead of a black frame while the next session attaches.
                if (SHOW_OLD_PAGE_GHOST) tabSwitch?.oldThumb?.let { thumb ->
                    val p = switchProgress.floatValue
                    Image(
                        thumb, null,
                        Modifier.fillMaxSize().graphicsLayer {
                            translationX = -(tabSwitch?.direction ?: 0) * (1f - p) * 140.dp.toPx()
                            alpha = p
                        },
                        contentScale = ContentScale.Crop,
                    )
                }
                // Pull-to-refresh indicator: follows the finger, spins while the page reloads.
                val loading = tab?.loading == true
                LaunchedEffect(refreshing, loading) {
                    if (refreshing) { kotlinx.coroutines.delay(450); if (!loading) refreshing = false }
                }
                LaunchedEffect(loading) { if (!loading) { kotlinx.coroutines.delay(250); refreshing = false } }
                val shownPull = animateFloatAsState(if (refreshing) pullTrigger else pull, if (pull > 0f) androidx.compose.animation.core.snap() else MaterialTheme.motionScheme.fastEffectsSpec(), label = "pull")
                if (tab != null && (shownPull.value > 1f || refreshing)) {
                    val progress = (shownPull.value / pullTrigger).coerceIn(0f, 1f)
                    Box(
                        Modifier.align(Alignment.TopCenter).graphicsLayer {
                            translationY = (kotlin.math.min(shownPull.value, pullTrigger * 1.6f) * 0.8f) - 24.dp.toPx()
                            alpha = if (refreshing) 1f else progress
                            scaleX = 0.6f + 0.4f * progress; scaleY = scaleX
                        }.size(44.dp).clip(CircleShape).background(cs.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (refreshing) androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), color = cs.onPrimaryContainer, strokeWidth = 3.dp)
                        else MIcon(Sym.Refresh, "Refresh", Modifier.graphicsLayer { rotationZ = progress * 270f }, tint = if (progress >= 1f) cs.primary else cs.onPrimaryContainer)
                    }
                }
                if (tab == null) {
                    if (Prefs.homeMode == 1) BlankHome(spin = Prefs.blankLogo == 1, onSearch = { sheet = Sheet.Search() })
                    else HomeScreen(activity, onSearch = { sheet = Sheet.Search() })
                }
                if (finding && tab != null) FindBar(tab, onClose = { finding = false }, modifier = Modifier.align(Alignment.TopCenter))
                // While a tapped card grows into the page, keep the live page behind it covered so the tab
                // isn't visible twice (once full screen and once as the growing card). The screenshot reaches
                // the full page before this cover and the hero disappear together.
                if (closeHero != null) Box(Modifier.fillMaxSize().background(cs.surface))
            }
            if (barShown) Spacer(
                Modifier.layout { measurable, constraints ->
                    // The bar's reserved space collapses with the hide animation, so the page grows into it
                    // instead of leaving a black strip behind. Read in layout, not composition: no recompose
                    // per animation frame, and GeckoView's measured height stays constant (see pageModifier).
                    // While a webpage keyboard is settled open the bar reserves nothing above it: the
                    // page already ends at the keyboard top via settledImePadding, in the same layout
                    // pass that collapses this spacer (one resize, not per animation frame). The bar
                    // itself stays pinned at the window bottom, under the keyboard. During the opening
                    // slide the settled height is still the old one, so nothing moves yet.
                    val kbBottom = if (pageKeyboard) settledImeBottomPx(imeSource, imeTarget, density) else 0
                    val h = when {
                        kbBottom > 0 -> 0
                        collapsible -> (reservedBarPx * (1f - hide.value.coerceIn(0f, 1f))).roundToInt()
                        else -> reservedBarPx
                    }
                    val p = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                    layout(p.width, h) { p.place(0, 0) }
                }
            )
        }

        if (barShown) {
            BottomBar(
                modifier = Modifier.align(Alignment.BottomCenter),
                hidden = { hide.value },
                onBarHeight = { barPx.intValue = it },
                tab = tab,
                tabCount = Browser.tabs.count { it.profileId == Prefs.activeProfileId && it.private == (tab?.private == true) },
                onTabs = { openSwitcher() },
                onTabsLong = { tab?.let { Browser.close(it) } },
                onNew = { openNew(tab?.private == true) },
                onNewLong = { sheet = Sheet.Search(private = true) },
                onMenu = { sheet = Sheet.Menu },
                onUpDrag = { dy ->
                    val canStart = Prefs.barSwipeUp == 1 && Prefs.interactiveSwipeUp && tab != null &&
                        sheet == null && screen == Screen.None && !switching && !swipeActive && !finding
                    if (canStart && (swipeUpStarted || !switcher)) {
                        if (!swipeUpStarted) {
                            swipeUpStarted = true
                            // Capture the page now (off the main thread) and start the interactive overview as soon
                            // as the snapshot is ready; progress is then driven by the finger.
                            captureThen({ bitmap ->
                                if (swipeUpStarted && !switcher) {
                                    if (bitmap != null) {
                                        switcherHero = bitmap
                                        switcherHeroTabId = Browser.currentId
                                        interactiveSwitcher = true
                                        switcher = true
                                    } else {
                                        swipeUpStarted = false
                                    }
                                }
                            })
                        }
                        val full = with(density) { 240.dp.toPx() }
                        swipeUpProgress.floatValue = (-dy / full).coerceIn(0f, 0.98f)
                    }
                },
                onUpEnd = { dy, vy ->
                    val distance = with(density) { 48.dp.toPx() }
                    val fast = vy < -with(density) { 520.dp.toPx() }
                    if (Prefs.barSwipeUp == 1) {
                        if (swipeUpStarted) {
                            if (!switcher) {
                                // Snapshot was still pending when the finger lifted.
                                val p = swipeUpProgress.floatValue
                                swipeUpStarted = false
                                interactiveSwitcher = false
                                swipeUpProgress.floatValue = 0f
                                if (p >= 0.28f || fast) openSwitcher()
                            } else {
                                settleInteractiveSwipe(open = swipeUpProgress.floatValue >= 0.28f || fast)
                            }
                        } else if (dy < -distance) {
                            openSwitcher()
                        }
                    } else if (dy < -distance) {
                        sheet = Sheet.Menu
                    }
                },
                onUpCancel = {
                    if (swipeUpStarted) {
                        if (switcher) settleInteractiveSwipe(open = false) else {
                            swipeUpStarted = false
                            interactiveSwitcher = false
                            swipeUpProgress.floatValue = 0f
                        }
                    }
                },
                onSwipeDrag = { dx ->
                    val cur = Browser.current
                    val list = Browser.tabs.filter { it.profileId == Prefs.activeProfileId && it.private == (cur?.private == true) }
                    val i = list.indexOfFirst { it.id == cur?.id }
                    val dir = if (dx < 0) 1 else -1
                    val hasTarget = i >= 0 && list.getOrNull(i + dir) != null
                    if (!swipeActive) {
                        swipeSettle?.cancel(); swipeSettle = null
                        swipeActive = true
                    }
                    val w = activity.resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(1f)
                    // A real neighbour follows the finger closely; at either end of the list the page only gives a little.
                    swipeOffset.floatValue = if (hasTarget) (dx * 0.85f).coerceIn(-w * 0.42f, w * 0.42f)
                        else (dx * 0.15f).coerceIn(-w * 0.12f, w * 0.12f)
                },
                onSwipeEnd = { dx, vx ->
                    val cur = Browser.current
                    val list = Browser.tabs.filter { it.profileId == Prefs.activeProfileId && it.private == (cur?.private == true) }
                    val i = list.indexOfFirst { it.id == cur?.id }
                    val dir = if (dx < 0) 1 else -1
                    val target = if (i >= 0) list.getOrNull(i + dir) else null
                    val distanceThreshold = with(density) { 64.dp.toPx() }
                    val velocityThreshold = with(density) { 520.dp.toPx() }
                    val flingDir = when {
                        vx > velocityThreshold -> -1
                        vx < -velocityThreshold -> 1
                        else -> 0
                    }
                    val flingTarget = if (i >= 0 && flingDir != 0) list.getOrNull(i + flingDir) else null
                    val chosen: Tab?
                    val chosenDir: Int
                    if (flingDir != 0 && flingTarget != null) {
                        chosen = flingTarget; chosenDir = flingDir
                    } else if (target != null && abs(dx) >= distanceThreshold) {
                        chosen = target; chosenDir = dir
                    } else {
                        chosen = null; chosenDir = 0
                    }
                    if (chosen != null) {
                        val speed = (abs(vx) / with(density) { 2500.dp.toPx() }).coerceIn(0f, 1f)
                        val duration = (230 - 90 * speed).roundToInt().coerceIn(130, 230)
                        swipeSettle?.cancel(); swipeSettle = null
                        swipeOffset.floatValue = 0f
                        swipeActive = false
                        switchProgress.floatValue = 1f
                        switching = true
                        tabSwitch = TabSwitch(chosenDir, (tabSwitch?.key ?: 0) + 1, null, duration)
                        Browser.select(chosen)
                    } else {
                        settleSwipeBack()
                    }
                },
                onSwipeCancel = { if (swipeActive) settleSwipeBack() },
            )
        }

        // Saved logins for the focused sign-in field (Latch's password manager), as a bar above the
        // keyboard. This small Compose bar is the one thing that follows the keyboard: the page and the
        // bottom bar underneath it do not resize or move. Measured after the bottom bar and hidden while
        // any sheet is up, so its imePadding cannot consume insets the search sheet needs.
        val offer = Browser.loginOffer
        if (offer != null && offer.tabId == tab?.id && !finding && !switcher && screen == Screen.None && sheet == null) {
            LoginBar(offer, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding())
        }

        // ---- Tab switcher
        if (switcher) {
            TabSwitcher(
                onClose = { switcher = false; switcherHero = null },
                onNewTab = { priv -> switcher = false; switcherHero = null; openNew(priv) },
                onSettings = { switcher = false; switcherHero = null; settingsChild = false; settingsCategory = null; screen = Screen.Settings },
                onOpenTab = { t, thumb, bounds, expanded ->
                    if (thumb != null) startCloseHero(thumb, bounds, alreadyFullPage = expanded)
                    Browser.select(t, wake = false)
                    switcherHero = null
                    switcher = false
                },
                openHero = switcherHero,
                heroTabId = switcherHeroTabId,
                heroStartRect = pageRect.value,
                onHeroDone = { switcherHero = null },
                interactive = interactiveSwitcher,
                interactiveProgress = { swipeUpProgress.floatValue },
            )
        }

        // ---- Sheets (Arc-style)
        ArcSheet(sheet != null, onDismiss = { sheet = null }, dragEnabled = sheet !is Sheet.Search) {
            val t = Browser.current
            val activeSheet = sheet ?: lastSheet
            if (activeSheet == Sheet.Menu || activeSheet == Sheet.Site) {
                AnimatedContent(
                    targetState = activeSheet,
                    transitionSpec = {
                        if (initialState == Sheet.Menu && targetState == Sheet.Site) {
                            (fadeIn(tween(180)) + slideInVertically(tween(300, easing = FastOutSlowInEasing)) { height -> height / 3 }) togetherWith
                                (fadeOut(tween(150)) + slideOutVertically(tween(240, easing = FastOutSlowInEasing)) { height -> -height / 8 })
                        } else {
                            EnterTransition.None togetherWith ExitTransition.None
                        }
                    },
                    label = "menu-to-site-settings",
                ) { s ->
                    when (s) {
                        Sheet.Menu -> MenuSheetContent(t, ::menuAction, onDismiss = { sheet = null })
                        Sheet.Site -> if (t != null) SiteSettingsContent(t, onDone = { sheet = null })
                        else -> Unit
                    }
                }
            } else {
                when (activeSheet) {
                    is Sheet.Search -> SearchSheetContent(activity, activeSheet.prefill, activeSheet.private, activeSheet.newTab, onDone = { sheet = null; switcher = false; screen = Screen.None; finding = false })
                    Sheet.Summary -> if (t != null) SummaryContent(t)
                    Sheet.Translate -> if (t != null) TranslateContent(t, onDone = { sheet = null })
                    else -> Unit
                }
            }
        }

        // ---- Browse for me: one cited answer from several pages
        val browsing = dev.latch.browser.browser.BrowseForMe.state
        ArcSheet(browsing !is dev.latch.browser.browser.BrowseForMe.State.Idle, onDismiss = { dev.latch.browser.browser.BrowseForMe.close() }) {
            BrowseContent()
        }

        // ---- Long-press context menu
        val ctxReq = Browser.prompts.firstOrNull() as? Req.Context
        var lastCtx by remember { mutableStateOf<Req.Context?>(null) }
        if (ctxReq != null) lastCtx = ctxReq
        ArcSheet(ctxReq != null, onDismiss = { ctxReq?.let { Browser.pop(it) } }) {
            lastCtx?.let { r -> ContextMenuContent(r.tab, r.el, onDone = { Browser.pop(r) }) }
        }

        // ---- Full-screen pages
        val motion = MaterialTheme.motionScheme
        AnimatedContent(
            screen,
            transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
            label = "screen",
        ) { sc ->
            when (sc) {
                Screen.None -> Box(Modifier)
                Screen.Settings -> SettingsScreen(
                    activity, state = settingsScroll,
                    category = settingsCategory,
                    onCategory = { settingsCategory = it },
                    onBack = { settingsChild = false; settingsCategory = null; screen = Screen.None },
                    onOpen = { settingsChild = true; screen = it },
                )
                Screen.Profiles -> ProfilesScreen(activity, onBack = { screen = Screen.Settings })
                Screen.History -> HistoryScreen(onBack = { screen = if (settingsChild) Screen.Settings else Screen.None })
                Screen.Downloads -> DownloadsScreen(activity, onBack = { screen = if (settingsChild) Screen.Settings else Screen.None })
                Screen.Extensions -> ExtensionsScreen(
                    onBack = { screen = if (settingsChild) Screen.Settings else Screen.None },
                    onOpenBrowser = { screen = Screen.None; settingsChild = false; settingsCategory = null; sheet = null; finding = false },
                )
                Screen.Passwords -> PasswordsScreen(activity, onBack = { screen = Screen.Settings })
                Screen.Sync -> SyncScreen(activity, onBack = { screen = Screen.Settings }, onClose = { screen = Screen.None }, onOpenTabs = { screen = Screen.SyncedTabs })
                Screen.AiProviders -> AiProvidersScreen(onBack = { screen = Screen.Settings })
                Screen.SyncedTabs -> SyncedTabsScreen(onBack = { screen = Screen.Sync }, onOpen = { url ->
                    screen = Screen.None
                    Browser.open(url, inNewTab = false)
                })
            }
        }

        // ---- An add-on's panel (uBlock Origin's, for one). It has the screen to itself, as in Firefox for Android.
        dev.latch.browser.browser.AddonActions.panel?.let { p -> androidx.compose.runtime.key(p) { AddonPanelScreen(p) } }

        // A card growing into the full page after it was tapped or pulled down in the tab overview.
        closeHero?.let { hero ->
            val p = closeHeroProgress.floatValue
            HeroOverlay(
                bitmap = hero.bitmap,
                rect = lerpRect(hero.from, hero.to, p),
                corner = if (hero.allowRounded) latchCorner(28.dp) * (1f - p) else 0.dp,
                elevation = if (hero.allowRounded) 12.dp * (1f - p) else 0.dp,
            )
        }

        PromptHost()

        // Swipe a snackbar sideways (or tap its text) to get rid of it straight away.
        SnackbarHost(snackHost, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = LatchBarHeight + 8.dp)) { data ->
            val swipe = androidx.compose.material3.rememberSwipeToDismissBoxState()
            androidx.compose.material3.SwipeToDismissBox(
                swipe, backgroundContent = {},
                onDismiss = { data.dismiss() },
            ) {
                androidx.compose.material3.Snackbar(data, Modifier.pointerInputTap { data.dismiss() })
            }
        }
    }
}
}
