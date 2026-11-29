package com.papervault.scanner

import com.papervault.scanner.smart.IconSlot
import com.papervault.scanner.smart.IconStripFinder
import com.papervault.scanner.smart.MarkDetector
import com.papervault.scanner.smart.NoteBlock
import com.papervault.scanner.smart.NoteFormatter
import com.papervault.scanner.smart.SmartAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SmartPageTest {
    private val w = 700; private val h = 990

    /** Ruled page with 7 outlined icon boxes along the bottom; [filled] boxes are shaded in, [crossed] get an X. */
    private fun page(filled: Set<Int> = emptySet(), crossed: Set<Int> = emptySet(), seed: Int = 1): IntArray {
        val r = Random(seed)
        val px = IntArray(w * h) { 236 + r.nextInt(-12, 12) }
        fun dot(x: Int, y: Int, v: Int = 40) { if (x in 0 until w && y in 0 until h) px[y * w + x] = v + r.nextInt(-10, 10) }
        for (y in 60 until 800 step 28) for (x in 40 until w - 40) if (x % 3 != 0) px[y * w + x] = 200   // light ruling
        for (y in 100 until 300 step 28) for (x in 60 until 400) if (r.nextFloat() < 0.15f) dot(x, y - 6)  // some handwriting
        val size = 58; val gap = 32; val left = 40; val top = 880
        for (i in 0 until 7) {
            val x0 = left + i * (size + gap); val y0 = top
            for (k in 0 until size) { dot(x0 + k, y0, 110); dot(x0 + k, y0 + size, 110); dot(x0, y0 + k, 110); dot(x0 + size, y0 + k, 110) }
            for (k in 16 until 42) { dot(x0 + k, y0 + 29, 130); dot(x0 + 29, y0 + k, 130) }   // faint icon glyph
            if (i in filled) for (yy in y0 + 6 until y0 + size - 6) for (xx in x0 + 6 until x0 + size - 6) if (r.nextFloat() < 0.75f) dot(xx, yy, 35)
            if (i in crossed) for (k in 8 until size - 8) for (t in -2..2) { dot(x0 + k + t, y0 + k, 30); dot(x0 + k + t, y0 + size - k, 30) }
        }
        return px
    }

    @Test fun findsSevenIconBoxesLeftToRight() {
        val boxes = IconStripFinder.find(page(), w, h)
        assertEquals(7, boxes.size)
        assertTrue(boxes.zipWithNext().all { (a, b) -> a.left < b.left })
        assertTrue(boxes.all { it.top > 0.85f && it.width > 0.07f && it.width < 0.1f })
    }

    @Test fun detectsFilledAndCrossedIcons() {
        val slots = IconStripFinder.find(page(), w, h).mapIndexed { i, r -> IconSlot(r, SmartAction.entries[i % 6]) }
        val readings = MarkDetector.read(page(filled = setOf(0), crossed = setOf(4), seed = 2), w, h, slots)
        assertEquals(listOf(0, 4), readings.withIndex().filter { it.value.marked }.map { it.index })
    }

    @Test fun nothingMarkedOnCleanPage() {
        val slots = IconStripFinder.find(page(), w, h).map { IconSlot(it, SmartAction.EMAIL) }
        assertTrue(MarkDetector.read(page(seed = 5), w, h, slots).none { it.marked })
    }

    @Test fun calibratedBaselineHandlesManyMarks() {
        val blank = page()
        val rects = IconStripFinder.find(blank, w, h)
        val threshold = 120
        val slots = rects.map { IconSlot(it, SmartAction.EMAIL, MarkDetector.ink(blank, w, h, it.inset(0.14f), threshold)) }
        val readings = MarkDetector.read(page(filled = setOf(0, 1, 2, 3, 5), seed = 9), w, h, slots)
        assertEquals(listOf(0, 1, 2, 3, 5), readings.withIndex().filter { it.value.marked }.map { it.index })
    }

    @Test fun formatsHandwrittenNote() {
        val note = NoteFormatter.format(
            listOf("Power", "Industry", "steel -> essential for", "transportation -> railways, canals", "TODO:", "- buy notebook", "[x] revise chapter 3", "[ ] practice map work"),
        )
        assertEquals("Power", note.title)
        assertTrue(note.blocks.any { it is NoteBlock.Heading && it.text == "TODO" })
        assertTrue(note.blocks.any { it is NoteBlock.Bullet && it.text == "buy notebook" })
        assertTrue(note.blocks.contains(NoteBlock.Todo("revise chapter 3", true)))
        assertTrue(note.blocks.contains(NoteBlock.Todo("practice map work", false)))
        assertTrue("arrows normalised: ${note.blocks}", note.blocks.any { it is NoteBlock.Paragraph && it.text.contains("steel → essential for transportation → railways") })
    }

    @Test fun tasksPreferListItemsAndSkipDone() {
        val note = NoteFormatter.format(listOf("Groceries", "- milk", "- eggs", "[x] bread", "[ ] rice"))
        assertEquals(listOf("milk", "eggs", "rice"), NoteFormatter.tasks(note))
    }

    @Test fun tasksFallBackToLines() {
        val note = NoteFormatter.format(listOf("Weekend", "Call plumber", "Pay electricity bill"))
        assertEquals(listOf("Call plumber", "Pay electricity bill"), NoteFormatter.tasks(note))
    }
}
