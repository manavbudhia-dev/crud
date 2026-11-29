package com.papervault.scanner.smart

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Properties

class IntegrationException(message: String) : Exception(message)

/** Minimal HTTP seam so the API clients can be tested without the network. */
fun interface HttpTransport {
    /** Returns (status code, response body). */
    fun post(url: String, headers: Map<String, String>, body: String): Pair<Int, String>

    companion object {
        val Default = HttpTransport { url, headers, body ->
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"; c.doOutput = true
                c.connectTimeout = 15_000; c.readTimeout = 30_000
                headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                c.outputStream.use { it.write(body.toByteArray()) }
                val code = c.responseCode
                val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                code to text
            } finally {
                c.disconnect()
            }
        }
    }
}

/** Todoist API v1. Uses Quick Add so "p1", "#Project", "tomorrow" in a line are understood. */
class TodoistClient(private val token: String, private val http: HttpTransport = HttpTransport.Default) {

    /** Adds each line as a task; [important] appends Todoist's "p1" (urgent). Returns how many were added. */
    fun addTasks(lines: List<String>, important: Boolean, note: String? = null): Int {
        var added = 0
        for (line in lines.take(MAX_TASKS)) {
            val text = line.take(500) + if (important && !Regex("""\bp[1-4]\b""").containsMatchIn(line)) " p1" else ""
            val body = JSONObject().put("text", text).apply { note?.let { put("note", it) } }.toString()
            val (code, resp) = http.post(QUICK_ADD, headers(), body)
            when (code) {
                in 200..299 -> added++
                401, 403 -> throw IntegrationException("Todoist rejected the token. Paste a fresh one from Todoist → Settings → Integrations → Developer.")
                else -> throw IntegrationException("Todoist error $code: ${resp.take(160)}")
            }
        }
        return added
    }

    private fun headers() = mapOf("Authorization" to "Bearer $token", "Content-Type" to "application/json")

    companion object {
        const val QUICK_ADD = "https://api.todoist.com/api/v1/tasks/quick"
        const val MAX_TASKS = 50
    }
}

/** Notion: creates a child page under a page the integration has been shared with. */
class NotionClient(private val token: String, private val http: HttpTransport = HttpTransport.Default) {

    /** Returns the new page's URL. */
    fun createPage(parentPageId: String, note: Note, important: Boolean, extra: String? = null): String {
        val (code, resp) = http.post(PAGES, headers(), payload(parentPageId, note, important, extra).toString())
        return when (code) {
            in 200..299 -> runCatching { JSONObject(resp).optString("url") }.getOrDefault("")
            401 -> throw IntegrationException("Notion rejected the token. Check the internal integration secret.")
            404 -> throw IntegrationException("Notion can't see the parent page. Open it in Notion → ••• → Connections → add your integration.")
            else -> throw IntegrationException("Notion error $code: ${resp.take(160)}")
        }
    }

    private fun headers() = mapOf("Authorization" to "Bearer $token", "Notion-Version" to VERSION, "Content-Type" to "application/json")

    companion object {
        const val PAGES = "https://api.notion.com/v1/pages"
        const val VERSION = "2026-03-11"
        private const val MAX_BLOCKS = 100
        private const val MAX_TEXT = 2000

        fun payload(parentPageId: String, note: Note, important: Boolean, extra: String?): JSONObject {
            val title = (if (important) "⭐ " else "") + note.title
            val blocks = JSONArray()
            fun add(type: String, text: String, configure: JSONObject.() -> Unit = {}) {
                text.chunked(MAX_TEXT).forEach { chunk ->
                    if (blocks.length() >= MAX_BLOCKS) return
                    blocks.put(JSONObject().put("object", "block").put("type", type).put(type, JSONObject().put("rich_text", rich(chunk)).apply(configure)))
                }
            }
            note.blocks.forEach {
                when (it) {
                    is NoteBlock.Heading -> add("heading_2", it.text)
                    is NoteBlock.Paragraph -> add("paragraph", it.text)
                    is NoteBlock.Bullet -> add("bulleted_list_item", it.text)
                    is NoteBlock.Todo -> add("to_do", it.text) { put("checked", it.checked) }
                }
            }
            extra?.let { add("paragraph", it) }
            return JSONObject()
                .put("parent", JSONObject().put("type", "page_id").put("page_id", parentPageId))
                .put("properties", JSONObject().put("title", JSONObject().put("title", rich(title.take(MAX_TEXT)))))
                .put("children", blocks)
        }

        private fun rich(text: String) = JSONArray().put(JSONObject().put("type", "text").put("text", JSONObject().put("content", text.ifEmpty { " " })))

        /** Accepts a raw ID or any Notion page URL; returns the 32-hex ID or null. */
        fun parsePageId(input: String): String? =
            Regex("""([0-9a-fA-F]{32})(?:[?#].*)?$""").find(input.replace("-", "").trim())?.groupValues?.get(1)?.lowercase()
    }
}

data class SmtpConfig(val host: String, val port: Int, val username: String, val from: String, val to: String)

/** Sends mail over SMTP (e.g. Gmail with an App Password) — fully automatic, no tap needed. */
object MailSender {
    fun send(cfg: SmtpConfig, password: String, subject: String, body: String, attachment: File?, attachmentName: String?) {
        val props = Properties().apply {
            put("mail.smtp.host", cfg.host); put("mail.smtp.port", cfg.port.toString()); put("mail.smtp.auth", "true")
            put("mail.smtp.connectiontimeout", "15000"); put("mail.smtp.timeout", "30000")
            if (cfg.port == 465) { put("mail.smtp.ssl.enable", "true") } else { put("mail.smtp.starttls.enable", "true"); put("mail.smtp.starttls.required", "true") }
        }
        val session = javax.mail.Session.getInstance(props, object : javax.mail.Authenticator() {
            override fun getPasswordAuthentication() = javax.mail.PasswordAuthentication(cfg.username, password)
        })
        val msg = javax.mail.internet.MimeMessage(session).apply {
            setFrom(javax.mail.internet.InternetAddress(cfg.from))
            setRecipients(javax.mail.Message.RecipientType.TO, javax.mail.internet.InternetAddress.parse(cfg.to))
            setSubject(subject, "UTF-8")
            val multipart = javax.mail.internet.MimeMultipart()
            multipart.addBodyPart(javax.mail.internet.MimeBodyPart().apply { setText(body, "UTF-8") })
            if (attachment != null) multipart.addBodyPart(javax.mail.internet.MimeBodyPart().apply {
                attachFile(attachment); fileName = attachmentName ?: attachment.name
            })
            setContent(multipart)
        }
        try {
            javax.mail.Transport.send(msg)
        } catch (e: javax.mail.AuthenticationFailedException) {
            throw IntegrationException("Email login failed. For Gmail, use an App Password (Google Account → Security → App passwords), not your normal password.")
        } catch (e: javax.mail.MessagingException) {
            throw IntegrationException("Email couldn't be sent: ${e.message?.take(140)}")
        }
    }
}
