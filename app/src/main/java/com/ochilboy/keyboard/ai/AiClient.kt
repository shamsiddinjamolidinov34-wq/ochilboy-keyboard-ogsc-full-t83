package com.ochilboy.keyboard.ai

import com.ochilboy.keyboard.model.AiProvider
import com.ochilboy.keyboard.model.TextTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

class AiClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun testApiKey(provider: AiProvider, apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext Result.failure(IllegalArgumentException("Kalit bo'sh"))
        try {
            val req = when (provider) {
                AiProvider.GEMINI -> Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models?key=$apiKey")
                    .get()
                    .build()
                AiProvider.OPENAI -> Request.Builder()
                    .url("https://api.openai.com/v1/models")
                    .addHeader("Authorization", "Bearer $apiKey")
                    .get()
                    .build()
            }
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) Result.success("Kalit faol va to‘g‘ri!")
                else Result.failure(IllegalStateException("Xatolik kodi: ${resp.code}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun processText(
        provider: AiProvider,
        apiKey: String,
        text: String,
        instruction: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext Result.failure(IllegalStateException("API kalit kiritilmagan"))
        if (text.isBlank()) return@withContext Result.failure(IllegalArgumentException("Matn bo'sh"))

        val prompt = "$instruction\nFaqat tayyor natija matnini qaytar, ortiqcha izoh yozma:\n$text"
        return@withContext when (provider) {
            AiProvider.GEMINI -> callGeminiText(apiKey, prompt)
            AiProvider.OPENAI -> callOpenAiText(apiKey, prompt)
        }
    }

    suspend fun translateText(
        provider: AiProvider,
        apiKey: String,
        text: String,
        targetLanguage: String
    ): Result<String> = processText(
        provider,
        apiKey,
        text,
        "Ushbu matnni $targetLanguage tiliga tabiiy va aniq tarjima qil."
    )

    suspend fun applyToneAndFix(
        provider: AiProvider,
        apiKey: String,
        text: String,
        tone: TextTone
    ): Result<String> {
        val tonePrompt = when (tone) {
            TextTone.NORMAL -> "Matndagi imlo xatolarini tuzat."
            TextTone.FORMAL -> "Matnni imlo xatolarisiz, rasmiy va odobli uslubda yoz."
            TextTone.FRIENDLY -> "Matnni imlo xatolarisiz, iliq va do'stona uslubda yoz."
            TextTone.EMOTIONAL -> "Matnni imlo xatolarisiz qilib, ma'nosiga mos emotsiya va 1-2 ta mos emoji qo'sh."
        }
        return processText(provider, apiKey, text, tonePrompt)
    }

    suspend fun transcribeAudio(
        provider: AiProvider,
        apiKey: String,
        audioFile: File,
        translateToLanguage: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext Result.failure(IllegalStateException("API kalit kiritilmagan"))
        return@withContext when (provider) {
            AiProvider.GEMINI -> callGeminiAudio(apiKey, audioFile, translateToLanguage)
            AiProvider.OPENAI -> callOpenAiAudio(apiKey, audioFile, translateToLanguage)
        }
    }

    private fun callGeminiText(apiKey: String, prompt: String): Result<String> {
        return try {
            val payload = JSONObject().put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", prompt))
                    )
                )
            )
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: ""
                if (!resp.isSuccessful) return Result.failure(IllegalStateException("Gemini ${resp.code}"))
                val text = JSONObject(body)
                    .getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
                    .trim()
                Result.success(text)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun callOpenAiText(apiKey: String, prompt: String): Result<String> {
        return try {
            val payload = JSONObject()
                .put("model", "gpt-4o-mini")
                .put(
                    "messages",
                    JSONArray().put(
                        JSONObject().put("role", "user").put("content", prompt)
                    )
                )
            val req = Request.Builder()
                .url("https://api.openai.com/v1/chat/completions")
                .addHeader("Authorization", "Bearer $apiKey")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: ""
                if (!resp.isSuccessful) return Result.failure(IllegalStateException("OpenAI ${resp.code}"))
                val text = JSONObject(body)
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim()
                Result.success(text)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun callGeminiAudio(apiKey: String, file: File, translateTo: String?): Result<String> {
        return try {
            val b64 = android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP)
            val instruction = if (translateTo.isNullOrBlank()) {
                "Audiodagi nutqni aniq matnga aylantir. Faqat matnni qaytar."
            } else {
                "Audiodagi nutqni eshitib, uni to'g'ridan-to'g'ri $translateTo tiliga tarjima qilgan holda yoz. Faqat tarjima matnini qaytar."
            }
            val parts = JSONArray()
                .put(JSONObject().put("text", instruction))
                .put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", "audio/mp4")
                            .put("data", b64)
                    )
                )
            val payload = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: ""
                if (!resp.isSuccessful) return Result.failure(IllegalStateException("Gemini audio ${resp.code}"))
                val text = JSONObject(body)
                    .getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
                    .trim()
                Result.success(text)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun callOpenAiAudio(apiKey: String, file: File, translateTo: String?): Result<String> {
        return try {
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("model", "whisper-1")
                .addFormDataPart("file", file.name, file.asRequestBody("audio/mp4".toMediaType()))
                .build()
            val req = Request.Builder()
                .url("https://api.openai.com/v1/audio/transcriptions")
                .addHeader("Authorization", "Bearer $apiKey")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                val respStr = resp.body?.string() ?: ""
                if (!resp.isSuccessful) return Result.failure(IllegalStateException("Whisper ${resp.code}"))
                val transcript = JSONObject(respStr).getString("text").trim()
                if (translateTo.isNullOrBlank()) {
                    Result.success(transcript)
                } else {
                    callOpenAiText(apiKey, "Quyidagi matnni $translateTo tiliga tarjima qil, faqat tarjimani yoz:\n$transcript")
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
