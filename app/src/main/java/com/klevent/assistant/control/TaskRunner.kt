package com.klevent.assistant.control

import android.os.Handler
import android.os.Looper
import com.klevent.assistant.data.KleventStore
import com.klevent.assistant.model.KleventAction
import com.klevent.assistant.model.KleventTask
import com.klevent.assistant.model.StepStatus
import com.klevent.assistant.model.TaskHistoryEntry
import com.klevent.assistant.model.TaskStep
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class TaskRunner(
    private val actionExecutor: ActionExecutor,
    private val kleventStore: KleventStore,
    private val callback: TaskCallback
) {
    interface TaskCallback {
        fun onTaskStateChanged(task: KleventTask)
        fun onCallConfirmationNeeded(step: TaskStep, onApprove: () -> Unit, onSkip: () -> Unit)
        fun onTaskCompleted(task: KleventTask, summaryMessage: String)
    }

    private val backgroundPool = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val aborted = AtomicBoolean(false)

    @Volatile
    var active: Boolean = false
        private set

    fun start(task: KleventTask, requireCallConfirm: Boolean) {
        if (active) abort()
        aborted.set(false)
        active = true
        notifyUi(task)

        backgroundPool.execute {
            val messages = mutableListOf<String>()
            var okCount = 0
            val lastIdx = task.steps.size - 1

            for (index in task.steps.indices) {
                val current = task.steps[index]
                if (aborted.get()) {
                    current.status = StepStatus.SKIPPED
                    current.resultMessage = "Stopped."
                    notifyUi(task)
                    continue
                }

                if (requireCallConfirm && current.action is KleventAction.MakeCall) {
                    val proceed = waitForCallApproval(task, current)
                    if (!proceed || aborted.get()) {
                        current.status = StepStatus.SKIPPED
                        current.resultMessage = "Skipped by user."
                        notifyUi(task)
                        continue
                    }
                }

                current.status = StepStatus.RUNNING
                notifyUi(task)

                val outcome = actionExecutor.execute(current.action)
                current.status = if (outcome.success) StepStatus.DONE else StepStatus.FAILED
                current.resultMessage = outcome.message
                if (outcome.success) okCount += 1
                if (outcome.speakable && outcome.message.isNotEmpty()) {
                    messages.add(outcome.message)
                }
                notifyUi(task)

                if (index < lastIdx && !aborted.get()) {
                    pauseBetween(current.action)
                }
            }

            val summary = buildSummary(task, okCount, messages)
            task.summary = summary
            kleventStore.addHistory(
                TaskHistoryEntry(
                    id = UUID.randomUUID().toString(),
                    goal = task.goal,
                    source = task.source.name,
                    completedSteps = okCount,
                    totalSteps = task.steps.size,
                    summary = summary
                )
            )
            active = false
            uiHandler.post { callback.onTaskCompleted(task, summary) }
        }
    }

    private fun waitForCallApproval(task: KleventTask, step: TaskStep): Boolean {
        step.status = StepStatus.NEEDS_CONFIRM
        step.resultMessage = "Confirm to place this call."
        notifyUi(task)
        val signal = CountDownLatch(1)
        val decision = AtomicBoolean(false)
        uiHandler.post {
            callback.onCallConfirmationNeeded(
                step,
                onApprove = {
                    decision.set(true)
                    signal.countDown()
                },
                onSkip = {
                    decision.set(false)
                    signal.countDown()
                }
            )
        }
        signal.await()
        return decision.get()
    }

    private fun pauseBetween(action: KleventAction) {
        val ms = when (action) {
            is KleventAction.OpenApp,
            is KleventAction.OpenUrl,
            is KleventAction.PlayYouTube,
            is KleventAction.SearchWeb -> 850L
            is KleventAction.TapText,
            is KleventAction.ScrollScreen,
            KleventAction.PressBack,
            KleventAction.PressHome -> 500L
            else -> 300L
        }
        runCatching { Thread.sleep(ms) }
    }

    private fun buildSummary(task: KleventTask, okCount: Int, messages: List<String>): String {
        if (aborted.get()) {
            return "Cancelled after $okCount of ${task.steps.size} steps."
        }
        if (task.summary.isNotBlank() && okCount == task.steps.size) {
            val detail = messages.joinToString(" ")
            return "${task.summary} $detail".trim().take(280)
        }
        return if (messages.isNotEmpty()) {
            messages.joinToString(" ")
        } else {
            "Finished $okCount of ${task.steps.size} steps."
        }
    }

    private fun notifyUi(task: KleventTask) {
        uiHandler.post { callback.onTaskStateChanged(task) }
    }

    fun abort() {
        aborted.set(true)
    }

    fun release() {
        aborted.set(true)
        backgroundPool.shutdownNow()
    }
}
