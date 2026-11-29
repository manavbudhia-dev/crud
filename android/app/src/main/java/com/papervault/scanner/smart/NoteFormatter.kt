package com.papervault.scanner.smart

/** A handwritten page turned into structure. */
sealed interface NoteBlock {
    data class Heading(val text: String) : NoteBlock
    data class Paragraph(val text: String) : NoteBlock
    data class Bullet(val text: String) : NoteBlock
    data class Todo(val text: String, val checked: Boolean) : NoteBlock
}

data class Note(val title: String, val blocks: List<NoteBlock>) {
    fun plainText(): String = buildString {
        appendLine(title); appendLine()
        blocks.forEach {
            when (it) {
                is NoteBlock.Heading -> { appendLine(); appendLine(it.text.uppercase()) }
                is NoteBlock.Paragraph -> appendLine(it.text)
                is NoteBlock.Bullet -> appendLine("• ${it.text}")
                is NoteBlock.Todo -> appendLine("${if (it.checked) "☑" else "☐"} ${it.text}")
            }
        }
    }
}

/**
 * Turns OCR lines from handwriting into a tidy note: title, headings, bullets, checkboxes,
 * paragraphs (wrapped lines re-joined), and arrow normalisation ("->" → "→"). Pure Kotlin.
 */
object NoteFormatter {

    private val bulletPrefix = Regex("""^\s*(?:[-–—•*·>»]|\d{1,2}[.)]|[a-zA-Z][.)])\s+""")
    private val todoPrefix = Regex("""^\s*(?:\[\s?([xX✓✔]?)\s?]|[☐□○o]\s|[☑✓✔]\s)\s*""")

    fun format(lines: List<String>, fallbackTitle: String = "Note"): Note {
        val clean = lines.map(::normalise).filter { it.isNotBlank() }
        if (clean.isEmpty()) return Note(fallbackTitle, emptyList())
        val title = clean.first().let(::stripMarkers).trimEnd(':').take(80).ifBlank { fallbackTitle }
        val blocks = ArrayList<NoteBlock>()
        val para = StringBuilder()
        fun flush() { if (para.isNotBlank()) blocks += NoteBlock.Paragraph(para.toString().trim()); para.clear() }

        for (raw in clean.drop(1)) {
            val todo = todoPrefix.find(raw)
            when {
                todo != null -> { flush(); blocks += NoteBlock.Todo(raw.substring(todo.range.last + 1).trim(), checked(raw)) }
                bulletPrefix.containsMatchIn(raw) -> { flush(); blocks += NoteBlock.Bullet(bulletPrefix.replace(raw, "").trim()) }
                isHeading(raw) -> { flush(); blocks += NoteBlock.Heading(raw.trimEnd(':').trim()) }
                // A line starting lowercase usually continues the previous one (handwriting wraps).
                para.isNotEmpty() && raw.first().isLowerCase() -> para.append(' ').append(raw.trim())
                blocks.lastOrNull() is NoteBlock.Bullet && para.isEmpty() && raw.first().isLowerCase() -> {
                    val last = blocks.removeAt(blocks.lastIndex) as NoteBlock.Bullet
                    blocks += NoteBlock.Bullet(last.text + " " + raw.trim())
                }
                else -> { flush(); para.append(raw.trim()) }
            }
        }
        flush()
        return Note(title, blocks)
    }

    /** Lines that look like action items, for task managers. Falls back to every line if the page has no list markers. */
    fun tasks(note: Note): List<String> {
        val explicit = note.blocks.mapNotNull {
            when (it) { is NoteBlock.Todo -> if (it.checked) null else it.text; is NoteBlock.Bullet -> it.text; else -> null }
        }
        if (explicit.isNotEmpty()) return explicit.filter { it.length >= 2 }
        return note.blocks.flatMap {
            when (it) { is NoteBlock.Paragraph -> listOf(it.text); is NoteBlock.Heading -> listOf(it.text); else -> emptyList() }
        }.filter { it.length >= 2 }.take(50)
    }

    private fun normalise(s: String) = s
        .replace(Regex("""\s*-+>\s*"""), " → ")
        .replace(Regex("""\s*<-+\s*"""), " ← ")
        .replace(Regex("""\s*=>\s*"""), " ⇒ ")
        .replace(Regex("""\s{2,}"""), " ")
        .trim()

    private fun stripMarkers(s: String) = todoPrefix.replace(bulletPrefix.replace(s, ""), "").trim()
    private fun checked(s: String) = Regex("""^\s*(?:\[\s?[xX✓✔]\s?]|[☑✓✔])""").containsMatchIn(s)

    /** Short line ending with ':' or written in capitals. */
    private fun isHeading(s: String): Boolean {
        val t = s.trim()
        if (t.length > 40) return false
        if (t.endsWith(":")) return true
        val letters = t.filter { it.isLetter() }
        return letters.length >= 3 && letters.all { it.isUpperCase() }
    }
}
