package br.com.tozetto.motoristacontaleitor

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/** Provider mínimo (sem AndroidX) para entregar o APK baixado ao instalador. */
class ApkProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val nome = uri.lastPathSegment ?: throw FileNotFoundException("sem arquivo")
        if (nome.contains("/") || nome.contains("..")) throw FileNotFoundException(nome)
        val arquivo = File(context!!.cacheDir, nome)
        if (!arquivo.exists()) throw FileNotFoundException(nome)
        return ParcelFileDescriptor.open(arquivo, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0
}
