package dev.latch.browser

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import dev.latch.browser.browser.Downloads
import dev.latch.browser.browser.Engine
import dev.latch.browser.browser.Notifier
import dev.latch.browser.browser.Pwa
import dev.latch.browser.browser.Pwas
import dev.latch.browser.browser.SiteIcons
import dev.latch.browser.data.Prefs
import dev.latch.browser.ui.LatchTheme
import dev.latch.browser.ui.MIcon
import dev.latch.browser.ui.PullGeckoView
import dev.latch.browser.ui.Sym
import dev.latch.browser.ui.installHalvedSettledKeyboardHeight
import dev.latch.browser.ui.settledImePadding
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

/**
 * One installed web app, in its own window: the site's manifest start URL, no browser chrome,
 * its own back/forward history, the manifest's colours and icon for the splash, and the normal
 * download/notification paths. Closing this activity leaves the browser's tabs untouched.
 */
class PwaActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ID = "pwa_id"
        const val EXTRA_URL = "pwa_url"
        const val EXTRA_FORM_HTML = "pwa_form_html"
        private const val REQ_GEO = 401
    }

    private var currentPwa by mutableStateOf<Pwa?>(null)
    private var session by mutableStateOf<GeckoSession?>(null)
    private var geoResult: GeckoResult<Int>? = null
    private var pageTitle by mutableStateOf("")
    private var pageUrl by mutableStateOf("")
    private var loading by mutableStateOf(true)
    private var canGoBack by mutableStateOf(false)
    private var ready by mutableStateOf(false)
    private var helperPort: WebExtension.Port? = null
    private var nextIconRequest = 0
    private var pendingIconRequest: Pair<Int, (String?) -> Unit>? = null
    private var geckoView: PullGeckoView? = null
    private var resumed = false
    private var needReload = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Prefs.init(this)
        Engine.init(this)
        Downloads.init(this)
        Pwas.init(this)
        Notifier.ensureChannels(this)
        Engine.runtime.webNotificationDelegate = Notifier

        val pwa = loadPwa(intent)
        if (pwa == null) { finish(); return }

        setContent {
            LatchTheme {
                val p = currentPwa
                val s = session
                if (p != null && s != null) PwaScreen(this, p, s)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val pwa = loadPwa(intent) ?: return finishAndRemoveTask()
        applyTaskDescription(pwa)
    }

    /** Opens the web app named by [i], replacing any previous app in this window. */
    private fun loadPwa(i: Intent?): Pwa? {
        val pwa = Pwas.byId(i?.getStringExtra(EXTRA_ID)) ?: return null
        if (currentPwa?.id == pwa.id && session != null && i?.getStringExtra(EXTRA_URL) == null && i?.getStringExtra(EXTRA_FORM_HTML) == null) {
            // Same app brought forward again: keep its page and history as they are.
            applyTaskDescription(pwa)
            return pwa
        }
        runCatching { session?.close() }
        geoResult = null
        helperPort = null
        pendingIconRequest = null
        loading = true
        canGoBack = false
        ready = false
        pageTitle = pwa.name
        pageUrl = pwa.startUrl

        val settings = GeckoSessionSettings.Builder()
            .usePrivateMode(false)
            .useTrackingProtection(Prefs.etp != 0)
            .suspendMediaWhenInactive(false)
            .userAgentOverride(Engine.userAgent(false, pwa.startUrl))
            .build()
        val s = GeckoSession(settings)
        session = s
        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(session: GeckoSession, url: String?, perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
                if (url != null) pageUrl = url
            }

            override fun onCanGoBack(session: GeckoSession, value: Boolean) { canGoBack = value }

            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
                val scheme = request.uri.substringBefore(':').lowercase()
                if (scheme in setOf("http", "https", "about", "data", "blob", "javascript")) return GeckoResult.allow()
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(request.uri))) }
                return GeckoResult.deny()
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                // A pop-up belongs in the real browser: this window has no tab strip, and a new hidden
                // Gecko session would never be shown.
                runCatching {
                    startActivity(
                        Intent(this@PwaActivity, MainActivity::class.java)
                            .setAction(Intent.ACTION_VIEW).setData(Uri.parse(uri))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                return null
            }

            override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
                return null
            }
        }
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) { loading = true }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                loading = false
                ready = true
                if (success) requestPageIconIfNeeded(pwa)
            }
            override fun onProgressChange(session: GeckoSession, progress: Int) { loading = progress < 100 }
            override fun onSecurityChange(session: GeckoSession, securityInfo: GeckoSession.ProgressDelegate.SecurityInformation) {}
        }
        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (!title.isNullOrBlank()) pageTitle = title
            }

            override fun onFirstContentfulPaint(session: GeckoSession) { ready = true }

            override fun onCloseRequest(session: GeckoSession) { finishAndRemoveTask() }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                Downloads.save(applicationContext, response, false)
            }

            override fun onCrash(session: GeckoSession) {
                recoverFromLostPage(session)
            }

            override fun onKill(session: GeckoSession) {
                // The content process was reclaimed while the app was in the background. Reload it when
                // the PWA comes back instead of leaving a frozen black GeckoView.
                recoverFromLostPage(session)
            }
        }
        s.promptDelegate = object : GeckoSession.PromptDelegate {
            override fun onRequestCertificate(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.CertificateRequest,
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> = GeckoResult.fromValue(prompt.confirm(""))
        }
        s.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission,
            ): GeckoResult<Int> = when (perm.permission) {
                GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION,
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                -> GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW)

                GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION -> {
                    if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                        GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW)
                    } else {
                        val r = GeckoResult<Int>()
                        geoResult = r
                        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), REQ_GEO)
                        r
                    }
                }
                else -> GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
            }

            override fun onMediaPermissionRequest(
                session: GeckoSession,
                uri: String,
                video: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
                audio: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
                callback: GeckoSession.PermissionDelegate.MediaCallback,
            ) {
                callback.reject()
            }
        }
        Engine.withHelper { ext -> attachPwaHelper(pwa, s, ext) }
        s.open(Engine.runtime)

        val form = i?.getStringExtra(EXTRA_FORM_HTML)
        val url = i?.getStringExtra(EXTRA_URL)
        when {
            form != null -> s.loadUri("data:text/html;charset=utf-8," + Uri.encode(form))
            url != null -> s.loadUri(url)
            else -> s.loadUri(pwa.startUrl)
        }
        currentPwa = pwa
        applyTaskDescription(pwa)
        return pwa
    }

    /** Listens to the page helper so an app icon behind a login can be fetched with the page's own cookies. */
    private fun attachPwaHelper(pwa: Pwa, s: GeckoSession, ext: WebExtension) {
        s.webExtensionController.setMessageDelegate(ext, object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                helperPort = port
                port.setDelegate(object : WebExtension.PortDelegate {
                    override fun onPortMessage(message: Any, port: WebExtension.Port) {
                        val o = message as? JSONObject ?: return
                        if (o.optString("type") != "appIcon") return
                        val id = o.optInt("id", -1)
                        val pending = pendingIconRequest
                        if (pending == null || pending.first != id) return
                        pendingIconRequest = null
                        val data = o.optString("data").takeIf { it.startsWith("data:image/") }
                        pending.second(data)
                    }

                    override fun onDisconnect(port: WebExtension.Port) {
                        if (helperPort === port) helperPort = null
                    }
                })
                requestPageIconIfNeeded(pwa)
            }
        }, "latch")
    }

    private fun requestPageIconIfNeeded(pwa: Pwa) {
        if (Pwas.byId(pwa.id)?.iconFile != null) return
        if (pendingIconRequest != null) return
        val port = helperPort ?: return
        val id = ++nextIconRequest
        pendingIconRequest = id to { data ->
            if (data != null) Pwas.applyIconData(applicationContext, pwa.startUrl, data)
        }
        val sent = runCatching { port.postMessage(JSONObject().put("type", "fetchAppIcon").put("id", id)) }.isSuccess
        if (!sent) { pendingIconRequest = null; return }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            val pending = pendingIconRequest
            if (pending != null && pending.first == id) pendingIconRequest = null
        }, 12000)
    }

    /** Recents and the app-switcher card show this web app's own name, icon and colour, not Latch's. */
    @Suppress("DEPRECATION")
    private fun applyTaskDescription(pwa: Pwa) {
        val icon = pwa.iconFile?.let { runCatching { BitmapFactory.decodeFile(it) }.getOrNull() }
            ?: SiteIcons.monogram(pwa.shortName.ifBlank { pwa.name }, SiteIcons.colorFor(pwa.name))
        val color = runCatching { AndroidColor.parseColor(pwa.themeColor ?: pwa.backgroundColor ?: "#101014") }
            .getOrDefault(AndroidColor.BLACK)
        runCatching {
            setTaskDescription(android.app.ActivityManager.TaskDescription(pwa.name, icon, color))
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_GEO) {
            val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            geoResult?.complete(if (ok) GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW else GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
            geoResult = null
        }
    }

    private fun recoverFromLostPage(dead: GeckoSession? = null) {
        if (dead != null && session !== dead) return
        if (!resumed) {
            needReload = true
            return
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (dead != null && session !== dead) return@post
            if (!resumed) {
                needReload = true
                return@post
            }
            val pwa = currentPwa ?: return@post
            runCatching { session?.close() }
            session = null
            val next = Intent(this, PwaActivity::class.java).putExtra(EXTRA_ID, pwa.id)
            if (pageUrl.startsWith("http")) next.putExtra(EXTRA_URL, pageUrl)
            loadPwa(next)
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (needReload) {
            needReload = false
            recoverFromLostPage()
            return
        }
        val s = session
        if (s != null) {
            s.setActive(true)
            s.setFocused(true)
            // A PWA task can come back with its old surface lost. Recreate GeckoView's surface once the
            // window is visible again, otherwise the page stays black even though the session is active.
            geckoView?.post {
                if (session === s) {
                    s.setActive(true)
                    s.setFocused(true)
                    geckoView?.requestApplyInsets()
                    geckoView?.requestNewSurface()
                }
            }
        }
    }

    override fun onPause() {
        resumed = false
        session?.setActive(false)
        session?.setFocused(false)
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { session?.close() }
        session = null
        geckoView = null
        super.onDestroy()
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun PwaScreen(activity: PwaActivity, pwa: Pwa, session: GeckoSession) {
        // This window has no Compose text fields, so the keyboard always belongs to the webpage:
        // end GeckoView at its settled height (one resize per show/hide, none per frame) so a field
        // scrolled under the keyboard comes back into view when typing resumes.
        val live = Pwas.installed.firstOrNull { it.id == pwa.id } ?: pwa
        val density = LocalDensity.current
        // Read the real IME inset, not the animation/visibility flag: switching to the PWA from an app
        // that had the keyboard open can leave that flag stale and reserve a black strip at the bottom.
        val ime = WindowInsets.ime.getBottom(density) > 0
        val imeSource = WindowInsets.imeAnimationSource
        val imeTarget = WindowInsets.imeAnimationTarget
        val bg = remember(live.backgroundColor, live.themeColor) {
            runCatching { AndroidColor.parseColor(live.backgroundColor ?: live.themeColor ?: "#101014") }
                .getOrDefault(AndroidColor.parseColor("#101014"))
        }
        val statusBarColor = remember(live.themeColor, live.backgroundColor) {
            runCatching { AndroidColor.parseColor(live.themeColor ?: live.backgroundColor ?: "#101014") }
                .getOrDefault(AndroidColor.parseColor("#101014"))
        }
        val bgColor = androidx.compose.ui.graphics.Color(bg)
        val cs = MaterialTheme.colorScheme
        val showTopBar = Prefs.pwaTopBar
        val lightStatusBar = if (!ready) androidx.core.graphics.ColorUtils.calculateLuminance(bg) > 0.5
            else if (showTopBar) cs.surface.luminance() > 0.5f
            else androidx.core.graphics.ColorUtils.calculateLuminance(statusBarColor) > 0.5
        SideEffect {
            WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = lightStatusBar
        }
        LaunchedEffect(live.iconFile) { applyTaskDescription(live) }
        BackHandler {
            if (canGoBack) session.goBack() else finishAndRemoveTask()
        }
        val pullTrigger = with(density) { 72.dp.toPx() }
        var pull by remember { mutableFloatStateOf(0f) }
        var refreshing by remember { mutableStateOf(false) }
        LaunchedEffect(refreshing, loading) {
            if (refreshing) { kotlinx.coroutines.delay(450); if (!loading) refreshing = false }
        }
        LaunchedEffect(loading) { if (!loading) { kotlinx.coroutines.delay(250); refreshing = false } }
        Box(Modifier.fillMaxSize().background(bgColor)) {
            Column(Modifier.fillMaxSize()) {
                if (showTopBar) {
                    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().height(52.dp).padding(start = 4.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { if (canGoBack) session.goBack() else finishAndRemoveTask() }) {
                                MIcon(Sym.ArrowBack, "Back")
                            }
                            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                                Text(pageTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    runCatching { Uri.parse(pageUrl).host }.getOrNull() ?: pageUrl,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { if (loading) session.stop() else session.reload() }) {
                                MIcon(if (loading) Sym.Close else Sym.Refresh, if (loading) "Stop" else "Reload")
                            }
                            IconButton(onClick = {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, pageUrl)
                                runCatching { startActivity(Intent.createChooser(send, "Share link")) }
                            }) { MIcon(Sym.Share, "Share") }
                            IconButton(onClick = {
                                startActivity(
                                    Intent(this@PwaActivity, MainActivity::class.java)
                                        .setAction(Intent.ACTION_VIEW).setData(Uri.parse(pageUrl))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                                finish()
                            }) { MIcon(Sym.OpenInBrowser, "Open in Latch") }
                        }
                    }
                } else {
                    Box(
                        Modifier.fillMaxWidth()
                            .background(androidx.compose.ui.graphics.Color(statusBarColor))
                            .windowInsetsTopHeight(WindowInsets.statusBars),
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val shownPull = animateFloatAsState(
                        if (refreshing) pullTrigger else pull,
                        if (pull > 0f) androidx.compose.animation.core.snap() else MaterialTheme.motionScheme.fastEffectsSpec(),
                        label = "pull",
                    )
                    AndroidView(
                        factory = { ctx -> PullGeckoView(ctx).apply {
                            // Android autofill: password managers (Proton Pass, Bitwarden, 1Password…) can fill pages.
                            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
                            autofillEnabled = Prefs.systemAutofill
                            setSession(session)
                            installHalvedSettledKeyboardHeight(imeSource, imeTarget) { true }
                            onPull = { d -> pull = d }
                            onRelease = { d ->
                                pull = 0f
                                if (d >= pullTrigger) { refreshing = true; session.reload() }
                            }
                            geckoView = this
                        } },
                        update = { view ->
                            if (view.autofillEnabled != Prefs.systemAutofill) view.autofillEnabled = Prefs.systemAutofill
                            if (view.session !== session) view.setSession(session)
                        },
                        modifier = Modifier.fillMaxSize().settledImePadding(imeSource, imeTarget, ime, density),
                    )
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter).height(2.dp))
                    if (shownPull.value > 1f || refreshing) {
                        val progress = (shownPull.value / pullTrigger).coerceIn(0f, 1f)
                        Box(
                            Modifier.align(Alignment.TopCenter).graphicsLayer {
                                translationY = (kotlin.math.min(shownPull.value, pullTrigger * 1.6f) * 0.8f) - 24.dp.toPx()
                                alpha = if (refreshing) 1f else progress
                                scaleX = 0.6f + 0.4f * progress; scaleY = scaleX
                            }.size(44.dp).clip(CircleShape).background(cs.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (refreshing) CircularProgressIndicator(Modifier.size(24.dp), color = cs.onPrimaryContainer, strokeWidth = 3.dp)
                            else MIcon(Sym.Refresh, "Refresh", Modifier.graphicsLayer { rotationZ = progress * 270f }, tint = if (progress >= 1f) cs.primary else cs.onPrimaryContainer)
                        }
                    }
                }
            }
            if (!ready) {
                Box(Modifier.fillMaxSize().background(bgColor), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val bmp = remember(live.iconFile) { live.iconFile?.let { BitmapFactory.decodeFile(it) } }
                        val icon = remember(bmp, live.name) {
                            bmp?.asImageBitmap() ?: SiteIcons.monogram(live.shortName.ifBlank { live.name }, SiteIcons.colorFor(live.name)).asImageBitmap()
                        }
                        Image(
                            icon, live.name,
                            modifier = Modifier.size(80.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(22.dp)),
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            live.name,
                            color = if (androidx.core.graphics.ColorUtils.calculateLuminance(bg) > 0.5) androidx.compose.ui.graphics.Color.Black else androidx.compose.ui.graphics.Color.White,
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                }
            }
        }
    }
}
