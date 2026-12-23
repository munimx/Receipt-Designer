package com.receiptdesigner.render

import com.receiptdesigner.model.HAlign
import com.receiptdesigner.model.Overflow
import com.receiptdesigner.model.Style
import java.text.Bidi
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Char is in no bundled font: drawn as a box. */
private const val BOX = -1
/** Char only steers bidi or line breaking and is never drawn. */
private const val HIDDEN = -2

/**
 * Lays out one text in a box [width] dots wide. Android's own text code is not used: shaping, font
 * fallback, line heights and breaking differ between its versions. Whether a line fits is decided
 * on its dots, not on font metrics.
 */
internal class TextLayout(
    fonts: Fonts, private val style: Style, private val width: Int,
    /** Wrapped text shrinks before a number in it is split over two lines. */
    private val keepNumbers: Boolean = false,
) {
    private val faces = fonts.faces(style.font, style.bold)
    private val warnings = LinkedHashSet<Pair<WarningKind, String>>()

    private class Paragraph(val chars: CharArray, val face: ByteArray, val level: ByteArray, val rtl: Boolean)
    private class Segment(val face: Int, val level: Byte, val words: List<Shaped>, val advance: Int)

    /** Positions are relative to the line origin on the baseline. */
    private class Line(
        val ink: MonoBitmap, val inkLeft: Int, val inkTop: Int,
        val advance: Int, val rtl: Boolean, val up: Int, val down: Int, val arabic: Boolean,
        /** Marks were lost far above or below. */
        val cut: Boolean = false,
    )

    fun layout(text: String): Block {
        if (text.isEmpty()) return Block.EMPTY
        if (text.length > MAX_TEXT_CHARS) warnings += WarningKind.DOES_NOT_FIT to ""
        val paragraphs = clean(text.take(MAX_TEXT_CHARS)).split('\n').map(::paragraph)
        val lines = when (style.overflow) {
            Overflow.WRAP -> wrap(paragraphs, if (keepNumbers) sizeForNumbers(paragraphs) else style.sizeDots)
            Overflow.SHRINK -> shrink(paragraphs)
            Overflow.CLIP -> lines(paragraphs) { clip(it, style.sizeDots) }.orEmpty()
        }
        return compose(lines)
    }

    /** Removes what must not reach the shaper and turns every kind of line end into \n. */
    private fun clean(text: String): String = buildString(text.length) {
        var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i)
            i += Character.charCount(c)
            when {
                c == '\r'.code -> if (i >= text.length || text[i] != '\n') append('\n')
                c == '\n'.code || c == 0x0B || c == 0x0C || c == 0x85 || c == 0x2028 || c == 0x2029 -> append('\n')
                c == '\t'.code -> append("    ")
                Character.getType(c) == Character.CONTROL.toInt() || c == 0xAD || c == 0xFEFF -> Unit
                // Variation selectors could make Android pick a system font.
                c in 0xFE00..0xFE0F || c in 0xE0100..0xE01EF || c in 0x180B..0x180F -> Unit
                Character.getType(c) == Character.SPACE_SEPARATOR.toInt() && !faces[0].coverage[c] -> append(' ')
                c in 0xD800..0xDFFF -> append('\uFFFF') // lone surrogate: in no font, so shown as a box
                else -> appendCodePoint(c)
            }
        }
    }

    private fun paragraph(text: String): Paragraph {
        val face = ByteArray(text.length)
        var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i)
            val size = Character.charCount(c)
            val previous = if (i > 0) face[i - 1].toInt() else 0
            val f = when {
                isHidden(c) -> HIDDEN
                // Joiners, marks and spaces stay with the text before them, so no word is shaped in pieces.
                previous >= 0 && (c == 0x200C || c == 0x200D || c == ' '.code || isMark(c)) &&
                    faces[previous].coverage[c] -> previous
                c == 0x200C || c == 0x200D -> HIDDEN
                else -> faces.indexOfFirst { it.coverage[c] }
            }
            if (f == BOX) {
                val shown = if (c == 0xFFFF) "\uFFFD" else String(Character.toChars(c))
                warnings += WarningKind.UNSUPPORTED_CHARACTER to shown
            }
            face.fill(f.toByte(), i, i + size)
            i += size
        }
        unifyArabicWords(text, face)

        val level = ByteArray(text.length)
        val rtl = isRtl(text)
        if (text.isNotEmpty()) {
            val bidi = Bidi(text, if (rtl) Bidi.DIRECTION_RIGHT_TO_LEFT else Bidi.DIRECTION_LEFT_TO_RIGHT)
            for (run in 0 until bidi.runCount) {
                level.fill(bidi.getRunLevel(run).toByte(), bidi.getRunStart(run), bidi.getRunLimit(run))
            }
        }
        return Paragraph(text.toCharArray(), face, level, rtl)
    }

    /** A joined word needing letters from two Arabic fonts moves to one that has them all, if any. */
    private fun unifyArabicWords(text: String, face: ByteArray) {
        fun arabic(at: Int) = face[at] >= 0 && faces[face[at].toInt()].arabic && text[at] != ' '
        var start = 0
        while (start < text.length) {
            if (!arabic(start)) { start++; continue }
            var end = start
            while (end < text.length && arabic(end)) end++
            if ((start until end).any { face[it] != face[start] }) {
                val all = faces.indexOfFirst { f ->
                    f.arabic && text.substring(start, end).codePoints().allMatch { f.coverage[it] }
                }
                if (all >= 0) face.fill(all.toByte(), start, end)
            }
            start = end
        }
    }

    /** Pieces of one direction and one font, in reading order. */
    private fun segments(p: Paragraph, start: Int, end: Int, size: Int): List<Segment> = buildList {
        var i = start
        while (i < end) {
            val face = p.face[i].toInt()
            var next = i + 1
            if (face == BOX) {
                if (next < end && p.chars[i].isHighSurrogate()) next++
            } else {
                while (next < end && p.face[next] == p.face[i] && p.level[next] == p.level[i]) next++
            }
            when (face) {
                HIDDEN -> Unit
                BOX -> add(Segment(face, p.level[i], emptyList(), max(3, size * 3 / 5)))
                else -> {
                    val words = faces[face].shape(p.chars, i, next, p.level[i] % 2 != 0)
                    add(Segment(face, p.level[i], words, faces[face].dots(words.sumOf { it.advance }, size)))
                }
            }
            i = next
        }
    }

    private fun advance(p: Paragraph, start: Int, end: Int, size: Int) = segments(p, start, end, size).sumOf { it.advance }

    /** The side bearings: how much wider than its ink a line may measure and still deserve a try. */
    private fun limit(size: Int) = width + size / 2

    /** Draws a line. With [window], only that range of x is looked at. */
    private fun draw(p: Paragraph, start: Int, end: Int, size: Int, window: IntRange? = null): Line {
        val segments = segments(p, start, end, size)
        val advance = segments.sumOf { it.advance }
        val used = segments.filter { it.face >= 0 }.map { faces[it.face] } + faces[0]
        val up = ceil(used.maxOf { it.ascent } * size).toInt()
        val down = ceil(used.maxOf { it.descent } * size).toInt()
        val arabic = used.any { it.arabic }

        val placed = mutableListOf<Ink>()
        fun place(ink: Ink, x: Int, y: Int) {
            if (ink.bits.height == 0 || window != null && (x + ink.left > window.last || x + ink.left + ink.bits.width <= window.first)) return
            placed += Ink(ink.bits, x + ink.left, y + ink.top)
        }
        var x = 0
        for (s in visualOrder(segments)) {
            if (s.face == BOX) place(box(s.advance, size), x, 0)
            val face = faces.getOrNull(s.face)
            var pen = 0
            for (word in s.words) {
                for (i in word.glyphs.indices) {
                    val y = face!!.dots(word.y[i], size)
                    // The whole line leans, not each glyph alone, or stepped Nastaliq joins would tear apart.
                    val lean = if (style.italic) floor(y * LEAN + 0.5).toInt() else 0
                    place(face.ink(word.glyphs[i], size, style.italic), x + face.dots(pen + word.x[i], size) + lean, -y)
                }
                pen += word.advance
            }
            x += s.advance
        }
        if (placed.isEmpty()) return Line(MonoBitmap(0, 0), 0, 0, advance, p.rtl, up, down, arabic)

        // Ordinary ink stays within two sizes of the baseline; endless stacked marks would fill the memory.
        val farthest = 12 * size + 32
        val left = max(placed.minOf { it.left }, window?.first ?: Int.MIN_VALUE)
        val right = min(placed.maxOf { it.left + it.bits.width }, window?.last?.plus(1) ?: Int.MAX_VALUE)
        val top = placed.minOf { it.top }
        val bottom = placed.maxOf { it.top + it.bits.height }
        val shownTop = top.coerceIn(-farthest, farthest - 1)
        val ink = MonoBitmap(right - left, bottom.coerceIn(shownTop + 1, farthest) - shownTop)
        for (part in placed) ink.draw(part.bits, part.left - left, part.top - shownTop)
        return Line(ink, left, shownTop, advance, p.rtl, up, down, arabic, cut = top < -farthest || bottom > farthest)
    }

    /** Bidi rule L2: reverse every run of this level or higher, from the highest level down to 1. */
    private fun visualOrder(segments: List<Segment>): List<Segment> {
        val order = segments.toMutableList()
        for (level in (segments.maxOfOrNull { it.level.toInt() } ?: 0) downTo 1) {
            var i = 0
            while (i < order.size) {
                val from = i
                while (i < order.size && order[i].level >= level) i++
                order.subList(from, i).reverse()
                i++
            }
        }
        return order
    }

    /** Stands for a character that no font has. */
    private fun box(advance: Int, size: Int): Ink {
        val t = max(1, size / 16)
        val bits = MonoBitmap(max(1, advance - 2 * t), size * 7 / 10)
        with(bits) {
            fill(0, 0, width, t)
            fill(0, height - t, width, height)
            fill(0, 0, t, height)
            fill(width - t, 0, width, height)
        }
        return Ink(bits, t, -bits.height)
    }

    private fun end(p: Paragraph): Int {
        var end = p.chars.size
        while (end > 0 && isBreak(p.chars[end - 1])) end--
        return end
    }

    /** One line for each paragraph, up to the height of the longest receipt. Null as soon as [line] is. */
    private inline fun lines(paragraphs: List<Paragraph>, line: (Paragraph) -> Line?): List<Line>? {
        val lines = mutableListOf<Line>()
        var height = 0
        for (p in paragraphs) {
            if (height > MAX_HEIGHT) break
            val next = line(p) ?: return null
            lines += next
            height += next.up + next.down
        }
        return lines
    }

    private fun shrink(paragraphs: List<Paragraph>): List<Line> {
        var size = style.sizeDots
        while (size > style.minSizeDots) {
            val widest = paragraphs.maxOf { advance(it, 0, end(it), size) }
            if (widest <= limit(size)) {
                lines(paragraphs) { p -> draw(p, 0, end(p), size).takeIf { it.ink.width <= width } }?.let { return it }
                size--
            } else {
                // Skips sizes that cannot fit even if rounding made every advance 40% narrower.
                size = min(size - 1L, size * limit(size) * 10L / (widest * 6L)).toInt()
            }
        }
        return wrap(paragraphs, min(style.sizeDots, style.minSizeDots))
    }

    /** The largest size at which each word with a digit fits on one line, or the minimum size. */
    private fun sizeForNumbers(paragraphs: List<Paragraph>): Int {
        var size = style.sizeDots
        for (p in paragraphs) {
            var at = 0
            while (at < p.chars.size) {
                val start = at
                while (at < p.chars.size && !isBreak(p.chars[at])) at++
                if ((start until at).any { p.chars[it].isDigit() }) {
                    while (size > style.minSizeDots &&
                        (advance(p, start, at, size) > limit(size) || draw(p, start, at, size).ink.width > width)) size--
                }
                at++
            }
        }
        return size
    }

    private fun wrap(paragraphs: List<Paragraph>, size: Int): List<Line> = buildList {
        var height = 0
        for (p in paragraphs) {
            val end = end(p)
            var start = 0
            do {
                if (height > MAX_HEIGHT) return@buildList
                val (line, next) = wrapLine(p, start, end, size)
                add(line)
                height += line.up + line.down
                start = next
            } while (start < end)
        }
    }

    /** The line starting at [from], and where the next one starts. */
    private fun wrapLine(p: Paragraph, from: Int, end: Int, size: Int): Pair<Line, Int> {
        if (from >= end) return draw(p, from, from, size) to end
        fun next(at: Int): Int {
            var i = at
            while (i < end && isBreak(p.chars[i])) i++
            return i
        }

        // Keeps the cost of a huge word in proportion to the line, not to the word.
        val mostChars = 4 * limit(size)
        val words = mutableListOf<Int>()
        var at = from
        while (at < end) {
            at = next(at)
            while (at < end && !isBreak(p.chars[at]) && at - from <= mostChars) at++
            if (at - from > mostChars || advance(p, from, at, size) > limit(size)) break
            words += at
        }
        for (stop in words.asReversed()) {
            val line = draw(p, from, stop, size)
            if (line.ink.width <= width) return line to next(stop)
        }
        // Give up leading spaces before breaking inside a word.
        val start = next(from)
        if (start > from) return wrapLine(p, start, end, size)

        val clusters = mutableListOf<Int>()
        at = start
        while (at < end && !isBreak(p.chars[at]) && clusters.size < 2 * limit(size)) {
            at = clusterEnd(p, at, end)
            clusters += at
        }
        var fitting = 0
        var tooMany = clusters.size
        while (tooMany - fitting > 1) {
            val middle = (fitting + tooMany) / 2
            if (advance(p, start, clusters[middle], size) <= limit(size)) fitting = middle else tooMany = middle
        }
        for (i in fitting downTo 1) {
            val line = draw(p, start, clusters[i], size)
            if (line.ink.width <= width) return line to next(clusters[i])
        }
        val line = draw(p, start, clusters[0], size)
        if (line.ink.width > width) warnings += WarningKind.DOES_NOT_FIT to ""
        return line to next(clusters[0])
    }

    /** End of the letter at [at] with its marks, so that a word is never broken between the two. */
    private fun clusterEnd(p: Paragraph, at: Int, end: Int): Int {
        var i = at + Character.charCount(Character.codePointAt(p.chars, at, end))
        while (i < end) {
            val c = Character.codePointAt(p.chars, i, end)
            if (p.face[i].toInt() == BOX) break // a mark in no font takes up room like a letter
            if (!isMark(c) && c != 0x200C && c != 0x200D && !(isHidden(c) && c != 0x200B)) break
            i += Character.charCount(c)
        }
        return i
    }

    private fun clip(p: Paragraph, size: Int): Line {
        val end = end(p)
        val advance = advance(p, 0, end, size)
        if (advance <= limit(size)) {
            val line = draw(p, 0, end, size)
            if (line.ink.width > width) warnings += WarningKind.CLIPPED to ""
            return line
        }
        warnings += WarningKind.CLIPPED to ""
        // Only the part that can be seen is drawn; the text may be thousands of dots long.
        val window = if (p.rtl) advance - width - size until advance + size else -size until width + size
        return draw(p, 0, end, size, window)
    }

    private fun compose(lines: List<Line>): Block {
        val tops = IntArray(lines.size + 1)
        val underline = max(1, style.sizeDots / 14)
        val gap = max(2, style.sizeDots / 10)
        fun inkBottom(line: Line) = line.inkTop + line.ink.height
        // Urdu letters hang far below the baseline, so their underline goes below the ink.
        fun underlineTop(line: Line) = if (line.arabic) max(gap, inkBottom(line) + 1) else gap
        fun up(line: Line) = max(line.up, -line.inkTop)
        lines.forEachIndexed { i, line ->
            val underlined = if (style.underline) underlineTop(line) + underline else 0
            tops[i + 1] = tops[i] + up(line) + maxOf(line.down, inkBottom(line), underlined)
        }
        val bits = MonoBitmap(width, tops.last())
        lines.forEachIndexed { i, line ->
            if (line.cut) warnings += WarningKind.DOES_NOT_FIT to ""
            val aligned = when (style.hAlign) {
                HAlign.LEFT -> 0
                HAlign.CENTER -> Math.floorDiv(width - line.advance, 2)
                HAlign.RIGHT -> width - line.advance
            }
            val x = when {
                // Overhanging ink is moved inside; text that must be cut keeps its beginning.
                line.ink.width <= width -> aligned.coerceIn(-line.inkLeft, width - line.ink.width - line.inkLeft)
                line.rtl -> width - max(line.advance, line.inkLeft + line.ink.width)
                else -> max(0, -line.inkLeft)
            }
            val baseline = tops[i] + up(line)
            bits.draw(line.ink, x + line.inkLeft, baseline + line.inkTop)
            if (style.underline) {
                val y = baseline + underlineTop(line)
                bits.fill(x, y, x + line.advance, y + underline)
            }
        }
        return Block(bits, warnings.toList())
    }
}

/** By the first strong character. Bidi's own default would skip isolated text, that is all field values. */
private fun isRtl(text: String): Boolean {
    for (c in text.codePoints()) when (Character.getDirectionality(c)) {
        Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
        Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
    }
    return false
}

private fun isHidden(c: Int) =
    c == 0x061C || c == 0x200B || c == 0x200E || c == 0x200F || c in 0x202A..0x202E || c in 0x2060..0x2069

private fun isMark(c: Int): Boolean = when (Character.getType(c).toByte()) {
    Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> true
    else -> false
}

/** Whitespace that allows a line break: excludes no-break spaces, includes zero-width space. */
private fun isBreak(c: Char) = Character.isWhitespace(c) || c == '\u200B'
