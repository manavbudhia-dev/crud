package com.papervault.scanner.smart

/** What happens when a page's icon is marked. */
enum class SmartAction(val label: String, val description: String) {
    EMAIL("Send to my email", "Emails the PDF to the address in Smart actions settings"),
    TODOIST("Send list to Todoist", "Each line or bullet becomes a Todoist task"),
    IMPORTANT("Mark important", "Stars the document; tasks get priority 1"),
    NOTE("Create digital note", "Reads the handwriting and saves a formatted note"),
    NOTION("Save to Notion", "Creates a formatted Notion page"),
    VAULT("Move to Docs Vault", "Encrypts the document into the vault"),
    NONE("No action", "Ignore this icon"),
}

/** Rectangle in normalised page coordinates (0..1, origin top-left of the flattened page). */
data class NormRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    fun inset(f: Float) = NormRect(left + width * f, top + height * f, right - width * f, bottom - height * f)
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
}

/** One printed icon box. [baselineInk] is the ink fraction measured on a blank page, if calibrated. */
data class IconSlot(val rect: NormRect, val action: SmartAction, val baselineInk: Float? = null)

data class SmartProfile(val id: String, val name: String, val slots: List<IconSlot>)
