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
 * Pure Kotlin offline voice command & compound multi-step task parser.
 * Zero Android dependencies so it is fast and directly unit-testable with JUnit.
 */
object CommandParser {

    data class ParseResult(
        val task: KleventTask,
        val hasUnknownSteps: Boolean
    )

    fun parse(rawInput: String, source: TaskSource = TaskSource.OFFLINE): ParseResult {
        val cleaned = stripWakePhrase(rawInput.trim())
        if (cleaned.isEmpty()) {
            return ParseResult(
                task = KleventTask(
                    id = UUID.randomUUID().toString(),
                    goal = rawInput,
                    source = source,
                    steps = mutableListOf(
                        TaskStep(
                            id = UUID.randomUUID().toString(),
                            description = "Ask for command",
                            action = KleventAction.Speak("I'm listening. Tell me a command or task to complete.")
                        )
                    )
                ),
                hasUnknownSteps = true
            )
        }

        val clauses = splitCompoundCommand(cleaned)
        val steps = mutableListOf<TaskStep>()
        var hasUnknown = false

        for (clause in clauses) {
            val step = parseSingleClause(clause)
            if (step.action is KleventAction.Unknown) {
                hasUnknown = true
            }
            steps.add(step)
        }

        return ParseResult(
            task = KleventTask(
                id = UUID.randomUUID().toString(),
                goal = rawInput.trim(),
                source = source,
                steps = steps
            ),
            hasUnknownSteps = hasUnknown
        )
    }

    fun stripWakePhrase(input: String): String {
        val wakeRegex = Regex("^(?:hey|ok|okay|hi|yo)?\\s*klevent[,\\s:.-]*", RegexOption.IGNORE_CASE)
        return input.replaceFirst(wakeRegex, "").trim()
    }

    /**
     * Splits compound instructions ("turn on DND and then set alarm for 7 am")
     * without breaking message payloads ("send WhatsApp to Mom saying I am home and safe")
     * or notes ("take a note buy milk and eggs").
     */
    fun splitCompoundCommand(input: String): List<String> {
        val trimmed = input.trim().trimEnd('.')
        // Strong sequential separators are almost always step boundaries.
        val strongSep = Regex("\\s*(?:;|\\band\\s+then\\b|\\bafter\\s+that\\b|\\bthen\\b)\\s*", RegexOption.IGNORE_CASE)
        val firstPass = trimmed.split(strongSep).map { it.trim() }.filter { it.isNotEmpty() }

        val result = mutableListOf<String>()
        val payloadPrefixes = listOf(
            "send sms", "sms ", "text ", "send text", "send whatsapp", "whatsapp ",
            "send email", "email ", "take a note", "make a note", "create note", "note ",
            "remind me", "search for", "search google", "google ", "search youtube",
            "play ", "type "
        )

        val softAnd = Regex("\\s*(?:,\\s*(?:and\\s+)?|\\band\\s+)(?=(?:turn|set|open|launch|start|stop|pause|resume|play|next|previous|prev|skip|mute|unmute|dim|raise|lower|increase|decrease|enable|disable|call|dial|text|sms|whatsapp|send|email|remind|take\\s+a?\\s*note|make\\s+a?\\s*note|note|search|google|tap|click|press|scroll|swipe|type|go\\s+back|go\\s+home|back|home|read|check|what\\s+time|what's\\s+the\\s+time|battery|wait|show)\\b)", RegexOption.IGNORE_CASE)

        for (segment in firstPass) {
            val lower = segment.lowercase()
            val startsWithPayload = payloadPrefixes.any { lower.startsWith(it) }
            if (startsWithPayload && !lower.contains(",")) {
                // Only avoid splitting inside a payload phrase like "saying milk and bread".
                result.add(segment)
            } else {
                val subParts = segment.split(softAnd).map { it.trim() }.filter { it.isNotEmpty() }
                if (subParts.size > 1) {
                    result.addAll(subParts)
                } else {
                    result.add(segment)
                }
            }
        }
        return result.ifEmpty { listOf(trimmed) }
    }

    private fun parseSingleClause(clause: String): TaskStep {
        val text = clause.trim().trimEnd('.')
        val lower = text.lowercase()

        fun step(desc: String, action: KleventAction) = TaskStep(
            id = UUID.randomUUID().toString(),
            description = desc,
            action = action
        )

        // 1. WhatsApp
        parseWhatsApp(text)?.let { return step("WhatsApp ${it.target}", it) }

        // 2. SMS / Text
        parseSms(text)?.let { return step("SMS draft to ${it.target}", it) }

        // 3. Email
        parseEmail(text)?.let { return step("Email draft to ${it.to}", it) }

        // 4. Call
        parseCall(text)?.let { return step("Call ${it.target}", it) }

        // 5. Reminder
        parseReminder(text)?.let { return step("Set reminder: ${it.text}", it) }

        // 6. Notes
        if (Regex("^(?:show|read|list|open)\\s+(?:my\\s+)?notes$").matches(lower)) {
            return step("Read saved notes", KleventAction.ListNotes)
        }
        parseNote(text)?.let { return step("Save note: ${it.title}", it) }

        // 7. Alarm & Timer
        parseAlarm(text)?.let {
            val labelSuffix = if (it.label.isNotEmpty()) " (${it.label})" else ""
            return step("Set alarm for %02d:%02d%s".format(it.hour24, it.minute, labelSuffix), it)
        }
        parseTimer(text)?.let {
            return step("Set timer for ${formatDuration(it.seconds)}", it)
        }

        // 8. Flashlight / Torch
        if (lower.contains("flashlight") || lower.contains("torch") || lower == "lights on" || lower == "lights off") {
            val off = lower.contains("off") || lower.contains("disable") || lower.contains("stop")
            return step(
                if (off) "Turn off flashlight" else "Turn on flashlight",
                KleventAction.ToggleFlashlight(!off)
            )
        }

        // 9. Do Not Disturb
        if (lower.contains("do not disturb") || Regex("\\bdnd\\b").containsMatchIn(lower) || lower.contains("silent mode")) {
            val off = lower.contains("off") || lower.contains("disable") || lower.contains("stop") || lower.contains("end")
            return step(
                if (off) "Disable Do Not Disturb" else "Enable Do Not Disturb",
                KleventAction.SetDnd(!off)
            )
        }

        // 10. Brightness
        if (lower.contains("brightness") || lower.startsWith("dim ") || lower == "dim screen") {
            val pct = extractPercent(lower) ?: when {
                lower.contains("max") || lower.contains("full") || lower.contains("brightest") -> 100
                lower.contains("half") || lower.contains("medium") -> 50
                lower.contains("dim") || lower.contains("low") || lower.contains("min") -> 20
                lower.contains("high") || lower.contains("bright") -> 85
                else -> 50
            }
            return step("Set brightness to $pct%", KleventAction.SetBrightness(pct.coerceIn(1, 100)))
        }

        // 11. Volume & Mute
        parseVolume(lower)?.let { act ->
            val desc = when {
                act.mute == true -> "Mute ${act.stream.name.lowercase()} volume"
                act.mute == false -> "Unmute ${act.stream.name.lowercase()} volume"
                act.percent != null -> "Set ${act.stream.name.lowercase()} volume to ${act.percent}%"
                (act.deltaPercent ?: 0) > 0 -> "Increase ${act.stream.name.lowercase()} volume"
                else -> "Decrease ${act.stream.name.lowercase()} volume"
            }
            return step(desc, act)
        }

        // 12. Battery & Time
        if (lower.contains("battery") && !lower.contains("settings") && !lower.contains("saver")) {
            return step("Check battery status", KleventAction.ReadBatteryStatus)
        }
        if (Regex("\\b(?:what(?:'s|\\s+is)\\s+the\\s+time|current\\s+time|what\\s+time|today(?:'s)?\\s+date|what\\s+date)\\b").containsMatchIn(lower)) {
            return step("Read time and date", KleventAction.ReadTimeDate)
        }

        // 13. System Settings panels (Wi-Fi, Bluetooth, Data, Airplane, etc.)
        parseSettings(lower)?.let { panel ->
            return step("Open ${panel.name.lowercase().replace('_', ' ')} settings", KleventAction.OpenSetting(panel))
        }

        // 14. Screen Automation (Accessibility)
        parseAccessibility(text, lower)?.let { (desc, action) ->
            return step(desc, action)
        }

        // 15. Media playback controls
        when {
            Regex("^(?:next|skip)(?:\\s+(?:song|track|music|video))?$").matches(lower) ->
                return step("Next track", KleventAction.ControlMedia(MediaCommand.NEXT))
            Regex("^(?:previous|prev|last)(?:\\s+(?:song|track|music))?$").matches(lower) ->
                return step("Previous track", KleventAction.ControlMedia(MediaCommand.PREVIOUS))
            Regex("^(?:pause|resume|play)(?:\\s+(?:music|song|media|playback))?$").matches(lower) ->
                return step("Toggle media playback", KleventAction.ControlMedia(MediaCommand.PLAY_PAUSE))
            Regex("^stop\\s+(?:music|song|media|playback)$").matches(lower) ->
                return step("Stop media playback", KleventAction.ControlMedia(MediaCommand.STOP))
        }

        // 16. YouTube / Music Search / Web Search / URL
        Regex("^(?:open\\s+youtube\\s+and\\s+)?(?:play|search|find|watch)\\s+(.+?)\\s+on\\s+youtube$", RegexOption.IGNORE_CASE)
            .find(text)?.let {
                val q = it.groupValues[1].trim()
                return step("Play \"$q\" on YouTube", KleventAction.PlayYouTube(q))
            }
        Regex("^(?:search\\s+youtube\\s+(?:for\\s+)?|youtube\\s+)(.+)$", RegexOption.IGNORE_CASE)
            .find(text)?.let {
                val q = it.groupValues[1].trim()
                return step("Search YouTube: $q", KleventAction.PlayYouTube(q))
            }
        Regex("^(?:play|listen\\s+to)\\s+(.+?)(?:\\s+on\\s+(?:spotify|music))?$", RegexOption.IGNORE_CASE)
            .find(text)?.let {
                val q = it.groupValues[1].trim()
                return step("Play music: $q", KleventAction.PlayMusic(q))
            }
        Regex("^(?:search(?:\\s+google|\\s+the\\s+web|\\s+online)?\\s+(?:for\\s+)?|google\\s+|look\\s+up\\s+)(.+)$", RegexOption.IGNORE_CASE)
            .find(text)?.let {
                val q = it.groupValues[1].trim()
                return step("Search web: $q", KleventAction.SearchWeb(q))
            }
        Regex("^(?:open\\s+|go\\s+to\\s+)?((?:https?://)?[a-z0-9-]+\\.[a-z]{2,}(?:/\\S*)?)$", RegexOption.IGNORE_CASE)
            .find(text)?.let {
                val rawUrl = it.groupValues[1].trim()
                val url = if (rawUrl.startsWith("http")) rawUrl else "https://$rawUrl"
                return step("Open $rawUrl", KleventAction.OpenUrl(url))
            }

        // 17. Open App
        Regex("^(?:open|launch|start)\\s+(?:the\\s+)?(?:app\\s+)?(.+?)(?:\\s+app)?$", RegexOption.IGNORE_CASE)
            .find(text)?.let {
                val appName = it.groupValues[1].trim()
                if (appName.isNotEmpty()) {
                    return step("Open $appName", KleventAction.OpenApp(appName))
                }
            }

        // 18. Greetings / identity
        if (Regex("^(?:hi|hello|hey|who\\s+are\\s+you|what(?:'s|\\s+is)\\s+your\\s+name)$").matches(lower)) {
            return step(
                "Introduce Klevent",
                KleventAction.Speak("I'm Klevent, your voice mobile AI. Tell me a command or a multi-step task and I'll complete it on your phone.")
            )
        }

        // 19. Wait
        Regex("^wait\\s+(\\d+)\\s*(s|sec|secs|second|seconds|ms)?$", RegexOption.IGNORE_CASE)
            .find(text)?.let {
                val n = it.groupValues[1].toLongOrNull() ?: 1L
                val isMs = it.groupValues[2].lowercase() == "ms"
                val ms = (if (isMs) n else n * 1000L).coerceIn(100L, 10000L)
                return step("Wait ${ms}ms", KleventAction.WaitMs(ms))
            }

        return step("Needs AI planning: \"$text\"", KleventAction.Unknown(text))
    }

    private fun parseWhatsApp(text: String): KleventAction.SendWhatsApp? {
        val patterns = listOf(
            Regex("^(?:send\\s+(?:a\\s+)?whatsapp(?:\\s+message)?\\s+to|whatsapp)\\s+(.+?)\\s+(?:saying|that|:|message)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:send\\s+(?:a\\s+)?message\\s+on\\s+whatsapp\\s+to)\\s+(.+?)\\s+(?:saying|that|:)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:send\\s+(?:a\\s+)?whatsapp(?:\\s+message)?\\s+to|whatsapp)\\s+(.+)$", RegexOption.IGNORE_CASE)
        )
        for ((idx, regex) in patterns.withIndex()) {
            val m = regex.find(text) ?: continue
            val target = m.groupValues[1].trim()
            val body = if (idx < 2) m.groupValues[2].trim() else ""
            if (target.isNotEmpty()) return KleventAction.SendWhatsApp(target, body)
        }
        return null
    }

    private fun parseSms(text: String): KleventAction.SendSms? {
        val patterns = listOf(
            Regex("^(?:send\\s+(?:an?\\s+)?(?:sms|text(?:\\s+message)?)\\s+to|text|sms)\\s+(.+?)\\s+(?:saying|that|:)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:send\\s+(?:an?\\s+)?(?:sms|text(?:\\s+message)?)\\s+to|text|sms)\\s+(.+)$", RegexOption.IGNORE_CASE)
        )
        for ((idx, regex) in patterns.withIndex()) {
            val m = regex.find(text) ?: continue
            val target = m.groupValues[1].trim()
            val body = if (idx == 0) m.groupValues[2].trim() else ""
            if (target.isNotEmpty()) return KleventAction.SendSms(target, body)
        }
        return null
    }

    private fun parseEmail(text: String): KleventAction.SendEmail? {
        val r = Regex("^(?:send\\s+(?:an?\\s+)?email\\s+to|email)\\s+(\\S+)(?:\\s+(?:subject|about)\\s+(.+?))?(?:\\s+(?:saying|body)\\s+(.+))?$", RegexOption.IGNORE_CASE)
        val m = r.find(text) ?: return null
        val to = m.groupValues[1].trim()
        val subject = m.groupValues[2].trim()
        val body = m.groupValues[3].trim()
        return KleventAction.SendEmail(to, subject, body)
    }

    private fun parseCall(text: String): KleventAction.MakeCall? {
        val r = Regex("^(?:call|phone|dial|ring)\\s+(.+)$", RegexOption.IGNORE_CASE)
        val m = r.find(text) ?: return null
        val target = m.groupValues[1].trim()
        if (target.isEmpty() || target.lowercase() == "back") return null
        return KleventAction.MakeCall(target)
    }

    private fun parseReminder(text: String): KleventAction.CreateReminder? {
        val inRegex = Regex("^remind\\s+me\\s+in\\s+(.+?)\\s+to\\s+(.+)$", RegexOption.IGNORE_CASE)
        inRegex.find(text)?.let {
            val durStr = it.groupValues[1].trim()
            val body = it.groupValues[2].trim()
            val secs = parseDurationSeconds(durStr)
            return KleventAction.CreateReminder(
                text = body,
                whenText = "in $durStr",
                delayMillis = secs?.times(1000L)
            )
        }
        val toInRegex = Regex("^remind\\s+me\\s+to\\s+(.+?)\\s+in\\s+(.+)$", RegexOption.IGNORE_CASE)
        toInRegex.find(text)?.let {
            val body = it.groupValues[1].trim()
            val durStr = it.groupValues[2].trim()
            val secs = parseDurationSeconds(durStr)
            return KleventAction.CreateReminder(
                text = body,
                whenText = "in $durStr",
                delayMillis = secs?.times(1000L)
            )
        }
        val simpleRegex = Regex("^(?:remind\\s+me\\s+to|add\\s+reminder|create\\s+reminder|reminder)[:\\s]+(.+)$", RegexOption.IGNORE_CASE)
        simpleRegex.find(text)?.let {
            val body = it.groupValues[1].trim()
            if (body.isNotEmpty()) return KleventAction.CreateReminder(text = body)
        }
        return null
    }

    private fun parseNote(text: String): KleventAction.CreateNote? {
        val r = Regex("^(?:take\\s+a?\\s*note|make\\s+a?\\s*note|create\\s+a?\\s*note|save\\s+(?:a\\s+)?note|add\\s+note|note)[:\\s]+(.+)$", RegexOption.IGNORE_CASE)
        val m = r.find(text) ?: return null
        val content = m.groupValues[1].trim()
        if (content.isEmpty()) return null
        val title = content.split(" ").take(4).joinToString(" ").replaceFirstChar { it.uppercase() }
        return KleventAction.CreateNote(title = title, content = content)
    }

    private fun parseAlarm(text: String): KleventAction.SetAlarm? {
        if (!text.lowercase().contains("alarm")) return null
        val timeRegex = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(a\\.?m\\.?|p\\.?m\\.?)?", RegexOption.IGNORE_CASE)
        val m = timeRegex.find(text) ?: return null
        var hour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull() ?: 0
        val ampm = m.groupValues[3].lowercase().replace(".", "")
        if (ampm == "pm" && hour in 1..11) hour += 12
        if (ampm == "am" && hour == 12) hour = 0
        if (hour !in 0..23 || minute !in 0..59) return null

        val explicitLabel = Regex("(?:labeled|called|named)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.get(1)?.trim()
        val afterTime = if (m.range.last + 1 < text.length) text.substring(m.range.last + 1) else ""
        val fallbackLabel = Regex("(?:for)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .find(afterTime)?.groupValues?.get(1)?.trim()
        val label = explicitLabel ?: fallbackLabel.orEmpty()
        return KleventAction.SetAlarm(hour, minute, label)
    }

    private fun parseTimer(text: String): KleventAction.SetTimer? {
        if (!text.lowercase().contains("timer")) return null
        val seconds = parseDurationSeconds(text) ?: return null
        val labelRegex = Regex("(?:called|labeled|named|for\\s+(?!\\d+\\s*(?:h|hr|hour|m|min|minute|s|sec|second)))(.+)$", RegexOption.IGNORE_CASE)
        val label = labelRegex.find(text)?.groupValues?.get(1)?.trim().orEmpty()
        return KleventAction.SetTimer(seconds, label)
    }

    private fun parseVolume(lower: String): KleventAction.SetVolume? {
        val stream = when {
            lower.contains("alarm volume") -> AudioStreamKind.ALARM
            lower.contains("ring") || lower.contains("ringer") -> AudioStreamKind.RING
            lower.contains("notification volume") -> AudioStreamKind.NOTIFICATION
            else -> AudioStreamKind.MEDIA
        }
        return when {
            Regex("\\bunmute\\b").containsMatchIn(lower) -> KleventAction.SetVolume(stream, mute = false)
            Regex("\\bmute\\b").containsMatchIn(lower) -> KleventAction.SetVolume(stream, mute = true)
            lower.contains("volume") -> {
                val pct = extractPercent(lower)
                when {
                    pct != null -> KleventAction.SetVolume(stream, percent = pct.coerceIn(0, 100))
                    lower.contains("max") || lower.contains("full") -> KleventAction.SetVolume(stream, percent = 100)
                    lower.contains("half") -> KleventAction.SetVolume(stream, percent = 50)
                    lower.contains("up") || lower.contains("increase") || lower.contains("louder") || lower.contains("raise") ->
                        KleventAction.SetVolume(stream, deltaPercent = 20)
                    lower.contains("down") || lower.contains("decrease") || lower.contains("quieter") || lower.contains("lower") ->
                        KleventAction.SetVolume(stream, deltaPercent = -20)
                    else -> null
                }
            }
            lower == "louder" -> KleventAction.SetVolume(stream, deltaPercent = 20)
            lower == "quieter" -> KleventAction.SetVolume(stream, deltaPercent = -20)
            else -> null
        }
    }

    private fun parseSettings(lower: String): SettingPanel? {
        return when {
            lower.contains("wi-fi") || lower.contains("wifi") || lower.contains("internet") -> SettingPanel.INTERNET
            lower.contains("bluetooth") -> SettingPanel.BLUETOOTH
            lower.contains("airplane") || lower.contains("flight mode") -> SettingPanel.AIRPLANE
            lower.contains("mobile data") || lower.contains("cellular") -> SettingPanel.MOBILE_DATA
            lower.contains("location") || lower.contains("gps") -> SettingPanel.LOCATION
            lower.contains("accessibility") -> SettingPanel.ACCESSIBILITY
            lower.contains("display settings") -> SettingPanel.DISPLAY
            lower.contains("sound settings") -> SettingPanel.SOUND
            lower.contains("battery settings") || lower.contains("battery saver") -> SettingPanel.BATTERY
            lower == "open settings" || lower == "settings" -> SettingPanel.GENERAL
            else -> null
        }
    }

    private fun parseAccessibility(text: String, lower: String): Pair<String, KleventAction>? {
        return when {
            lower == "go back" || lower == "back" || lower == "press back" ->
                "Press Back" to KleventAction.PressBack
            lower == "go home" || lower == "home" || lower == "press home" || lower == "home screen" ->
                "Go to Home screen" to KleventAction.PressHome
            lower.contains("recent apps") || lower == "recents" || lower == "app switcher" ->
                "Open recent apps" to KleventAction.OpenRecents
            lower.contains("open notifications") || lower.contains("show notifications") || lower.contains("pull down notifications") ->
                "Open notification shade" to KleventAction.OpenNotifications
            lower.contains("screenshot") || lower.contains("capture screen") ->
                "Take screenshot" to KleventAction.TakeScreenshot
            lower.startsWith("scroll down") || lower == "swipe up" ->
                "Scroll down" to KleventAction.ScrollScreen(ScrollDirection.DOWN)
            lower.startsWith("scroll up") || lower == "swipe down" ->
                "Scroll up" to KleventAction.ScrollScreen(ScrollDirection.UP)
            lower.startsWith("scroll left") || lower == "swipe right" ->
                "Scroll left" to KleventAction.ScrollScreen(ScrollDirection.LEFT)
            lower.startsWith("scroll right") || lower == "swipe left" ->
                "Scroll right" to KleventAction.ScrollScreen(ScrollDirection.RIGHT)
            else -> {
                Regex("^(?:tap|click|press)\\s+(?:on\\s+|the\\s+)?(.+)$", RegexOption.IGNORE_CASE)
                    .find(text)?.let {
                        val target = it.groupValues[1].trim().trim('"', '\'')
                        if (target.isNotEmpty()) return "Tap \"$target\"" to KleventAction.TapText(target)
                    }
                Regex("^type\\s+(.+)$", RegexOption.IGNORE_CASE)
                    .find(text)?.let {
                        val content = it.groupValues[1].trim().trim('"', '\'')
                        if (content.isNotEmpty()) return "Type \"$content\"" to KleventAction.TypeText(content)
                    }
                null
            }
        }
    }

    private fun extractPercent(lower: String): Int? {
        Regex("(\\d{1,3})\\s*(?:%|percent)?").find(lower)?.let { m ->
            val v = m.groupValues[1].toIntOrNull()
            if (v != null && v in 0..100) return v
        }
        return null
    }

    fun parseDurationSeconds(text: String): Int? {
        val lower = text.lowercase()
        var total = 0
        Regex("(\\d+)\\s*(?:h|hr|hrs|hour|hours)\\b").find(lower)?.let {
            total += (it.groupValues[1].toIntOrNull() ?: 0) * 3600
        }
        Regex("(\\d+)\\s*(?:m|min|mins|minute|minutes)\\b").find(lower)?.let {
            total += (it.groupValues[1].toIntOrNull() ?: 0) * 60
        }
        Regex("(\\d+)\\s*(?:s|sec|secs|second|seconds)\\b").find(lower)?.let {
            total += (it.groupValues[1].toIntOrNull() ?: 0)
        }
        return total.takeIf { it > 0 }
    }

    fun formatDuration(seconds: Int): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        val parts = mutableListOf<String>()
        if (h > 0) parts.add("${h}h")
        if (m > 0) parts.add("${m}m")
        if (s > 0 || parts.isEmpty()) parts.add("${s}s")
        return parts.joinToString(" ")
    }
}
