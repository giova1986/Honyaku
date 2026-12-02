package eu.kanade.tachiyomi.ui.reader.translation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Has a language model of the user's choice on a service with OpenAI's chat API, such as OpenRouter or Groq, with
 * the user's key, translate the text read on the device, with the lines translated before in the same chapter as
 * context. Only text is sent, so any model can be used. Blocking.
 */
class ChatTextTranslator(
    private val client: OkHttpClient,
    private val engine: TranslationEngine,
    private val apiUrl: String,
) {

    private val json = Json { ignoreUnknownKeys = true }

    /** The latest lines translated in each chapter, oldest first. */
    private val chapterLines = ConcurrentHashMap<Long, ArrayDeque<String>>()

    /**
     * [texts] translated, in their order, and the names the model found with how it translated them.
     */
    fun translate(
        texts: List<String>,
        apiKey: String,
        model: String,
        settings: TranslationSettings,
        chapterId: Long?,
        glossary: Glossary,
    ): Pair<List<String>, Glossary> {
        if (model.isBlank()) throw IOException("No $engine model chosen")
        val lines = chapterId?.let { chapterLines.getOrPut(it) { ArrayDeque() } }
        val context = lines?.let { synchronized(it) { it.joinToString("\n") } }.orEmpty()

        val body = buildJsonObject {
            put("model", model.trim())
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", prompt(settings, context, glossary))
                }
                addJsonObject {
                    put("role", "user")
                    put("content", json.encodeToString(texts))
                }
            }
            putJsonObject("response_format") { put("type", "json_object") }
        }
        val request = Request.Builder()
            .url(apiUrl)
            .header("Authorization", "Bearer ${apiKey.trim()}")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val answer = OnlineLimiter.of(engine).run {
            client.newCall(request).execute().use { response ->
                val text = response.body.string()
                rateLimitOf(response, text)?.let { throw it }
                if (!response.isSuccessful) throw IOException(apiErrorMessage(text) ?: "HTTP ${response.code}")
                json.decodeFromString<ChatResponse>(text).choices.firstOrNull()?.message?.content.orEmpty()
            }
        }
        // Not every model keeps to plain JSON, some wrap it in a code block
        val result = json.decodeFromString<Result>(answer.substringAfter('{').substringBeforeLast('}').let { "{$it}" })

        val translations = texts.indices.map { result.translations.getOrNull(it).orEmpty() }
        if (lines != null) {
            synchronized(lines) {
                texts.zip(translations).forEach { (original, translation) ->
                    lines.addLast("$original => $translation")
                }
                while (lines.size > MAX_CONTEXT_LINES) lines.removeFirst()
            }
        }
        val names = result.names.associate { it.original.trim() to it.translation.trim() }
        val genders = result.names.mapNotNull { name ->
            Glossary.genderNote(name.gender)?.let { name.original.trim() to it }
        }.toMap()
        return translations to Glossary(names, genders)
    }

    private fun prompt(settings: TranslationSettings, context: String, glossary: Glossary): String {
        val from = Locale.forLanguageTag(settings.from.language).getDisplayName(Locale.ENGLISH)
        val to = Locale.forLanguageTag(settings.to).getDisplayName(Locale.ENGLISH)
        return buildString {
            append("You translate manga and comics from $from to $to like a professional localizer. ")
            append("The user sends a JSON array with the text of each speech bubble of a page, read by OCR, so ")
            append("fix obvious reading mistakes. Answer only with a JSON object: \"translations\", an array with ")
            append("the natural $to translation of each bubble in the same order, worded as concisely as a ")
            append("scanlator would so it fits the original bubble, dropping filler before meaning, ")
            append("and \"names\", an array of {\"original\", \"translation\", \"gender\"} for every character, place ")
            append("or other proper name, with gender \"male\" or \"female\" for a character whose gender the story ")
            append("shows, else \"unknown\". Keep names and tone consistent with the story so far. ")
            append("$from often doesn't show gender where $to does: give adjectives, participles and forms of ")
            append("address the gender of the speaker and listener as the story so far shows it, and word a line ")
            append("neutrally when it can't be told. ")
            append(settings.honorificsRule())
            if (glossary.terms.isNotEmpty()) {
                append("\n\n")
                append(glossary.promptIntro())
                append(glossary.format())
            }
            if (context.isNotEmpty()) {
                append("\n\nLines translated earlier in this chapter, as original => translation:\n")
                append(context)
            }
        }
    }

    @Serializable
    private data class ChatResponse(val choices: List<Choice> = emptyList())

    @Serializable
    private data class Choice(val message: Message? = null)

    @Serializable
    private data class Message(val content: String? = null)

    @Serializable
    private data class Result(val translations: List<String> = emptyList(), val names: List<Name> = emptyList())

    @Serializable
    private data class Name(val original: String = "", val translation: String = "", val gender: String = "")

    companion object {
        const val OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions"
        const val GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"
        private const val MAX_CONTEXT_LINES = 80
    }
}

/**
 * The ids of the models on OpenRouter, free ones first, as any of them can translate text. Blocking.
 */
fun fetchOpenRouterModels(client: OkHttpClient): List<String> {
    val request = Request.Builder().url(OPENROUTER_MODELS_URL).build()
    val models = client.newCall(request).execute().use { response ->
        val text = response.body.string()
        if (!response.isSuccessful) throw IOException(apiErrorMessage(text) ?: "HTTP ${response.code}")
        modelsJson.decodeFromString<ModelList>(text).data.map { it.id }
    }
    return models.sortedWith(compareBy<String> { !it.endsWith(":free") }.thenBy { it })
}

/**
 * The ids of the models on Groq that answer in text, as its list also has speech and moderation ones. Blocking.
 */
fun fetchGroqModels(client: OkHttpClient, apiKey: String): List<String> {
    val request = Request.Builder()
        .url(GROQ_MODELS_URL)
        .header("Authorization", "Bearer ${apiKey.trim()}")
        .build()
    val models = client.newCall(request).execute().use { response ->
        val text = response.body.string()
        if (!response.isSuccessful) throw IOException(apiErrorMessage(text) ?: "HTTP ${response.code}")
        modelsJson.decodeFromString<ModelList>(text).data.map { it.id }
    }
    return models.filterNot { id -> NOT_CHAT_MODELS.any { it in id } }.sorted()
}

@Serializable
private data class ModelList(val data: List<ModelId> = emptyList())

@Serializable
private data class ModelId(val id: String)

private val modelsJson = Json { ignoreUnknownKeys = true }

private const val OPENROUTER_MODELS_URL = "https://openrouter.ai/api/v1/models"
private const val GROQ_MODELS_URL = "https://api.groq.com/openai/v1/models"
private val NOT_CHAT_MODELS = listOf("whisper", "tts", "guard", "orpheus")
