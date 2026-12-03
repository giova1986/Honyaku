package eu.kanade.tachiyomi.ui.reader.translation

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Has Google Translate translate the text read on the device, through the endpoint its web clients use, which needs
 * no key but isn't an official API, so Google may refuse it for a while after many requests. Blocking.
 */
class GoogleTextTranslator(private val client: OkHttpClient) {

    /** [texts] translated, in their order. */
    fun translate(texts: List<String>, settings: TranslationSettings): List<String> {
        // One request a page, a bubble a line, as Google keeps line breaks
        val lines = texts.map { it.replace('\n', ' ') }
        val translated = request(lines.joinToString("\n"), settings).split('\n')
        if (translated.size == lines.size) return translated.map { it.trim() }
        return lines.map { request(it, settings).trim() }
    }

    private fun request(text: String, settings: TranslationSettings): String {
        val url = API_URL.toHttpUrl().newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", codeOf(settings.from.language))
            .addQueryParameter("tl", codeOf(settings.to))
            .addQueryParameter("dt", "t")
            .build()
        // Posted, as a page's text can be too long for the address
        val request = Request.Builder()
            .url(url)
            .post(FormBody.Builder().add("q", text).build())
            .build()
        return OnlineLimiter.of(TranslationEngine.GOOGLE).run {
            client.newCall(request).execute().use { response ->
                val body = response.body.string()
                rateLimitOf(response, body)?.let { throw it }
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                // [[["translation", "original", ...], ...], ...], a part for each sentence
                val parts = (Json.parseToJsonElement(body) as? JsonArray)?.firstOrNull() as? JsonArray
                    ?: throw IOException("Unexpected answer from Google Translate")
                parts.joinToString("") { ((it as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.content.orEmpty() }
            }
        }
    }

    /** Google's code for the ML Kit language code [language]. */
    private fun codeOf(language: String): String {
        return when (language) {
            "zh" -> "zh-CN"
            "he" -> "iw"
            else -> language
        }
    }

    private companion object {
        const val API_URL = "https://translate.googleapis.com/translate_a/single"
    }
}
