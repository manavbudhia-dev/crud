package com.papervault.scanner.smart

import com.papervault.scanner.ui.scan.DocDetector
import kotlin.math.max

/**
 * Decides which icon boxes have been marked (filled in, crossed out, ticked) on a flattened page.
 *
 * Ink = fraction of dark pixels inside each box (inset so the printed outline is ignored).
 * A box is marked when its ink clearly exceeds what an unmarked box holds: the calibrated
 * baseline if known, otherwise the median of the other boxes on the same page (unmarked icons
 * look alike, a marked one stands out). Pure Kotlin; unit-tested.
 */
object MarkDetector {

    data class SlotReading(val slot: IconSlot, val ink: Float, val marked: Boolean)

    const val MIN_DELTA = 0.06f

    fun read(luma: IntArray, w: Int, h: Int, slots: List<IconSlot>): List<SlotReading> {
        if (slots.isEmpty()) return emptyList()
        val threshold = stripThreshold(luma, w, h, slots)
        val inks = slots.map { ink(luma, w, h, it.rect.inset(0.14f), threshold) }
        val sorted = inks.sorted()
        val median = sorted[sorted.size / 2]
        // Lower quartile is a safer "unmarked" reference when many icons are marked.
        val reference = if (slots.size >= 4) sorted[sorted.size / 4] else sorted.first()
        return slots.mapIndexed { i, s ->
            val ink = inks[i]
            val marked = if (s.baselineInk != null) {
                ink - s.baselineInk > MIN_DELTA && ink > s.baselineInk * 1.6f
            } else {
                val ref = if (slots.size >= 3) minOf(median, reference + 0.02f) else reference
                ink - ref > max(MIN_DELTA, ref * 0.6f) && ink > ref * 1.6f
            }
            SlotReading(s, ink, marked)
        }
    }

    fun ink(luma: IntArray, w: Int, h: Int, r: NormRect, threshold: Int): Float {
        val x0 = (r.left * w).toInt().coerceIn(0, w - 1); val x1 = (r.right * w).toInt().coerceIn(x0 + 1, w)
        val y0 = (r.top * h).toInt().coerceIn(0, h - 1); val y1 = (r.bottom * h).toInt().coerceIn(y0 + 1, h)
        var dark = 0; var n = 0
        for (y in y0 until y1) for (x in x0 until x1) { if (luma[y * w + x] < threshold) dark++; n++ }
        return if (n == 0) 0f else dark.toFloat() / n
    }

    /** Otsu over the strip that holds the icons, clamped so a blank strip doesn't call paper "ink". */
    private fun stripThreshold(luma: IntArray, w: Int, h: Int, slots: List<IconSlot>): Int {
        val top = (slots.minOf { it.rect.top } * h).toInt().coerceIn(0, h - 1)
        val bottom = (slots.maxOf { it.rect.bottom } * h).toInt().coerceIn(top + 1, h)
        val strip = IntArray((bottom - top) * w) { luma[top * w + it] }
        return DocDetector.otsu(strip).coerceIn(70, 150)
    }
}
