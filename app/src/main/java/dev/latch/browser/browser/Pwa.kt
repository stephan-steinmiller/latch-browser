package dev.latch.browser.browser

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import androidx.core.content.edit
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import dev.latch.browser.PwaActivity
import dev.latch.browser.net.Net
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.UUID

/** A web app manifest that can be installed as a standalone Latch app. */
data class PwaShareTarget(
    val action: String,
    val method: String,
    val enctype: String,
    val params: Map<String, String>,
)

data class Pwa(
    val id: String,
    val name: String,
    val shortName: String,
    val startUrl: String,
    val scope: String,
    val themeColor: String?,
    val backgroundColor: String?,
    val iconFile: String?,
    val display: String,
    val shareTarget: PwaShareTarget?,
    /** The manifest's best icon URL; kept for older code and as the first entry of [iconUrls]. */
    val iconUrl: String? = null,
    /** Every usable icon URL from the manifest, best first, for retrying downloads. */
    val iconUrls: List<String> = emptyList(),
)

/** The fields Latch needs from a page's web app manifest, with every URL already resolved. */
object PwaManifest {
    fun parse(baseUrl: String, manifest: JSONObject): Pwa? {
        val name = str(manifest, "name").ifBlank { str(manifest, "short_name") }.trim()
        if (name.isBlank()) return null
        val start = resolve(baseUrl, str(manifest, "start_url").ifBlank { baseUrl }) ?: return null
        if (!start.startsWith("http://") && !start.startsWith("https://")) return null
        val scope = resolve(baseUrl, str(manifest, "scope"))
            ?: runCatching { URI(start).resolve(".").toString() }.getOrNull()
            ?: start
        val theme = str(manifest, "theme_color").takeIf(::isColor)
        val bg = str(manifest, "background_color").takeIf(::isColor)
        val icons = iconCandidates(baseUrl, manifest.optJSONArray("icons"))
        val share = parseShare(baseUrl, manifest.optJSONObject("share_target"))
        return Pwa(
            id = "pwa-" + UUID.randomUUID().toString().take(8),
            name = name,
            shortName = str(manifest, "short_name").ifBlank { name }.trim().take(32),
            startUrl = start,
            scope = scope,
            themeColor = theme,
            backgroundColor = bg,
            iconFile = null,
            display = str(manifest, "display").ifBlank { "standalone" },
            shareTarget = share,
            iconUrl = icons.firstOrNull(),
            iconUrls = icons,
        )
    }

    /** JSON null must never become the string "null" in a shortcut or an install dialog. */
    private fun str(o: JSONObject, key: String): String {
        val v = o.opt(key) ?: return ""
        return if (v == JSONObject.NULL) "" else v.toString()
    }

    private fun isColor(s: String): Boolean = runCatching { android.graphics.Color.parseColor(s) }.isSuccess

    private fun resolve(base: String, value: String?): String? {
        if (value.isNullOrBlank()) return null
        return runCatching { URI(base).resolve(value).toString() }.getOrNull()
    }

    /** Manifest icon URLs resolved against the manifest's own address, best first. */
    fun iconUrls(baseUrl: String, manifest: JSONObject): List<String> =
        iconCandidates(baseUrl, manifest.optJSONArray("icons"))

    private fun isSvg(type: String, src: String): Boolean =
        type.contains("svg", true) || src.startsWith("data:image/svg", true) ||
            (!src.startsWith("data:", true) && src.substringBefore('?').endsWith(".svg", true))

    /** All usable bitmap icons from the manifest, biggest PNG first (SVG cannot be decoded by BitmapFactory). */
    private fun iconCandidates(base: String, icons: JSONArray?): List<String> {
        if (icons == null) return emptyList()
        val scored = mutableListOf<Pair<String, Int>>()
        for (i in 0 until icons.length()) {
            val o = icons.optJSONObject(i) ?: continue
            val raw = str(o, "src")
            val src = if (raw.startsWith("data:", true)) raw else resolve(base, raw) ?: continue
            if (!src.startsWith("http") && !src.startsWith("data:image/")) continue
            val type = str(o, "type")
            if (isSvg(type, src)) continue
            val sizes = str(o, "sizes").split(' ').mapNotNull {
                val p = it.lowercase().split('x')
                if (p.size == 2) p[0].toIntOrNull() else if (it.endsWith("any")) 512 else null
            }.maxOrNull() ?: 0
            var score = sizes + if (type.contains("png", true) || src.contains(".png", true)) 32 else 0
            val purpose = str(o, "purpose").lowercase()
            if (purpose.isNotBlank() && purpose.split(' ').none { it == "any" }) score -= 4
            scored += src to score
        }
        return scored.sortedByDescending { it.second }.map { it.first }.distinct()
    }

    private fun parseShare(base: String, o: JSONObject?): PwaShareTarget? {
        if (o == null) return null
        val action = resolve(base, str(o, "action")) ?: return null
        val params = LinkedHashMap<String, String>()
        o.optJSONObject("params")?.let { p ->
            for (key in listOf("title", "text", "url")) {
                val v = str(p, key)
                if (v.isNotBlank()) params[key] = v
            }
        }
        return PwaShareTarget(
            action = action,
            method = str(o, "method").ifBlank { "GET" }.uppercase(),
            enctype = str(o, "enctype").ifBlank { "application/x-www-form-urlencoded" },
            params = params,
        )
    }
}

/** Installed web apps. Device-local, like Spaces: never synced and never part of the browser's tabs. */
object Pwas {
    private const val FILE = "latch_pwas"
    private const val KEY = "installed"
    private lateinit var sp: android.content.SharedPreferences
    private lateinit var app: Context
    private var iconRepairStarted = false

    val installed = mutableStateListOf<Pwa>()

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        app = ctx.applicationContext
        sp = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        installed.clear()
        val raw = sp.getString(KEY, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val iconFile = o.optString("iconFile").takeIf(String::isNotBlank)?.takeIf { File(it).exists() }
                val iconUrls = readIconUrls(o)
                installed += Pwa(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    shortName = o.optString("shortName", o.getString("name")),
                    startUrl = o.getString("startUrl"),
                    scope = o.optString("scope", o.getString("startUrl")),
                    themeColor = o.optString("themeColor").takeIf(String::isNotBlank),
                    backgroundColor = o.optString("backgroundColor").takeIf(String::isNotBlank),
                    iconFile = iconFile,
                    display = o.optString("display", "standalone"),
                    shareTarget = o.optJSONObject("shareTarget")?.let { s ->
                        val params = LinkedHashMap<String, String>()
                        s.optJSONObject("params")?.let { p ->
                            p.keys().forEach { k -> params[k] = p.optString(k) }
                        }
                        PwaShareTarget(
                            action = s.optString("action"),
                            method = s.optString("method", "GET"),
                            enctype = s.optString("enctype", "application/x-www-form-urlencoded"),
                            params = params,
                        )
                    },
                    iconUrl = iconUrls.firstOrNull(),
                    iconUrls = iconUrls,
                )
            }
        }
        Handler(Looper.getMainLooper()).postDelayed({ scheduleIconRepair() }, 1200)
    }

    private fun readIconUrls(o: JSONObject): List<String> {
        val arr = o.optJSONArray("iconUrls")
        if (arr != null) {
            val list = (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf(String::isNotBlank) }
            if (list.isNotEmpty()) return list
        }
        return o.optString("iconUrl").takeIf { it.startsWith("http") }?.let(::listOf) ?: emptyList()
    }

    fun save() {
        val arr = JSONArray()
        installed.forEach { p ->
            val o = JSONObject()
                .put("id", p.id).put("name", p.name).put("shortName", p.shortName)
                .put("startUrl", p.startUrl).put("scope", p.scope)
                .put("themeColor", p.themeColor ?: "").put("backgroundColor", p.backgroundColor ?: "")
                .put("iconFile", p.iconFile ?: "").put("display", p.display)
            val icons = JSONArray()
            p.iconUrls.filter { it.startsWith("http") }.forEach { icons.put(it) }
            o.put("iconUrls", icons)
            p.shareTarget?.let { s ->
                val params = JSONObject()
                s.params.forEach { (k, v) -> params.put(k, v) }
                o.put("shareTarget", JSONObject()
                    .put("action", s.action).put("method", s.method).put("enctype", s.enctype)
                    .put("params", params))
            }
            arr.put(o)
        }
        sp.edit { putString(KEY, arr.toString()) }
    }

    fun byId(id: String?): Pwa? = installed.firstOrNull { it.id == id }

    fun byStartUrl(url: String): Pwa? = installed.firstOrNull { it.startUrl.trimEnd('/') == url.trimEnd('/') }

    fun findForOrigin(origin: String?): Pwa? {
        val host = runCatching { URI(origin ?: return null).host }.getOrNull() ?: return null
        return installed.firstOrNull { runCatching { URI(it.scope).host }.getOrNull() == host }
    }

    fun shareTargets(): List<Pwa> = installed.filter { it.shareTarget != null }

    /** Unique per-app document URI so each installed web app gets its own task in Recents. */
    fun documentUri(pwa: Pwa): Uri = Uri.parse("latch-pwa://${pwa.id}")

    /** Intent that opens [pwa] in a standalone task of its own, separate from the browser's tabs. */
    fun launchIntent(ctx: Context, pwa: Pwa, url: String? = null, formHtml: String? = null): Intent {
        val i = Intent(ctx, PwaActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(documentUri(pwa))
            .putExtra(PwaActivity.EXTRA_ID, pwa.id)
        url?.let { i.putExtra(PwaActivity.EXTRA_URL, it) }
        formHtml?.let { i.putExtra(PwaActivity.EXTRA_FORM_HTML, it) }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        return i
    }

    fun launch(ctx: Context, pwa: Pwa, url: String? = null, formHtml: String? = null) {
        runCatching { ctx.startActivity(launchIntent(ctx, pwa, url, formHtml)) }
    }

    /**
     * Stores the app (replacing an older copy with the same start URL), downloads its icon in the
     * background, and asks the launcher to pin a shortcut. Callback runs on the main thread.
     */
    fun install(ctx: Context, draft: Pwa, fallbackIconUrl: String? = null, onDone: (Pwa?, Throwable?) -> Unit) {
        init(ctx)
        val old = byStartUrl(draft.startUrl)
        val draftIcons = draft.iconUrls.ifEmpty { listOfNotNull(draft.iconUrl) }
        val candidates = (draftIcons + (old?.iconUrls ?: emptyList()) + listOfNotNull(fallbackIconUrl)).distinct()
        val pwa = draft.copy(id = old?.id ?: draft.id, iconFile = old?.iconFile, iconUrls = candidates)
        if (old != null) {
            val at = installed.indexOf(old)
            if (at >= 0) installed[at] = pwa else installed.add(pwa)
        } else installed.add(pwa)
        save()
        val host = runCatching { URI(pwa.startUrl).host }.getOrNull().orEmpty()
        kotlin.concurrent.thread(name = "latch-pwa-icon") {
            val file = runCatching { downloadIcon(ctx, pwa.id, candidates, host, fallbackIconUrl, pwa.startUrl) }.getOrNull()
            Handler(Looper.getMainLooper()).post {
                val latest = byId(pwa.id) ?: pwa
                val updated = if (file != null) latest.copy(iconFile = file.absolutePath) else latest
                if (updated !== latest) {
                    val i = installed.indexOf(latest)
                    if (i >= 0) installed[i] = updated
                    save()
                }
                val pinned = addShortcut(ctx, updated)
                if (pinned) onDone(updated, null)
                else onDone(updated, IllegalStateException("Your launcher wouldn't add the shortcut"))
            }
        }
    }

    fun applyIconData(ctx: Context, startUrl: String, dataUrl: String) {
        init(ctx)
        val pwa = byStartUrl(startUrl) ?: return
        kotlin.concurrent.thread(name = "latch-pwa-page-icon") {
            val bmp = SiteIcons.decodeDataUrl(dataUrl) ?: return@thread
            val square = SiteIcons.square(bmp, 192)
            val file = writeIcon(ctx, pwa.id, square) ?: return@thread
            Handler(Looper.getMainLooper()).post {
                val latest = byId(pwa.id) ?: return@post
                val updated = latest.copy(iconFile = file.absolutePath)
                val i = installed.indexOf(latest)
                if (i >= 0) installed[i] = updated
                save()
                updateShortcut(app, updated, square)
            }
        }
    }

    private fun downloadIcon(
        ctx: Context,
        id: String,
        iconUrls: List<String>,
        host: String,
        fallbackIconUrl: String?,
        referer: String?,
    ): File? {
        val bmp = runBlocking {
            SiteIcons.load(iconUrls, host, fallbackIconUrl, 192, fresh = true, referer = referer)
        } ?: return null
        return writeIcon(ctx, id, bmp)
    }

    private fun writeIcon(ctx: Context, id: String, bmp: Bitmap): File? {
        val dir = File(ctx.filesDir, "pwa").apply { mkdirs() }
        val out = File(dir, "$id.png")
        val tmp = File(dir, "$id.png.tmp")
        out.parentFile?.mkdirs()
        val ok = runCatching { tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }; tmp.renameTo(out) }.getOrDefault(false)
        if (!ok) tmp.delete()
        return out.takeIf { ok && it.exists() }
    }

    /**
     * Older installs could have been pinned with the letter fallback when their icon download failed.
     * Retry those in the background, try the page's manifest if the icon list is missing, and update the
     * already-pinned shortcut in place so the launcher gets the real icon without reinstalling.
     */
    private fun scheduleIconRepair() {
        if (iconRepairStarted) return
        val missing = installed.filter { it.iconFile == null }
        if (missing.isEmpty()) return
        iconRepairStarted = true
        kotlin.concurrent.thread(name = "latch-pwa-icon-repair") {
            for (pwa in missing) {
                val discovered = if (pwa.iconUrls.isEmpty()) runCatching { runBlocking { discoverIcons(pwa) } }.getOrDefault(emptyList()) else emptyList()
                val icons = (pwa.iconUrls + discovered).distinct()
                val host = runCatching { URI(pwa.startUrl).host }.getOrNull().orEmpty()
                val bmp = runCatching {
                    runBlocking { SiteIcons.load(icons, host, null, 192, fresh = true, referer = pwa.startUrl) }
                }.getOrNull() ?: continue
                val file = writeIcon(app, pwa.id, bmp) ?: continue
                val persisted = icons.filter { it.startsWith("http") }
                Handler(Looper.getMainLooper()).post {
                    val latest = byId(pwa.id) ?: return@post
                    val updated = latest.copy(
                        iconFile = file.absolutePath,
                        iconUrl = latest.iconUrl ?: persisted.firstOrNull(),
                        iconUrls = if (latest.iconUrls.isEmpty()) persisted else latest.iconUrls,
                    )
                    val i = installed.indexOf(latest)
                    if (i >= 0) installed[i] = updated
                    save()
                    updateShortcut(app, updated, bmp)
                }
            }
        }
    }

    /** Reads the web app manifest of an older install to recover its real icon URLs. */
    private suspend fun discoverIcons(pwa: Pwa): List<String> {
        val html = runCatching { Net.getPageText(pwa.startUrl, pwa.startUrl) }.getOrNull() ?: return emptyList()
        val manifestIcons = mutableListOf<String>()
        val linkIcons = mutableListOf<String>()
        var manifestHref: String? = null
        for (match in LINK_TAG.findAll(html)) {
            val attrs = attributes(match.value)
            val rel = attrs["rel"]?.lowercase().orEmpty()
            val href = attrs["href"] ?: continue
            val rels = rel.split(' ').filter { it.isNotBlank() }
            if ("manifest" in rels) {
                manifestHref = resolveUrl(pwa.startUrl, href)
            } else if (rels.any { it == "icon" || it == "apple-touch-icon" || it == "apple-touch-icon-precomposed" }) {
                val absolute = resolveUrl(pwa.startUrl, href) ?: continue
                if (!absolute.substringBefore('?').endsWith(".svg", true)) linkIcons += absolute
            }
        }
        manifestHref?.let { manifestUrl ->
            val text = runCatching { Net.getPageText(manifestUrl, pwa.startUrl) }.getOrNull()
            val json = text?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (json != null) manifestIcons += PwaManifest.iconUrls(manifestUrl, json)
        }
        return (manifestIcons + linkIcons).distinct()
    }

    private val LINK_TAG = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val TAG_ATTR = Regex("([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))")

    private fun attributes(tag: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (m in TAG_ATTR.findAll(tag)) {
            val name = m.groupValues[1].lowercase()
            val value = m.groupValues[2].ifEmpty { m.groupValues[3].ifEmpty { m.groupValues[4] } }
            if (value.isNotEmpty()) out[name] = value
        }
        return out
    }

    private fun resolveUrl(base: String, value: String): String? =
        runCatching { URI(base).resolve(value).toString() }.getOrNull()?.takeIf { it.startsWith("http") }

    private fun shortcutFor(ctx: Context, pwa: Pwa, bitmap: Bitmap): ShortcutInfoCompat {
        val intent = launchIntent(ctx, pwa)
        return ShortcutInfoCompat.Builder(ctx, pwa.id)
            .setShortLabel(pwa.shortName)
            .setLongLabel(pwa.name)
            .setIcon(IconCompat.createWithBitmap(bitmap))
            .setIntent(intent)
            .setLongLived(true)
            .build()
    }

    private fun addShortcut(ctx: Context, pwa: Pwa): Boolean {
        val bitmap = pwa.iconFile?.takeIf { File(it).exists() }?.let { runCatching { BitmapFactory.decodeFile(it) }.getOrNull() }
            ?: SiteIcons.monogram(pwa.shortName.ifBlank { pwa.name }, SiteIcons.colorFor(pwa.name))
        val intent = launchIntent(ctx, pwa)
        return SiteIcons.pinShortcut(ctx, shortcutFor(ctx, pwa, bitmap), intent, bitmap)
    }

    private fun updateShortcut(ctx: Context, pwa: Pwa, bitmap: Bitmap) {
        runCatching { ShortcutManagerCompat.updateShortcuts(ctx, listOf(shortcutFor(ctx, pwa, bitmap))) }
    }

    fun uninstall(ctx: Context, pwa: Pwa) {
        installed.remove(pwa)
        save()
        pwa.iconFile?.let { runCatching { File(it).delete() } }
        runCatching { ShortcutManagerCompat.removeLongLivedShortcuts(ctx, listOf(pwa.id)) }
    }
}
