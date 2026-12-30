package com.example.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class ByokProvider(
    val displayName: String,
    val defaultModel: String,
    val keyHint: String
) {
    OPENAI("OpenAI", "gpt-4o-mini", "sk-..."),
    ANTHROPIC("Claude (Anthropic)", "claude-sonnet-4-20250514", "sk-ant-..."),
    OPENROUTER("OpenRouter", "anthropic/claude-3.5-sonnet", "sk-or-..."),
    GEMINI("Gemini API", "gemini-2.5-flash", "AIza...")
}

data class ByokConfig(
    val enabled: Boolean = false,
    val provider: ByokProvider = ByokProvider.OPENROUTER,
    val modelId: String = ByokProvider.OPENROUTER.defaultModel,
    val hasStoredKey: Boolean = false
)

/**
 * Strictly optional Bring-Your-Own-Key (BYOK) cloud code generator.
 * Never required — ForgeLocal defaults to 100% offline execution.
 * User-supplied keys are stored encrypted via AndroidKeyStore AES-256-GCM in the local Vault.
 */
class ByokCloudAiEngine {

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun generateStandaloneAppHtml(
        provider: ByokProvider,
        apiKey: String,
        modelId: String,
        prompt: String,
        appName: String,
        tableName: String,
        existingHtml: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter your ${provider.displayName} API key first."))
        }
        val effectiveModel = modelId.trim().ifBlank { provider.defaultModel }
        val userMessage = buildCodeGenPrompt(prompt, appName, tableName, existingHtml)

        try {
            val rawText = when (provider) {
                ByokProvider.OPENAI -> callOpenAiCompatible(
                    url = "https://api.openai.com/v1/chat/completions",
                    apiKey = trimmedKey,
                    model = effectiveModel,
                    userMessage = userMessage
                )
                ByokProvider.OPENROUTER -> callOpenAiCompatible(
                    url = "https://openrouter.ai/api/v1/chat/completions",
                    apiKey = trimmedKey,
                    model = effectiveModel,
                    userMessage = userMessage
                )
                ByokProvider.ANTHROPIC -> callAnthropic(
                    apiKey = trimmedKey,
                    model = effectiveModel,
                    userMessage = userMessage
                )
                ByokProvider.GEMINI -> callGemini(
                    apiKey = trimmedKey,
                    model = effectiveModel,
                    userMessage = userMessage
                )
            }
            val html = if (existingHtml.isNullOrBlank()) {
                extractStandaloneHtml(rawText)
            } else {
                IncrementalAiEditor.applyModelOutput(existingHtml, rawText)?.html
            } ?: return@withContext Result.failure(IllegalStateException("Provider returned a reply without valid HTML or applicable patches."))
            Result.success(html)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun callOpenAiCompatible(
        url: String,
        apiKey: String,
        model: String,
        userMessage: String
    ): String {
        val payload = JSONObject().apply {
            put("model", model)
            put("temperature", 0.4)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", LiteRtLlmRuntime.APP_CODER_SYSTEM_PROMPT.trim()))
                    put(JSONObject().put("role", "user").put("content", userMessage))
                }
            )
        }
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        client.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw IllegalStateException("API ${res.code}: ${body.take(180)}")
            val root = JSONObject(body)
            return root.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
        }
    }

    private fun callAnthropic(
        apiKey: String,
        model: String,
        userMessage: String
    ): String {
        val payload = JSONObject().apply {
            put("model", model)
            put("max_tokens", 8192)
            put("system", LiteRtLlmRuntime.APP_CODER_SYSTEM_PROMPT.trim())
            put(
                "messages",
                JSONArray().put(
                    JSONObject().put("role", "user").put("content", userMessage)
                )
            )
        }
        val req = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        client.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw IllegalStateException("Anthropic ${res.code}: ${body.take(180)}")
            val contentArr = JSONObject(body).getJSONArray("content")
            return buildString {
                for (i in 0 until contentArr.length()) {
                    val part = contentArr.getJSONObject(i)
                    if (part.optString("type") == "text") append(part.optString("text"))
                }
            }
        }
    }

    private fun callGemini(
        apiKey: String,
        model: String,
        userMessage: String
    ): String {
        val payload = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", LiteRtLlmRuntime.APP_CODER_SYSTEM_PROMPT.trim()))
                )
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", userMessage))
                    )
                )
            )
        }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        val req = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        client.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw IllegalStateException("Gemini ${res.code}: ${body.take(180)}")
            val candidates = JSONObject(body).getJSONArray("candidates")
            val parts = candidates.getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            return buildString {
                for (i in 0 until parts.length()) {
                    append(parts.getJSONObject(i).optString("text"))
                }
            }
        }
    }
}
