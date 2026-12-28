package dev.latch.browser.browser

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import dev.latch.browser.net.Net
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Website and web-app icons for home-screen shortcuts and installed PWAs. Shortcuts use the site's own
 * favicon or touch icon when one can be fetched, and fall back to a coloured monogram with the site's
 * initial, never Latch's own launcher icon.
 */
object SiteIcons {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private val palette = intArrayOf(
        0xFF8E3F63.toInt(), 0xFF2F6B5F.toInt(), 0xFF3D5A96.toInt(), 0xFF8A5A2B.toInt(),
        0xFF6B4E8E.toInt(), 0xFF2F7D6E.toInt(), 0xFF9A4A3C.toInt(), 0xFF4D6B2F.toInt(),
    )

    fun colorFor(label: String): Int = palette[(label.hashCode() and 0x7fffffff) % palette.size]

    /** Loads the best available icon for a site off the main thread, then calls [onDone] on it. */
    fun iconAsync(iconUrl: String?, host: String, sizePx: Int = 192, onDone: (Bitmap?) -> Unit) {
        scope.launch {
            val bmp = runCatching { load(listOfNotNull(iconUrl), host, null, sizePx, fresh = true) }.getOrNull()
            main.post { onDone(bmp) }
        }
    }

    suspend fun load(iconUrl: String?, host: String, fallbackIconUrl: String? = null, sizePx: Int = 192): Bitmap? =
        load(listOfNotNull(iconUrl), host, fallbackIconUrl, sizePx, fresh = true)

    /**
     * Tries every icon candidate from the manifest, then [fallbackIconUrl], then the site's touch icon or
     * favicon, decoding the first one that works into a square [sizePx] bitmap.
     */
    suspend fun load(
        iconUrls: List<String>,
        host: String,
        fallbackIconUrl: String? = null,
        sizePx: Int = 192,
        fresh: Boolean = true,
        referer: String? = null,
    ): Bitmap? {
        val candidates = buildList {
            addAll(iconUrls)
            if (!fallbackIconUrl.isNullOrBlank()) add(fallbackIconUrl)
            if (host.isNotBlank()) add(Net.faviconFor(host))
        }.distinct()
        for (url in candidates) {
            if (!url.startsWith("http") && !url.startsWith("fav:") && !url.startsWith("data:image/")) continue
            if (url.startsWith("data:image/svg", true)) continue
            if (!url.startsWith("data:") && url.substringBefore('?').endsWith(".svg", true)) continue
            if (url.startsWith("data:image/")) {
                val bmp = decodeDataUrl(url) ?: continue
                if (bmp.width > 1 && bmp.height > 1) return square(bmp, sizePx)
                continue
            }
            val img = runCatching { Net.image(url, fresh = fresh, referer = referer) }.getOrNull() ?: continue
            val bmp = runCatching { img.asAndroidBitmap() }.getOrNull() ?: continue
            if (bmp.width > 1 && bmp.height > 1) return square(bmp, sizePx)
        }
        return null
    }

    private fun decodeDataUrl(url: String): Bitmap? {
        val meta = url.substringAfter("data:", "").substringBefore(',')
        if (!meta.contains("base64", true)) return null
        val payload = url.substringAfter(',', "")
        if (payload.isEmpty()) return null
        return runCatching {
            val bytes = android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    /** Centre-crops [src] to a square and scales it to [size] px. */
    fun square(src: Bitmap, size: Int): Bitmap {
        val side = minOf(src.width, src.height).coerceAtLeast(1)
        val cropped = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        if (side == size) return cropped
        return Bitmap.createScaledBitmap(cropped, size, size, true)
    }

    /** A solid-colour square with the site's first letter, for when no icon can be fetched. */
    fun monogram(label: String, color: Int = colorFor(label), size: Int = 192): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(color)
        val ch = label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "•"
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = android.graphics.Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = size * 0.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val baseline = size / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(ch, size / 2f, baseline, paint)
        return bmp
    }

    /**
     * Pins [shortcut] on the launcher. Modern launchers go through Android's pinned-shortcut API; older
     * ones get the legacy INSTALL_SHORTCUT broadcast instead of silently doing nothing.
     */
    fun pinShortcut(
        ctx: Context,
        shortcut: ShortcutInfoCompat,
        legacyIntent: Intent,
        iconBitmap: Bitmap?,
    ): Boolean {
        val modern = runCatching {
            ShortcutManagerCompat.isRequestPinShortcutSupported(ctx) &&
                ShortcutManagerCompat.requestPinShortcut(ctx, shortcut, null)
        }.getOrDefault(false)
        if (modern) return true
        val legacy = Intent("com.android.launcher.action.INSTALL_SHORTCUT")
            .putExtra(Intent.EXTRA_SHORTCUT_INTENT, legacyIntent)
            .putExtra(Intent.EXTRA_SHORTCUT_NAME, shortcut.shortLabel?.toString() ?: "")
            .putExtra("duplicate", false)
        iconBitmap?.let { legacy.putExtra(Intent.EXTRA_SHORTCUT_ICON, it) }
        return runCatching { ctx.sendBroadcast(legacy) }.isSuccess
    }

    /** Stable shortcut id for a website's home-screen shortcut. */
    fun siteShortcutId(url: String): String = "site-" + url.hashCode()

    /** Intent a pinned site shortcut opens: the URL in Latch's main browser window. */
    fun siteShortcutIntent(ctx: Context, url: String): Intent =
        Intent(ctx, dev.latch.browser.MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
}
