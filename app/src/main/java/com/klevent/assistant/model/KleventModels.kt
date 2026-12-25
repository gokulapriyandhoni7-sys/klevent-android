package com.klevent.assistant.model

enum class StepStatus {
    PENDING,
    RUNNING,
    DONE,
    FAILED,
    SKIPPED,
    NEEDS_CONFIRM
}

enum class TaskSource {
    OFFLINE,
    CLOUD_AI,
    ROUTINE
}

enum class AiMode {
    HYBRID,
    OFFLINE_ONLY,
    CLOUD_ONLY
}

enum class AiProvider {
    GEMINI,
    OPENAI_COMPATIBLE
}

enum class SettingPanel {
    WIFI,
    BLUETOOTH,
    INTERNET,
    MOBILE_DATA,
    AIRPLANE,
    BATTERY,
    DISPLAY,
    SOUND,
    LOCATION,
    ACCESSIBILITY,
    DND_ACCESS,
    WRITE_SETTINGS,
    GENERAL
}

enum class ScrollDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT
}

enum class MediaCommand {
    PLAY_PAUSE,
    NEXT,
    PREVIOUS,
    STOP
}

enum class AudioStreamKind {
    MEDIA,
    RING,
    ALARM,
    NOTIFICATION
}

sealed class KleventAction {
    // Device Controls
    data class SetVolume(
        val stream: AudioStreamKind = AudioStreamKind.MEDIA,
        val percent: Int? = null,
        val deltaPercent: Int? = null,
        val mute: Boolean? = null
    ) : KleventAction()

    data class SetBrightness(val percent: Int) : KleventAction()
    data class ToggleFlashlight(val enabled: Boolean) : KleventAction()
    data class SetDnd(val enabled: Boolean) : KleventAction()
    data class OpenSetting(val panel: SettingPanel) : KleventAction()
    data object ReadBatteryStatus : KleventAction()
    data object ReadTimeDate : KleventAction()
    data class ControlMedia(val command: MediaCommand) : KleventAction()

    // Apps, Web & Media
    data class OpenApp(val appName: String) : KleventAction()
    data class SearchWeb(val query: String) : KleventAction()
    data class PlayYouTube(val query: String) : KleventAction()
    data class PlayMusic(val query: String) : KleventAction()
    data class OpenUrl(val url: String) : KleventAction()

    // Alarms, Timers, Notes & Reminders
    data class SetAlarm(val hour24: Int, val minute: Int, val label: String = "") : KleventAction()
    data class SetTimer(val seconds: Int, val label: String = "") : KleventAction()
    data class CreateNote(val title: String, val content: String) : KleventAction()
    data object ListNotes : KleventAction()
    data class CreateReminder(
        val text: String,
        val whenText: String = "",
        val delayMillis: Long? = null
    ) : KleventAction()

    // Calls, SMS, WhatsApp & Email
    data class MakeCall(val target: String) : KleventAction()
    data class SendSms(val target: String, val body: String) : KleventAction()
    data class SendWhatsApp(val target: String, val body: String) : KleventAction()
    data class SendEmail(val to: String, val subject: String, val body: String) : KleventAction()

    // Screen Automation (Accessibility Service)
    data class TapText(val text: String) : KleventAction()
    data class TapCoords(val xPercent: Int, val yPercent: Int) : KleventAction()
    data class ScrollScreen(val direction: ScrollDirection) : KleventAction()
    data class TypeText(val text: String) : KleventAction()
    data object PressBack : KleventAction()
    data object PressHome : KleventAction()
    data object OpenRecents : KleventAction()
    data object OpenNotifications : KleventAction()
    data object TakeScreenshot : KleventAction()
    data class WaitMs(val millis: Long) : KleventAction()

    // Assistant reply
    data class Speak(val message: String) : KleventAction()

    // Unrecognized freeform command
    data class Unknown(val rawText: String) : KleventAction()
}

data class TaskStep(
    val id: String,
    val description: String,
    val action: KleventAction,
    var status: StepStatus = StepStatus.PENDING,
    var resultMessage: String = ""
)

data class KleventTask(
    val id: String,
    val goal: String,
    val source: TaskSource,
    val steps: MutableList<TaskStep>,
    val createdAt: Long = System.currentTimeMillis(),
    var summary: String = ""
)

data class ChatEntry(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val meta: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

data class SavedRoutine(
    val id: String,
    val name: String,
    val command: String,
    val iconTag: String = "TASK",
    val isBuiltIn: Boolean = false
)

data class SavedNote(
    val id: String,
    val title: String,
    val content: String,
    val isReminder: Boolean = false,
    val triggerAtMillis: Long? = null,
    val whenLabel: String = "",
    val isDone: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

data class TaskHistoryEntry(
    val id: String,
    val goal: String,
    val source: String,
    val completedSteps: Int,
    val totalSteps: Int,
    val summary: String,
    val timestamp: Long = System.currentTimeMillis()
)

data class AiConfig(
    val mode: AiMode = AiMode.HYBRID,
    val provider: AiProvider = AiProvider.GEMINI,
    val apiKey: String = "",
    val baseUrl: String = "",
    val model: String = "gemini-2.5-flash",
    val speakReplies: Boolean = true,
    val confirmCalls: Boolean = true,
    val continuousListening: Boolean = false
)
