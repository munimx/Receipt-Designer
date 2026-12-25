package com.receiptdesigner.render

import android.content.res.AssetManager
import android.util.LruCache
import com.receiptdesigner.model.FontId
import java.util.BitSet

/** One bundled font. Coverage and line metrics come from the file, never from Android. */
internal class Face(assets: AssetManager, name: String, val arabic: Boolean) {
    private val file = FontFile(assets.open("fonts/$name.ttf").use { it.readBytes() })
    private val shaper = Shaper(file, arabic)
    val coverage: BitSet = file.coverage
    /** Line extent above and below the baseline, as a fraction of the text size. */
    val ascent = file.s16(file.table("hhea") + 4) / file.unitsPerEm.toFloat()
    val descent = -file.s16(file.table("hhea") + 6) / file.unitsPerEm.toFloat()

    private val dots = LruCache<Triple<Int, Int, Boolean>, Ink>(2_000)

    /** The dots of one glyph. */
    fun ink(glyph: Int, size: Int, italic: Boolean): Ink {
        val key = Triple(glyph, size, italic)
        return dots.get(key) ?: rasterize(file.outline(glyph), size.toDouble() / file.unitsPerEm, italic).also { dots.put(key, it) }
    }

    /** Shaped words and spaces of a text of one direction, from left to right. */
    fun shape(chars: CharArray, start: Int, end: Int, rtl: Boolean): List<Shaped> {
        val words = mutableListOf<Shaped>()
        var i = start
        while (i < end) {
            val from = i++
            if (!isSpace(chars[from])) while (i < end && !isSpace(chars[i])) i++
            words += shaper.shape(String(chars, from, i - from), rtl)
        }
        return if (rtl) words.asReversed() else words
    }

    /** Font units to dots. */
    fun dots(units: Int, size: Int): Int = Math.floorDiv(2L * units * size + file.unitsPerEm, 2L * file.unitsPerEm).toInt()

    private fun isSpace(c: Char) = c == ' ' || c in '\u2000'..'\u200A' || c == '\u3000'
}

internal class Fonts(assets: AssetManager) {
    private class Weight(assets: AssetManager, suffix: String) {
        val receipt by lazy { Face(assets, "Inconsolata-$suffix", arabic = false) }
        val sans by lazy { Face(assets, "NotoSans-$suffix", arabic = false) }
        val mono by lazy { Face(assets, "NotoSansMono-$suffix", arabic = false) }
        val naskh by lazy { Face(assets, "NotoNaskhArabic-$suffix", arabic = true) }
        val nastaliq by lazy { Face(assets, "NotoNastaliqUrdu-$suffix", arabic = true)
            // The font draws these five Sindhi and Punjabi letters as their dots only.
            .apply { coverage.clear(0x06B0, 0x06B5) } }
    }

    private val regular = Weight(assets, "Regular")
    private val bold = Weight(assets, "Bold")

    /** All bundled faces of a weight, in order of preference. */
    fun faces(font: FontId, isBold: Boolean): List<Face> = with(if (isBold) bold else regular) {
        when (font) {
            FontId.RECEIPT -> listOf(receipt, naskh, mono, sans, nastaliq)
            FontId.SANS -> listOf(sans, naskh, mono, nastaliq)
            FontId.MONO -> listOf(mono, naskh, sans, nastaliq)
            FontId.NASTALIQ -> listOf(sans, nastaliq, naskh, mono)
        }
    }
}
