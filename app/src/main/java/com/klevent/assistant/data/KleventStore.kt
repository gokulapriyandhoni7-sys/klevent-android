package com.klevent.assistant.data

import android.content.Context
import com.klevent.assistant.ai.MiniJson
import com.klevent.assistant.model.AiConfig
import com.klevent.assistant.model.AiMode
import com.klevent.assistant.model.AiProvider
import com.klevent.assistant.model.SavedNote
import com.klevent.assistant.model.SavedRoutine
import com.klevent.assistant.model.TaskHistoryEntry
import java.util.UUID

class KleventStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("klevent_store", Context.MODE_PRIVATE)

    fun loadConfig(): AiConfig {
        val mode = runCatching {
            AiMode.valueOf(prefs.getString("ai_mode", AiMode.HYBRID.name) ?: AiMode.HYBRID.name)
        }.getOrDefault(AiMode.HYBRID)
        val provider = runCatching {
            AiProvider.valueOf(prefs.getString("ai_provider", AiProvider.GEMINI.name) ?: AiProvider.GEMINI.name)
        }.getOrDefault(AiProvider.GEMINI)
        return AiConfig(
            mode = mode,
            provider = provider,
            apiKey = SecureKeyStore.loadApiKey(context),
            baseUrl = prefs.getString("ai_base_url", "") ?: "",
            model = prefs.getString("ai_model", "gemini-2.5-flash") ?: "gemini-2.5-flash",
            speakReplies = prefs.getBoolean("speak_replies", true),
            confirmCalls = prefs.getBoolean("confirm_calls", true),
            continuousListening = prefs.getBoolean("continuous_listening", false)
        )
    }

    fun saveConfig(config: AiConfig) {
        SecureKeyStore.saveApiKey(context, config.apiKey)
        prefs.edit()
            .putString("ai_mode", config.mode.name)
            .putString("ai_provider", config.provider.name)
            .putString("ai_base_url", config.baseUrl.trim())
            .putString("ai_model", config.model.trim())
            .putBoolean("speak_replies", config.speakReplies)
            .putBoolean("confirm_calls", config.confirmCalls)
            .putBoolean("continuous_listening", config.continuousListening)
            .apply()
    }

    fun loadNotes(): MutableList<SavedNote> {
        val raw = prefs.getString("notes_json", null) ?: return mutableListOf()
        val parsed = runCatching { MiniJson.parse(raw) as? List<*> }.getOrNull() ?: return mutableListOf()
        return parsed.mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            SavedNote(
                id = m["id"]?.toString() ?: UUID.randomUUID().toString(),
                title = m["title"]?.toString().orEmpty(),
                content = m["content"]?.toString().orEmpty(),
                isReminder = (m["isReminder"] as? Boolean) ?: false,
                triggerAtMillis = (m["triggerAtMillis"] as? Number)?.toLong(),
                whenLabel = m["whenLabel"]?.toString().orEmpty(),
                isDone = (m["isDone"] as? Boolean) ?: false,
                createdAt = (m["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis()
            )
        }.toMutableList()
    }

    fun saveNotes(notes: List<SavedNote>) {
        val serialized = notes.map { n ->
            linkedMapOf(
                "id" to n.id,
                "title" to n.title,
                "content" to n.content,
                "isReminder" to n.isReminder,
                "triggerAtMillis" to n.triggerAtMillis,
                "whenLabel" to n.whenLabel,
                "isDone" to n.isDone,
                "createdAt" to n.createdAt
            )
        }
        prefs.edit().putString("notes_json", MiniJson.stringify(serialized)).apply()
    }

    fun addNote(note: SavedNote) {
        val list = loadNotes()
        list.add(0, note)
        saveNotes(list)
    }

    fun toggleNoteDone(id: String) {
        val list = loadNotes().map { if (it.id == id) it.copy(isDone = !it.isDone) else it }
        saveNotes(list)
    }

    fun deleteNote(id: String) {
        saveNotes(loadNotes().filterNot { it.id == id })
    }

    fun loadRoutines(): List<SavedRoutine> {
        val builtIns = defaultRoutines()
        val raw = prefs.getString("custom_routines_json", null) ?: return builtIns
        val parsed = runCatching { MiniJson.parse(raw) as? List<*> }.getOrNull() ?: return builtIns
        val customs = parsed.mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            val name = m["name"]?.toString()?.trim().orEmpty()
            val command = m["command"]?.toString()?.trim().orEmpty()
            if (name.isEmpty() || command.isEmpty()) return@mapNotNull null
            SavedRoutine(
                id = m["id"]?.toString() ?: UUID.randomUUID().toString(),
                name = name,
                command = command,
                iconTag = m["iconTag"]?.toString() ?: "CUSTOM",
                isBuiltIn = false
            )
        }
        return customs + builtIns
    }

    fun addCustomRoutine(name: String, command: String): SavedRoutine {
        val currentCustoms = loadRoutines().filterNot { it.isBuiltIn }.toMutableList()
        val added = SavedRoutine(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            command = command.trim(),
            iconTag = "CUSTOM",
            isBuiltIn = false
        )
        currentCustoms.add(0, added)
        saveCustomRoutines(currentCustoms)
        return added
    }

    fun deleteCustomRoutine(id: String) {
        saveCustomRoutines(loadRoutines().filter { !it.isBuiltIn && it.id != id })
    }

    private fun saveCustomRoutines(customs: List<SavedRoutine>) {
        val serialized = customs.map { r ->
            linkedMapOf(
                "id" to r.id,
                "name" to r.name,
                "command" to r.command,
                "iconTag" to r.iconTag
            )
        }
        prefs.edit().putString("custom_routines_json", MiniJson.stringify(serialized)).apply()
    }

    fun loadHistory(): MutableList<TaskHistoryEntry> {
        val raw = prefs.getString("history_json", null) ?: return mutableListOf()
        val parsed = runCatching { MiniJson.parse(raw) as? List<*> }.getOrNull() ?: return mutableListOf()
        return parsed.mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            TaskHistoryEntry(
                id = m["id"]?.toString() ?: UUID.randomUUID().toString(),
                goal = m["goal"]?.toString().orEmpty(),
                source = m["source"]?.toString().orEmpty(),
                completedSteps = (m["completedSteps"] as? Number)?.toInt() ?: 0,
                totalSteps = (m["totalSteps"] as? Number)?.toInt() ?: 0,
                summary = m["summary"]?.toString().orEmpty(),
                timestamp = (m["timestamp"] as? Number)?.toLong() ?: System.currentTimeMillis()
            )
        }.toMutableList()
    }

    fun addHistory(entry: TaskHistoryEntry) {
        val list = loadHistory()
        list.add(0, entry)
        val trimmed = list.take(40)
        val serialized = trimmed.map { h ->
            linkedMapOf(
                "id" to h.id,
                "goal" to h.goal,
                "source" to h.source,
                "completedSteps" to h.completedSteps,
                "totalSteps" to h.totalSteps,
                "summary" to h.summary,
                "timestamp" to h.timestamp
            )
        }
        prefs.edit().putString("history_json", MiniJson.stringify(serialized)).apply()
    }

    fun defaultRoutines(): List<SavedRoutine> = listOf(
        SavedRoutine(
            id = "builtin_morning",
            name = "Morning Briefing",
            command = "what time is it and then check battery and then search Google for weather today",
            iconTag = "MORNING",
            isBuiltIn = true
        ),
        SavedRoutine(
            id = "builtin_sleep",
            name = "Sleep Mode",
            command = "turn off flashlight and then set volume to 15% and then turn on do not disturb and then set alarm for 7:00 am labeled Wake Up",
            iconTag = "SLEEP",
            isBuiltIn = true
        ),
        SavedRoutine(
            id = "builtin_focus",
            name = "25m Focus Session",
            command = "turn on do not disturb and then set brightness to 40% and then set timer for 25 minutes for Focus",
            iconTag = "FOCUS",
            isBuiltIn = true
        ),
        SavedRoutine(
            id = "builtin_media",
            name = "Lo-Fi Study Break",
            command = "set volume to 55% and then play lo-fi study beats on YouTube",
            iconTag = "MEDIA",
            isBuiltIn = true
        ),
        SavedRoutine(
            id = "builtin_check",
            name = "Device Status Check",
            command = "check battery and then what time is it and then open Wi-Fi settings",
            iconTag = "CHECK",
            isBuiltIn = true
        )
    )
}
