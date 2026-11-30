package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import logcat.LogPriority
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.appendingSink
import okio.buffer
import okio.sink
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Qwen2.5 1.5B Instruct (Apache 2.0), a small language model run on the device by LiteRT-LM, translating the text
 * read on a page with the page's other bubbles as context, with no key and no limit. Its model of 1.6 GB is
 * downloaded in the background the first time, and until it's there [translate] throws [NotReadyException]. One for
 * the app, as the reader and the downloader each translating with their own would hold the model twice. Blocking.
 */
object LocalLanguageModel {

    private val downloads = Executors.newSingleThreadExecutor()
    private val unloads = Executors.newSingleThreadExecutor()
    private val users = AtomicInteger()
    private val downloading = AtomicBoolean(false)
    private val readyListeners = CopyOnWriteArraySet<() -> Unit>()

    @Volatile
    private var progress = 0

    @Volatile
    private var downloadError: String? = null

    private var engine: Engine? = null

    /** The model isn't on the device yet, so the page is translated another way meanwhile. */
    class NotReadyException(message: String) : IOException(message)

    /**
     * Keeps the model loaded until [release], and calls [onReady] once a download finishes, so pages shown while it
     * ran are translated again.
     */
    fun acquire(onReady: () -> Unit) {
        users.incrementAndGet()
        readyListeners += onReady
    }

    /**
     * Lets the model go once nothing uses it, after any page it's translating, without making the caller wait.
     */
    fun release(onReady: () -> Unit) {
        readyListeners -= onReady
        if (users.decrementAndGet() <= 0) unloads.execute(::unloadIfUnused)
    }

    @Synchronized
    private fun unloadIfUnused() {
        if (users.get() > 0) return
        engine?.close()
        engine = null
    }

    /**
     * [texts] translated as [settings] ask, in their order, each null where the model left it out.
     */
    @Synchronized
    fun translate(
        context: Context,
        client: OkHttpClient,
        texts: List<String>,
        settings: TranslationSettings,
        glossary: Glossary,
    ): List<String?> {
        val current = engine ?: load(context, client).also { engine = it }
        val conversation = current.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(prompt(settings, glossary)),
                // The most likely words only, as a translation shouldn't change from one try to the next
                samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0),
            ),
        )
        val answer = conversation.use {
            it.sendMessage(texts.withIndex().joinToString("\n") { (index, text) -> "${index + 1}. $text" }).toString()
        }
        val lines = answer.lineSequence()
            .mapNotNull { NUMBERED_LINE.matchEntire(it.trim()) }
            .associate { it.groupValues[1].toInt() to it.groupValues[2].trim() }
        return texts.indices.map { lines[it + 1]?.takeIf(String::isNotEmpty) }
    }

    private fun load(context: Context, client: OkHttpClient): Engine {
        val directory = File(context.filesDir, "translation")
        val model = File(directory, MODEL_NAME)
        if (!model.exists()) {
            download(client, directory, model)
            val error = downloadError?.let { " (last try failed: $it)" }.orEmpty()
            throw NotReadyException("Downloading the Qwen model, $progress% of 1.6 GB$error")
        }
        // The GPU is faster where it works, which not every phone's driver does
        return listOf(Backend.GPU(), Backend.CPU()).firstNotNullOfOrNull { backend ->
            try {
                Engine(
                    EngineConfig(
                        modelPath = model.path,
                        backend = backend,
                        maxNumTokens = MAX_TOKENS,
                        cacheDir = context.cacheDir.path,
                    ),
                ).also(Engine::initialize)
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Qwen could not start on ${backend.name}" }
                null
            }
        } ?: throw IOException("The Qwen model could not start on this phone")
    }

    private fun download(client: OkHttpClient, directory: File, model: File) {
        if (!downloading.compareAndSet(false, true)) return
        progress = 0
        downloads.execute {
            try {
                directory.mkdirs()
                val partial = File(directory, "$MODEL_NAME.part")
                // Picks up where a download cut off left it, as starting 1.6 GB over each time may never finish
                val request = Request.Builder().url(MODEL_URL)
                    .apply { if (partial.length() > 0) header("Range", "bytes=${partial.length()}-") }
                    .build()
                // The app's client gives a whole call 2 minutes, far less than the model takes to download
                val downloadClient = client.newBuilder().callTimeout(0, TimeUnit.SECONDS).build()
                downloadClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val resumed = response.code == HTTP_PARTIAL_CONTENT
                    var written = if (resumed) partial.length() else 0L
                    val total = response.body.contentLength().let { if (it > 0) it + written else -1L }
                    val source = response.body.source()
                    (if (resumed) partial.appendingSink() else partial.sink()).buffer().use { sink ->
                        while (true) {
                            val read = source.read(sink.buffer, CHUNK_BYTES)
                            if (read == -1L) break
                            sink.emitCompleteSegments()
                            written += read
                            if (total > 0) progress = (written * 100 / total).toInt()
                        }
                    }
                }
                if (!partial.renameTo(model)) throw IOException("Could not save the Qwen model")
                downloadError = null
                readyListeners.forEach { it() }
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Qwen model download failed" }
                downloadError = e.message ?: e.javaClass.simpleName
            } finally {
                downloading.set(false)
            }
        }
    }

    private fun prompt(settings: TranslationSettings, glossary: Glossary): String {
        val from = Locale.forLanguageTag(settings.from.language).getDisplayName(Locale.ENGLISH)
        val to = Locale.forLanguageTag(settings.to).getDisplayName(Locale.ENGLISH)
        return buildString {
            append("You translate manga speech bubbles from $from to $to. ")
            append("The user sends the numbered bubbles of one page, read by OCR. ")
            append("Answer only with the same numbers, one per line, as \"1. translation\", ")
            append("in natural, spoken $to about as long as the original, and nothing else. ")
            append(settings.honorificsRule())
            if (glossary.terms.isNotEmpty()) {
                append("\nAlways translate these names as given, as original = translation:\n")
                append(Glossary(glossary.terms.entries.take(MAX_GLOSSARY_TERMS).associate { it.toPair() }).format())
            }
        }
    }

    private val NUMBERED_LINE = Regex("""(\d+)\s*[.):]\s*(.*)""")

    private const val MODEL_NAME = "qwen2.5-1.5b-instruct-q8.litertlm"
    private const val MODEL_URL = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/" +
        "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm"
    private const val MAX_TOKENS = 2048
    private const val CHUNK_BYTES = 64L * 1024
    private const val HTTP_PARTIAL_CONTENT = 206

    /** Keeps the prompt within what a small model reads well. */
    private const val MAX_GLOSSARY_TERMS = 40
}
