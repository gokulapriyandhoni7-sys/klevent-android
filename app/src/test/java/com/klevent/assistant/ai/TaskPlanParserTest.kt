package com.klevent.assistant.ai

import com.klevent.assistant.model.KleventAction
import com.klevent.assistant.model.ScrollDirection
import com.klevent.assistant.model.TaskSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TaskPlanParserTest {

    @Test
    fun roundTripsMiniJson() {
        val obj = linkedMapOf<String, Any?>(
            "name" to "Klevent",
            "steps" to listOf(mapOf("type" to "SPEAK", "message" to "Hello \"world\"\nOK")),
            "count" to 3,
            "ok" to true
        )
        val encoded = MiniJson.stringify(obj)
        val decoded = MiniJson.parse(encoded) as Map<*, *>
        assertEquals("Klevent", decoded["name"])
        assertEquals(3L, decoded["count"])
        assertEquals(true, decoded["ok"])
    }

    @Test
    fun parsesFencedAiTaskPlan() {
        val raw = """
            Here is your plan:
            ```json
            {
              "summary": "Preparing flight mode setup",
              "steps": [
                { "type": "SET_BRIGHTNESS", "description": "Lower brightness", "percent": 25 },
                { "type": "SET_DND", "description": "Enable DND", "enabled": true },
                { "type": "SCROLL_SCREEN", "description": "Scroll feed", "direction": "DOWN" },
                { "type": "SPEAK", "description": "Confirm ready", "message": "Ready for takeoff." }
              ]
            }
            ```
        """.trimIndent()

        val task = TaskPlanParser.parseAiResponse("flight mode", raw)
        assertNotNull(task)
        assertEquals(TaskSource.CLOUD_AI, task!!.source)
        assertEquals(4, task.steps.size)
        assertEquals(KleventAction.SetBrightness(25), task.steps[0].action)
        assertEquals(KleventAction.SetDnd(true), task.steps[1].action)
        assertEquals(KleventAction.ScrollScreen(ScrollDirection.DOWN), task.steps[2].action)
        assertEquals(KleventAction.Speak("Ready for takeoff."), task.steps[3].action)
    }

    @Test
    fun returnsNullForInvalidJson() {
        assertNull(TaskPlanParser.parseAiResponse("oops", "not json at all"))
        assertNull(TaskPlanParser.parseAiResponse("empty", "{\"summary\":\"ok\",\"steps\":[]}"))
    }
}
