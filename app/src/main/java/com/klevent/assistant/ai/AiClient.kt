package com.klevent.assistant.ai

import com.klevent.assistant.model.AiConfig
import com.klevent.assistant.model.AiProvider
import com.klevent.assistant.model.KleventTask
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Dependency-free Cloud AI planner supporting both Google Gemini and OpenAI-compatible endpoints.
 * Converts natural-language goals into structured Klevent action steps.
 */
object AiClient {

    data class AiResult(
        val task: KleventTask?,
        val error: String? = null
    )

    private const val SYSTEM_PROMPT = """
You are Klevent, an Android voice mobile AI assistant that executes tasks on the user's phone.
Convert the user's request into a concise JSON object with this exact schema (no markdown needed):
{
  "summary": "Short friendly reply confirming what you will do",
  "steps": [
    { "type": "ACTION_TYPE", "description": "Human readable step", ...fields }
  ]
}

Available ACTION_TYPE values and fields:
- SET_VOLUME: stream ("MEDIA"|"RING"|"ALARM"|"NOTIFICATION"), optional percent (0-100), optional deltaPercent (-100..100), optional mute (bool)
- SET_BRIGHTNESS: percent (1-100)
- TOGGLE_FLASHLIGHT: enabled (bool)
- SET_DND: enabled (bool)
- OPEN_SETTING: panel ("WIFI"|"BLUETOOTH"|"INTERNET"|"MOBILE_DATA"|"AIRPLANE"|"BATTERY"|"DISPLAY"|"SOUND"|"LOCATION"|"ACCESSIBILITY"|"GENERAL")
- READ_BATTERY_STATUS: {}
- READ_TIME_DATE: {}
- CONTROL_MEDIA: command ("PLAY_PAUSE"|"NEXT"|"PREVIOUS"|"STOP")
- OPEN_APP: appName (string)
- SEARCH_WEB: query (string)
- PLAY_YOUTUBE: query (string)
- PLAY_MUSIC: query (string)
- OPEN_URL: url (string)
- SET_ALARM: hour24 (0-23), minute (0-59), label (string)
- SET_TIMER: seconds (int), label (string)
- CREATE_NOTE: title (string), content (string)
- LIST_NOTES: {}
- CREATE_REMINDER: text (string), whenText (string), delaySeconds (int)
- MAKE_CALL: target (contact name or phone number)
- SEND_SMS: target (name or number), body (string)
- SEND_WHATSAPP: target (name or number), body (string)
- SEND_EMAIL: to (string), subject (string), body (string)
- TAP_TEXT: text (visible button/label on screen)
- TAP_COORDS: xPercent (0-100), yPercent (0-100)
- SCROLL_SCREEN: direction ("UP"|"DOWN"|"LEFT"|"RIGHT")
- TYPE_TEXT: text (string)
- PRESS_BACK: {}
- PRESS_HOME: {}
- OPEN_RECENTS: {}
- OPEN_NOTIFICATIONS: {}
- TAKE_SCREENSHOT: {}
- WAIT_MS: millis (100-10000)
- SPEAK: message (string)

Rules:
- Return ONLY valid JSON.
- Always break multi-part goals into ordered executable steps.
- If the request is purely informational or conversational, return a single SPEAK step with a helpful brief answer.
- Never invent private user data or passwords.
"""

    fun planTask(goal: String, config: AiConfig, deviceContext: String): AiResult {
        if (config.apiKey.isBlank() && config.provider == AiProvider.GEMINI) {
            return AiResult(null, "Add a Gemini API key in Settings to use Cloud AI planning.")
        }
        val userPrompt = "Device context: $deviceContext\nUser request: $goal"
        return when (config.provider) {
            AiProvider.GEMINI -> callGemini(goal, userPrompt, config)
            AiProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(goal, userPrompt, config)
        }
    }

    fun testConnection(config: AiConfig): Pair<Boolean, String> {
        val result = planTask("say Klevent connection test successful", config, "Connection test")
        return if (result.task != null) {
            true to "Connected (${config.provider.name}: ${config.model})"
        } else {
            false to (result.error ?: "Unable to parse AI response")
        }
    }

    private fun callGemini(goal: String, userPrompt: String, config: AiConfig): AiResult {
        val model = config.model.trim().ifEmpty { "gemini-2.5-flash" }
        val base = config.baseUrl.trim().trimEnd('/').ifEmpty {
            "https://generativelanguage.googleapis.com/v1beta"
        }
        val endpoint = "$base/models/$model:generateContent?key=${config.apiKey.trim()}"
        val payload = mapOf(
            "systemInstruction" to mapOf(
                "parts" to listOf(mapOf("text" to SYSTEM_PROMPT.trim()))
            ),
            "contents" to listOf(
                mapOf("parts" to listOf(mapOf("text" to userPrompt)))
            ),
            "generationConfig" to mapOf(
                "temperature" to 0.2,
                "responseMimeType" to "application/json"
            )
        )
        return try {
            val responseText = httpPostJson(endpoint, MiniJson.stringify(payload), emptyMap())
            val root = MiniJson.parse(responseText) as? Map<*, *>
            val candidates = root?.get("candidates") as? List<*>
            val first = candidates?.firstOrNull() as? Map<*, *>
            val content = first?.get("content") as? Map<*, *>
            val parts = content?.get("parts") as? List<*>
            val text = (parts?.firstOrNull() as? Map<*, *>)?.get("text")?.toString()
                ?: return AiResult(null, "Empty response from Gemini")
            val task = TaskPlanParser.parseAiResponse(goal, text)
                ?: return AiResult(null, "Gemini returned unrecognized task JSON")
            AiResult(task)
        } catch (e: Exception) {
            AiResult(null, e.message ?: "Gemini request failed")
        }
    }

    private fun callOpenAiCompatible(goal: String, userPrompt: String, config: AiConfig): AiResult {
        val model = config.model.trim().ifEmpty { "gpt-4o-mini" }
        val base = config.baseUrl.trim().trimEnd('/').ifEmpty { "https://api.openai.com/v1" }
        val endpoint = "$base/chat/completions"
        val headers = mutableMapOf<String, String>()
        if (config.apiKey.isNotBlank()) {
            headers["Authorization"] = "Bearer ${config.apiKey.trim()}"
        }
        val payload = mapOf(
            "model" to model,
            "temperature" to 0.2,
            "messages" to listOf(
                mapOf("role" to "system", "content" to SYSTEM_PROMPT.trim()),
                mapOf("role" to "user", "content" to userPrompt)
            )
        )
        return try {
            val responseText = httpPostJson(endpoint, MiniJson.stringify(payload), headers)
            val root = MiniJson.parse(responseText) as? Map<*, *>
            val choices = root?.get("choices") as? List<*>
            val first = choices?.firstOrNull() as? Map<*, *>
            val msg = first?.get("message") as? Map<*, *>
            val text = msg?.get("content")?.toString()
                ?: return AiResult(null, "Empty response from AI endpoint")
            val task = TaskPlanParser.parseAiResponse(goal, text)
                ?: return AiResult(null, "AI endpoint returned unrecognized task JSON")
            AiResult(task)
        } catch (e: Exception) {
            AiResult(null, e.message ?: "AI request failed")
        }
    }

    private fun httpPostJson(urlString: String, body: String, extraHeaders: Map<String, String>): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 25_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body)
                writer.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code: ${text.take(180)}")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }
}
