package com.earthpanda.acgtv

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException

/** Serves prepared, bounded images only; opening a URI never starts network work. */
class HomeCoverProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/jpeg"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r" || uri.pathSegments.size != 2) throw FileNotFoundException()
        val file = HomeFeedStore.get(requireNotNull(context)).cover(uri.pathSegments[0] + ".jpg") ?: throw FileNotFoundException()
        if (uri.pathSegments[1] != "${file.lastModified()}.jpg") throw FileNotFoundException()
        if (BuildConfig.DEBUG) android.util.Log.d("ACGTVHome", "cover_open bytes=${file.length()}")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
