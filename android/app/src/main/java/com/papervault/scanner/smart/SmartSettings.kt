package com.papervault.scanner.smart

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class SmartConfig(
    val autoRun: Boolean = true,
    val activeProfileId: String = SmartTemplate.PROFILE_ID,
    val profiles: List<SmartProfile> = listOf(SmartTemplate.profile()),
    val emailTo: String = "",
    val smtpHost: String = "smtp.gmail.com",
    val smtpPort: Int = 465,
    val smtpUser: String = "",
    val notionParentId: String = "",
    val hasTodoistToken: Boolean = false,
    val hasNotionToken: Boolean = false,
    val hasSmtpPassword: Boolean = false,
) {
    val activeProfile: SmartProfile? get() = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.firstOrNull()
    val emailReady get() = emailTo.isNotBlank() && smtpUser.isNotBlank() && hasSmtpPassword
    val todoistReady get() = hasTodoistToken
    val notionReady get() = hasNotionToken && notionParentId.isNotBlank()
}

/** Smart-page configuration: icon layouts (profiles), destinations, and secrets (via [SecretStore]). */
class SmartSettings(context: Context) {
    private val prefs = context.getSharedPreferences("smart_actions", Context.MODE_PRIVATE)
    val secrets = SecretStore(context)
    private val _config = MutableStateFlow(load())
    val config: StateFlow<SmartConfig> = _config.asStateFlow()

    fun update(transform: (SmartConfig) -> SmartConfig) {
        val c = transform(_config.value)
        prefs.edit()
            .putBoolean("auto_run", c.autoRun).putString("active", c.activeProfileId)
            .putString("profiles", profilesToJson(c.profiles.filter { it.id != SmartTemplate.PROFILE_ID }))
            .putString("email_to", c.emailTo).putString("smtp_host", c.smtpHost).putInt("smtp_port", c.smtpPort)
            .putString("smtp_user", c.smtpUser).putString("notion_parent", c.notionParentId)
            .putString("template_actions", JSONArray(c.profiles.first { it.id == SmartTemplate.PROFILE_ID }.slots.map { it.action.name }).toString())
            .apply()
        _config.value = refreshSecrets(c)
    }

    fun setSecret(name: String, value: String?) {
        secrets.put(name, value)
        _config.value = refreshSecrets(_config.value)
    }

    fun saveProfile(p: SmartProfile) = update { c -> c.copy(profiles = c.profiles.filter { it.id != p.id } + p, activeProfileId = p.id) }
    fun deleteProfile(id: String) = update { c -> c.copy(profiles = c.profiles.filter { it.id != id || id == SmartTemplate.PROFILE_ID }, activeProfileId = SmartTemplate.PROFILE_ID) }

    private fun refreshSecrets(c: SmartConfig) = c.copy(
        hasTodoistToken = secrets.has(SecretStore.TODOIST_TOKEN),
        hasNotionToken = secrets.has(SecretStore.NOTION_TOKEN),
        hasSmtpPassword = secrets.has(SecretStore.SMTP_PASSWORD),
    )

    private fun load(): SmartConfig {
        val template = SmartTemplate.profile().let { base ->
            val actions = runCatching { JSONArray(prefs.getString("template_actions", null)) }.getOrNull()
            if (actions == null) base else base.copy(slots = base.slots.mapIndexed { i, s ->
                s.copy(action = runCatching { SmartAction.valueOf(actions.getString(i)) }.getOrDefault(s.action))
            })
        }
        val custom = runCatching { profilesFromJson(prefs.getString("profiles", "[]")!!) }.getOrDefault(emptyList())
        return refreshSecrets(
            SmartConfig(
                autoRun = prefs.getBoolean("auto_run", true),
                activeProfileId = prefs.getString("active", SmartTemplate.PROFILE_ID)!!,
                profiles = listOf(template) + custom,
                emailTo = prefs.getString("email_to", "").orEmpty(),
                smtpHost = prefs.getString("smtp_host", "smtp.gmail.com").orEmpty(),
                smtpPort = prefs.getInt("smtp_port", 465),
                smtpUser = prefs.getString("smtp_user", "").orEmpty(),
                notionParentId = prefs.getString("notion_parent", "").orEmpty(),
            ),
        )
    }

    companion object {
        fun profilesToJson(list: List<SmartProfile>): String = JSONArray().apply {
            list.forEach { p ->
                put(JSONObject().put("id", p.id).put("name", p.name).put("slots", JSONArray().apply {
                    p.slots.forEach { s ->
                        put(JSONObject().put("l", s.rect.left.toDouble()).put("t", s.rect.top.toDouble()).put("r", s.rect.right.toDouble()).put("b", s.rect.bottom.toDouble())
                            .put("action", s.action.name).apply { s.baselineInk?.let { put("base", it.toDouble()) } })
                    }
                }))
            }
        }.toString()

        fun profilesFromJson(json: String): List<SmartProfile> {
            val arr = JSONArray(json)
            return (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val slots = o.getJSONArray("slots")
                SmartProfile(o.getString("id"), o.getString("name"), (0 until slots.length()).map { j ->
                    val s = slots.getJSONObject(j)
                    IconSlot(
                        NormRect(s.getDouble("l").toFloat(), s.getDouble("t").toFloat(), s.getDouble("r").toFloat(), s.getDouble("b").toFloat()),
                        runCatching { SmartAction.valueOf(s.getString("action")) }.getOrDefault(SmartAction.NONE),
                        if (s.has("base")) s.getDouble("base").toFloat() else null,
                    )
                })
            }
        }
    }
}
