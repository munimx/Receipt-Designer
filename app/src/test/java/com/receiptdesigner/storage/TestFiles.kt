package com.receiptdesigner.storage

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import org.robolectric.Robolectric

/** Serves files from the cache folder the way a document provider does, honouring the open mode. */
class TestFiles : ContentProvider() {
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = when (uri.lastPathSegment) {
        "denied" -> throw SecurityException("no access")
        "broken" -> throw IllegalStateException("provider bug")
        "missing" -> throw FileNotFoundException()
        "null" -> null
        // Writing to a read-only descriptor fails, like a full disk.
        "unwritable" -> ParcelFileDescriptor.open(file("unwritable").apply { createNewFile() }, ParcelFileDescriptor.MODE_READ_ONLY)
        else -> ParcelFileDescriptor.open(file(uri.lastPathSegment!!), ParcelFileDescriptor.parseMode(mode))
    }

    fun file(name: String) = File(context!!.filesDir, name)
    fun uri(name: String): Uri = Uri.parse("content://test.files/$name")
    fun put(name: String, bytes: ByteArray): Uri = uri(name).also { file(name).writeBytes(bytes) }

    override fun onCreate() = true
    override fun getType(uri: Uri): String? = null
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object {
        fun install(): TestFiles = Robolectric.setupContentProvider(TestFiles::class.java, "test.files")
    }
}

/** Replaces the size a PNG declares, keeping its checksum right. */
fun ByteArray.withPngSize(width: Int, height: Int): ByteArray = clone().also {
    val header = ByteBuffer.wrap(it)
    header.putInt(16, width).putInt(20, height)
    header.putInt(29, CRC32().apply { update(it, 12, 17) }.value.toInt())
}
