# Klevent — Voice Mobile AI for Android

Klevent is a lightweight, native Kotlin Android AI assistant that listens to your voice, plans multi-step mobile tasks, and executes them directly on your phone using Android system APIs and Accessibility Screen Control.

## Key Capabilities

1. **Voice Interface & Quick Launch**
   - Tap the animated, audio-reactive orb to speak using Android `SpeechRecognizer` with live partial transcripts and spoken `TextToSpeech` replies.
   - Pull down Android's Quick Settings shade and add the **Klevent** tile to trigger voice mode from any app.
   - Optional foreground **Hands-Free Listening** service (`Settings → Voice & Safety`) listens for commands containing `"Klevent"` while enabled.

2. **Hybrid AI Task Engine**
   - **Instant Offline Parser** (`CommandParser.kt`): Executes single and compound multi-step voice commands with zero latency and no API key required.
   - **Optional Cloud AI Planner** (`AiClient.kt`): Plug in a **Google Gemini** or **OpenAI-compatible** API key (stored encrypted with Android Keystore AES/GCM) to break open-ended goals into ordered phone actions.

3. **All Five Mobile Control Categories**
   - **Device Controls**: Volume (media/ring/alarm/notification, mute/unmute, relative up/down), screen brightness, flashlight/torch, Do Not Disturb, Wi-Fi/Bluetooth/Airplane/Data/Display/Sound/Battery settings panels, battery status, time/date, media keys.
   - **Apps, Web & Media**: Launch any installed app by name, search Google/web, play on YouTube or Music apps, open URLs.
   - **Alarms, Timers, Notes & Reminders**: Set alarms with labels, set timers, save persistent notes, and schedule local notification reminders.
   - **Calls, SMS, WhatsApp & Email**: Contact lookup (with `READ_CONTACTS`), direct calls (with optional confirmation gate), pre-filled SMS, WhatsApp, and Email drafts.
   - **Screen Automation** (`KleventAccessibilityService`): Tap visible buttons by label, tap coordinates, scroll up/down/left/right, type into focused fields, press Back/Home/Recents, pull down notifications, and take screenshots (Android 9+).

4. **Task Routines & History**
   - Includes 5 one-tap multi-step routines (*Morning Briefing*, *Sleep Mode*, *25m Focus Session*, *Lo-Fi Study Break*, *Device Status Check*).
   - Create and save custom multi-step tasks and re-run anything from Task History.

## Example Voice Commands & Multi-Step Tasks

- `"Turn on flashlight"` / `"Dim brightness to 30%"`
- `"Set alarm for 7:30 am labeled Gym"`
- `"Remind me in 20 minutes to call Alex"`
- `"Take a note buy milk and eggs"`
- `"Send WhatsApp to Mom saying I am home and safe"`
- `"Turn off flashlight and then set volume to 15% and then turn on do not disturb and then set alarm for 7:00 am labeled Wake Up"`
- `"Open YouTube and search lo-fi beats"` (or `"Play lo-fi beats on YouTube"`)
- `"Scroll down"` / `"Tap Send"` / `"Type Hello"` / `"Take screenshot"` / `"Go back"`

## Installing on Your Android Phone

1. Copy `Klevent-debug.apk` to your phone (or install via ADB: `adb install Klevent-debug.apk`).
2. Allow installing from unknown apps if prompted by Android.
3. Open **Klevent → Settings** and enable the permissions you want:
   - **Microphone** (voice commands)
   - **Contacts & Phone Calls** (calling/messaging by contact name)
   - **Notifications** (reminders)
   - **Modify System Settings** (brightness)
   - **Do Not Disturb Access** (DND & ringer control)
   - **Accessibility Screen Control** (*Klevent Screen Control* — tap, scroll, type, Back/Home, screenshots)
4. *(Optional)* Enter your Gemini or OpenAI-compatible API key in **Settings → AI Brain** and tap **Test AI**.

## Building & Testing Locally

```bash
cd klevent-android
gradle testDebugUnitTest assembleDebug
```

The debug APK outputs to `app/build/outputs/apk/debug/app-debug.apk`.
