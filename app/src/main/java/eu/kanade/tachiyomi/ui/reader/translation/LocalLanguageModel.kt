package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    private val unloads = Executors.newSingleThreadExecutor()
    private val users = AtomicInteger()
    private val downloading = AtomicBoolean(false)
    private val readyListeners = CopyOnWriteArraySet<() -> Unit>()

    private val mutableState = MutableStateFlow<ModelState>(ModelState.Missing)

    /** Whether the model is on the device, for the settings to show and offer its download. */
    val state: StateFlow<ModelState> = mutableState.asStateFlow()

    private var engine: Engine? = null

    /** The model isn't on the device yet, so the page is translated another way meanwhile. */
    class NotReadyException(message: String) : IOException(message)

    sealed interface ModelState {
        data object Missing : ModelState
        data class Downloading(val percent: Int) : ModelState
        data class Failed(val reason: String) : ModelState
        data object Ready : ModelState
    }

    /**
     * Sets [state] from what's on the device, such as when the settings open before anything translated.
     */
    fun refresh(context: Context) {
        if (downloading.get()) return
        mutableState.value = when {
            modelFile(context).exists() -> ModelState.Ready
            mutableState.value is ModelState.Failed -> mutableState.value
            else -> ModelState.Missing
        }
    }

    /**
     * Starts downloading the model in the background unless it's there or already downloading.
     */
    fun download(context: Context) {
        if (modelFile(context).exists()) {
            mutableState.value = ModelState.Ready
            return
        }
        if (downloading.get()) return
        mutableState.value = ModelState.Downloading(0)
        LocalModelDownloadWorker.start(context)
    }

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
        val model = modelFile(context)
        if (!model.exists()) {
            download(context)
            val percent = (mutableState.value as? ModelState.Downloading)?.percent ?: 0
            throw NotReadyException("Downloading the Qwen model, $percent% of 1.6 GB")
        }
        try {
            // Loaded before LiteRT-LM looks for it, which otherwise logs its failed first lookup as an error
            System.loadLibrary("litertlm_jni")
        } catch (e: UnsatisfiedLinkError) {
            throw IOException("The Qwen model could not start on this phone", e)
        }
        // On the CPU, as the GPU held by a page's translation stalls the reader's own drawing for seconds
        return try {
            Engine(
                EngineConfig(
                    modelPath = model.path,
                    backend = Backend.CPU(),
                    maxNumTokens = MAX_TOKENS,
                    cacheDir = context.cacheDir.path,
                ),
            ).also(Engine::initialize)
        } catch (e: Exception) {
            throw IOException("The Qwen model could not start on this phone", e)
        }
    }

    /**
     * Deletes the model and any part of it downloaded, unless it's downloading, closing it if it's loaded.
     */
    @Synchronized
    fun delete(context: Context) {
        if (downloading.get()) return
        engine?.close()
        engine = null
        val model = modelFile(context)
        model.delete()
        File(model.parentFile, "$MODEL_NAME.part").delete()
        mutableState.value = ModelState.Missing
    }

    private fun modelFile(context: Context) = File(File(context.filesDir, "translation"), MODEL_NAME)

    /**
     * Downloads the model, trying again from where it stopped when the connection drops. Whether it's there after.
     */
    internal fun downloadNow(context: Context, client: OkHttpClient): Boolean {
        val model = modelFile(context)
        if (model.exists()) {
            mutableState.value = ModelState.Ready
            return true
        }
        if (!downloading.compareAndSet(false, true)) return false
        try {
            var attempt = 0
            while (true) {
                try {
                    downloadOnce(client, model)
                    mutableState.value = ModelState.Ready
                    readyListeners.forEach { it() }
                    return true
                } catch (e: IOException) {
                    logcat(LogPriority.WARN, e) { "Qwen model download stopped, attempt ${attempt + 1}" }
                    if (++attempt >= MAX_ATTEMPTS) {
                        mutableState.value = ModelState.Failed(e.message ?: e.javaClass.simpleName)
                        return false
                    }
                    Thread.sleep(RETRY_DELAY_MILLIS * attempt)
                }
            }
        } finally {
            downloading.set(false)
        }
    }

    private fun downloadOnce(client: OkHttpClient, model: File) {
        val directory = model.parentFile!!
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
                    val percent = if (total > 0) (written * 100 / total).toInt() else 0
                    if (mutableState.value != ModelState.Downloading(percent)) {
                        mutableState.value = ModelState.Downloading(percent)
                    }
                }
            }
        }
        if (!partial.renameTo(model)) throw IOException("Could not save the Qwen model")
    }

    private fun prompt(settings: TranslationSettings, glossary: Glossary): String {
        val from = Locale.forLanguageTag(settings.from.language).getDisplayName(Locale.ENGLISH)
        val to = Locale.forLanguageTag(settings.to).getDisplayName(Locale.ENGLISH)
        return buildString {
            append("You translate manga speech bubbles from $from to $to. ")
            append("The user sends the numbered bubbles of one page, read by OCR. ")
            append("Answer only with the same numbers, one per line, as \"1. translation\", ")
            append("in natural, spoken $to, short enough to fit the original bubble, and nothing else. ")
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
    private const val MAX_ATTEMPTS = 5
    private const val RETRY_DELAY_MILLIS = 5_000L

    /** Keeps the prompt within what a small model reads well. */
    private const val MAX_GLOSSARY_TERMS = 40
}
