package com.papervault.scanner.smart

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File

/**
 * Printable PaperVault smart page (A4) with its own icon row. Because the layout is known,
 * pages printed from it need no calibration. Icons are original simple line drawings.
 */
object SmartTemplate {
    const val PROFILE_ID = "papervault-template"

    internal const val PAGE_W = 595f
    internal const val PAGE_H = 842f
    private const val ICON = 38f
    private const val TOP = 768f
    private const val MARGIN = 44f

    private val defaults = listOf(SmartAction.EMAIL, SmartAction.TODOIST, SmartAction.IMPORTANT, SmartAction.NOTE, SmartAction.NOTION, SmartAction.VAULT)

    private fun boxes(): List<RectF> {
        val n = defaults.size
        val gap = (PAGE_W - 2 * MARGIN - n * ICON) / (n - 1)
        return (0 until n).map { i -> val l = MARGIN + i * (ICON + gap); RectF(l, TOP, l + ICON, TOP + ICON) }
    }

    fun profile() = SmartProfile(
        PROFILE_ID, "PaperVault smart page",
        boxes().mapIndexed { i, r -> IconSlot(NormRect(r.left / PAGE_W, r.top / PAGE_H, r.right / PAGE_W, r.bottom / PAGE_H), defaults[i]) },
    )

    /** Writes [pages] blank ruled smart pages to [out]. */
    fun writePdf(out: File, pages: Int = 10) {
        val doc = PdfDocument()
        try {
            repeat(pages) { p ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W.toInt(), PAGE_H.toInt(), p + 1).create())
                draw(page.canvas)
                doc.finishPage(page)
            }
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    /** Draws one template page in PDF points (595 × 842). */
    internal fun draw(c: Canvas) {
        c.drawColor(Color.WHITE)
        val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(205, 210, 220); strokeWidth = 0.6f }
        val faint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(150, 156, 170); textSize = 7f }
        c.drawText("DATE  ____ / ____ / ________", MARGIN, 44f, faint)
        var y = 72f
        while (y < TOP - 26f) { c.drawLine(MARGIN, y, PAGE_W - MARGIN, y, rule); y += 24f }
        val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.1f; color = Color.rgb(120, 126, 140) }
        val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f; color = Color.rgb(140, 146, 160); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(140, 146, 160); textSize = 6.5f; textAlign = Paint.Align.CENTER }
        val names = listOf("EMAIL", "TASKS", "IMPORTANT", "NOTE", "NOTION", "VAULT")
        c.drawText("Fill in or cross out an icon, then scan with PaperVault", PAGE_W / 2, TOP - 10f, label)
        boxes().forEachIndexed { i, r ->
            c.drawRoundRect(r, 7f, 7f, box)
            val g = RectF(r.left + 11f, r.top + 11f, r.right - 11f, r.bottom - 11f)
            when (i) {
                0 -> rocket(c, g, glyph); 1 -> checklist(c, g, glyph); 2 -> star(c, g, glyph)
                3 -> pencil(c, g, glyph); 4 -> letterN(c, g, glyph); 5 -> lock(c, g, glyph)
            }
            c.drawText(names[i], r.centerX(), r.bottom + 9f, label)
        }
    }

    private fun rocket(c: Canvas, r: RectF, p: Paint) {
        val cx = r.centerX(); val w = r.width()
        c.drawPath(Path().apply {
            moveTo(cx, r.top); quadTo(cx + w * 0.32f, r.top + w * 0.35f, cx + w * 0.2f, r.bottom - w * 0.2f)
            lineTo(cx - w * 0.2f, r.bottom - w * 0.2f); quadTo(cx - w * 0.32f, r.top + w * 0.35f, cx, r.top); close()
        }, p)
        c.drawCircle(cx, r.top + w * 0.38f, w * 0.08f, p)
        c.drawLine(cx - w * 0.2f, r.bottom - w * 0.3f, cx - w * 0.38f, r.bottom, p)
        c.drawLine(cx + w * 0.2f, r.bottom - w * 0.3f, cx + w * 0.38f, r.bottom, p)
    }

    private fun checklist(c: Canvas, r: RectF, p: Paint) {
        val h = r.height() / 3
        for (i in 0..2) {
            val y = r.top + h * i + h / 2
            c.drawRect(r.left, y - h * 0.25f, r.left + h * 0.5f, y + h * 0.25f, p)
            c.drawLine(r.left + h * 0.8f, y, r.right, y, p)
        }
    }

    private fun star(c: Canvas, r: RectF, p: Paint) {
        val cx = r.centerX(); val cy = r.centerY() + r.height() * 0.05f
        val outer = r.width() / 2; val inner = outer * 0.42f
        c.drawPath(Path().apply {
            for (k in 0 until 10) {
                val rad = if (k % 2 == 0) outer else inner
                val a = Math.toRadians(-90.0 + k * 36.0)
                val x = cx + (rad * Math.cos(a)).toFloat(); val y = cy + (rad * Math.sin(a)).toFloat()
                if (k == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }, p)
    }

    private fun pencil(c: Canvas, r: RectF, p: Paint) {
        c.drawPath(Path().apply {
            moveTo(r.left, r.bottom); lineTo(r.left + r.width() * 0.15f, r.bottom - r.height() * 0.4f)
            lineTo(r.right - r.width() * 0.2f, r.top); lineTo(r.right, r.top + r.height() * 0.2f)
            lineTo(r.left + r.width() * 0.4f, r.bottom - r.height() * 0.15f); close()
        }, p)
    }

    private fun letterN(c: Canvas, r: RectF, p: Paint) {
        c.drawRect(r, p)
        val i = r.width() * 0.25f
        c.drawPath(Path().apply {
            moveTo(r.left + i, r.bottom - i); lineTo(r.left + i, r.top + i); lineTo(r.right - i, r.bottom - i); lineTo(r.right - i, r.top + i)
        }, p)
    }

    private fun lock(c: Canvas, r: RectF, p: Paint) {
        val body = RectF(r.left + r.width() * 0.1f, r.top + r.height() * 0.42f, r.right - r.width() * 0.1f, r.bottom)
        c.drawRoundRect(body, 2f, 2f, p)
        c.drawArc(RectF(r.left + r.width() * 0.25f, r.top, r.right - r.width() * 0.25f, r.top + r.height() * 0.84f), 180f, 180f, false, p)
    }
}
