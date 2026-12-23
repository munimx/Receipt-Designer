package com.receiptdesigner.render

import java.nio.ByteBuffer
import java.util.BitSet
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Reads a bundled TrueType file. */
internal class FontFile(bytes: ByteArray) {
    private val file = ByteBuffer.wrap(bytes)
    fun u16(at: Int): Int = file.getShort(at).toInt() and 0xFFFF
    fun s16(at: Int): Int = file.getShort(at).toInt()
    fun i32(at: Int): Int = file.getInt(at)
    private fun u8(at: Int) = file.get(at).toInt() and 0xFF
    fun tag(at: Int) = String(file.array(), at, 4, Charsets.US_ASCII)

    private val tables = (0 until u16(4)).associate { i -> tag(12 + 16 * i) to i32(12 + 16 * i + 8) }
    fun table(name: String): Int = tables.getValue(name)

    val unitsPerEm = u16(table("head") + 18)
    private val longOffsets = u16(table("head") + 50) == 1
    private val loca = table("loca")
    private val glyf = table("glyf")
    private val hmtx = table("hmtx")
    private val advances = u16(table("hhea") + 34)

    val coverage = BitSet()
    private val glyphs = HashMap<Int, Int>()

    /** The glyph of a character, or 0. */
    fun glyph(char: Int): Int = glyphs[char] ?: 0

    fun advance(glyph: Int): Int = u16(hmtx + 4 * min(glyph, advances - 1))

    init {
        fun map(char: Int, glyph: Int) { coverage.set(char); glyphs[char] = glyph }
        val cmap = table("cmap")
        val subtables = (0 until u16(cmap + 2)).map { cmap + i32(cmap + 4 + 8 * it + 4) }
        val full = subtables.firstOrNull { u16(it) == 12 }
        if (full != null) {
            for (i in 0 until i32(full + 12)) {
                val group = full + 16 + 12 * i
                for (c in i32(group)..i32(group + 4)) map(c, i32(group + 8) + c - i32(group))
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
                    val found = if (range == 0) c else u16(rangeAt + range + 2 * (c - start))
                    if (range != 0 && found == 0) continue
                    val glyph = found + delta and 0xFFFF
                    if (glyph != 0) map(c, glyph)
                }
            }
        }
    }

    /** Closed curves of a glyph as x, y, x, y, ...: every second point is the control point of a quadratic curve. */
    fun outline(glyph: Int): List<IntArray> {
        fun offset(i: Int) = if (longOffsets) i32(loca + 4 * i) else 2 * u16(loca + 2 * i)
        if (offset(glyph) == offset(glyph + 1)) return emptyList()
        val at = glyf + offset(glyph)
        val contours = s16(at)
        return if (contours >= 0) simple(at + 10, contours) else composite(at + 10)
    }

    private fun composite(start: Int): List<IntArray> = buildList {
        var at = start
        do {
            val flags = u16(at)
            val part = outline(u16(at + 2))
            check(flags and 0xC8 == 0 && flags and 2 != 0) { "scaled glyph part" } // in none of the bundled fonts
            val words = flags and 1 != 0
            val dx = if (words) s16(at + 4) else file.get(at + 4).toInt()
            val dy = if (words) s16(at + 6) else file.get(at + 5).toInt()
            part.forEach { curve -> add(IntArray(curve.size) { curve[it] + 2 * if (it % 2 == 0) dx else dy }) }
            at += if (words) 8 else 6
        } while (flags and 0x20 != 0)
    }

    /** Coordinates are doubled, so that the implied point halfway between two control points is exact. */
    private fun simple(start: Int, contours: Int): List<IntArray> {
        val ends = IntArray(contours) { u16(start + 2 * it) }
        val count = (ends.lastOrNull() ?: return emptyList()) + 1
        var at = start + 2 * contours
        at += 2 + u16(at)
        val flags = IntArray(count)
        var i = 0
        while (i < count) {
            val flag = u8(at++)
            flags[i++] = flag
            if (flag and 8 != 0) repeat(u8(at++)) { flags[i++] = flag }
        }
        fun coordinates(short: Int, same: Int): IntArray {
            var value = 0
            return IntArray(count) {
                val flag = flags[it]
                if (flag and short != 0) value += if (flag and same != 0) u8(at++) else -u8(at++)
                else if (flag and same == 0) { value += s16(at); at += 2 }
                2 * value
            }
        }
        val x = coordinates(2, 16)
        val y = coordinates(4, 32)
        return ends.mapIndexed { c, last ->
            val first = if (c == 0) 0 else ends[c - 1] + 1
            contour((first..last).map { Triple(x[it], y[it], flags[it] and 1 != 0) })
        }
    }

    private fun contour(points: List<Triple<Int, Int, Boolean>>): IntArray {
        val out = ArrayList<Int>()
        fun add(x: Int, y: Int) { out += x; out += y }
        // Between two points of one kind belongs one of the other, exactly in the middle.
        points.forEachIndexed { i, (x, y, on) ->
            add(x, y)
            val (nx, ny, nextOn) = points[(i + 1) % points.size]
            if (on == nextOn) add((x + nx) / 2, (y + ny) / 2)
        }
        val shift = if (points.first().third) 0 else 2
        return IntArray(out.size) { out[(it + shift) % out.size] }
    }
}

/** Dots of a glyph; [left] and [top] are the distance of the first one from the origin on the baseline. */
internal class Ink(val bits: MonoBitmap, val left: Int, val top: Int)

/** How far an italic letter leans, in dots to the right for each dot upwards. */
internal const val LEAN = 0.25

/**
 * Blackens every dot whose centre is inside the outline. Own code because Android's differs between
 * versions (R7); only plain arithmetic, so every phone gets the same result.
 */
internal fun rasterize(outline: List<IntArray>, scale: Double, italic: Boolean): Ink {
    // Corners x, y of closed polygons, y downwards.
    val polygons = outline.map { curve ->
        val points = ArrayList<Double>()
        fun x(i: Int) = (curve[i % curve.size] + if (italic) curve[(i + 1) % curve.size] * LEAN else 0.0) * scale / 2
        fun y(i: Int) = -curve[(i + 1) % curve.size] * scale / 2
        for (i in curve.indices step 4) {
            val x0 = x(i); val x1 = x(i + 2); val x2 = x(i + 4)
            val y0 = y(i); val y1 = y(i + 2); val y2 = y(i + 4)
            // Keeps the corners within a sixteenth of a dot of the curve.
            val steps = 1 + (sqrt(abs(x0 - 2 * x1 + x2) + abs(y0 - 2 * y1 + y2)) * 1.5).toInt()
            for (s in 0 until steps) {
                val t = s.toDouble() / steps
                points += (1 - t) * (1 - t) * x0 + 2 * t * (1 - t) * x1 + t * t * x2
                points += (1 - t) * (1 - t) * y0 + 2 * t * (1 - t) * y1 + t * t * y2
            }
        }
        points.toDoubleArray()
    }
    if (polygons.isEmpty()) return Ink(MonoBitmap(0, 0), 0, 0)
    val left = floor(polygons.minOf { p -> (p.indices step 2).minOf { p[it] } }).toInt()
    val right = ceil(polygons.maxOf { p -> (p.indices step 2).maxOf { p[it] } }).toInt()
    val top = floor(polygons.minOf { p -> (1 until p.size step 2).minOf { p[it] } }).toInt()
    val bottom = ceil(polygons.maxOf { p -> (1 until p.size step 2).maxOf { p[it] } }).toInt()
    val bits = MonoBitmap(max(1, right - left), max(1, bottom - top))

    val rows = spans(polygons, 1, top, bits.height)
    rows.forEachIndexed { y, row ->
        for (i in row.indices step 2) for (x in inside(row[i], row[i + 1])) bits[x - left, y] = true
    }
    // A stroke thinner than a dot may pass between two centres and must not disappear.
    fun bridge(lines: List<DoubleArray>, blacken: (line: Int, dot: Int) -> Unit) {
        for (line in 1 until lines.size - 1) for (i in lines[line].indices step 2) {
            val from = lines[line][i]
            val to = lines[line][i + 1]
            if (!inside(from, to).isEmpty()) continue
            fun goesOn(other: DoubleArray) = (other.indices step 2).any { other[it] <= to + 1 && other[it + 1] >= from - 1 }
            // The tip of a stroke is no gap.
            if (goesOn(lines[line - 1]) && goesOn(lines[line + 1])) blacken(line, floor((from + to) / 2).toInt())
        }
    }
    bridge(rows) { y, x -> bits[(x - left).coerceIn(0, bits.width - 1), y] = true }
    bridge(spans(polygons, 0, left, bits.width)) { x, y -> bits[x, (y - top).coerceIn(0, bits.height - 1)] = true }
    return bits.trimmed(left, top)
}

/** Only the part with black dots: whether a line fits depends on it. */
private fun MonoBitmap.trimmed(left: Int, top: Int): Ink {
    val rows = (0 until height).filter { y -> (y * stride until (y + 1) * stride).any { bits[it] != 0.toByte() } }
    val columns = (0 until width).filter { x -> rows.any { this[x, it] } }
    if (rows.isEmpty()) return Ink(MonoBitmap(0, 0), 0, 0)
    val ink = MonoBitmap(columns.last() - columns.first() + 1, rows.last() - rows.first() + 1)
    ink.draw(this, -columns.first(), -rows.first())
    return Ink(ink, left + columns.first(), top + rows.first())
}

/** The dots whose centres lie between two edges. */
private fun inside(from: Double, to: Double) = ceil(from - 0.5).toInt() until ceil(to - 0.5).toInt()

/** For each of [count] lines through dot centres, where the shape begins and ends. [across] 1 is rows, 0 columns. */
private fun spans(polygons: List<DoubleArray>, across: Int, first: Int, count: Int): List<DoubleArray> {
    val crossings = List(count) { ArrayList<Pair<Double, Int>>() }
    for (p in polygons) for (i in p.indices step 2) {
        val next = (i + 2) % p.size
        val a = p[i + across]
        val b = p[next + across]
        if (a == b) continue
        for (line in max(0, ceil(min(a, b) - 0.5).toInt() - first) until min(count, ceil(max(a, b) - 0.5).toInt() - first)) {
            val t = (first + line + 0.5 - a) / (b - a)
            crossings[line] += p[i + 1 - across] + t * (p[next + 1 - across] - p[i + 1 - across]) to if (a < b) 1 else -1
        }
    }
    return crossings.map { line ->
        line.sortBy { it.first }
        val edges = ArrayList<Double>()
        var winding = 0
        for ((at, direction) in line) {
            if (winding == 0) edges += at
            winding += direction
            if (winding == 0) edges += at
        }
        edges.toDoubleArray()
    }
}
