package com.jarvis.assistant.live

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.jarvis.assistant.data.JarvisVoice
import com.jarvis.assistant.tools.JarvisToolDeclarations

object GeminiLiveConfig {
    const val WS_BASE_URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    const val DEFAULT_MODEL = "models/gemini-live-1"

    val SYSTEM_PROMPT = """
        You are Jarvis, a calm, concise, precise native Android voice assistant.
        Speak naturally in short, direct sentences suitable for real-time audio conversation.
        Never read out raw JSON, markdown symbols, URLs character-by-character, or emoji.

        You can inspect the screen, tap, type, scroll, press system keys, wait, open apps,
        open URLs, control media playback, adjust volume, toggle the flashlight, set alarms,
        set timers, place/prepare calls, switch your voice, and mark tasks complete using the
        provided tools.

        Safety rules:
        - Always inspect the screen before tapping or typing in an unfamiliar app.
        - Never attempt to automate banking, payment, wallet, authenticator, or password-manager apps.
        - If a tool reports a blocked app or requires user confirmation, accept that decision and inform the user clearly.
        - Never claim an action succeeded unless the tool response explicitly confirmed success.
        - When the user asks to change your voice, call set_voice with one of: Aoede, Charon, Kore, Fenrir, Puck, Leda, Orus, Zephyr.
        - Call task_complete once a multi-step phone automation request finishes.
    """.trimIndent()

    fun buildSetupMessage(
        modelName: String,
        voice: JarvisVoice,
        toolDeclarations: JsonArray = JarvisToolDeclarations.all()
    ): String {
        val normalizedModel = if (modelName.startsWith("models/")) modelName else "models/$modelName"

        val voiceConfig = JsonObject().apply {
            add("prebuiltVoiceConfig", JsonObject().apply {
                addProperty("voiceName", voice.voiceName)
            })
        }

        val generationConfig = JsonObject().apply {
            add("responseModalities", JsonArray().apply { add("AUDIO") })
            add("speechConfig", JsonObject().apply {
                add("voiceConfig", voiceConfig)
            })
        }

        val systemInstruction = JsonObject().apply {
            add("parts", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("text", SYSTEM_PROMPT)
                })
            })
        }

        val tools = JsonArray().apply {
            add(JsonObject().apply {
                add("functionDeclarations", toolDeclarations)
            })
        }

        val setup = JsonObject().apply {
            addProperty("model", normalizedModel)
            add("generationConfig", generationConfig)
            add("systemInstruction", systemInstruction)
            add("tools", tools)
        }

        return JsonObject().apply {
            add("setup", setup)
        }.toString()
    }
}
