package com.klevent.assistant.ai

import com.klevent.assistant.model.AudioStreamKind
import com.klevent.assistant.model.KleventAction
import com.klevent.assistant.model.KleventTask
import com.klevent.assistant.model.MediaCommand
import com.klevent.assistant.model.ScrollDirection
import com.klevent.assistant.model.SettingPanel
import com.klevent.assistant.model.TaskSource
import com.klevent.assistant.model.TaskStep
import java.util.UUID

/**
 * Dependency-free JSON parser and serializer + structured AI task plan converter.
 * Works identically on Android runtime and JVM unit tests without org.json mocking.
 */
object MiniJson {
    fun parse(input: String): Any? {
        val parser = Parser(input)
        parser.skipWs()
        val value = parser.readValue()
        return value
    }

    fun escape(value: String): String {
        val sb = StringBuilder(value.length + 8)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    fun stringify(value: Any?): String = when (value) {
        null -> "null"
        is Boolean -> value.toString()
        is Number -> value.toString()
        is String -> escape(value)
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (k, v) ->
            "${escape(k.toString())}:${stringify(v)}"
        }
        is Iterable<*> -> value.joinToString(",", "[", "]") { stringify(it) }
        else -> escape(value.toString())
    }

    private class Parser(private val s: String) {
        private var pos = 0

        fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun readValue(): Any? {
            skipWs()
            if (pos >= s.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (s[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> expectLiteral("true", true)
                'f' -> expectLiteral("false", false)
                'n' -> expectLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected char '${s[pos]}' at index $pos")
            }
        }

        private fun readObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            pos++ // '{'
            skipWs()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (pos < s.length) {
                skipWs()
                val key = readString()
                skipWs()
                if (pos >= s.length || s[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' at index $pos")
                }
                pos++
                val value = readValue()
                map[key] = value
                skipWs()
                if (pos >= s.length) throw IllegalArgumentException("Unterminated object")
                if (s[pos] == '}') {
                    pos++
                    return map
                }
                if (s[pos] != ',') throw IllegalArgumentException("Expected ',' or '}' at index $pos")
                pos++
            }
            throw IllegalArgumentException("Unterminated JSON object")
        }

        private fun readArray(): List<Any?> {
            val list = ArrayList<Any?>()
            pos++ // '['
            skipWs()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (pos < s.length) {
                list.add(readValue())
                skipWs()
                if (pos >= s.length) throw IllegalArgumentException("Unterminated array")
                if (s[pos] == ']') {
                    pos++
                    return list
                }
                if (s[pos] != ',') throw IllegalArgumentException("Expected ',' or ']' at index $pos")
                pos++
            }
            throw IllegalArgumentException("Unterminated JSON array")
        }

        private fun readString(): String {
            if (pos >= s.length || s[pos] != '"') {
                throw IllegalArgumentException("Expected '\"' at index $pos")
            }
            pos++
            val sb = StringBuilder()
            while (pos < s.length) {
                val ch = s[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    if (pos >= s.length) throw IllegalArgumentException("Unterminated escape")
                    when (val esc = s[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > s.length) throw IllegalArgumentException("Invalid unicode escape")
                            val hex = s.substring(pos, pos + 4)
                            sb.append(hex.toInt(16).toChar())
                            pos += 4
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun readNumber(): Number {
            val start = pos
            if (s[pos] == '-') pos++
            while (pos < s.length && s[pos].isDigit()) pos++
            var isFloat = false
            if (pos < s.length && s[pos] == '.') {
                isFloat = true
                pos++
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                while (pos < s.length && s[pos].isDigit()) pos++
            }
            val token = s.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun expectLiteral(lit: String, result: Any?): Any? {
            if (s.startsWith(lit, pos)) {
                pos += lit.length
                return result
            }
            throw IllegalArgumentException("Expected '$lit' at index $pos")
        }
    }
}

object TaskPlanParser {

    @Suppress("UNCHECKED_CAST")
    fun parseAiResponse(goal: String, rawResponse: String): KleventTask? {
        val cleaned = extractJsonBlock(rawResponse) ?: return null
        val parsed = runCatching { MiniJson.parse(cleaned) }.getOrNull() ?: return null
        val root = parsed as? Map<String, Any?> ?: return null
        val summary = root["summary"]?.toString().orEmpty()
        val rawSteps = root["steps"] as? List<Any?> ?: return null

        val steps = mutableListOf<TaskStep>()
        for (item in rawSteps) {
            val obj = item as? Map<String, Any?> ?: continue
            val type = obj["type"]?.toString()?.uppercase()?.trim() ?: continue
            val desc = obj["description"]?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
                ?: type.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
            val action = decodeAction(type, obj) ?: continue
            steps.add(
                TaskStep(
                    id = UUID.randomUUID().toString(),
                    description = desc,
                    action = action
                )
            )
        }
        if (steps.isEmpty()) return null
        return KleventTask(
            id = UUID.randomUUID().toString(),
            goal = goal,
            source = TaskSource.CLOUD_AI,
            steps = steps,
            summary = summary
        )
    }

    fun extractJsonBlock(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) return trimmed
        val fenceRegex = Regex("```(?:json)?\\s*(\\{[\\s\\S]*?})\\s*```", RegexOption.IGNORE_CASE)
        fenceRegex.find(trimmed)?.let { return it.groupValues[1].trim() }
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start in 0 until end) return trimmed.substring(start, end + 1)
        return null
    }

    private fun decodeAction(type: String, obj: Map<String, Any?>): KleventAction? {
        fun str(key: String) = obj[key]?.toString()?.trim().orEmpty()
        fun intOrNull(key: String): Int? = when (val v = obj[key]) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            else -> null
        }
        fun longOrNull(key: String): Long? = when (val v = obj[key]) {
            is Number -> v.toLong()
            is String -> v.trim().toLongOrNull()
            else -> null
        }
        fun boolOrNull(key: String): Boolean? = when (val v = obj[key]) {
            is Boolean -> v
            is String -> when (v.lowercase()) {
                "true", "on", "yes", "1" -> true
                "false", "off", "no", "0" -> false
                else -> null
            }
            else -> null
        }

        return when (type) {
            "SET_VOLUME" -> {
                val stream = when (str("stream").uppercase()) {
                    "RING", "RINGER" -> AudioStreamKind.RING
                    "ALARM" -> AudioStreamKind.ALARM
                    "NOTIFICATION" -> AudioStreamKind.NOTIFICATION
                    else -> AudioStreamKind.MEDIA
                }
                KleventAction.SetVolume(
                    stream = stream,
                    percent = intOrNull("percent")?.coerceIn(0, 100),
                    deltaPercent = intOrNull("deltaPercent") ?: intOrNull("delta"),
                    mute = boolOrNull("mute")
                )
            }
            "SET_BRIGHTNESS" -> KleventAction.SetBrightness(
                (intOrNull("percent") ?: 50).coerceIn(1, 100)
            )
            "TOGGLE_FLASHLIGHT" -> KleventAction.ToggleFlashlight(boolOrNull("enabled") ?: true)
            "SET_DND" -> KleventAction.SetDnd(boolOrNull("enabled") ?: true)
            "OPEN_SETTING" -> {
                val panel = runCatching {
                    SettingPanel.valueOf(str("panel").uppercase())
                }.getOrDefault(SettingPanel.GENERAL)
                KleventAction.OpenSetting(panel)
            }
            "READ_BATTERY_STATUS" -> KleventAction.ReadBatteryStatus
            "READ_TIME_DATE" -> KleventAction.ReadTimeDate
            "CONTROL_MEDIA" -> {
                val cmd = runCatching {
                    MediaCommand.valueOf(str("command").uppercase())
                }.getOrDefault(MediaCommand.PLAY_PAUSE)
                KleventAction.ControlMedia(cmd)
            }
            "OPEN_APP" -> str("appName").takeIf { it.isNotEmpty() }?.let { KleventAction.OpenApp(it) }
            "SEARCH_WEB" -> str("query").takeIf { it.isNotEmpty() }?.let { KleventAction.SearchWeb(it) }
            "PLAY_YOUTUBE" -> str("query").takeIf { it.isNotEmpty() }?.let { KleventAction.PlayYouTube(it) }
            "PLAY_MUSIC" -> str("query").takeIf { it.isNotEmpty() }?.let { KleventAction.PlayMusic(it) }
            "OPEN_URL" -> str("url").takeIf { it.isNotEmpty() }?.let { KleventAction.OpenUrl(it) }
            "SET_ALARM" -> KleventAction.SetAlarm(
                hour24 = (intOrNull("hour24") ?: intOrNull("hour") ?: 7).coerceIn(0, 23),
                minute = (intOrNull("minute") ?: 0).coerceIn(0, 59),
                label = str("label")
            )
            "SET_TIMER" -> KleventAction.SetTimer(
                seconds = (intOrNull("seconds") ?: 60).coerceAtLeast(1),
                label = str("label")
            )
            "CREATE_NOTE" -> {
                val content = str("content")
                if (content.isEmpty()) null else KleventAction.CreateNote(
                    title = str("title").ifEmpty { "Voice Note" },
                    content = content
                )
            }
            "LIST_NOTES" -> KleventAction.ListNotes
            "CREATE_REMINDER" -> {
                val text = str("text")
                if (text.isEmpty()) null else KleventAction.CreateReminder(
                    text = text,
                    whenText = str("whenText"),
                    delayMillis = longOrNull("delaySeconds")?.times(1000L)
                )
            }
            "MAKE_CALL" -> str("target").takeIf { it.isNotEmpty() }?.let { KleventAction.MakeCall(it) }
            "SEND_SMS" -> {
                val target = str("target")
                if (target.isEmpty()) null else KleventAction.SendSms(target, str("body"))
            }
            "SEND_WHATSAPP" -> {
                val target = str("target")
                if (target.isEmpty()) null else KleventAction.SendWhatsApp(target, str("body"))
            }
            "SEND_EMAIL" -> {
                val to = str("to")
                if (to.isEmpty()) null else KleventAction.SendEmail(to, str("subject"), str("body"))
            }
            "TAP_TEXT" -> str("text").takeIf { it.isNotEmpty() }?.let { KleventAction.TapText(it) }
            "TAP_COORDS" -> KleventAction.TapCoords(
                xPercent = (intOrNull("xPercent") ?: 50).coerceIn(0, 100),
                yPercent = (intOrNull("yPercent") ?: 50).coerceIn(0, 100)
            )
            "SCROLL_SCREEN" -> {
                val dir = runCatching {
                    ScrollDirection.valueOf(str("direction").uppercase())
                }.getOrDefault(ScrollDirection.DOWN)
                KleventAction.ScrollScreen(dir)
            }
            "TYPE_TEXT" -> str("text").takeIf { it.isNotEmpty() }?.let { KleventAction.TypeText(it) }
            "PRESS_BACK" -> KleventAction.PressBack
            "PRESS_HOME" -> KleventAction.PressHome
            "OPEN_RECENTS" -> KleventAction.OpenRecents
            "OPEN_NOTIFICATIONS" -> KleventAction.OpenNotifications
            "TAKE_SCREENSHOT" -> KleventAction.TakeScreenshot
            "WAIT_MS" -> KleventAction.WaitMs((longOrNull("millis") ?: 800L).coerceIn(100L, 10000L))
            "SPEAK" -> str("message").takeIf { it.isNotEmpty() }?.let { KleventAction.Speak(it) }
            else -> null
        }
    }
}
