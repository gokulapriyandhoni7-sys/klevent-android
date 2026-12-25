package com.klevent.assistant.control

import com.klevent.assistant.data.KleventStore
import com.klevent.assistant.model.KleventAction
import com.klevent.assistant.model.SavedNote
import com.klevent.assistant.service.KleventAccessibilityService
import java.util.UUID

data class ActionOutcome(
    val success: Boolean,
    val message: String,
    val speakable: Boolean = true
)

class ActionExecutor(
    val device: DeviceControlManager,
    private val store: KleventStore
) {

    fun execute(action: KleventAction): ActionOutcome {
        return when (action) {
            // Device Controls
            is KleventAction.SetVolume -> {
                val (ok, msg) = device.setVolume(action.stream, action.percent, action.deltaPercent, action.mute)
                ActionOutcome(ok, msg)
            }
            is KleventAction.SetBrightness -> {
                val (ok, msg) = device.setBrightness(action.percent)
                ActionOutcome(ok, msg)
            }
            is KleventAction.ToggleFlashlight -> {
                val (ok, msg) = device.setFlashlight(action.enabled)
                ActionOutcome(ok, msg)
            }
            is KleventAction.SetDnd -> {
                val (ok, msg) = device.setDnd(action.enabled)
                ActionOutcome(ok, msg)
            }
            is KleventAction.OpenSetting -> {
                val (ok, msg) = device.openSetting(action.panel)
                ActionOutcome(ok, msg)
            }
            KleventAction.ReadBatteryStatus -> {
                val (ok, msg) = device.readBatteryStatus()
                ActionOutcome(ok, msg)
            }
            KleventAction.ReadTimeDate -> {
                val (ok, msg) = device.readTimeDate()
                ActionOutcome(ok, msg)
            }
            is KleventAction.ControlMedia -> {
                val (ok, msg) = device.controlMedia(action.command)
                ActionOutcome(ok, msg)
            }

            // Apps, Web & Media
            is KleventAction.OpenApp -> {
                val (ok, msg) = device.openApp(action.appName)
                ActionOutcome(ok, msg)
            }
            is KleventAction.SearchWeb -> {
                val (ok, msg) = device.searchWeb(action.query)
                ActionOutcome(ok, msg)
            }
            is KleventAction.PlayYouTube -> {
                val (ok, msg) = device.playYouTube(action.query)
                ActionOutcome(ok, msg)
            }
            is KleventAction.PlayMusic -> {
                val (ok, msg) = device.playMusic(action.query)
                ActionOutcome(ok, msg)
            }
            is KleventAction.OpenUrl -> {
                val (ok, msg) = device.openUrl(action.url)
                ActionOutcome(ok, msg)
            }

            // Alarms, Timers, Notes & Reminders
            is KleventAction.SetAlarm -> {
                val (ok, msg) = device.setAlarm(action.hour24, action.minute, action.label)
                ActionOutcome(ok, msg)
            }
            is KleventAction.SetTimer -> {
                val (ok, msg) = device.setTimer(action.seconds, action.label)
                ActionOutcome(ok, msg)
            }
            is KleventAction.CreateNote -> {
                store.addNote(
                    SavedNote(
                        id = UUID.randomUUID().toString(),
                        title = action.title,
                        content = action.content,
                        isReminder = false
                    )
                )
                ActionOutcome(true, "Saved note: \"${action.content}\".")
            }
            KleventAction.ListNotes -> {
                val notes = store.loadNotes().filterNot { it.isDone }
                if (notes.isEmpty()) {
                    ActionOutcome(true, "You have no active notes or reminders.")
                } else {
                    val preview = notes.take(3).joinToString("; ") { it.content }
                    ActionOutcome(true, "You have ${notes.size} items. Latest: $preview")
                }
            }
            is KleventAction.CreateReminder -> {
                val triggerAt = action.delayMillis?.let { System.currentTimeMillis() + it }
                store.addNote(
                    SavedNote(
                        id = UUID.randomUUID().toString(),
                        title = if (action.whenText.isNotEmpty()) "Reminder (${action.whenText})" else "Reminder",
                        content = action.text,
                        isReminder = true,
                        triggerAtMillis = triggerAt,
                        whenLabel = action.whenText
                    )
                )
                if (triggerAt != null) {
                    device.scheduleReminderNotification(action.text, triggerAt)
                    ActionOutcome(true, "Reminder set ${action.whenText}: \"${action.text}\".")
                } else {
                    ActionOutcome(true, "Saved reminder: \"${action.text}\".")
                }
            }

            // Calls, SMS, WhatsApp, Email
            is KleventAction.MakeCall -> {
                val (ok, msg) = device.makeCall(action.target)
                ActionOutcome(ok, msg)
            }
            is KleventAction.SendSms -> {
                val (ok, msg) = device.sendSmsDraft(action.target, action.body)
                ActionOutcome(ok, msg)
            }
            is KleventAction.SendWhatsApp -> {
                val (ok, msg) = device.sendWhatsAppDraft(action.target, action.body)
                ActionOutcome(ok, msg)
            }
            is KleventAction.SendEmail -> {
                val (ok, msg) = device.sendEmailDraft(action.to, action.subject, action.body)
                ActionOutcome(ok, msg)
            }

            // Screen Automation (Accessibility Service)
            is KleventAction.TapText -> requireAccessibility { svc ->
                if (svc.tapByText(action.text)) {
                    ActionOutcome(true, "Tapped \"${action.text}\".")
                } else {
                    ActionOutcome(false, "Could not find \"${action.text}\" on screen.")
                }
            }
            is KleventAction.TapCoords -> requireAccessibility { svc ->
                val ok = svc.tapAtPercent(action.xPercent, action.yPercent)
                ActionOutcome(ok, if (ok) "Tapped at ${action.xPercent}%, ${action.yPercent}%." else "Tap gesture cancelled.")
            }
            is KleventAction.ScrollScreen -> requireAccessibility { svc ->
                val ok = svc.scroll(action.direction)
                ActionOutcome(ok, if (ok) "Scrolled ${action.direction.name.lowercase()}." else "Scroll gesture failed.")
            }
            is KleventAction.TypeText -> requireAccessibility { svc ->
                if (svc.typeText(action.text)) {
                    ActionOutcome(true, "Typed \"${action.text}\".")
                } else {
                    ActionOutcome(false, "No editable text field focused on screen.")
                }
            }
            KleventAction.PressBack -> requireAccessibility { svc ->
                ActionOutcome(svc.performBack(), "Pressed Back.")
            }
            KleventAction.PressHome -> requireAccessibility { svc ->
                ActionOutcome(svc.performHome(), "Went to Home screen.")
            }
            KleventAction.OpenRecents -> requireAccessibility { svc ->
                ActionOutcome(svc.performRecents(), "Opened recent apps.")
            }
            KleventAction.OpenNotifications -> requireAccessibility { svc ->
                ActionOutcome(svc.performNotifications(), "Opened notifications.")
            }
            KleventAction.TakeScreenshot -> requireAccessibility { svc ->
                val ok = svc.performScreenshot()
                ActionOutcome(ok, if (ok) "Took a screenshot." else "Screenshot requires Android 9+.")
            }
            is KleventAction.WaitMs -> {
                runCatching { Thread.sleep(action.millis.coerceIn(100L, 10000L)) }
                ActionOutcome(true, "Waited ${action.millis}ms.", speakable = false)
            }

            is KleventAction.Speak -> ActionOutcome(true, action.message)
            is KleventAction.Unknown -> ActionOutcome(
                false,
                "I didn't recognize \"${action.rawText}\". Add an AI API key in Settings (Hybrid mode) or rephrase as a device command."
            )
        }
    }

    private fun requireAccessibility(block: (KleventAccessibilityService) -> ActionOutcome): ActionOutcome {
        val svc = KleventAccessibilityService.instance
            ?: return ActionOutcome(
                false,
                "Enable 'Klevent Screen Control' in Settings → Accessibility to run screen actions."
            )
        return block(svc)
    }
}
