package com.papervault.scanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.papervault.scanner.smart.HttpTransport
import com.papervault.scanner.smart.IconSlot
import com.papervault.scanner.smart.IntegrationException
import com.papervault.scanner.smart.MarkDetector
import com.papervault.scanner.smart.NormRect
import com.papervault.scanner.smart.Note
import com.papervault.scanner.smart.NoteBlock
import com.papervault.scanner.smart.NotionClient
import com.papervault.scanner.smart.SmartAction
import com.papervault.scanner.smart.SmartHub
import com.papervault.scanner.smart.SmartProfile
import com.papervault.scanner.smart.SmartSettings
import com.papervault.scanner.smart.SmartTemplate
import com.papervault.scanner.smart.TodoistClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SmartIntegrationsTest {

    private class Recorder(val code: Int = 200, val response: String = "{}") : HttpTransport {
        val calls = ArrayList<Triple<String, Map<String, String>, String>>()
        override fun post(url: String, headers: Map<String, String>, body: String): Pair<Int, String> { calls += Triple(url, headers, body); return code to response }
    }

    @Test fun todoistUsesQuickAddWithPriority() {
        val http = Recorder()
        val n = TodoistClient("tok123", http).addTasks(listOf("Buy milk", "Call mom p2"), important = true, note = "From scan")
        assertEquals(2, n)
        val (url, headers, body) = http.calls[0]
        assertEquals("https://api.todoist.com/api/v1/tasks/quick", url)
        assertEquals("Bearer tok123", headers["Authorization"])
        assertEquals("Buy milk p1", JSONObject(body).getString("text"))
        assertEquals("From scan", JSONObject(body).getString("note"))
        assertEquals("existing priority is kept", "Call mom p2", JSONObject(http.calls[1].third).getString("text"))
    }

    @Test(expected = IntegrationException::class)
    fun todoistBadTokenIsExplained() { TodoistClient("bad", Recorder(401)).addTasks(listOf("x"), false) }

    @Test fun notionPayloadShapeAndLimits() {
        val note = Note("Lecture", listOf(NoteBlock.Heading("Key points"), NoteBlock.Bullet("steel → railways"), NoteBlock.Todo("revise", false), NoteBlock.Paragraph("x".repeat(4500))))
        val p = NotionClient.payload("0123456789abcdef0123456789abcdef", note, important = true, extra = null)
        assertEquals("page_id", p.getJSONObject("parent").getString("type"))
        assertEquals("⭐ Lecture", p.getJSONObject("properties").getJSONObject("title").getJSONArray("title").getJSONObject(0).getJSONObject("text").getString("content"))
        val children = p.getJSONArray("children")
        val types = (0 until children.length()).map { children.getJSONObject(it).getString("type") }
        assertEquals(listOf("heading_2", "bulleted_list_item", "to_do", "paragraph", "paragraph", "paragraph"), types)
        assertTrue((0 until children.length()).all { i ->
            val b = children.getJSONObject(i); b.getJSONObject(b.getString("type")).getJSONArray("rich_text").getJSONObject(0).getJSONObject("text").getString("content").length <= 2000
        })
        val many = NotionClient.payload("0123456789abcdef0123456789abcdef", Note("t", List(150) { NoteBlock.Bullet("i$it") }), false, null)
        assertEquals(100, many.getJSONArray("children").length())
    }

    @Test fun notionHeadersAndErrors() {
        val http = Recorder(200, """{"url":"https://www.notion.so/abc"}""")
        assertEquals("https://www.notion.so/abc", NotionClient("sec", http).createPage("0123456789abcdef0123456789abcdef", Note("t", emptyList()), false))
        assertEquals("2026-03-11", http.calls[0].second["Notion-Version"])
        assertEquals("https://api.notion.com/v1/pages", http.calls[0].first)
        val e = runCatching { NotionClient("sec", Recorder(404)).createPage("0123456789abcdef0123456789abcdef", Note("t", emptyList()), false) }.exceptionOrNull()
        assertTrue(e is IntegrationException && e.message!!.contains("Connections"))
    }

    @Test fun parsesNotionLinks() {
        assertEquals("1a2b3c4d5e6f7a8b9c0d1e2f3a4b5c6d", NotionClient.parsePageId("https://www.notion.so/My-Notes-1a2b3c4d5e6f7a8b9c0d1e2f3a4b5c6d?pvs=4"))
        assertEquals("1a2b3c4d5e6f7a8b9c0d1e2f3a4b5c6d", NotionClient.parsePageId("1a2b3c4d-5e6f-7a8b-9c0d-1e2f3a4b5c6d"))
        assertNull(NotionClient.parsePageId("https://example.com/page"))
    }

    @Test fun profilesRoundTrip() {
        val p = SmartProfile("id1", "My notebook", listOf(IconSlot(NormRect(0.1f, 0.9f, 0.18f, 0.96f), SmartAction.NOTION, 0.042f), IconSlot(NormRect(0.2f, 0.9f, 0.28f, 0.96f), SmartAction.EMAIL)))
        val back = SmartSettings.profilesFromJson(SmartSettings.profilesToJson(listOf(p))).single()
        assertEquals(p.name, back.name)
        assertEquals(SmartAction.NOTION, back.slots[0].action)
        assertEquals(0.042f, back.slots[0].baselineInk!!, 1e-6f)
        assertNull(back.slots[1].baselineInk)
    }

    /** Draw the printable template, mark two icons by hand-style shading, and detect them. */
    @Test fun templateEndToEnd() {
        val scale = 2f
        val bmp = Bitmap.createBitmap((SmartTemplate.PAGE_W * scale).toInt(), (SmartTemplate.PAGE_H * scale).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); c.scale(scale, scale)
        SmartTemplate.draw(c)
        val profile = SmartTemplate.profile()
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(25, 30, 60); strokeWidth = 3f; style = Paint.Style.STROKE }
        fun scribble(slot: Int) {
            val r = profile.slots[slot].rect
            var y = r.top * SmartTemplate.PAGE_H + 6
            while (y < r.bottom * SmartTemplate.PAGE_H - 6) { c.drawLine(r.left * SmartTemplate.PAGE_W + 6, y, r.right * SmartTemplate.PAGE_W - 6, y + 2, pen); y += 3.5f }
        }
        val important = profile.slots.indexOfFirst { it.action == SmartAction.IMPORTANT }
        val notion = profile.slots.indexOfFirst { it.action == SmartAction.NOTION }
        scribble(important); scribble(notion)
        val (luma, w, h) = SmartHub.luma(bmp)
        val marked = MarkDetector.read(luma, w, h, profile.slots).filter { it.marked }.map { it.slot.action }.toSet()
        assertEquals(setOf(SmartAction.IMPORTANT, SmartAction.NOTION), marked)

        val clean = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { scale(scale, scale); SmartTemplate.draw(this) } }
        val (l2, w2, h2) = SmartHub.luma(clean)
        assertTrue("a blank template page must trigger nothing", MarkDetector.read(l2, w2, h2, profile.slots).none { it.marked })
    }
}
