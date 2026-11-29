package com.papervault.scanner.smart

import com.papervault.scanner.ui.scan.DocDetector
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds a row of printed icon boxes near the bottom of a blank, flattened page (calibration).
 * Ink components (box outline + glyph) are merged by overlap, filtered to roughly-square,
 * similar-sized boxes that share a row, and returned left to right. Pure Kotlin; unit-tested.
 */
object IconStripFinder {

    fun find(luma: IntArray, w: Int, h: Int, searchFromY: Float = 0.6f): List<NormRect> {
        val y0 = (h * searchFromY).toInt()
        val t = DocDetector.otsu(IntArray((h - y0) * w) { luma[y0 * w + it] }).coerceIn(70, 170)
        val boxes = components(luma, w, h, y0, t)
            .map { it.copyOf() }
            .let(::mergeOverlapping)
            .filter { b ->
                val bw = b[2] - b[0] + 1; val bh = b[3] - b[1] + 1
                bw >= w * 0.035f && bw <= w * 0.2f && bh.toFloat() / bw in 0.6f..1.6f
            }
        if (boxes.isEmpty()) return emptyList()
        // Keep the largest group of similar size on the same row.
        val sizes = boxes.map { it[2] - it[0] }.sorted()
        val typical = sizes[sizes.size / 2]
        val similar = boxes.filter { abs((it[2] - it[0]) - typical) <= typical * 0.4f }
        val rowY = similar.map { (it[1] + it[3]) / 2 }.sorted().let { it[it.size / 2] }
        val row = similar.filter { abs((it[1] + it[3]) / 2 - rowY) <= typical * 0.6f }.sortedBy { it[0] }
        return if (row.size < 2) emptyList() else row.map { NormRect(it[0].toFloat() / w, it[1].toFloat() / h, (it[2] + 1f) / w, (it[3] + 1f) / h) }
    }

    /** Bounding boxes [x0,y0,x1,y1] of 8-connected dark components below [yStart]. */
    private fun components(luma: IntArray, w: Int, h: Int, yStart: Int, t: Int): List<IntArray> {
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val out = ArrayList<IntArray>()
        for (start in yStart * w until w * h) {
            if (seen[start] || luma[start] >= t) continue
            var sp = 0; stack[sp++] = start; seen[start] = true
            var minX = w; var minY = h; var maxX = 0; var maxY = 0; var count = 0
            while (sp > 0) {
                val i = stack[--sp]; count++
                val x = i % w; val y = i / w
                minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx; val ny = y + dy
                    if (nx < 0 || ny < yStart || nx >= w || ny >= h) continue
                    val j = ny * w + nx
                    if (!seen[j] && luma[j] < t) { seen[j] = true; stack[sp++] = j }
                }
            }
            if (count >= 6) out += intArrayOf(minX, minY, maxX, maxY)
        }
        return out
    }

    private fun mergeOverlapping(input: List<IntArray>): List<IntArray> {
        val boxes = input.toMutableList()
        var merged = true
        while (merged) {
            merged = false
            loop@ for (i in boxes.indices) for (j in i + 1 until boxes.size) {
                val a = boxes[i]; val b = boxes[j]
                if (a[0] <= b[2] && b[0] <= a[2] && a[1] <= b[3] && b[1] <= a[3]) {
                    boxes[i] = intArrayOf(min(a[0], b[0]), min(a[1], b[1]), max(a[2], b[2]), max(a[3], b[3]))
                    boxes.removeAt(j); merged = true; break@loop
                }
            }
        }
        return boxes
    }
}
