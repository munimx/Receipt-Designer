package com.receiptdesigner.storage

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.receiptdesigner.model.Cell
import com.receiptdesigner.model.Content
import com.receiptdesigner.model.InvalidTemplateException
import com.receiptdesigner.model.Row
import com.receiptdesigner.model.Template
import com.receiptdesigner.model.toJson
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TemplateFileTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val files = TestFiles.install()

    private fun encoded(format: Bitmap.CompressFormat) = ByteArrayOutputStream().also {
        Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888).compress(format, 100, it)
    }.toByteArray()

    private val png = encoded(Bitmap.CompressFormat.PNG)

    private fun withImage(bytes: ByteArray) = withImage(Base64.getEncoder().encodeToString(bytes))

    private fun withImage(base64: String) = Template(
        name = "رسید", paperWidth = 384, columns = listOf(384),
        rows = listOf(Row(cells = listOf(Cell(0, content = Content.Image(base64))))),
    )

    private fun import(name: String) = runBlocking { importTemplate(context, files.uri(name)) }

    private fun assertRejected(what: String, name: String = "bad"): String {
        val e = assertThrows(what, InvalidTemplateException::class.java) { import(name) }
        assertTrue(what, e.message!!.isNotBlank())
        return e.message!!
    }

    @Test fun `export then import gives the same template under a new id`() = runBlocking {
        for (t in starterTemplates() + withImage(png)) {
            exportTemplate(context, files.uri("t"), t)
            val back = import("t")
            assertNotEquals(t.id, back.id)
            assertEquals(t, back.copy(id = t.id))
        }
    }

    @Test fun `export replaces a longer file`() = runBlocking {
        files.put("t", ByteArray(100_000) { 'x'.code.toByte() })
        val t = withImage(png)
        exportTemplate(context, files.uri("t"), t)
        assertEquals(t.toJson(), files.file("t").readText())
    }

    @Test fun `export reports failure`() {
        for (name in listOf("denied", "broken", "missing", "null", "unwritable")) {
            assertThrows(name, IOException::class.java) { runBlocking { exportTemplate(context, files.uri(name), withImage(png)) } }
        }
        val image = Cell(0, content = Content.Image("A".repeat(1_900_000)))
        val huge = withImage(png).copy(rows = List(5) { Row(cells = listOf(image)) })
        assertThrows(IOException::class.java) { runBlocking { exportTemplate(context, files.uri("t"), huge) } }
    }

    @Test fun `spaces around a name are dropped, so that it is recognised as taken`() {
        files.put("t", withImage(png).copy(name = " Invoice ").toJson().toByteArray())
        assertEquals("Invoice", import("t").name)
    }

    @Test fun `a blank name is replaced`() {
        files.put("t", withImage(png).copy(name = " ").toJson().toByteArray())
        assertEquals("Imported template", import("t").name)
    }

    @Test fun `hostile files are rejected`() {
        val good = withImage(png).toJson()
        val bad = mapOf(
            "empty" to ByteArray(0),
            "truncated" to good.take(good.length / 2).toByteArray(),
            "binary" to ByteArray(5_000) { (it * 31).toByte() },
            "UTF-16" to good.toByteArray(Charsets.UTF_16LE),
            "newer version" to good.replace("\"schemaVersion\":3", "\"schemaVersion\":4").toByteArray(),
            "deep nesting" to "[".repeat(1_000_000).toByteArray(),
            "deep nesting inside a template" to
                good.replace("\"rows\":[", "\"rows\":[" + "{\"cells\":[".repeat(200_000)).toByteArray(),
            "huge name" to withImage(png).copy(name = "x".repeat(3_000_000)).toJson().toByteArray(),
            "image is not base64" to withImage("%%%").toJson().toByteArray(),
            "image is not an image" to withImage(ByteArray(100)).toJson().toByteArray(),
            "image is a JPEG" to withImage(encoded(Bitmap.CompressFormat.JPEG)).toJson().toByteArray(),
            "image header cut" to withImage(png.copyOf(20)).toJson().toByteArray(),
            "image bomb" to withImage(png.withPngSize(100_000, 100_000)).toJson().toByteArray(),
            "image just too wide" to withImage(png.withPngSize(1201, 1)).toJson().toByteArray(),
        )
        for ((what, bytes) in bad) {
            files.put("bad", bytes)
            val message = assertRejected(what)
            if (what.startsWith("image")) assertTrue("$what: $message", message.startsWith("An image in this template"))
        }
    }

    @Test fun `invalid UTF-8 is not replaced silently`() {
        val bytes = withImage(png).copy(name = "caf#").toJson().toByteArray()
        bytes[bytes.indexOf('#'.code.toByte())] = 0xE9.toByte()
        files.put("bad", bytes)
        assertRejected("latin-1 file")
    }

    @Test fun `a 9 MB file is rejected although its template is valid`() {
        files.put("bad", (withImage(png).toJson() + " ".repeat(9 * 1024 * 1024)).toByteArray())
        assertEquals("This file is too large to be a receipt template.", assertRejected("9 MB"))
    }

    @Test fun `unreadable files are rejected`() {
        for (name in listOf("denied", "broken", "missing", "null")) assertRejected(name, name)
    }
}
