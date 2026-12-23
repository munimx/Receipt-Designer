package com.receiptdesigner.render

import android.content.res.AssetManager
import android.graphics.Typeface
import com.receiptdesigner.model.FontId
import java.nio.ByteBuffer
import java.util.BitSet

/**
 * One bundled font file. Coverage and line metrics come from the file itself: Paint.hasGlyph also
 * says yes for system fallback fonts, and Paint.FontMetrics has changed between Android versions.
 */
internal class Face(assets: AssetManager, name: String, val arabic: Boolean) {
    val typeface: Typeface = Typeface.createFromAsset(assets, "fonts/$name.ttf")
    val coverage: BitSet
    /** Line extent above and below the baseline, as a fraction of the text size. */
    val ascent: Float
    val descent: Float

    init {
        val file = ByteBuffer.wrap(assets.open("fonts/$name.ttf").use { it.readBytes() })
        fun u16(at: Int) = file.getShort(at).toInt() and 0xFFFF
        val tables = (0 until u16(4)).associate { i ->
            val at = 12 + 16 * i
            String(file.array(), at, 4, Charsets.US_ASCII) to file.getInt(at + 8)
        }
        val unitsPerEm = u16(tables.getValue("head") + 18).toFloat()
        ascent = file.getShort(tables.getValue("hhea") + 4) / unitsPerEm
        descent = -file.getShort(tables.getValue("hhea") + 6) / unitsPerEm

        val cmap = tables.getValue("cmap")
        val subtables = (0 until u16(cmap + 2)).map { cmap + file.getInt(cmap + 4 + 8 * it + 4) }
        val full = subtables.firstOrNull { u16(it) == 12 }
        coverage = BitSet()
        if (full != null) {
            for (i in 0 until file.getInt(full + 12)) {
                val group = full + 16 + 12 * i
                coverage.set(file.getInt(group), file.getInt(group + 4) + 1)
            }
        } else {
            val table = subtables.first { u16(it) == 4 }
            val segments = u16(table + 6) / 2
            for (i in 0 until segments) {
                val end = u16(table + 14 + 2 * i)
                val start = u16(table + 16 + 2 * segments + 2 * i)
                val delta = u16(table + 16 + 4 * segments + 2 * i)
                val rangeAt = table + 16 + 6 * segments + 2 * i
                val range = u16(rangeAt)
                for (c in start..end) {
                    val glyph = if (range == 0) c + delta else u16(rangeAt + range + 2 * (c - start))
                    if (glyph and 0xFFFF != 0) coverage.set(c)
                }
            }
        }
    }
}

internal class Fonts(assets: AssetManager) {
    private class Weight(assets: AssetManager, suffix: String) {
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
            FontId.SANS -> listOf(sans, naskh, mono, nastaliq)
            FontId.MONO -> listOf(mono, naskh, sans, nastaliq)
            FontId.NASTALIQ -> listOf(sans, nastaliq, naskh, mono)
        }
    }
}
