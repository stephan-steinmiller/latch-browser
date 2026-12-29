package dev.latch.browser.browser

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/**
 * Tells Android autofill services (Proton Pass, Bitwarden, 1Password…) that this browser forwards
 * page autofill to Android's autofill framework. GeckoView always does, so third-party mode is on.
 *
 * This is the same contract Chrome exposes at
 * `<package>.AutofillThirdPartyModeContentProvider/autofill_third_party_mode`, with the single
 * int column `autofill_third_party_state` (1 = enabled).
 */
class AutofillThirdPartyModeProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        if (uri.lastPathSegment != PATH) return null
        val columns = projection?.takeIf { it.isNotEmpty() } ?: arrayOf(COLUMN_STATE)
        return MatrixCursor(columns).apply {
            addRow(columns.map { if (it == COLUMN_STATE) 1 else null }.toTypedArray())
        }
    }

    override fun getType(uri: Uri): String? =
        if (uri.lastPathSegment == PATH) "vnd.android.cursor.item/autofill-third-party-mode" else null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val COLUMN_STATE = "autofill_third_party_state"
        const val PATH = "autofill_third_party_mode"
    }
}
