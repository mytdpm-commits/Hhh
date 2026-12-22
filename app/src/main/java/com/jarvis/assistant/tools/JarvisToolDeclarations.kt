package com.jarvis.assistant.tools

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/**
 * Declares all 16 Gemini Live function declarations for Jarvis phone automation.
 */
object JarvisToolDeclarations {

    val ALL_TOOL_NAMES = listOf(
        "inspect_screen",
        "tap",
        "type_text",
        "scroll",
        "press_key",
        "wait",
        "open_app",
        "open_url",
        "media_control",
        "set_volume",
        "flashlight",
        "set_alarm",
        "set_timer",
        "call_contact",
        "set_voice",
        "task_complete"
    )

    fun all(): JsonArray = JsonArray().apply {
        add(
            functionDecl(
                name = "inspect_screen",
                description = "Reads the active screen hierarchy (visible text, buttons, inputs, and coordinates) via AccessibilityService. Blocked on sensitive apps."
            )
        )
        add(
            functionDecl(
                name = "tap",
                description = "Taps a UI element either by exact visible text/content description or by normalized screen coordinates (x, y).",
                props = mapOf(
                    "text" to stringProp("Visible label or content description to tap."),
                    "x" to numberProp("Optional horizontal pixel coordinate on screen."),
                    "y" to numberProp("Optional vertical pixel coordinate on screen.")
                )
            )
        )
        add(
            functionDecl(
                name = "type_text",
                description = "Types text into the currently focused editable field or an input matching target_label.",
                props = mapOf(
                    "text" to stringProp("Text to enter into the field."),
                    "target_label" to stringProp("Optional hint, label, or content description of the input field.")
                ),
                required = listOf("text")
            )
        )
        add(
            functionDecl(
                name = "scroll",
                description = "Scrolls the current screen in the specified direction.",
                props = mapOf(
                    "direction" to enumProp("Direction to scroll.", listOf("up", "down", "left", "right"))
                ),
                required = listOf("direction")
            )
        )
        add(
            functionDecl(
                name = "press_key",
                description = "Performs a global Android navigation or system action.",
                props = mapOf(
                    "key" to enumProp(
                        "System key or global action.",
                        listOf("back", "home", "recents", "notifications", "quick_settings", "enter")
                    )
                ),
                required = listOf("key")
            )
        )
        add(
            functionDecl(
                name = "wait",
                description = "Waits briefly for the UI to settle before inspecting or acting again (100 to 10000 ms).",
                props = mapOf(
                    "milliseconds" to numberProp("Duration to wait in milliseconds (default 1000).")
                ),
                required = listOf("milliseconds")
            )
        )
        add(
            functionDecl(
                name = "open_app",
                description = "Launches an installed app by display name or package name. Blocked for banking, payment, wallet, authenticator, and password-manager apps.",
                props = mapOf(
                    "app" to stringProp("App name (e.g. YouTube, Settings, Camera) or Android package name.")
                ),
                required = listOf("app")
            )
        )
        add(
            functionDecl(
                name = "open_url",
                description = "Opens a web URL in the default browser. Only http and https URLs are permitted.",
                props = mapOf(
                    "url" to stringProp("Full http or https URL to open.")
                ),
                required = listOf("url")
            )
        )
        add(
            functionDecl(
                name = "media_control",
                description = "Controls active media playback on the device.",
                props = mapOf(
                    "action" to enumProp(
                        "Media playback command.",
                        listOf("play", "pause", "toggle", "next", "previous", "stop")
                    )
                ),
                required = listOf("action")
            )
        )
        add(
            functionDecl(
                name = "set_volume",
                description = "Sets or adjusts an Android audio stream volume.",
                props = mapOf(
                    "stream" to enumProp(
                        "Audio stream to adjust.",
                        listOf("media", "ring", "alarm", "notification", "call")
                    ),
                    "level_percent" to numberProp("Target volume percentage from 0 to 100."),
                    "delta_steps" to numberProp("Relative volume step change (positive or negative).")
                )
            )
        )
        add(
            functionDecl(
                name = "flashlight",
                description = "Turns the device rear flashlight torch on, off, or toggles it.",
                props = mapOf(
                    "state" to enumProp("Desired flashlight state.", listOf("on", "off", "toggle"))
                ),
                required = listOf("state")
            )
        )
        add(
            functionDecl(
                name = "set_alarm",
                description = "Creates an alarm in the Clock app.",
                props = mapOf(
                    "hour" to numberProp("Hour in 24-hour format (0-23)."),
                    "minute" to numberProp("Minute (0-59)."),
                    "message" to stringProp("Optional alarm label.")
                ),
                required = listOf("hour", "minute")
            )
        )
        add(
            functionDecl(
                name = "set_timer",
                description = "Starts a countdown timer in the Clock app.",
                props = mapOf(
                    "seconds" to numberProp("Timer length in seconds (1 to 86400)."),
                    "message" to stringProp("Optional timer label.")
                ),
                required = listOf("seconds")
            )
        )
        add(
            functionDecl(
                name = "call_contact",
                description = "Prepares a phone call by contact name or phone number. Always asks the user for explicit confirmation before opening the dialer.",
                props = mapOf(
                    "contact" to stringProp("Contact display name or phone number.")
                ),
                required = listOf("contact")
            )
        )
        add(
            functionDecl(
                name = "set_voice",
                description = "Switches Jarvis's spoken voice immediately during the conversation.",
                props = mapOf(
                    "voice" to enumProp(
                        "Voice name to switch to.",
                        listOf("Aoede", "Charon", "Kore", "Fenrir", "Puck", "Leda", "Orus", "Zephyr")
                    )
                ),
                required = listOf("voice")
            )
        )
        add(
            functionDecl(
                name = "task_complete",
                description = "Marks the current multi-step phone automation task as complete.",
                props = mapOf(
                    "summary" to stringProp("Short spoken summary of what was completed.")
                ),
                required = listOf("summary")
            )
        )
    }

    private fun functionDecl(
        name: String,
        description: String,
        props: Map<String, JsonObject> = emptyMap(),
        required: List<String> = emptyList()
    ): JsonObject = JsonObject().apply {
        addProperty("name", name)
        addProperty("description", description)
        if (props.isNotEmpty()) {
            add("parameters", JsonObject().apply {
                addProperty("type", "OBJECT")
                add("properties", JsonObject().apply {
                    props.forEach { (key, value) -> add(key, value) }
                })
                if (required.isNotEmpty()) {
                    add("required", JsonArray().apply { required.forEach { add(it) } })
                }
            })
        }
    }

    private fun stringProp(description: String): JsonObject = JsonObject().apply {
        addProperty("type", "STRING")
        addProperty("description", description)
    }

    private fun numberProp(description: String): JsonObject = JsonObject().apply {
        addProperty("type", "NUMBER")
        addProperty("description", description)
    }

    private fun enumProp(description: String, values: List<String>): JsonObject = JsonObject().apply {
        addProperty("type", "STRING")
        addProperty("description", description)
        add("enum", JsonArray().apply { values.forEach { add(it) } })
    }
}
