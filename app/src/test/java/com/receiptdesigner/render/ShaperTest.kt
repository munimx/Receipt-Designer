package com.receiptdesigner.render

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.text.TextRunShaper
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The app's own shaping against the HarfBuzz of a current Android, glyph by glyph (R7, R9). */
@RunWith(RobolectricTestRunner::class)
class ShaperTest {
    private val latin = ("Agjpqy ÀÉÎõü ffl fi AVA To. \"W\" Tapal Danedar 450 g 12,500.00 e\u0301 a\u0308\u0301 (Rs) L\u2019Oréal " +
        "i\u0307\u0301 Привет Ёлка Ελλάδα ΐ x\u0323\u0302 1/2 €£ Việt Nam").split(' ')
    private val urdu = ("بسم اللہ الرحمن الرحیم خریداری کا شکریہ، دوبارہ تشریف لائیں۔ کل رقم تاریخ وقت مُحَمَّد پِیٹر ڈاکٹر گھی ٹھنڈا " +
        "محمد لله الله لا إلى آمين مُؤَسَّسَة ٱلْحَمْد ۱۲۳۴۵ ٤٥٦ ۀ ۂ ۓ ہے ہیں کے لیے پیسے چیز بجے ستمبر نستعلیق کمپیوٹر قیمت فیصد تعداد " +
        "ٹیکس بقایا نقد گاہک دکان روپے چائے چینی آٹا دال چاول صابن بیکری ریسٹورنٹ یہیں کہیں تمہیں سلسلہ لِلّٰہ می\u200Cخواهم ه\u200D " +
        "ضلع مظفرگڑھ قصّہ مؤثر جرأت آئندہ بچّے یٰسین").split(' ')
    private val letters = "ابپتٹثجچحخدڈذرڑزژسشصضطظعغفقکگلمنںوہھءیےئآۃؤ"
    private val vowels = "\u064E\u064F\u0650\u0651\u0652\u0670\u064B"

    /** Android draws joiners as an empty glyph, the app leaves them out. */
    private val blank = setOf(3, 681, 951)
    private fun joiners(text: String) = text.any { it in '\u200C'..'\u200D' }

    /** Android's glyphs and positions in font units. */
    private fun android(name: String, text: String, rtl: Boolean): String {
        val paint = Paint(Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            hinting = Paint.HINTING_OFF
            typeface = Typeface.createFromAsset(assets, "fonts/$name.ttf")
            textLocale = Locale.forLanguageTag("ur-PK")
            textSize = 1000f
        }
        val run = TextRunShaper.shapeTextRun(text, 0, text.length, 0, text.length, 0f, 0f, rtl, paint)
        return (0 until run.glyphCount()).filter { !(joiners(text) && run.getGlyphId(it) in blank) }.map { Triple(run.getGlyphId(it), run.getGlyphX(it).roundToInt(), -run.getGlyphY(it).roundToInt()) }
            .toString() + run.advance.roundToInt()
    }

    private fun own(shaper: Shaper, text: String, rtl: Boolean) =
        shaper.shape(text, rtl).run { glyphs.indices.filter { !(joiners(text) && glyphs[it] in blank) }.map { Triple(glyphs[it], x[it], y[it]) }.toString() + advance }

    private fun check(name: String, arabic: Boolean, words: List<String>, rtl: Boolean) {
        val shaper = Shaper(FontFile(assets.open("fonts/$name.ttf").use { it.readBytes() }), arabic)
        val wrong = words.distinct().filter { own(shaper, it, rtl) != android(name, it, rtl) }
        assertTrue(
            "$name: ${wrong.size} of ${words.size} differ\n" +
                wrong.take(12).joinToString("\n") { "$it ${it.map { c -> "%04x".format(c.code) }}\n  own     ${own(shaper, it, rtl)}\n  android ${android(name, it, rtl)}" },
            wrong.isEmpty(),
        )
    }

    @Test fun `Latin, Greek and Cyrillic`() {
        for (weight in listOf("Regular", "Bold")) {
            check("NotoSans-$weight", false, latin, rtl = false)
            check("NotoSansMono-$weight", false, latin, rtl = false)
            val receipt = FontFile(assets.open("fonts/Inconsolata-$weight.ttf").use { it.readBytes() })
            check("Inconsolata-$weight", false, latin.filter { word -> word.codePoints().allMatch { receipt.coverage[it] } }.also { assertTrue(it.size > 20) }, rtl = false)
            check("NotoSans-$weight", false, listOf("(", ")", ":", "Rs", "12"), rtl = true)
        }
    }

    @Test fun `Urdu words`() {
        for (weight in listOf("Regular", "Bold")) for (font in listOf("NotoNaskhArabic", "NotoNastaliqUrdu")) check("$font-$weight", true, urdu, rtl = true)
    }

    @Test fun `any row of Urdu letters`() {
        val random = Random(5)
        val words = List(3_000) {
            buildString { repeat(random.nextInt(1, 9)) { append(letters.random(random)); if (random.nextInt(6) == 0) append(vowels.random(random)) } }
        }
        for (weight in listOf("Regular", "Bold")) for (font in listOf("NotoNaskhArabic", "NotoNastaliqUrdu")) check("$font-$weight", true, words, rtl = true)
    }

    /** An imported or pasted text may hold anything. */
    @Test fun `no text breaks it`() {
        val random = Random(9)
        for (name in listOf("Inconsolata", "NotoSans", "NotoSansMono", "NotoNaskhArabic", "NotoNastaliqUrdu")) for (weight in listOf("Regular", "Bold")) {
            val file = FontFile(assets.open("fonts/$name-$weight.ttf").use { it.readBytes() })
            val shaper = Shaper(file, name.endsWith("Arabic") || name.endsWith("Urdu"))
            val all = file.coverage.stream().toArray()
            val marks = all.filter { Character.getType(it) == Character.NON_SPACING_MARK.toInt() } + listOf(0x200C, 0x200D, 0x034F)
            repeat(4_000) {
                val word = buildString {
                    repeat(random.nextInt(1, 14)) { appendCodePoint(if (random.nextInt(3) == 0) marks.random(random) else all[random.nextInt(all.size)]) }
                }
                try { shaper.shape(word, random.nextBoolean()) } catch (e: Throwable) {
                    throw AssertionError("$name-$weight: ${word.map { "%04x".format(it.code) }}", e)
                }
            }
            // One joined word as long as a cell may be, on a small stack like that of a phone's thread.
            var problem: Throwable? = null
            for (unit in listOf("ب", "بَ", "a", "ج", "\u0301")) Thread(null, { shaper.shape(unit.repeat(20_000 / unit.length), true) }, "small", 512 * 1024)
                .apply { setUncaughtExceptionHandler { _, e -> problem = e } }.also { it.start(); it.join() }
            problem?.let { throw AssertionError("$name-$weight: long word", it) }
        }
    }
}
