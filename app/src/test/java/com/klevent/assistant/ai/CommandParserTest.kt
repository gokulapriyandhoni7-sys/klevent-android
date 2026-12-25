package com.klevent.assistant.ai

import com.klevent.assistant.model.AudioStreamKind
import com.klevent.assistant.model.KleventAction
import com.klevent.assistant.model.MediaCommand
import com.klevent.assistant.model.ScrollDirection
import com.klevent.assistant.model.SettingPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandParserTest {

    @Test
    fun parsesDeviceControlsAndWakeWord() {
        val torch = CommandParser.parse("Hey Klevent, turn on flashlight")
        assertFalse(torch.hasUnknownSteps)
        assertEquals(KleventAction.ToggleFlashlight(true), torch.task.steps.first().action)

        val bright = CommandParser.parse("dim brightness to 35%")
        assertEquals(KleventAction.SetBrightness(35), bright.task.steps.first().action)

        val vol = CommandParser.parse("set ring volume to 80%")
        assertEquals(
            KleventAction.SetVolume(stream = AudioStreamKind.RING, percent = 80),
            vol.task.steps.first().action
        )

        val dnd = CommandParser.parse("enable do not disturb")
        assertEquals(KleventAction.SetDnd(true), dnd.task.steps.first().action)

        val wifi = CommandParser.parse("open Wi-Fi settings")
        assertEquals(KleventAction.OpenSetting(SettingPanel.INTERNET), wifi.task.steps.first().action)

        val media = CommandParser.parse("next song")
        assertEquals(KleventAction.ControlMedia(MediaCommand.NEXT), media.task.steps.first().action)
    }

    @Test
    fun parsesMultiStepTaskCompoundCommand() {
        val res = CommandParser.parse(
            "turn off flashlight and then set volume to 15% and then turn on do not disturb and then set alarm for 7:30 am labeled Wake Up"
        )
        assertFalse(res.hasUnknownSteps)
        assertEquals(4, res.task.steps.size)
        assertEquals(KleventAction.ToggleFlashlight(false), res.task.steps[0].action)
        assertEquals(KleventAction.SetVolume(percent = 15), res.task.steps[1].action)
        assertEquals(KleventAction.SetDnd(true), res.task.steps[2].action)
        val alarm = res.task.steps[3].action as KleventAction.SetAlarm
        assertEquals(7, alarm.hour24)
        assertEquals(30, alarm.minute)
        assertEquals("Wake Up", alarm.label)
    }

    @Test
    fun preservesPayloadWithConjunctions() {
        val wa = CommandParser.parse("send WhatsApp to Mom saying I am home and dinner is ready")
        assertEquals(1, wa.task.steps.size)
        assertEquals(
            KleventAction.SendWhatsApp("Mom", "I am home and dinner is ready"),
            wa.task.steps[0].action
        )

        val note = CommandParser.parse("take a note buy milk and eggs")
        assertEquals(1, note.task.steps.size)
        val created = note.task.steps[0].action as KleventAction.CreateNote
        assertEquals("buy milk and eggs", created.content)
    }

    @Test
    fun parsesAppsWebMediaAndTimer() {
        val yt = CommandParser.parse("play lo-fi beats on YouTube")
        assertEquals(KleventAction.PlayYouTube("lo-fi beats"), yt.task.steps[0].action)

        val app = CommandParser.parse("open Spotify")
        assertEquals(KleventAction.OpenApp("Spotify"), app.task.steps[0].action)

        val web = CommandParser.parse("search Google for cricket score")
        assertEquals(KleventAction.SearchWeb("cricket score"), web.task.steps[0].action)

        val timer = CommandParser.parse("set timer for 1 hour 15 minutes for cake")
        val t = timer.task.steps[0].action as KleventAction.SetTimer
        assertEquals(4500, t.seconds)

        val reminder = CommandParser.parse("remind me in 20 minutes to call Alex")
        val r = reminder.task.steps[0].action as KleventAction.CreateReminder
        assertEquals("call Alex", r.text)
        assertEquals(1_200_000L, r.delayMillis)
    }

    @Test
    fun parsesCallsSmsAndAccessibility() {
        val call = CommandParser.parse("call Dad")
        assertEquals(KleventAction.MakeCall("Dad"), call.task.steps[0].action)

        val sms = CommandParser.parse("text 9876543210 saying on my way")
        assertEquals(KleventAction.SendSms("9876543210", "on my way"), sms.task.steps[0].action)

        val tap = CommandParser.parse("tap Send")
        assertEquals(KleventAction.TapText("Send"), tap.task.steps[0].action)

        val scroll = CommandParser.parse("scroll down")
        assertEquals(KleventAction.ScrollScreen(ScrollDirection.DOWN), scroll.task.steps[0].action)

        val type = CommandParser.parse("type hello Klevent")
        assertEquals(KleventAction.TypeText("hello Klevent"), type.task.steps[0].action)

        assertEquals(KleventAction.TakeScreenshot, CommandParser.parse("take screenshot").task.steps[0].action)
        assertEquals(KleventAction.PressBack, CommandParser.parse("go back").task.steps[0].action)
        assertEquals(KleventAction.PressHome, CommandParser.parse("go home").task.steps[0].action)
    }

    @Test
    fun marksOpenEndedTaskForHybridAi() {
        val res = CommandParser.parse("prepare my phone for a long overnight flight")
        assertTrue(res.hasUnknownSteps)
        assertTrue(res.task.steps[0].action is KleventAction.Unknown)
    }
}
