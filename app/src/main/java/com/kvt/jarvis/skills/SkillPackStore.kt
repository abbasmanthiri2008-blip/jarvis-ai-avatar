package com.kvt.jarvis.skills

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure JVM-testable helper for formatting active AI skills into system instructions.
 */
object SkillPromptComposer {
    fun composeInstructions(skills: List<AiSkill>): String {
        val active = skills.filter { it.enabled && it.systemInstruction.isNotBlank() }
        if (active.isEmpty()) return ""
        return buildString {
            append("\nActive AI Skill Pack instructions:\n")
            active.forEach { s ->
                append("- [").append(s.name).append("]: ").append(s.systemInstruction.trim()).append("\n")
            }
        }
    }

    fun serializeCustomSkills(skills: List<AiSkill>): String {
        val arr = JSONArray()
        skills.filter { !it.isBuiltIn }.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("tamilName", s.tamilName)
                    .put("description", s.description)
                    .put("systemInstruction", s.systemInstruction)
                    .put("quickPrompt", s.quickPrompt)
                    .put("enabled", s.enabled)
            )
        }
        return arr.toString()
    }

    fun deserializeCustomSkills(json: String): List<AiSkill> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
                    add(
                        AiSkill(
                            id = id,
                            name = o.optString("name", "Custom Skill"),
                            tamilName = o.optString("tamilName", "தனிப்பயன்"),
                            category = SkillCategory.CUSTOM,
                            description = o.optString("description", ""),
                            systemInstruction = o.optString("systemInstruction", ""),
                            quickPrompt = o.optString("quickPrompt", ""),
                            enabled = o.optBoolean("enabled", true),
                            isBuiltIn = false
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

class SkillPackStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("jarvis_skill_pack", Context.MODE_PRIVATE)

    fun loadAllSkills(): List<AiSkill> {
        val enabledSet = prefs.getStringSet("enabled_builtin_ids", null)
        val builtIns = BuiltInSkillPack.ALL.map { skill ->
            if (enabledSet == null) skill
            else skill.copy(enabled = skill.id in enabledSet)
        }
        val customs = SkillPromptComposer.deserializeCustomSkills(
            prefs.getString("custom_skills_json", "").orEmpty()
        )
        return builtIns + customs
    }

    fun saveAllSkills(skills: List<AiSkill>) {
        val builtInEnabled = skills.filter { it.isBuiltIn && it.enabled }.map { it.id }.toSet()
        val customJson = SkillPromptComposer.serializeCustomSkills(skills)
        prefs.edit()
            .putStringSet("enabled_builtin_ids", builtInEnabled)
            .putString("custom_skills_json", customJson)
            .apply()
    }
}
