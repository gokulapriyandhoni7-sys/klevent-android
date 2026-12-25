package com.klevent.assistant.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.klevent.assistant.R
import com.klevent.assistant.ai.AiClient
import com.klevent.assistant.ai.CommandParser
import com.klevent.assistant.control.ActionExecutor
import com.klevent.assistant.control.DeviceControlManager
import com.klevent.assistant.control.TaskRunner
import com.klevent.assistant.data.KleventStore
import com.klevent.assistant.model.AiConfig
import com.klevent.assistant.model.AiMode
import com.klevent.assistant.model.AiProvider
import com.klevent.assistant.model.ChatEntry
import com.klevent.assistant.model.KleventTask
import com.klevent.assistant.model.SavedNote
import com.klevent.assistant.model.SettingPanel
import com.klevent.assistant.model.StepStatus
import com.klevent.assistant.model.TaskSource
import com.klevent.assistant.model.TaskStep
import com.klevent.assistant.service.KleventAccessibilityService
import com.klevent.assistant.voice.KleventListeningService
import com.klevent.assistant.voice.VoiceManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : Activity(), VoiceManager.VoiceEvents, TaskRunner.TaskCallback {

    private lateinit var store: KleventStore
    private lateinit var device: DeviceControlManager
    private lateinit var executor: ActionExecutor
    private lateinit var runner: TaskRunner
    private lateinit var voice: VoiceManager
    private val aiPool = Executors.newSingleThreadExecutor()

    private val chatEntries = mutableListOf<ChatEntry>()
    private var currentConfig = AiConfig()
    private var currentTab = 0

    // Views
    private lateinit var badgeMode: TextView
    private lateinit var tabVoice: View
    private lateinit var tabTasks: View
    private lateinit var tabNotes: View
    private lateinit var tabSettings: View
    private lateinit var voiceScroll: ScrollView
    private lateinit var voiceOrb: VoiceOrbView
    private lateinit var txtStatus: TextView
    private lateinit var txtPartial: TextView
    private lateinit var cardActiveTask: LinearLayout
    private lateinit var txtTaskTitle: TextView
    private lateinit var txtTaskSource: TextView
    private lateinit var btnCancelTask: Button
    private lateinit var taskStepsContainer: LinearLayout
    private lateinit var quickChipsRow: LinearLayout
    private lateinit var chatContainer: LinearLayout
    private lateinit var inputCommand: EditText
    private lateinit var btnSendCommand: ImageButton
    private lateinit var routinesContainer: LinearLayout
    private lateinit var historyContainer: LinearLayout
    private lateinit var notesContainer: LinearLayout
    private lateinit var permissionsContainer: LinearLayout

    // Settings inputs
    private lateinit var spinnerAiMode: Spinner
    private lateinit var spinnerAiProvider: Spinner
    private lateinit var inputApiKey: EditText
    private lateinit var inputModel: EditText
    private lateinit var inputBaseUrl: EditText
    private lateinit var txtAiTestResult: TextView
    private lateinit var switchSpeakReplies: Switch
    private lateinit var switchConfirmCalls: Switch
    private lateinit var switchContinuous: Switch

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        store = KleventStore(this)
        device = DeviceControlManager(this)
        executor = ActionExecutor(device, store)
        runner = TaskRunner(executor, store, this)
        voice = VoiceManager(this, this)
        currentConfig = store.loadConfig()

        bindViews()
        setupNav()
        setupQuickChips()
        setupSettingsForm()
        refreshAllTabs()

        addChat(
            isUser = false,
            text = "Hi, I'm Klevent. Tap the orb and speak a command, or give me a multi-step task like \"turn on DND, set brightness to 40%, and set a 25 minute timer\".",
            meta = "READY"
        )

        handleLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) handleLaunchIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (currentTab == 3) renderPermissions()
        if (currentTab == 2) renderNotes()
    }

    override fun onDestroy() {
        voice.destroy()
        runner.release()
        aiPool.shutdownNow()
        super.onDestroy()
    }

    private fun handleLaunchIntent(intent: Intent) {
        val tab = intent.getIntExtra(EXTRA_OPEN_TAB, -1)
        if (tab in 0..3) selectTab(tab)
        val autoListen = intent.getBooleanExtra(EXTRA_AUTO_LISTEN, false) ||
            intent.action == Intent.ACTION_ASSIST ||
            intent.action == Intent.ACTION_VOICE_COMMAND
        if (autoListen) {
            selectTab(0)
            voiceOrb.postDelayed({ beginVoiceInput() }, 250L)
        }
    }

    private fun bindViews() {
        badgeMode = findViewById(R.id.badgeMode)
        tabVoice = findViewById(R.id.tabVoice)
        tabTasks = findViewById(R.id.tabTasks)
        tabNotes = findViewById(R.id.tabNotes)
        tabSettings = findViewById(R.id.tabSettings)
        voiceScroll = findViewById(R.id.voiceScroll)
        voiceOrb = findViewById(R.id.voiceOrb)
        txtStatus = findViewById(R.id.txtStatus)
        txtPartial = findViewById(R.id.txtPartial)
        cardActiveTask = findViewById(R.id.cardActiveTask)
        txtTaskTitle = findViewById(R.id.txtTaskTitle)
        txtTaskSource = findViewById(R.id.txtTaskSource)
        btnCancelTask = findViewById(R.id.btnCancelTask)
        taskStepsContainer = findViewById(R.id.taskStepsContainer)
        quickChipsRow = findViewById(R.id.quickChipsRow)
        chatContainer = findViewById(R.id.chatContainer)
        inputCommand = findViewById(R.id.inputCommand)
        btnSendCommand = findViewById(R.id.btnSendCommand)
        routinesContainer = findViewById(R.id.routinesContainer)
        historyContainer = findViewById(R.id.historyContainer)
        notesContainer = findViewById(R.id.notesContainer)
        permissionsContainer = findViewById(R.id.permissionsContainer)

        spinnerAiMode = findViewById(R.id.spinnerAiMode)
        spinnerAiProvider = findViewById(R.id.spinnerAiProvider)
        inputApiKey = findViewById(R.id.inputApiKey)
        inputModel = findViewById(R.id.inputModel)
        inputBaseUrl = findViewById(R.id.inputBaseUrl)
        txtAiTestResult = findViewById(R.id.txtAiTestResult)
        switchSpeakReplies = findViewById(R.id.switchSpeakReplies)
        switchConfirmCalls = findViewById(R.id.switchConfirmCalls)
        switchContinuous = findViewById(R.id.switchContinuous)

        voiceOrb.setOnClickListener { beginVoiceInput() }
        btnCancelTask.setOnClickListener {
            runner.abort()
            toast("Stopping task...")
        }
        btnSendCommand.setOnClickListener { submitTypedCommand() }
        inputCommand.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitTypedCommand()
                true
            } else false
        }
        findViewById<Button>(R.id.btnNewRoutine).setOnClickListener { showNewRoutineDialog() }
        findViewById<Button>(R.id.btnNewNote).setOnClickListener { showNewNoteDialog() }
        findViewById<Button>(R.id.btnSaveAi).setOnClickListener { saveSettingsFromUi(showToast = true) }
        findViewById<Button>(R.id.btnTestAi).setOnClickListener { testAiConnection() }
    }

    private fun setupNav() {
        findViewById<View>(R.id.navVoice).setOnClickListener { selectTab(0) }
        findViewById<View>(R.id.navTasks).setOnClickListener { selectTab(1) }
        findViewById<View>(R.id.navNotes).setOnClickListener { selectTab(2) }
        findViewById<View>(R.id.navSettings).setOnClickListener { selectTab(3) }
    }

    private fun selectTab(index: Int) {
        currentTab = index
        tabVoice.visibility = if (index == 0) View.VISIBLE else View.GONE
        tabTasks.visibility = if (index == 1) View.VISIBLE else View.GONE
        tabNotes.visibility = if (index == 2) View.VISIBLE else View.GONE
        tabSettings.visibility = if (index == 3) View.VISIBLE else View.GONE

        val icons = listOf<ImageView>(
            findViewById(R.id.iconNavVoice),
            findViewById(R.id.iconNavTasks),
            findViewById(R.id.iconNavNotes),
            findViewById(R.id.iconNavSettings)
        )
        val labels = listOf<TextView>(
            findViewById(R.id.labelNavVoice),
            findViewById(R.id.labelNavTasks),
            findViewById(R.id.labelNavNotes),
            findViewById(R.id.labelNavSettings)
        )
        val activeColor = getColor(R.color.accent_teal)
        val mutedColor = getColor(R.color.text_muted)
        for (i in 0..3) {
            icons[i].setColorFilter(if (i == index) activeColor else mutedColor)
            labels[i].setTextColor(if (i == index) activeColor else mutedColor)
            labels[i].setTypeface(null, if (i == index) Typeface.BOLD else Typeface.NORMAL)
        }
        if (index == 1) renderTasks()
        if (index == 2) renderNotes()
        if (index == 3) renderPermissions()
    }

    private fun setupQuickChips() {
        val chips = listOf(
            "Flashlight On" to "turn on flashlight",
            "Flashlight Off" to "turn off flashlight",
            "Battery" to "check battery",
            "Time & Date" to "what time is it",
            "Focus 25m" to "turn on do not disturb and then set brightness to 40% and then set timer for 25 minutes for Focus",
            "Sleep Mode" to "turn off flashlight and then set volume to 15% and then turn on do not disturb and then set alarm for 7:00 am labeled Wake Up",
            "Play Lo-Fi" to "play lo-fi study beats on YouTube",
            "Take Note" to "take a note check groceries tonight"
        )
        quickChipsRow.removeAllViews()
        for ((label, cmd) in chips) {
            val tv = TextView(this).apply {
                text = label
                textSize = 12f
                setTextColor(getColor(R.color.text_primary))
                setBackgroundResource(R.drawable.bg_chip)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener { handleCommand(cmd, TaskSource.OFFLINE) }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(8)
            }
            quickChipsRow.addView(tv, lp)
        }
    }

    private fun beginVoiceInput() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        voice.silence()
        voice.toggleListening()
    }

    private fun submitTypedCommand() {
        val text = inputCommand.text.toString().trim()
        if (text.isEmpty()) return
        inputCommand.setText("")
        handleCommand(text, TaskSource.OFFLINE)
    }

    private fun handleCommand(rawInput: String, preferredSource: TaskSource) {
        selectTab(0)
        addChat(isUser = true, text = rawInput)

        val mode = currentConfig.mode
        val offlineParse = CommandParser.parse(rawInput, preferredSource)
        val hasAiKey = currentConfig.apiKey.isNotBlank() ||
            (currentConfig.provider == AiProvider.OPENAI_COMPATIBLE && currentConfig.baseUrl.isNotBlank())

        val shouldUseCloud = when (mode) {
            AiMode.OFFLINE_ONLY -> false
            AiMode.CLOUD_ONLY -> true
            AiMode.HYBRID -> offlineParse.hasUnknownSteps && hasAiKey
        }

        if (!shouldUseCloud) {
            if (mode == AiMode.CLOUD_ONLY && !hasAiKey) {
                val msg = "Add an API key in Settings to use Cloud AI mode, or switch to Hybrid mode."
                addChat(false, msg, "CONFIG")
                if (currentConfig.speakReplies) voice.speak(msg)
                return
            }
            runTaskWithUi(offlineParse.task)
            return
        }

        // Delegate open-ended / complex task planning to Cloud AI
        voiceOrb.setOrbMode(VoiceOrbView.OrbMode.THINKING)
        txtStatus.text = getString(R.string.status_thinking)
        val contextInfo = buildDeviceContext()
        val cfg = currentConfig
        aiPool.execute {
            val aiResult = AiClient.planTask(rawInput, cfg, contextInfo)
            runOnUiThread {
                if (aiResult.task != null) {
                    runTaskWithUi(aiResult.task)
                } else {
                    val note = aiResult.error ?: "Cloud AI unavailable."
                    addChat(false, "Cloud AI fallback: $note", "HYBRID")
                    runTaskWithUi(offlineParse.task)
                }
            }
        }
    }

    private fun buildDeviceContext(): String {
        val now = SimpleDateFormat("EEE yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        val battery = device.getBatteryPercent()
        val apps = device.getInstalledAppNames(25).joinToString(", ")
        val access = if (KleventAccessibilityService.isConnected()) "enabled" else "disabled"
        return "Time=$now; Battery=$battery%; Accessibility=$access; SampleApps=[$apps]"
    }

    private fun runTaskWithUi(task: KleventTask) {
        voiceOrb.setOrbMode(VoiceOrbView.OrbMode.RUNNING)
        txtStatus.text = getString(R.string.status_running)
        txtPartial.visibility = View.GONE
        runner.start(task, requireCallConfirm = currentConfig.confirmCalls)
    }

    // --- VoiceManager Callbacks ---
    override fun onListeningChanged(listening: Boolean) {
        if (listening) {
            voiceOrb.setOrbMode(VoiceOrbView.OrbMode.LISTENING)
            txtStatus.text = getString(R.string.status_listening)
            txtPartial.text = ""
            txtPartial.visibility = View.VISIBLE
        } else if (!runner.active) {
            voiceOrb.setOrbMode(VoiceOrbView.OrbMode.IDLE)
            txtStatus.text = getString(R.string.status_ready)
        }
    }

    override fun onPartialSpeech(text: String) {
        txtPartial.visibility = View.VISIBLE
        txtPartial.text = "\"$text\""
    }

    override fun onFinalSpeech(text: String) {
        txtPartial.visibility = View.GONE
        handleCommand(text, TaskSource.OFFLINE)
    }

    override fun onAudioLevel(normalized: Float) {
        voiceOrb.setAudioLevel(normalized)
    }

    override fun onSpeechError(message: String) {
        txtPartial.visibility = View.GONE
        txtStatus.text = message
        voiceOrb.setOrbMode(VoiceOrbView.OrbMode.IDLE)
    }

    // --- TaskRunner Callbacks ---
    override fun onTaskStateChanged(task: KleventTask) {
        renderActiveTask(task)
    }

    override fun onCallConfirmationNeeded(step: TaskStep, onApprove: () -> Unit, onSkip: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle("Confirm Call")
            .setMessage("Klevent is ready to: ${step.description}. Proceed?")
            .setPositiveButton("Call Now") { _, _ -> onApprove() }
            .setNegativeButton("Skip") { _, _ -> onSkip() }
            .setOnCancelListener { onSkip() }
            .show()
    }

    override fun onTaskCompleted(task: KleventTask, summaryMessage: String) {
        renderActiveTask(task)
        voiceOrb.setOrbMode(VoiceOrbView.OrbMode.IDLE)
        txtStatus.text = getString(R.string.status_ready)
        addChat(false, summaryMessage, "${task.source.name} • ${task.steps.size} step${if (task.steps.size == 1) "" else "s"}")
        if (currentConfig.speakReplies) {
            voice.speak(summaryMessage)
        }
        if (currentTab == 1) renderTasks()
        if (currentTab == 2) renderNotes()
    }

    private fun renderActiveTask(task: KleventTask) {
        cardActiveTask.visibility = View.VISIBLE
        txtTaskTitle.text = task.goal
        txtTaskSource.text = task.source.name.replace('_', ' ')
        btnCancelTask.visibility = if (runner.active) View.VISIBLE else View.GONE

        taskStepsContainer.removeAllViews()
        for (step in task.steps) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(0, dp(5), 0, dp(5))
            }
            val (symbol, colorRes) = when (step.status) {
                StepStatus.PENDING -> "○" to R.color.text_muted
                StepStatus.RUNNING -> "●" to R.color.accent_blue
                StepStatus.DONE -> "✓" to R.color.status_ok
                StepStatus.FAILED -> "✕" to R.color.status_err
                StepStatus.SKIPPED -> "⊘" to R.color.status_warn
                StepStatus.NEEDS_CONFIRM -> "?" to R.color.status_warn
            }
            val badge = TextView(this).apply {
                text = symbol
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(getColor(colorRes))
                setPadding(0, 0, dp(10), 0)
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = step.description
                textSize = 13f
                setTextColor(getColor(R.color.text_primary))
            })
            if (step.resultMessage.isNotBlank()) {
                col.addView(TextView(this).apply {
                    text = step.resultMessage
                    textSize = 11f
                    setTextColor(getColor(if (step.status == StepStatus.FAILED) R.color.status_err else R.color.text_secondary))
                })
            }
            row.addView(badge)
            row.addView(col)
            taskStepsContainer.addView(row)
        }
    }

    private fun addChat(isUser: Boolean, text: String, meta: String = "") {
        chatEntries.add(ChatEntry(UUID.randomUUID().toString(), isUser, text, meta))
        if (chatEntries.size > 30) chatEntries.removeAt(0)
        renderChat()
        voiceScroll.post { voiceScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun renderChat() {
        chatContainer.removeAllViews()
        for (entry in chatEntries) {
            val wrapper = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (entry.isUser) Gravity.END else Gravity.START
                setPadding(0, dp(4), 0, dp(4))
            }
            val bubble = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(if (entry.isUser) R.drawable.bg_bubble_user else R.drawable.bg_bubble_bot)
                setPadding(dp(12), dp(9), dp(12), dp(9))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (entry.isUser) marginStart = dp(42) else marginEnd = dp(32)
                }
                layoutParams = lp
            }
            bubble.addView(TextView(this).apply {
                text = entry.text
                textSize = 13.5f
                setTextColor(getColor(R.color.text_primary))
            })
            if (entry.meta.isNotBlank()) {
                bubble.addView(TextView(this).apply {
                    text = entry.meta
                    textSize = 10f
                    setTextColor(getColor(R.color.text_muted))
                    setPadding(0, dp(3), 0, 0)
                })
            }
            wrapper.addView(bubble)
            chatContainer.addView(wrapper)
        }
    }

    // --- Tab 1: Tasks & History ---
    private fun renderTasks() {
        routinesContainer.removeAllViews()
        for (routine in store.loadRoutines()) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(this).apply {
                text = routine.name
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(getColor(R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            top.addView(TextView(this).apply {
                text = if (routine.isBuiltIn) "PRESET" else "CUSTOM"
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(getColor(if (routine.isBuiltIn) R.color.accent_blue else R.color.accent_teal))
                setBackgroundResource(R.drawable.bg_pill)
                setPadding(dp(8), dp(3), dp(8), dp(3))
            })
            card.addView(top)
            card.addView(TextView(this).apply {
                text = routine.command
                textSize = 12f
                setTextColor(getColor(R.color.text_secondary))
                setPadding(0, dp(5), 0, dp(10))
            })
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            actions.addView(Button(this).apply {
                text = "Run Task"
                isAllCaps = false
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(getColor(R.color.text_on_accent))
                setBackgroundResource(R.drawable.bg_btn_primary)
                layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
                setOnClickListener { handleCommand(routine.command, TaskSource.ROUTINE) }
            })
            if (!routine.isBuiltIn) {
                actions.addView(Button(this).apply {
                    text = "Delete"
                    isAllCaps = false
                    textSize = 12f
                    setTextColor(getColor(R.color.status_err))
                    setBackgroundResource(R.drawable.bg_btn_secondary)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply {
                        marginStart = dp(8)
                    }
                    setPadding(dp(14), 0, dp(14), 0)
                    setOnClickListener {
                        store.deleteCustomRoutine(routine.id)
                        renderTasks()
                    }
                })
            }
            card.addView(actions)
            routinesContainer.addView(card)
        }

        historyContainer.removeAllViews()
        val history = store.loadHistory()
        if (history.isEmpty()) {
            historyContainer.addView(TextView(this).apply {
                text = "No completed tasks yet. Speak a command or run a preset above."
                textSize = 13f
                setTextColor(getColor(R.color.text_muted))
            })
        } else {
            val fmt = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
            for (h in history.take(15)) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.bg_card)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                }
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(TextView(this).apply {
                    text = h.goal
                    textSize = 13.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(getColor(R.color.text_primary))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(TextView(this).apply {
                    text = "${h.completedSteps}/${h.totalSteps}"
                    textSize = 11f
                    setTextColor(getColor(if (h.completedSteps == h.totalSteps) R.color.status_ok else R.color.status_warn))
                    setPadding(dp(8), 0, 0, 0)
                })
                card.addView(row)
                card.addView(TextView(this).apply {
                    text = "${fmt.format(Date(h.timestamp))} • ${h.source}"
                    textSize = 11f
                    setTextColor(getColor(R.color.text_muted))
                    setPadding(0, dp(2), 0, dp(4))
                })
                card.addView(TextView(this).apply {
                    text = h.summary
                    textSize = 12f
                    setTextColor(getColor(R.color.text_secondary))
                })
                card.setOnClickListener { handleCommand(h.goal, TaskSource.ROUTINE) }
                historyContainer.addView(card)
            }
        }
    }

    private fun showNewRoutineDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(4))
        }
        val nameInput = EditText(this).apply {
            hint = "Task name (e.g. Gym Mode)"
            setTextColor(getColor(R.color.text_primary))
            setHintTextColor(getColor(R.color.text_muted))
            setBackgroundResource(R.drawable.bg_input)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val cmdInput = EditText(this).apply {
            hint = "Commands (e.g. set volume to 80% and then open Spotify)"
            minLines = 3
            gravity = Gravity.TOP
            setTextColor(getColor(R.color.text_primary))
            setHintTextColor(getColor(R.color.text_muted))
            setBackgroundResource(R.drawable.bg_input)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        box.addView(nameInput)
        box.addView(cmdInput)

        AlertDialog.Builder(this)
            .setTitle("Create Multi-Step Task")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val n = nameInput.text.toString().trim()
                val c = cmdInput.text.toString().trim()
                if (n.isNotEmpty() && c.isNotEmpty()) {
                    store.addCustomRoutine(n, c)
                    renderTasks()
                    toast("Saved task \"$n\".")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // --- Tab 2: Notes & Reminders ---
    private fun renderNotes() {
        notesContainer.removeAllViews()
        val notes = store.loadNotes()
        if (notes.isEmpty()) {
            notesContainer.addView(TextView(this).apply {
                text = "No notes or reminders yet. Say \"take a note ...\" or tap + Add Note."
                textSize = 13f
                setTextColor(getColor(R.color.text_muted))
            })
            return
        }
        for (note in notes) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                alpha = if (note.isDone) 0.55f else 1f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(this).apply {
                text = if (note.isDone) "✓ ${note.title}" else note.title
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(getColor(R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            top.addView(TextView(this).apply {
                text = if (note.isReminder) "REMINDER" else "NOTE"
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(getColor(if (note.isReminder) R.color.status_warn else R.color.accent_teal))
                setBackgroundResource(R.drawable.bg_pill)
                setPadding(dp(8), dp(3), dp(8), dp(3))
            })
            card.addView(top)
            card.addView(TextView(this).apply {
                text = note.content
                textSize = 13f
                setTextColor(getColor(R.color.text_secondary))
                setPadding(0, dp(5), 0, dp(8))
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(Button(this).apply {
                text = if (note.isDone) "Reopen" else "Mark Done"
                isAllCaps = false
                textSize = 12f
                setTextColor(getColor(R.color.text_primary))
                setBackgroundResource(R.drawable.bg_btn_secondary)
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
                setOnClickListener {
                    store.toggleNoteDone(note.id)
                    renderNotes()
                }
            })
            row.addView(Button(this).apply {
                text = "Delete"
                isAllCaps = false
                textSize = 12f
                setTextColor(getColor(R.color.status_err))
                setBackgroundResource(R.drawable.bg_btn_secondary)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                    marginStart = dp(8)
                }
                setPadding(dp(14), 0, dp(14), 0)
                setOnClickListener {
                    store.deleteNote(note.id)
                    renderNotes()
                }
            })
            card.addView(row)
            notesContainer.addView(card)
        }
    }

    private fun showNewNoteDialog() {
        val input = EditText(this).apply {
            hint = "Write a note..."
            minLines = 3
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setTextColor(getColor(R.color.text_primary))
            setHintTextColor(getColor(R.color.text_muted))
            setBackgroundResource(R.drawable.bg_input)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val box = LinearLayout(this).apply {
            setPadding(dp(18), dp(12), dp(18), dp(4))
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle("New Note")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isNotEmpty()) {
                    val title = text.split(" ").take(4).joinToString(" ").replaceFirstChar { it.uppercase() }
                    store.addNote(SavedNote(UUID.randomUUID().toString(), title, text))
                    renderNotes()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // --- Tab 3: Settings & Permissions ---
    private fun setupSettingsForm() {
        val modes = listOf("Hybrid (Recommended)", "Offline Only", "Cloud AI Only")
        spinnerAiMode.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, modes)
        spinnerAiMode.setSelection(currentConfig.mode.ordinal)

        val providers = listOf("Google Gemini", "OpenAI-Compatible")
        spinnerAiProvider.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, providers)
        spinnerAiProvider.setSelection(currentConfig.provider.ordinal)

        inputApiKey.setText(currentConfig.apiKey)
        inputModel.setText(currentConfig.model)
        inputBaseUrl.setText(currentConfig.baseUrl)
        switchSpeakReplies.isChecked = currentConfig.speakReplies
        switchConfirmCalls.isChecked = currentConfig.confirmCalls
        switchContinuous.isChecked = currentConfig.continuousListening

        switchContinuous.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    switchContinuous.isChecked = false
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
                    return@setOnCheckedChangeListener
                }
                val svc = Intent(this, KleventListeningService::class.java)
                startForegroundService(svc)
                toast("Hands-free listening started.")
            } else {
                val stop = Intent(this, KleventListeningService::class.java)
                    .setAction(KleventListeningService.ACTION_STOP)
                startService(stop)
                toast("Hands-free listening stopped.")
            }
            saveSettingsFromUi(showToast = false)
        }
        switchSpeakReplies.setOnCheckedChangeListener { _, _ -> saveSettingsFromUi(false) }
        switchConfirmCalls.setOnCheckedChangeListener { _, _ -> saveSettingsFromUi(false) }
        updateModeBadge()
    }

    private fun saveSettingsFromUi(showToast: Boolean) {
        val mode = AiMode.values()[spinnerAiMode.selectedItemPosition.coerceIn(0, 2)]
        val provider = AiProvider.values()[spinnerAiProvider.selectedItemPosition.coerceIn(0, 1)]
        val modelDefault = if (provider == AiProvider.GEMINI) "gemini-2.5-flash" else "gpt-4o-mini"
        val updated = AiConfig(
            mode = mode,
            provider = provider,
            apiKey = inputApiKey.text.toString().trim(),
            baseUrl = inputBaseUrl.text.toString().trim(),
            model = inputModel.text.toString().trim().ifEmpty { modelDefault },
            speakReplies = switchSpeakReplies.isChecked,
            confirmCalls = switchConfirmCalls.isChecked,
            continuousListening = switchContinuous.isChecked
        )
        currentConfig = updated
        store.saveConfig(updated)
        updateModeBadge()
        if (showToast) toast("Klevent settings saved securely.")
    }

    private fun updateModeBadge() {
        badgeMode.text = when (currentConfig.mode) {
            AiMode.HYBRID -> "HYBRID"
            AiMode.OFFLINE_ONLY -> "OFFLINE"
            AiMode.CLOUD_ONLY -> "CLOUD AI"
        }
    }

    private fun testAiConnection() {
        saveSettingsFromUi(false)
        txtAiTestResult.visibility = View.VISIBLE
        txtAiTestResult.setTextColor(getColor(R.color.accent_blue))
        txtAiTestResult.text = "Testing connection..."
        val cfg = currentConfig
        aiPool.execute {
            val (ok, msg) = AiClient.testConnection(cfg)
            runOnUiThread {
                txtAiTestResult.setTextColor(getColor(if (ok) R.color.status_ok else R.color.status_err))
                txtAiTestResult.text = msg
            }
        }
    }

    private fun renderPermissions() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val items = listOf(
            PermRow(
                "Microphone",
                "Required for voice commands",
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            ) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC) },
            PermRow(
                "Contacts",
                "Find phone numbers by contact name",
                checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
            ) { requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS) },
            PermRow(
                "Phone Calls",
                "Place direct calls (or use dialer)",
                checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            ) { requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), REQ_CALL) },
            PermRow(
                "Notifications",
                "Deliver reminders & hands-free status",
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                } else true
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
                }
            },
            PermRow(
                "Modify System Settings",
                "Change screen brightness by voice",
                Settings.System.canWrite(this)
            ) { device.openSetting(SettingPanel.WRITE_SETTINGS) },
            PermRow(
                "Do Not Disturb Access",
                "Toggle Do Not Disturb & ringer",
                nm.isNotificationPolicyAccessGranted
            ) { device.openSetting(SettingPanel.DND_ACCESS) },
            PermRow(
                "Accessibility Screen Control",
                "Tap buttons, scroll, type, Back/Home",
                KleventAccessibilityService.isConnected()
            ) { device.openSetting(SettingPanel.ACCESSIBILITY) }
        )

        permissionsContainer.removeAllViews()
        for (p in items) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                setPadding(dp(14), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(this).apply {
                text = p.title
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(getColor(R.color.text_primary))
            })
            textCol.addView(TextView(this).apply {
                text = p.subtitle
                textSize = 11.5f
                setTextColor(getColor(R.color.text_secondary))
            })
            val actionView: View = if (p.granted) {
                TextView(this).apply {
                    text = "ON"
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(getColor(R.color.status_ok))
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                }
            } else {
                Button(this).apply {
                    text = "Enable"
                    isAllCaps = false
                    textSize = 12f
                    setTextColor(getColor(R.color.status_warn))
                    setBackgroundResource(R.drawable.bg_btn_secondary)
                    minWidth = 0
                    setPadding(dp(12), 0, dp(12), 0)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
                    setOnClickListener { p.onEnable() }
                }
            }
            row.addView(textCol)
            row.addView(actionView)
            permissionsContainer.addView(row)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        renderPermissions()
        if (requestCode == REQ_MIC && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            toast("Microphone enabled. Tap the orb to talk to Klevent.")
        }
    }

    private fun refreshAllTabs() {
        renderTasks()
        renderNotes()
        renderPermissions()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private data class PermRow(
        val title: String,
        val subtitle: String,
        val granted: Boolean,
        val onEnable: () -> Unit
    )

    companion object {
        const val EXTRA_AUTO_LISTEN = "extra_auto_listen"
        const val EXTRA_OPEN_TAB = "extra_open_tab"
        private const val REQ_MIC = 2001
        private const val REQ_CONTACTS = 2002
        private const val REQ_CALL = 2003
        private const val REQ_NOTIF = 2004
    }
}
