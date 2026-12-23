package com.receiptdesigner.render

import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import android.util.LruCache
import java.text.Normalizer
import java.util.BitSet

/** Glyphs of one word from left to right, in font units relative to the baseline, y upwards. */
internal class Shaped(val glyphs: IntArray, val x: IntArray, val y: IntArray, val advance: Int)

private const val BASE = 1
private const val LIGATURE = 2
private const val MARK = 3
private const val ZWNJ = 0x200C
private const val ZWJ = 0x200D

private const val ANY = 0
private const val ISOLATED = 1
private const val FINAL = 2
private const val MEDIAL = 3
private const val INITIAL = 4

private class Glyph(var id: Int, val char: Int) {
    var form = ANY
    /** GDEF class. */
    var kind = 0
    /** Which ligature this is or belongs to, and which part of it a mark belongs to; 0 for none. */
    var ligature = 0
    var part = 0
    var parts = 1
    /** Made by one glyph turning into several. */
    var multiplied = false
    /** An invisible character that still has its own glyph. */
    var hidden = false
    var advance = 0
    var x = 0
    var y = 0
    /** Distance to the glyph this one hangs on; 0 for none. */
    var chain = 0
    var cursive = false
}

private class Lookup(val type: Int, val flag: Int, val markSet: Int, val subtables: IntArray, val starts: BitSet)

/**
 * Turns text into positioned glyphs with the font's own OpenType rules, like HarfBuzz does. Android's
 * copy of HarfBuzz is not used: Android 8 puts Nastaliq dots on the wrong letters and rounds every
 * width, so the same receipt would differ between phones (R7, R9).
 * Covers what the bundled fonts contain, checked against HarfBuzz by ShaperTest. Thread-safe.
 */
internal class Shaper(private val font: FontFile, private val arabic: Boolean) {
    private val words = LruCache<Pair<String, Boolean>, Shaped>(2_000)
    private val gdef = font.table("GDEF")
    private val gsub = Rules(font.table("GSUB"), 5)
    private val gpos = Rules(font.table("GPOS"), 7)

    /** Shapes one word, or one space. */
    fun shape(word: String, rtl: Boolean): Shaped {
        val key = word to rtl
        return words.get(key) ?: Run(word, rtl).result().also { words.put(key, it) }
    }

    private fun u16(at: Int) = font.u16(at)
    private fun s16(at: Int) = font.s16(at)

    /** Position of a glyph in a coverage table, or -1. */
    private fun covered(table: Int, glyph: Int): Int {
        val ranges = u16(table) == 2
        var low = 0
        var high = u16(table + 2) - 1
        while (low <= high) {
            val middle = (low + high) / 2
            if (ranges) {
                val at = table + 4 + 6 * middle
                if (glyph < u16(at)) high = middle - 1
                else if (glyph > u16(at + 2)) low = middle + 1
                else return u16(at + 4) + glyph - u16(at)
            } else {
                val found = u16(table + 4 + 2 * middle)
                if (glyph < found) high = middle - 1 else if (glyph > found) low = middle + 1 else return middle
            }
        }
        return -1
    }

    private fun classOf(table: Int, glyph: Int): Int {
        if (u16(table) == 1) {
            val at = glyph - u16(table + 2)
            return if (at in 0 until u16(table + 4)) u16(table + 6 + 2 * at) else 0
        }
        var low = 0
        var high = u16(table + 2) - 1
        while (low <= high) {
            val middle = (low + high) / 2
            val at = table + 4 + 6 * middle
            if (glyph < u16(at)) high = middle - 1 else if (glyph > u16(at + 2)) low = middle + 1 else return u16(at + 4)
        }
        return 0
    }

    /** The GSUB or GPOS table. */
    private inner class Rules(private val table: Int, /** The next one is the chained kind. */ private val contextType: Int) {
        private val features = table + u16(table + 6)
        private val lookupList = table + u16(table + 8)
        val lookups = List(u16(lookupList)) { i ->
            val at = lookupList + u16(lookupList + 2 + 2 * i)
            val type = u16(at)
            val flag = u16(at + 2)
            val count = u16(at + 4)
            val subtables = IntArray(count) { at + u16(at + 6 + 2 * it) }
            val starts = BitSet()
            for (subtable in subtables) addCoverage(firstCoverage(subtable, type), starts)
            Lookup(type, flag, if (flag and 0x10 != 0) u16(at + 6 + 2 * count) else 0, subtables, starts)
        }
        private val byFeature = HashMap<Pair<String, List<String>>, List<Int>>()

        private fun firstCoverage(subtable: Int, type: Int): Int = subtable + when {
            type < contextType || u16(subtable) != 3 -> u16(subtable + 2)
            type == contextType -> u16(subtable + 6)
            else -> u16(subtable + 4 + 2 * u16(subtable + 2) + 2)
        }

        private fun addCoverage(coverage: Int, to: BitSet) {
            for (i in 0 until u16(coverage + 2)) {
                if (u16(coverage) == 1) to.set(u16(coverage + 4 + 2 * i))
                else to.set(u16(coverage + 4 + 6 * i), u16(coverage + 6 + 6 * i) + 1)
            }
        }

        /** Offset of a tagged record's table in a list of 6-byte records, or -1. */
        private fun find(count: Int, tag: String): Int {
            for (i in 0 until u16(count)) if (font.tag(count + 2 + 6 * i) == tag) return u16(count + 6 + 6 * i)
            return -1
        }

        /** Lookups of these features in the order they apply. */
        fun of(script: String, vararg tags: String): List<Int> = synchronized(byFeature) {
            byFeature.getOrPut(script to tags.toList()) { tags.flatMap { feature(script, it) }.distinct().sorted() }
        }

        private fun feature(script: String, tag: String): List<Int> {
            val scripts = table + u16(table + 4)
            val at = scripts + (find(scripts, script).takeIf { it >= 0 } ?: find(scripts, "DFLT"))
            // Urdu shapes, whatever the language of the phone.
            val language = at + (find(at + 2, "URD ").takeIf { it >= 0 } ?: u16(at))
            return (0 until u16(language + 4)).map { u16(language + 6 + 2 * it) }
                .filter { font.tag(features + 2 + 6 * it) == tag }
                .flatMap { i ->
                    val feature = features + u16(features + 6 + 6 * i)
                    (0 until u16(feature + 2)).map { u16(feature + 4 + 2 * it) }
                }
        }
    }

    /** One word on its way through the tables. */
    private inner class Run(word: String, private val requestedRtl: Boolean) {
        private val g = ArrayList<Glyph>()
        private val rtl: Boolean
        private val script: String
        private var ligatures = 0
        private var rules = gsub
        private lateinit var lookup: Lookup
        private var form = ANY

        init {
            var chars = characters(word)
            // Arabic letters are always shaped from right to left, everything else from left to right.
            rtl = arabic && chars.any { !Character.isDigit(it) }
            if (requestedRtl) chars = chars.map { c -> UCharacter.getMirror(c).takeIf { font.glyph(it) != 0 } ?: c }
            if (rtl != requestedRtl) chars = reverseLetters(chars)
            script = if (arabic) "arab" else scriptTag(chars)
            chars.mapTo(g) { Glyph(font.glyph(it), it).apply { hidden = it == ZWNJ || it == ZWJ || it == 0x034F } }
            g.forEach(::classify)
        }

        private fun classify(glyph: Glyph) { glyph.kind = classOf(gdef + u16(gdef + 4), glyph.id) }

        fun result(): Shaped {
            if (arabic) {
                join()
                stage("ccmp", "locl")
                for ((tag, only) in listOf("isol" to ISOLATED, "fina" to FINAL, "medi" to MEDIAL, "init" to INITIAL)) {
                    form = only
                    stage(tag)
                }
                form = ANY
                stage("rlig")
                stage("calt")
                stage("liga", "clig")
            } else {
                stage("ccmp", "locl", "rlig", "calt", "clig", "liga")
            }
            for (glyph in g) glyph.advance = font.advance(glyph.id)
            rules = gpos
            stage("abvm", "blwm", "mark", "mkmk", "curs", "dist", "kern")
            for (glyph in g) if (glyph.kind == MARK || glyph.hidden) glyph.advance = 0
            g.indices.forEach(::hang)

            if (rtl) g.reverse()
            var pen = 0
            val x = IntArray(g.size) { i -> (pen + g[i].x).also { pen += g[i].advance } }
            val shown = g.indices.filter { !g[it].hidden }
            return Shaped(
                IntArray(shown.size) { g[shown[it]].id }, IntArray(shown.size) { x[shown[it]] },
                IntArray(shown.size) { g[shown[it]].y }, pen,
            )
        }

        private fun stage(vararg tags: String) {
            for (index in rules.of(script, *tags)) {
                val lookup = rules.lookups[index]
                var i = 0
                while (i < g.size) {
                    this.lookup = lookup
                    val next = if (inForm(g[i]) && passes(g[i])) apply(i) else -1
                    i = if (next < 0) i + 1 else next
                }
            }
        }

        private fun inForm(glyph: Glyph) = form == ANY || glyph.form == form

        /** False for a glyph that the current lookup does not see. */
        private fun passes(glyph: Glyph): Boolean {
            val flag = lookup.flag
            return when (glyph.kind) {
                BASE -> flag and 2 == 0
                LIGATURE -> flag and 4 == 0
                MARK -> flag and 8 == 0 && when {
                    flag and 0x10 != 0 -> {
                        val sets = gdef + u16(gdef + 12)
                        covered(sets + font.i32(sets + 4 + 4 * lookup.markSet), glyph.id) >= 0
                    }
                    flag and 0xFF00 != 0 -> classOf(gdef + u16(gdef + 10), glyph.id) == flag shr 8
                    else -> true
                }
                else -> true
            }
        }

        /** The next glyph the lookup sees before or after [from], if it matches; otherwise -1. */
        private inline fun seek(from: Int, step: Int, context: Boolean, matches: (Glyph) -> Boolean): Int {
            var i = from + step
            while (i in g.indices) {
                val glyph = g[i]
                if (passes(glyph)) {
                    if ((context || inForm(glyph)) && matches(glyph)) return i
                    // Joiners never hinder positioning or context, but they do keep a ligature from forming.
                    val skipped = glyph.hidden &&
                        (rules === gpos || context || glyph.char == 0x034F || glyph.char == ZWJ && !arabic)
                    if (!skipped) return -1
                }
                i += step
            }
            return -1
        }

        /** Applies the current lookup at [i]. Returns where to go on, or -1 if nothing matched. */
        private fun apply(i: Int): Int {
            if (!lookup.starts[g[i].id]) return -1
            for (table in lookup.subtables) {
                val next = if (rules === gsub) substitute(table, i) else position(table, i)
                if (next >= 0) return next
            }
            return -1
        }

        // GSUB

        private fun substitute(table: Int, i: Int): Int {
            if (lookup.type >= 5) return context(table, i, chained = lookup.type == 6)
            val glyph = g[i]
            val index = covered(table + u16(table + 2), glyph.id)
            if (index < 0) return -1
            when (lookup.type) {
                1 -> {
                    replace(glyph, if (u16(table) == 1) glyph.id + u16(table + 4) and 0xFFFF else u16(table + 6 + 2 * index))
                    return i + 1
                }
                2 -> {
                    val sequence = table + u16(table + 6 + 2 * index)
                    val count = u16(sequence)
                    if (count == 1) replace(glyph, u16(sequence + 2)) else {
                        g.removeAt(i)
                        for (n in 0 until count) g.add(i + n, Glyph(u16(sequence + 2 + 2 * n), glyph.char).also {
                            it.form = glyph.form
                            it.ligature = glyph.ligature
                            it.part = if (glyph.ligature == 0) n else glyph.part
                            it.multiplied = true
                            classify(it)
                        })
                    }
                    return i + count
                }
                4 -> {
                    val set = table + u16(table + 6 + 2 * index)
                    for (n in 0 until u16(set)) {
                        val next = ligate(set + u16(set + 2 + 2 * n), i)
                        if (next >= 0) return next
                    }
                }
            }
            return -1
        }

        private fun replace(glyph: Glyph, id: Int) {
            glyph.id = id
            glyph.hidden = false
            classify(glyph)
        }

        private fun ligate(table: Int, i: Int): Int {
            val first = g[i]
            val at = IntArray(u16(table + 2))
            at[0] = i
            for (n in 1 until at.size) {
                val id = u16(table + 2 + 2 * n)
                at[n] = seek(at[n - 1], 1, context = false) { it.id == id }
                if (at[n] < 0) return -1
                val other = g[at[n]]
                // Marks on different letters of an earlier ligature do not join each other.
                if (first.ligature != 0 && first.part != 0) {
                    if (other.ligature != first.ligature || other.part != first.part) return -1
                } else if (other.ligature != 0 && other.part != 0 && other.ligature != first.ligature) return -1
            }
            val members = at.map { g[it] }
            val onlyMarks = members.all { it.kind == MARK }
            val joined = !onlyMarks && !(first.kind == BASE && members.drop(1).all { it.kind == MARK })
            if (joined) {
                val id = ++ligatures
                // Marks between and after the letters remember which letter they belong to.
                var before = 0
                var n = 0
                var last = first
                for (k in i until g.size) {
                    val glyph = g[k]
                    if (n < at.size && k == at[n]) {
                        if (n > 0) before += last.parts
                        last = members[n++]
                    } else {
                        if (n == at.size && (last.ligature == 0 || glyph.ligature != last.ligature || glyph.part == 0)) break
                        glyph.part = before + minOf(if (glyph.part == 0) last.parts else glyph.part, last.parts)
                        glyph.ligature = id
                    }
                }
                val parts = members.sumOf { it.parts }
                first.ligature = id
                first.part = 0
                first.parts = parts
            }
            replace(first, u16(table))
            first.multiplied = false
            for (n in at.lastIndex downTo 1) g.removeAt(at[n])
            return at.last() - (at.size - 1) + 1
        }

        // Context, for both tables

        private fun context(table: Int, i: Int, chained: Boolean): Int {
            val byCoverage = u16(table) == 3
            var at = table + 2
            fun list(count: Int) = IntArray(count) { u16(at + 2 * it) }.also { at += 2 * count }
            fun counted(less: Int = 0) = u16(at).let { at += 2; list(it - less) }
            val none = IntArray(0)

            if (byCoverage) {
                if (chained) {
                    val before = counted()
                    val input = counted()
                    val after = counted()
                    return follow(i, before, input, after, at + 2, u16(at), table)
                }
                val glyphs = u16(at)
                val actions = u16(at + 2)
                at += 4
                return follow(i, none, list(glyphs), none, at, actions, table)
            }
            check(u16(table) == 1) { "context format" }
            val index = covered(table + u16(table + 2), g[i].id)
            if (index < 0) return -1
            val set = table + u16(table + 6 + 2 * index)
            for (n in 0 until u16(set)) {
                at = set + u16(set + 2 + 2 * n)
                val next = if (chained) {
                    val before = counted()
                    val input = intArrayOf(g[i].id) + counted(less = 1)
                    val after = counted()
                    follow(i, before, input, after, at + 2, u16(at), null)
                } else {
                    val glyphs = u16(at)
                    val actions = u16(at + 2)
                    at += 4
                    follow(i, none, intArrayOf(g[i].id) + list(glyphs - 1), none, at, actions, null)
                }
                if (next >= 0) return next
            }
            return -1
        }

        /**
         * If the glyphs around [i] match, applies [count] nested lookups. The arrays hold glyphs, or
         * coverage tables relative to [base].
         */
        private fun follow(i: Int, before: IntArray, input: IntArray, after: IntArray, actions: Int, count: Int, base: Int?): Int {
            fun fits(glyph: Glyph, wanted: Int) = if (base == null) glyph.id == wanted else covered(base + wanted, glyph.id) >= 0
            if (!fits(g[i], input[0])) return -1
            val at = arrayListOf(i)
            for (wanted in input.drop(1)) at += seek(at.last(), 1, context = false) { fits(it, wanted) }.also { if (it < 0) return -1 }
            var end = at.last() + 1
            var from = i
            for (wanted in before) from = seek(from, -1, context = true) { fits(it, wanted) }.also { if (it < 0) return -1 }
            from = at.last()
            for (wanted in after) from = seek(from, 1, context = true) { fits(it, wanted) }.also { if (it < 0) return -1 }

            val outer = lookup
            for (n in 0 until count) {
                val which = u16(actions + 4 * n)
                if (which >= at.size || at[which] >= g.size) continue
                val size = g.size
                lookup = rules.lookups[u16(actions + 4 * n + 2)]
                val applied = apply(at[which]) >= 0
                lookup = outer
                val grown = g.size - size
                if (!applied || grown == 0) continue
                end = maxOf(end + grown, at[which])
                if (grown > 0) {
                    for (k in which + 1 until at.size) at[k] += grown
                    for (k in 1..grown) at.add(which + k, at[which] + k)
                } else {
                    repeat(minOf(-grown, at.size - which - 1)) { at.removeAt(which + 1) }
                    for (k in which + 1 until at.size) at[k] += grown
                }
            }
            return end
        }

        // GPOS

        private fun position(table: Int, i: Int): Int {
            if (lookup.type >= 7) return context(table, i, chained = lookup.type == 8)
            val glyph = g[i]
            val index = covered(table + u16(table + 2), glyph.id)
            if (index < 0) return -1
            return when (lookup.type) {
                1 -> {
                    val format = u16(table + 4)
                    move(glyph, format, table + if (u16(table) == 1) 6 else 8 + 2 * Integer.bitCount(format) * index)
                    i + 1
                }
                2 -> pair(table, index, i)
                3 -> cursive(table, index, i)
                4 -> {
                    var on = i
                    do on = previous(on, 8) while (on >= 0 && !isStart(on) && covered(table + u16(table + 4), g[on].id) < 0)
                    if (on < 0) return -1
                    val base = covered(table + u16(table + 4), g[on].id)
                    if (base < 0) -1 else attach(table, index, i, on, table + u16(table + 10), base)
                }
                5 -> {
                    val on = previous(i, 8)
                    if (on < 0) return -1
                    val base = covered(table + u16(table + 4), g[on].id)
                    if (base < 0) return -1
                    val ligatures = table + u16(table + 10)
                    val ligature = ligatures + u16(ligatures + 2 + 2 * base)
                    val parts = u16(ligature)
                    val own = glyph.ligature != 0 && glyph.ligature == g[on].ligature && glyph.part > 0
                    attach(table, index, i, on, ligature, if (own) minOf(parts, glyph.part) - 1 else parts - 1)
                }
                6 -> {
                    val on = previous(i, lookup.flag and 0xE.inv())
                    if (on < 0 || g[on].kind != MARK) return -1
                    val other = g[on]
                    val together = if (glyph.ligature == other.ligature) glyph.ligature == 0 || glyph.part == other.part
                    else glyph.ligature > 0 && glyph.part == 0 || other.ligature > 0 && other.part == 0
                    val base = covered(table + u16(table + 4), other.id)
                    if (!together || base < 0) -1 else attach(table, index, i, on, table + u16(table + 10), base)
                }
                else -> error("GPOS type ${lookup.type}")
            }
        }

        private fun previous(i: Int, flag: Int): Int {
            val outer = lookup
            lookup = Lookup(0, flag, outer.markSet, outer.subtables, outer.starts)
            return seek(i, -1, context = false) { !it.hidden }.also { lookup = outer }
        }

        /** Marks go on the first of several glyphs that were made from one. */
        private fun isStart(i: Int): Boolean {
            val glyph = g[i]
            if (!glyph.multiplied || glyph.part == 0 || i == 0) return true
            val before = g[i - 1]
            return before.kind == MARK || !before.multiplied || before.ligature != glyph.ligature || glyph.part != before.part + 1
        }

        private fun move(glyph: Glyph, format: Int, record: Int) {
            var at = record
            if (format and 1 != 0) { glyph.x += s16(at); at += 2 }
            if (format and 2 != 0) { glyph.y += s16(at); at += 2 }
            if (format and 4 != 0) glyph.advance += s16(at)
        }

        private fun pair(table: Int, index: Int, i: Int): Int {
            val next = seek(i, 1, context = false) { !it.hidden }
            if (next < 0) return -1
            val format1 = u16(table + 4)
            val format2 = u16(table + 6)
            val size1 = 2 * Integer.bitCount(format1)
            val size = size1 + 2 * Integer.bitCount(format2)
            var record = -1
            if (u16(table) == 1) {
                val set = table + u16(table + 10 + 2 * index)
                for (n in 0 until u16(set)) {
                    val at = set + 2 + n * (2 + size)
                    if (u16(at) == g[next].id) { record = at + 2; break }
                }
            } else {
                val class1 = classOf(table + u16(table + 8), g[i].id)
                val class2 = classOf(table + u16(table + 10), g[next].id)
                record = table + 16 + (class1 * u16(table + 14) + class2) * size
            }
            if (record < 0) return -1
            move(g[i], format1, record)
            move(g[next], format2, record + size1)
            return if (format2 != 0) next + 1 else next
        }

        private fun attach(table: Int, mark: Int, i: Int, on: Int, anchors: Int, row: Int): Int {
            val marks = table + u16(table + 8)
            val offset = u16(anchors + 2 + 2 * (row * u16(table + 6) + u16(marks + 2 + 4 * mark)))
            if (offset == 0) return -1
            val from = marks + u16(marks + 4 + 4 * mark)
            val to = anchors + offset
            val glyph = g[i]
            glyph.x = s16(to + 2) - s16(from + 2)
            glyph.y = s16(to + 4) - s16(from + 4)
            glyph.chain = on - i
            glyph.cursive = false
            return i + 1
        }

        private fun cursive(table: Int, index: Int, i: Int): Int {
            val entry = u16(table + 6 + 4 * index)
            if (entry == 0) return -1
            val before = seek(i, -1, context = false) { !it.hidden }
            val other = if (before < 0) -1 else covered(table + u16(table + 2), g[before].id)
            val exit = if (other < 0) 0 else u16(table + 8 + 4 * other)
            if (exit == 0) return -1
            val previous = g[before]
            val glyph = g[i]
            if (rtl) {
                val d = s16(table + exit + 2) + previous.x
                previous.advance -= d
                previous.x -= d
                glyph.advance = s16(table + entry + 2) + glyph.x
            } else {
                previous.advance = s16(table + exit + 2) + previous.x
                val d = s16(table + entry + 2) + glyph.x
                glyph.advance -= d
                glyph.x -= d
            }
            val rise = s16(table + entry + 4) - s16(table + exit + 4)
            // The flag says that the last letter stands on the baseline, not the first.
            val (child, parent) = if (lookup.flag and 1 != 0) before to i else i to before
            turn(child, parent)
            g[child].cursive = true
            g[child].chain = parent - child
            g[child].y = if (child == before) rise else -rise
            if (g[parent].chain == child - parent) { g[parent].chain = 0; g[parent].y = 0 }
            return i + 1
        }

        /** Makes a glyph that already hangs on another carry that one instead. */
        private fun turn(i: Int, newParent: Int) {
            val chain = g[i].chain
            if (chain == 0 || !g[i].cursive) return
            g[i].chain = 0
            val j = i + chain
            if (j == newParent) return
            turn(j, newParent)
            g[j].y = -g[i].y
            g[j].chain = -chain
            g[j].cursive = true
        }

        /** Adds the position of the glyph that [first] hangs on. A loop, because a chain can be as long as the text. */
        private fun hang(first: Int) {
            val chain = ArrayList<Int>()
            val on = ArrayList<Int>()
            var i = first
            while (g[i].chain != 0) {
                chain += i
                val next = i + g[i].chain
                g[i].chain = 0
                on += next
                i = next
            }
            for (n in chain.indices.reversed()) attachTo(chain[n], on[n])
        }

        private fun attachTo(i: Int, j: Int) {
            val glyph = g[i]
            glyph.y += g[j].y
            if (glyph.cursive) return
            glyph.x += g[j].x
            if (rtl) for (k in j + 1..i) glyph.x += g[k].advance
            else for (k in j until i) glyph.x -= g[k].advance
        }

        // Characters

        /** Composed where the font has the character, with marks in the order the fonts expect. */
        private fun characters(word: String): List<Int> {
            val composed = Normalizer.normalize(word, Normalizer.Form.NFC).codePoints().toArray()
            val chars = (if (composed.all { font.glyph(it) != 0 }) composed else word.codePoints().toArray()).toMutableList()
            var i = 0
            while (i < chars.size) {
                val from = i
                while (i < chars.size && order(chars[i]) != 0) i++
                if (i - from > 1) chars.subList(from, i).sortBy(::order)
                i++
            }
            return chars
        }

        /** Combining class, except that shadda and marks that belong to the letter come before vowels. */
        private fun order(c: Int): Int = when (c) {
            0x0655, 0x06E3 -> 1
            0x0654, 0x0658, 0x06DC, 0x06E7, 0x06E8 -> 2
            0x0651 -> 26
            else -> UCharacter.getCombiningClass(c)
        }

        private fun reverseLetters(chars: List<Int>): List<Int> {
            val letters = mutableListOf<MutableList<Int>>()
            for (c in chars) if (letters.isNotEmpty() && order(c) != 0) letters.last() += c else letters += mutableListOf(c)
            return letters.asReversed().flatten()
        }

        private fun scriptTag(chars: List<Int>): String {
            for (c in chars) when (Character.UnicodeScript.of(c)) {
                Character.UnicodeScript.LATIN -> return "latn"
                Character.UnicodeScript.GREEK -> return "grek"
                Character.UnicodeScript.CYRILLIC -> return "cyrl"
                else -> Unit
            }
            return "DFLT"
        }

        /** Chooses the joined form of each Arabic letter. */
        private fun join() {
            var last: Glyph? = null // null also after a letter that joins nothing on its left
            for (glyph in g) {
                val type = UCharacter.getIntPropertyValue(glyph.char, UProperty.JOINING_TYPE)
                if (type == UCharacter.JoiningType.TRANSPARENT) continue
                val left = type == UCharacter.JoiningType.DUAL_JOINING || type == UCharacter.JoiningType.JOIN_CAUSING ||
                    type == UCharacter.JoiningType.LEFT_JOINING
                val right = left && type != UCharacter.JoiningType.LEFT_JOINING || type == UCharacter.JoiningType.RIGHT_JOINING
                glyph.form = if (left || right) ISOLATED else ANY
                if (right && last != null) {
                    last.form = if (last.form == FINAL) MEDIAL else INITIAL
                    glyph.form = FINAL
                }
                last = glyph.takeIf { left }
            }
        }
    }
}
