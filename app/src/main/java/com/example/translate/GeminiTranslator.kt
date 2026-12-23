package com.example.translate

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

enum class GeminiErrorKind {
    MISSING_API_KEY,
    QUOTA_EXCEEDED,
    NO_INTERNET,
    AUTH_ERROR,
    MODEL_NOT_FOUND,
    API_ERROR,
}

sealed class GeminiTranslateResult {
    data class Success(val translatedText: String) : GeminiTranslateResult()
    data class Error(val kind: GeminiErrorKind, val detail: String? = null) : GeminiTranslateResult()
}

/**
 * Klien REST ringan untuk Google Gemini API menggunakan HttpURLConnection.
 * API key selalu dikirim lewat header x-goog-api-key (tidak pernah ditulis di URL atau kode).
 */
object GeminiTranslator {

    private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000

    suspend fun translate(
        context: Context,
        text: String,
        sourceCode: String,
        targetCode: String,
        apiKey: String,
        model: String,
    ): GeminiTranslateResult = withContext(Dispatchers.IO) {
        if (text.isBlank()) {
            return@withContext GeminiTranslateResult.Success("")
        }
        if (sourceCode != TranslationLanguageCatalog.AUTO_DETECT_CODE && sourceCode == targetCode) {
            return@withContext GeminiTranslateResult.Success(text)
        }
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext GeminiTranslateResult.Error(GeminiErrorKind.MISSING_API_KEY)
        }
        if (!hasActiveInternet(context)) {
            return@withContext GeminiTranslateResult.Error(GeminiErrorKind.NO_INTERNET)
        }

        val targetLabel = TranslationLanguageCatalog.labelFor(targetCode)
        val sourceDirective = if (sourceCode == TranslationLanguageCatalog.AUTO_DETECT_CODE) {
            "Deteksi bahasa sumber secara otomatis"
        } else {
            "Bahasa sumber: ${TranslationLanguageCatalog.labelFor(sourceCode)}"
        }

        val prompt = buildString {
            appendLine("Terjemahkan teks berikut ke bahasa $targetLabel.")
            appendLine("$sourceDirective.")
            appendLine("ATURAN WAJIB:")
            appendLine("- Pertahankan jumlah baris, baris kosong, dan spasi/indentasi di awal setiap baris persis seperti teks asli.")
            appendLine("- Kembalikan HANYA hasil terjemahan tanpa penjelasan, tanpa tanda kutip tambahan, dan tanpa format markdown.")
            appendLine()
            append(text)
        }

        when (val response = executeGenerateContent(trimmedKey, model, prompt, temperature = 0.1)) {
            is GeminiTranslateResult.Success -> {
                val cleaned = preserveLineStructure(text, stripOptionalCodeFence(response.translatedText))
                GeminiTranslateResult.Success(cleaned)
            }
            is GeminiTranslateResult.Error -> response
        }
    }

    suspend fun testConnection(
        context: Context,
        apiKey: String,
        model: String,
    ): GeminiTranslateResult = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext GeminiTranslateResult.Error(GeminiErrorKind.MISSING_API_KEY)
        }
        if (!hasActiveInternet(context)) {
            return@withContext GeminiTranslateResult.Error(GeminiErrorKind.NO_INTERNET)
        }
        executeGenerateContent(
            apiKey = trimmedKey,
            model = model,
            prompt = "Balas dengan satu kata: OK",
            temperature = 0.0,
        )
    }

    /**
     * Mempertahankan indentasi spasi awal per baris apabila jumlah baris hasil Gemini
     * sama dengan jumlah baris sumber.
     */
    internal fun preserveLineStructure(originalText: String, translatedText: String): String {
        val origLines = originalText.split('\n')
        val transLines = translatedText.split('\n')
        if (origLines.size != transLines.size) return translatedText

        return origLines.indices.joinToString("\n") { i ->
            val origLine = origLines[i]
            val transLine = transLines[i]
            if (origLine.isBlank()) {
                ""
            } else {
                val leadingIndent = origLine.takeWhile { it == ' ' || it == '\t' }
                leadingIndent + transLine.trimStart(' ', '\t')
            }
        }
    }

    internal fun stripOptionalCodeFence(raw: String): String {
        val trimmed = raw.trimEnd('\r', '\n')
        val lines = trimmed.split('\n')
        if (lines.size >= 2 &&
            lines.first().trimStart().startsWith("```") &&
            lines.last().trim() == "```"
        ) {
            return lines.subList(1, lines.size - 1).joinToString("\n")
        }
        return trimmed
    }

    private fun executeGenerateContent(
        apiKey: String,
        model: String,
        prompt: String,
        temperature: Double,
    ): GeminiTranslateResult {
        val safeModel = model.trim().ifEmpty { TranslationPreferences.DEFAULT_GEMINI_MODEL }
        val encodedModel = URLEncoder.encode(safeModel, Charsets.UTF_8.name())
            .replace("+", "%20")
        val endpoint = "$BASE_URL$encodedModel:generateContent"

        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-goog-api-key", apiKey)
            }

            val bodyJson = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(
                                JSONObject().put("text", prompt),
                            ),
                        ),
                    ),
                )
                put(
                    "generationConfig",
                    JSONObject().put("temperature", temperature),
                )
            }

            connection.outputStream.use { output ->
                output.write(bodyJson.toString().toByteArray(Charsets.UTF_8))
                output.flush()
            }

            val statusCode = connection.responseCode
            val stream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val responseText = stream?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
            }.orEmpty()

            if (statusCode in 200..299) {
                val parsed = extractCandidateText(responseText)
                if (parsed == null) {
                    GeminiTranslateResult.Error(GeminiErrorKind.API_ERROR, "Respons Gemini kosong.")
                } else {
                    GeminiTranslateResult.Success(parsed)
                }
            } else {
                val errorDetail = extractErrorMessage(responseText).ifBlank { "HTTP $statusCode" }
                val kind = classifyHttpStatus(statusCode)
                GeminiTranslateResult.Error(kind, errorDetail)
            }
        } catch (e: UnknownHostException) {
            GeminiTranslateResult.Error(GeminiErrorKind.NO_INTERNET, e.message)
        } catch (e: ConnectException) {
            GeminiTranslateResult.Error(GeminiErrorKind.NO_INTERNET, e.message)
        } catch (e: SocketTimeoutException) {
            GeminiTranslateResult.Error(GeminiErrorKind.NO_INTERNET, e.message)
        } catch (t: Throwable) {
            GeminiTranslateResult.Error(GeminiErrorKind.API_ERROR, t.message)
        } finally {
            connection?.disconnect()
        }
    }

    internal fun classifyHttpStatus(statusCode: Int): GeminiErrorKind {
        return when (statusCode) {
            429 -> GeminiErrorKind.QUOTA_EXCEEDED
            401, 403 -> GeminiErrorKind.AUTH_ERROR
            404 -> GeminiErrorKind.MODEL_NOT_FOUND
            else -> GeminiErrorKind.API_ERROR
        }
    }

    private fun extractCandidateText(responseBody: String): String? {
        return runCatching {
            val root = JSONObject(responseBody)
            val candidates = root.optJSONArray("candidates") ?: return null
            if (candidates.length() == 0) return null
            val content = candidates.getJSONObject(0).optJSONObject("content") ?: return null
            val parts = content.optJSONArray("parts") ?: return null
            val builder = StringBuilder()
            for (i in 0 until parts.length()) {
                val partText = parts.getJSONObject(i).optString("text", "")
                if (partText.isNotEmpty()) {
                    builder.append(partText)
                }
            }
            if (builder.isEmpty()) null else builder.toString()
        }.getOrNull()
    }

    private fun extractErrorMessage(responseBody: String): String {
        return runCatching {
            val root = JSONObject(responseBody)
            root.optJSONObject("error")?.optString("message").orEmpty()
        }.getOrDefault("")
    }

    private fun hasActiveInternet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
