package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Base64
import androidx.core.graphics.scale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Has Gemini find and translate the text of a page from its image, with the lines translated before in the same
 * chapter as context, so names, tone and running jokes carry over between pages. Blocking.
 */
class GeminiTextTranslator(
    private val client: OkHttpClient,
    private val usage: GeminiUsage,
) {

    private val json = Json { ignoreUnknownKeys = true }

    /** The latest lines translated in each chapter, oldest first. */
    private val chapterLines = ConcurrentHashMap<Long, ArrayDeque<String>>()

    private val pending = mutableListOf<Job>()
    private val sending = ReentrantLock(true)

    /**
     * The translations of [bitmap], and the names Gemini found with how it translated them and the forms of address
     * characters use with each other, for [glossary] to keep.
     */
    fun translate(
        bitmap: Bitmap,
        settings: TranslationSettings,
        chapterId: Long?,
        glossary: Glossary,
    ): Pair<List<TranslatedText>, Glossary> {
        val lines = chapterId?.let { chapterLines.getOrPut(it) { ArrayDeque() } }
        val translations = mutableListOf<TranslatedText>()
        val names = mutableMapOf<String, String>()
        val genders = mutableMapOf<String, String>()
        val addresses = mutableMapOf<String, String>()
        forEachTile(bitmap) { tile, image ->
            val context = lines?.let { synchronized(it) { it.joinToString("\n") } }.orEmpty()
            val page = request(image, settings, chapterId, context, glossary)
            page.names.forEach { name ->
                names[name.original.trim()] = name.translation.trim()
                Glossary.genderNote(name.gender)?.let { genders[name.original.trim()] = it }
            }
            page.addresses.forEach { address ->
                val key = Glossary.addressKey(address.speaker, address.listener) ?: return@forEach
                Glossary.addressForm(address.form)?.let { addresses[key] = it }
            }
            val bubbles = page.bubbles.mapNotNull { bubble ->
                val (yMin, xMin, yMax, xMax) = bubble.box.takeIf { it.size == 4 } ?: return@mapNotNull null
                val bounds = Rect(
                    image.width * xMin / BOX_SCALE,
                    tile.top + image.height * yMin / BOX_SCALE,
                    image.width * xMax / BOX_SCALE,
                    tile.top + image.height * yMax / BOX_SCALE,
                )
                (bubble to bounds).takeIf { tile.owns(bounds) }
            }
            bubbles.mapNotNullTo(translations) { (bubble, bounds) ->
                val text = bubble.translation.trim()
                if (bounds.isEmpty || text.isEmpty()) {
                    null
                } else {
                    TranslatedText(
                        bounds = bounds,
                        text = text,
                        original = bubble.original.trim(),
                        soundEffect = bubble.kind == KIND_SOUND_EFFECT,
                        note = bubble.note.trim(),
                        tone = TONES[bubble.kind] ?: Tone.SPEECH,
                    )
                }
            }
            if (lines != null) {
                synchronized(lines) {
                    bubbles.forEach { (bubble) ->
                        lines.addLast("${bubble.original.trim()} => ${bubble.translation.trim()}")
                    }
                    while (lines.size > MAX_CONTEXT_LINES) lines.removeFirst()
                }
            }
        }
        return translations to Glossary(names, genders, addresses)
    }

    /**
     * Gemini's reading of [image]. Pages asked for while another request waits its turn are sent together with it,
     * up to [MAX_BATCH], which spends one request of the free tier's few per minute on several pages and lets
     * Gemini see them in order.
     */
    private fun request(
        image: Bitmap,
        settings: TranslationSettings,
        chapterId: Long?,
        context: String,
        glossary: Glossary,
    ): Page {
        val job = Job(encode(image), settings, chapterId, context, glossary)
        synchronized(pending) { pending += job }
        try {
            while (!job.result.isDone) {
                sending.withLock {
                    if (!job.result.isDone) sendBatch(job)
                }
            }
        } finally {
            synchronized(pending) { pending -= job }
        }
        return try {
            job.result.get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    /**
     * Sends [job] with the pages waiting that can go with it, taken once its turn comes so more have gathered.
     */
    private fun sendBatch(job: Job) {
        var batch: List<Job>? = null
        try {
            val pages = OnlineLimiter.of(TranslationEngine.GEMINI).run {
                val jobs = batch ?: synchronized(pending) {
                    val others = pending.filter { it !== job && it.goesWith(job) && !it.result.isDone }
                    (listOf(job) + others.take(MAX_BATCH - 1)).also { pending.removeAll(it.toSet()) }
                }.also { batch = it }
                send(jobs)
            }
            batch.orEmpty().zip(pages).forEach { (sent, page) -> sent.result.complete(page) }
        } catch (e: Exception) {
            batch?.forEach { it.result.completeExceptionally(e) } ?: job.result.completeExceptionally(e)
        }
    }

    private fun send(jobs: List<Job>): List<Page> {
        val first = jobs.first()
        // The context of the page asked for last holds the most lines
        val context = jobs.maxBy { it.context.length }.context
        val answer = generate(first.settings, RESPONSE_SCHEMA) {
            addJsonObject { put("text", prompt(first.settings, context, first.glossary, jobs.size)) }
            jobs.forEach { job ->
                addJsonObject {
                    putJsonObject("inline_data") {
                        put("mime_type", "image/jpeg")
                        put("data", job.image)
                    }
                }
            }
        } ?: return jobs.map { Page() }
        val pages = json.decodeFromString<Pages>(answer)
        // Garbled, so the pages are asked for again, as transient failures are
        require(pages.pages.size == jobs.size) { "Gemini answered ${pages.pages.size} pages for ${jobs.size}" }
        // Names are for the whole batch, and each page passes them on to the glossary
        return pages.pages.map { Page(it.bubbles, pages.names, pages.addresses) }
    }

    /**
     * A chapter's [lines], as original to translation in reading order, reread together so names, forms of address,
     * genders and each character's way of speaking match from the first page to the last, which page-by-page
     * translation can't see: the new translation of the lines that change, by index. Blocking.
     */
    fun review(lines: List<Pair<String, String>>, settings: TranslationSettings, glossary: Glossary): Map<Int, String> {
        val answer = OnlineLimiter.of(TranslationEngine.GEMINI).run {
            generate(settings, REVIEW_SCHEMA) {
                addJsonObject { put("text", reviewPrompt(lines, settings, glossary)) }
            }
        } ?: return emptyMap()
        return json.decodeFromString<Revisions>(answer).revisions
            .filter { it.index in lines.indices && it.translation.isNotBlank() }
            .associate { it.index to it.translation.trim() }
    }

    private fun reviewPrompt(
        lines: List<Pair<String, String>>,
        settings: TranslationSettings,
        glossary: Glossary,
    ): String {
        val from = Locale.forLanguageTag(settings.from.language).getDisplayName(Locale.ENGLISH)
        val to = Locale.forLanguageTag(settings.to).getDisplayName(Locale.ENGLISH)
        return buildString {
            append("You are the editor of a $to scanlation. These are all the lines of one manga chapter in reading ")
            append("order, as index: original $from => $to translation, translated page by page. Reread them ")
            append("together and fix only what is inconsistent or wrong across the chapter: a character or place ")
            append("named differently, a form of address or honorific that changes, a speaker's gender that ")
            append("changes, a character whose way of speaking changes without reason, or a line that contradicts ")
            append("what the chapter shows. Keep each fix as short as the line it replaces, since it must fit ")
            append("the same bubble. ")
            append(settings.honorificsRule())
            append("List in revisions only the lines you change, with their index and the new translation; leave ")
            append("revisions empty when the chapter reads consistently.")
            if (!glossary.isEmpty()) {
                append("\n\n")
                append(glossary.promptIntro())
                append(glossary.format())
            }
            append("\n\nLines:\n")
            lines.forEachIndexed { index, (original, translation) ->
                append("$index: ${original.replace('\n', ' ')} => ${translation.replace('\n', ' ')}\n")
            }
        }
    }

    /** Gemini's JSON answer in [schema] to the parts [parts] adds, or null when it answered with nothing. */
    private fun generate(
        settings: TranslationSettings,
        schema: JsonObject,
        parts: JsonArrayBuilder.() -> Unit,
    ): String? {
        val body = buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts", parts)
                }
            }
            // Fights and romance trip the default filters, which then answer with nothing
            putJsonArray("safetySettings") {
                SAFETY_CATEGORIES.forEach { category ->
                    addJsonObject {
                        put("category", category)
                        put("threshold", "BLOCK_NONE")
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("responseMimeType", "application/json")
                put("responseSchema", schema)
            }
        }

        val request = Request.Builder()
            .url("$API_URL/${settings.geminiModel.trim()}:generateContent")
            .header("x-goog-api-key", settings.geminiApiKey.trim())
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val result = client.newCall(request).execute().use { response ->
            val text = response.body.string()
            rateLimitOf(response, text)?.let { refusal ->
                refusal.dailyLimit?.let { usage.refused(settings.geminiModel, it) }
                throw refusal
            }
            usage.record(settings.geminiModel)
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}: ${errorMessage(text)}")
            json.decodeFromString<GenerateContentResponse>(text)
        }
        result.promptFeedback?.blockReason?.let { throw IOException("Blocked: $it") }
        val candidate = result.candidates.firstOrNull() ?: return null
        val answer = candidate.content?.parts?.joinToString("") { it.text.orEmpty() }
        if (answer.isNullOrBlank()) {
            if (candidate.finishReason != null && candidate.finishReason != "STOP") {
                throw IOException("Stopped: ${candidate.finishReason}")
            }
            return null
        }
        return answer
    }

    /**
     * The message of a Gemini error body, such as a model that doesn't exist or a used up free quota.
     */
    private fun errorMessage(body: String): String {
        val message = try {
            json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
        } catch (_: Exception) {
            null
        }
        return (message ?: body).take(MAX_ERROR_LENGTH)
    }

    private fun prompt(settings: TranslationSettings, context: String, glossary: Glossary, count: Int): String {
        val from = Locale.forLanguageTag(settings.from.language).getDisplayName(Locale.ENGLISH)
        val to = Locale.forLanguageTag(settings.to).getDisplayName(Locale.ENGLISH)
        return buildString {
            if (count == 1) {
                append("This is a page of a manga or comic, mostly written in $from. Find")
            } else {
                append("These are $count consecutive pages of a manga or comic, in reading order, mostly written in ")
                append("$from. Answer pages with exactly one entry per image, in the same order, each holding only ")
                append("that image's bubbles, with boxes relative to that image. On each page, find")
            }
            append(" every speech bubble, thought bubble, caption and narration box that holds text, ")
            append("in reading order, leaving out watermarks, site names and scanlator credits")
            if (settings.soundEffects) {
                append(". Also find the sound effects drawn into the art, with kind \"$KIND_SOUND_EFFECT\" and a ")
                append("short $to sound effect or action word as translation; give the others kind \"text\". ")
            } else {
                append(" and sound effects drawn into the art. ")
            }
            append("Give kind \"$KIND_SHOUT\" to a shout, such as a spiky bubble or big bold letters, ")
            append("\"$KIND_WHISPER\" to a whisper or a murmur, such as a dashed bubble or small letters, ")
            append("\"$KIND_THOUGHT\" to an unspoken thought, such as a cloud bubble or one trailing circles, ")
            append("and ")
            append("\"$KIND_CAPTION\" to a narration box. ")
            append("For each, give box_2d as [ymin, xmin, ymax, xmax] scaled to 0-1000, tightly around its text, ")
            append("the original text, and a natural $to translation that reads like a professional ")
            append("localization: keep character names and tone consistent with the story so far. ")
            append(settings.honorificsRule())
            append("$from often doesn't show gender where $to does, so for each line work out from the art, such ")
            append("as the bubble's tail and the drawn speaker, and from the story so far who speaks and to whom, and ")
            append("give adjectives, participles and forms of address their gender; if it can't be told, word it ")
            append("neutrally. ")
            append("Each translation must fit its bubble at a readable size, and $from usually says more in fewer ")
            append("letters than $to, so word it as concisely as a scanlator would, dropping filler before meaning. ")
            append("Only when the translation loses a pun, a play on words, a cultural reference or a meaning the ")
            append("reader should know, give a one-sentence translator's note in $to as note; else leave it empty. ")
            append("Also list in names every character, place or other proper name on the pages, with how you ")
            append("translated it and, for a character whose gender the art or the story shows, gender. ")
            append("Where $to tells a familiar you from a polite one, list in addresses each character who speaks ")
            append("to another named character on the pages, by their original names, with the form used: ")
            append("${Glossary.INFORMAL} or ${Glossary.FORMAL}.")
            if (!glossary.isEmpty()) {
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

    private fun encode(image: Bitmap): String {
        val scale = MAX_UPLOAD_SIZE.toFloat() / max(image.width, image.height)
        val upload = if (scale < 1f) {
            image.scale((image.width * scale).roundToInt(), (image.height * scale).roundToInt())
        } else {
            image
        }
        val bytes = ByteArrayOutputStream().use {
            upload.compress(Bitmap.CompressFormat.JPEG, UPLOAD_QUALITY, it)
            it.toByteArray()
        }
        if (upload !== image) upload.recycle()
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    @Serializable
    private data class GenerateContentResponse(
        val candidates: List<Candidate> = emptyList(),
        val promptFeedback: PromptFeedback? = null,
    )

    @Serializable
    private data class PromptFeedback(val blockReason: String? = null)

    @Serializable
    private data class Candidate(val content: Content? = null, val finishReason: String? = null)

    @Serializable
    private data class Content(val parts: List<Part> = emptyList())

    @Serializable
    private data class Part(val text: String? = null)

    /** A page waiting to be sent, as the JPEG in Base64 since the tile it was cut from is recycled. */
    private class Job(
        val image: String,
        val settings: TranslationSettings,
        val chapterId: Long?,
        val context: String,
        val glossary: Glossary,
    ) {
        val result = CompletableFuture<Page>()

        fun goesWith(other: Job): Boolean {
            return chapterId == other.chapterId && settings == other.settings && glossary == other.glossary
        }
    }

    @Serializable
    private data class Pages(
        val pages: List<PageBubbles> = emptyList(),
        val names: List<Name> = emptyList(),
        val addresses: List<Address> = emptyList(),
    )

    @Serializable
    private data class PageBubbles(val bubbles: List<Bubble> = emptyList())

    @Serializable
    private data class Page(
        val bubbles: List<Bubble> = emptyList(),
        val names: List<Name> = emptyList(),
        val addresses: List<Address> = emptyList(),
    )

    @Serializable
    private data class Name(val original: String = "", val translation: String = "", val gender: String = "")

    @Serializable
    private data class Address(val speaker: String = "", val listener: String = "", val form: String = "")

    @Serializable
    private data class Revisions(val revisions: List<Revision> = emptyList())

    @Serializable
    private data class Revision(val index: Int = -1, val translation: String = "")

    @Serializable
    private data class Bubble(
        @SerialName("box_2d") val box: List<Int>,
        val original: String = "",
        val translation: String = "",
        val kind: String = "",
        val note: String = "",
    )

    private companion object {
        const val MAX_ERROR_LENGTH = 160
        val SAFETY_CATEGORIES = listOf(
            "HARM_CATEGORY_HARASSMENT",
            "HARM_CATEGORY_HATE_SPEECH",
            "HARM_CATEGORY_SEXUALLY_EXPLICIT",
            "HARM_CATEGORY_DANGEROUS_CONTENT",
        )
        const val API_URL = "https://generativelanguage.googleapis.com/v1beta/models"
        const val BOX_SCALE = 1000
        const val MAX_UPLOAD_SIZE = 1536
        const val UPLOAD_QUALITY = 85
        const val MAX_CONTEXT_LINES = 80
        const val KIND_SOUND_EFFECT = "sfx"
        const val KIND_SHOUT = "shout"
        const val KIND_WHISPER = "whisper"
        const val KIND_THOUGHT = "thought"
        const val KIND_CAPTION = "caption"
        val TONES = mapOf(
            KIND_SHOUT to Tone.SHOUT,
            KIND_WHISPER to Tone.WHISPER,
            KIND_THOUGHT to Tone.THOUGHT,
            KIND_CAPTION to Tone.CAPTION,
        )
        const val MAX_BATCH = 4

        val REVIEW_SCHEMA = buildJsonObject {
            put("type", "OBJECT")
            putJsonObject("properties") {
                putJsonObject("revisions") {
                    put("type", "ARRAY")
                    putJsonObject("items") {
                        put("type", "OBJECT")
                        putJsonObject("properties") {
                            putJsonObject("index") { put("type", "INTEGER") }
                            putJsonObject("translation") { put("type", "STRING") }
                        }
                        putJsonArray("required") {
                            add("index")
                            add("translation")
                        }
                    }
                }
            }
            putJsonArray("required") { add("revisions") }
        }
        val RESPONSE_SCHEMA = buildJsonObject {
            put("type", "OBJECT")
            putJsonObject("properties") {
                putJsonObject("pages") {
                    put("type", "ARRAY")
                    putJsonObject("items") {
                        put("type", "OBJECT")
                        putJsonObject("properties") {
                            putJsonObject("bubbles") {
                                put("type", "ARRAY")
                                putJsonObject("items") {
                                    put("type", "OBJECT")
                                    putJsonObject("properties") {
                                        putJsonObject("box_2d") {
                                            put("type", "ARRAY")
                                            putJsonObject("items") { put("type", "INTEGER") }
                                        }
                                        putJsonObject("original") { put("type", "STRING") }
                                        putJsonObject("translation") { put("type", "STRING") }
                                        putJsonObject("kind") {
                                            put("type", "STRING")
                                            putJsonArray("enum") {
                                                add("text")
                                                add(KIND_SOUND_EFFECT)
                                                TONES.keys.forEach(::add)
                                            }
                                        }
                                        putJsonObject("note") { put("type", "STRING") }
                                    }
                                    putJsonArray("required") {
                                        add("box_2d")
                                        add("original")
                                        add("translation")
                                    }
                                }
                            }
                        }
                        putJsonArray("required") { add("bubbles") }
                    }
                }
                putJsonObject("names") {
                    put("type", "ARRAY")
                    putJsonObject("items") {
                        put("type", "OBJECT")
                        putJsonObject("properties") {
                            putJsonObject("original") { put("type", "STRING") }
                            putJsonObject("translation") { put("type", "STRING") }
                            putJsonObject("gender") {
                                put("type", "STRING")
                                putJsonArray("enum") {
                                    add("male")
                                    add("female")
                                    add("unknown")
                                }
                            }
                        }
                        putJsonArray("required") {
                            add("original")
                            add("translation")
                        }
                    }
                }
                putJsonObject("addresses") {
                    put("type", "ARRAY")
                    putJsonObject("items") {
                        put("type", "OBJECT")
                        putJsonObject("properties") {
                            putJsonObject("speaker") { put("type", "STRING") }
                            putJsonObject("listener") { put("type", "STRING") }
                            putJsonObject("form") {
                                put("type", "STRING")
                                putJsonArray("enum") {
                                    add(Glossary.INFORMAL)
                                    add(Glossary.FORMAL)
                                }
                            }
                        }
                        putJsonArray("required") {
                            add("speaker")
                            add("listener")
                            add("form")
                        }
                    }
                }
            }
            putJsonArray("required") {
                add("pages")
                add("names")
            }
        }
    }
}
