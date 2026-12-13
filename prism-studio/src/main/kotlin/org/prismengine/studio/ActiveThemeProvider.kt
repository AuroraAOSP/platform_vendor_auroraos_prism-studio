// SPDX-License-Identifier: Apache-2.0
package org.prismengine.studio

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import java.io.FileNotFoundException
import org.prismengine.runtime.PrismThemePublication

/** Serves a read-only descriptor to the last committed pack. */
class ActiveThemeProvider : ContentProvider() {
    private companion object {
        val SYSTEM_HOST_PACKAGES = setOf(
            "com.android.launcher3",
            "com.android.settings",
            "com.android.systemui",
            "org.aliveclean",
            "org.uwuaosp.prism",
            "org.uwuaosp.settingsext",
        )
    }

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (uri != PrismThemePublication.activeUri || mode != "r") {
            throw FileNotFoundException("Unknown or non-readable Prism resource")
        }
        val publisher = requireNotNull(context)
        val packageManager = publisher.packageManager
        val callerUid = Binder.getCallingUid()
        val platformSigned = packageManager.checkSignatures(callerUid, Process.myUid()) ==
            PackageManager.SIGNATURE_MATCH
        if (!platformSigned) {
            val caller = callingPackage
            val application = if (caller in SYSTEM_HOST_PACKAGES) {
                packageManager.getApplicationInfo(requireNotNull(caller), 0)
            } else {
                null
            }
            if (application == null || application.uid != callerUid || application.flags and ApplicationInfo.FLAG_SYSTEM == 0) {
                throw SecurityException("Caller is not an authorized Prism theme host")
            }
        }
        return ParcelFileDescriptor.open(
            PrismThemePublication.activeFile(publisher),
            ParcelFileDescriptor.MODE_READ_ONLY,
        )
    }

    override fun getType(uri: Uri): String? =
        if (uri == PrismThemePublication.activeUri) "application/zip" else null

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        if (uri != PrismThemePublication.activeUri) return null
        val publisher = context ?: return null
        val file = PrismThemePublication.activeFile(publisher)
        return MatrixCursor(arrayOf(PrismThemePublication.COLUMN_SIZE, PrismThemePublication.COLUMN_LAST_MODIFIED), 1).apply {
            if (file.isFile) {
                addRow(arrayOf(file.length(), file.lastModified()))
            } else {
                addRow(arrayOf(0L, 0L))
            }
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("Prism publication is read-only")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("Prism publication is read-only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Prism publication is read-only")
}
