package com.papervault.scanner.smart

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import com.papervault.scanner.convert.Converter
import com.papervault.scanner.data.Document
import com.papervault.scanner.data.DocumentRepository
import com.papervault.scanner.data.DocumentSource
import com.papervault.scanner.data.SettingsRepository
import com.papervault.scanner.pdf.PdfUtils
import com.papervault.scanner.vault.VaultManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.max

enum class StepStatus { WAITING, RUNNING, DONE, FAILED, NEEDS_SETUP }

data class SmartStep(val action: SmartAction, val status: StepStatus, val message: String = "", val openDocId: Long? = null, val url: String? = null)

data class SmartRun(val docId: Long, val title: String, val steps: List<SmartStep>, val finished: Boolean = false) {
    val anyProblem get() = steps.any { it.status == StepStatus.FAILED || it.status == StepStatus.NEEDS_SETUP }
}

/**
 * Smart page actions: detect marked icons on a flattened page, then carry out each action.
 * Runs on an app-wide scope so it keeps going when the user navigates away from the scanner.
 */
class SmartHub(
    private val context: Context,
    private val repo: DocumentRepository,
    private val vault: VaultManager,
    val settings: SmartSettings,
    private val appSettings: SettingsRepository,
    private val converter: Converter,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _run = MutableStateFlow<SmartRun?>(null)
    val run: StateFlow<SmartRun?> = _run.asStateFlow()

    fun dismiss() { _run.value = null }

    // ------------------------------------------------------------------ detection

    /** Marked actions on one flattened page image, using the active icon layout. */
    fun detect(page: Bitmap): Set<SmartAction> {
        val profile = settings.config.value.activeProfile ?: return emptySet()
        val (luma, w, h) = luma(page)
        return MarkDetector.read(luma, w, h, profile.slots).filter { it.marked && it.slot.action != SmartAction.NONE }.map { it.slot.action }.toSet()
    }

    /** Re-detect on an existing document's pages (for "Run smart actions" from the viewer). */
    suspend fun detectInDocument(doc: Document): Set<SmartAction> {
        val file = File(doc.filePath)
        return (0 until doc.pageCount).flatMap { i ->
            PdfUtils.renderPage(file, i, 900)?.let { b -> detect(b).also { b.recycle() } }.orEmpty()
        }.toSet()
    }

    // ------------------------------------------------------------------ actions

    fun start(docId: Long, actions: Set<SmartAction>) {
        if (actions.isEmpty()) return
        scope.launch { execute(docId, actions) }
    }

    fun retry(action: SmartAction) {
        val r = _run.value ?: return
        scope.launch { execute(r.docId, setOf(action), keepOthers = true) }
    }

    /** Order matters: star first (others use it), PDF-consuming steps before the vault encrypts the file. */
    private val order = listOf(SmartAction.IMPORTANT, SmartAction.NOTE, SmartAction.TODOIST, SmartAction.NOTION, SmartAction.EMAIL, SmartAction.VAULT)

    private suspend fun execute(docId: Long, actions: Set<SmartAction>, keepOthers: Boolean = false) {
        val doc = repo.get(docId) ?: return
        val todo = order.filter { it in actions }
        val previous = if (keepOthers) _run.value?.steps.orEmpty().filter { it.action !in actions } else emptyList()
        _run.value = SmartRun(docId, doc.title, previous + todo.map { SmartStep(it, StepStatus.WAITING) })

        val important = SmartAction.IMPORTANT in actions || doc.starred
        val needsText = todo.any { it == SmartAction.NOTE || it == SmartAction.TODOIST || it == SmartAction.NOTION }
        var note: Note? = null

        for (action in todo) {
            set(action, StepStatus.RUNNING)
            val current = repo.get(docId) ?: break
            try {
                if (needsText && note == null && action != SmartAction.IMPORTANT) note = readNote(current)
                when (action) {
                    SmartAction.IMPORTANT -> {
                        if (!current.starred) repo.toggleStar(current)
                        set(action, StepStatus.DONE, "Starred")
                    }
                    SmartAction.NOTE -> {
                        val n = note!!
                        if (n.blocks.isEmpty() && n.title == FALLBACK_TITLE) { set(action, StepStatus.FAILED, "No readable writing found"); continue }
                        val id = saveDigitalNote(current, n, important)
                        set(action, StepStatus.DONE, "Note saved: ${n.title}", openDocId = id)
                    }
                    SmartAction.TODOIST -> {
                        val token = settings.secrets.get(SecretStore.TODOIST_TOKEN)
                        if (token == null) { set(action, StepStatus.NEEDS_SETUP, "Add your Todoist token"); continue }
                        val tasks = NoteFormatter.tasks(note!!)
                        if (tasks.isEmpty()) { set(action, StepStatus.FAILED, "No list items found on the page"); continue }
                        val n = TodoistClient(token).addTasks(tasks, important, note = "From PaperVault: ${current.title}")
                        set(action, StepStatus.DONE, "$n task${if (n == 1) "" else "s"} added${if (important) " (priority 1)" else ""}")
                    }
                    SmartAction.NOTION -> {
                        val cfg = settings.config.value
                        val token = settings.secrets.get(SecretStore.NOTION_TOKEN)
                        if (token == null || cfg.notionParentId.isBlank()) { set(action, StepStatus.NEEDS_SETUP, "Connect Notion"); continue }
                        val url = NotionClient(token).createPage(cfg.notionParentId, note!!, important, "Scanned with PaperVault · ${current.pageCount} page(s)")
                        set(action, StepStatus.DONE, "Notion page created", url = url.ifBlank { null })
                    }
                    SmartAction.EMAIL -> {
                        val cfg = settings.config.value
                        val password = settings.secrets.get(SecretStore.SMTP_PASSWORD)
                        if (!cfg.emailReady || password == null) { set(action, StepStatus.NEEDS_SETUP, "Set up email to send automatically"); continue }
                        val pdf = shareCopy(current)
                        val subject = (if (important) "[Important] " else "") + current.title
                        val body = buildString {
                            appendLine("Scanned with PaperVault (${current.pageCount} page${if (current.pageCount == 1) "" else "s"}).")
                            note?.let { appendLine(); append(it.plainText()) }
                        }
                        MailSender.send(SmtpConfig(cfg.smtpHost, cfg.smtpPort, cfg.smtpUser, cfg.smtpUser, cfg.emailTo), password, subject, body, pdf, pdf.name)
                        set(action, StepStatus.DONE, "Sent to ${cfg.emailTo}")
                    }
                    SmartAction.VAULT -> {
                        if (!vault.isUnlocked) { set(action, StepStatus.NEEDS_SETUP, "Unlock the vault, then retry"); continue }
                        vault.moveIn(current)
                        set(action, StepStatus.DONE, "Moved to Docs Vault")
                    }
                    SmartAction.NONE -> set(action, StepStatus.DONE)
                }
            } catch (e: IntegrationException) {
                set(action, StepStatus.FAILED, e.message ?: "Failed")
            } catch (e: java.io.IOException) {
                set(action, StepStatus.FAILED, "No connection — retry when you're online")
            } catch (e: Exception) {
                set(action, StepStatus.FAILED, e.message?.take(140) ?: "Failed")
            }
        }
        _run.update { it?.copy(finished = true) }
    }

    private fun set(action: SmartAction, status: StepStatus, message: String = "", openDocId: Long? = null, url: String? = null) =
        _run.update { r -> r?.copy(steps = r.steps.map { if (it.action == action) SmartStep(action, status, message, openDocId, url) else it }) }

    /** OCR every page above the icon row (so icon labels don't end up in the note). */
    private suspend fun readNote(doc: Document): Note {
        val file = File(doc.filePath)
        val stripTop = settings.config.value.activeProfile?.slots?.minOfOrNull { it.rect.top }?.minus(0.015f) ?: 1f
        val lines = ArrayList<String>()
        for (i in 0 until doc.pageCount) {
            val bmp = PdfUtils.renderPage(file, i, 2000) ?: continue
            try {
                val cropH = max(1, (bmp.height * stripTop.coerceIn(0.5f, 1f)).toInt())
                val body = Bitmap.createBitmap(bmp, 0, 0, bmp.width, cropH)
                lines += converter.ocr(body).lines()
                if (body != bmp) body.recycle()
            } finally {
                bmp.recycle()
            }
        }
        return NoteFormatter.format(lines, FALLBACK_TITLE)
    }

    private suspend fun saveDigitalNote(source: Document, note: Note, important: Boolean): Long {
        val paras = buildList {
            add(Converter.Para(note.title, heading = true))
            note.blocks.forEach {
                add(
                    when (it) {
                        is NoteBlock.Heading -> Converter.Para(it.text, heading = true)
                        is NoteBlock.Paragraph -> Converter.Para(it.text)
                        is NoteBlock.Bullet -> Converter.Para("•  ${it.text}")
                        is NoteBlock.Todo -> Converter.Para("${if (it.checked) "[x]" else "[ ]"}  ${it.text}")
                    },
                )
            }
        }
        val out = repo.newWorkFile()
        converter.parasToPdf(paras, out)
        val id = repo.addGenerated(out, DocumentSource.CONVERT, "Note – ${note.title}".take(90), source.folder)
        if (important) repo.get(id)?.let { if (!it.starred) repo.toggleStar(it) }
        return id
    }

    private fun shareCopy(doc: Document): File {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, doc.title.replace(Regex("[^A-Za-z0-9 ._()-]"), "_").ifBlank { "document" } + ".pdf")
        File(doc.filePath).copyTo(f, overwrite = true)
        return f
    }

    /** Fallback when SMTP isn't set up: open the user's email app with everything filled in. */
    suspend fun emailIntent(docId: Long): Intent? {
        val doc = repo.get(docId) ?: return null
        val f = shareCopy(doc)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
        val to = settings.config.value.emailTo.ifBlank { appSettings.settings.value.profileEmail }
        return Intent(Intent.ACTION_SEND).setType("application/pdf")
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(to)).putExtra(Intent.EXTRA_SUBJECT, doc.title)
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    companion object {
        const val FALLBACK_TITLE = "Scanned note"

        /** Downscaled luminance of a bitmap (≈900 px wide) for mark detection and calibration. */
        fun luma(src: Bitmap, width: Int = 900): Triple<IntArray, Int, Int> {
            val w = minOf(width, src.width)
            val h = max(1, (src.height * w.toFloat() / src.width).toInt())
            val b = if (w == src.width) src else Bitmap.createScaledBitmap(src, w, h, true)
            val px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
            if (b != src) b.recycle()
            return Triple(IntArray(px.size) { val c = px[it]; (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8 }, w, h)
        }
    }
}
