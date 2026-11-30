package eu.kanade.tachiyomi.ui.reader.translation

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.LongBuffer
import java.text.Normalizer

/**
 * Translates text to English on the device with the University of Helsinki's OPUS-MT models (CC-BY 4.0), small
 * Marian translation models, in the ONNX export of Xenova. Each source language's model is downloaded once into
 * [directory]. Blocking.
 */
class OpusMtTranslator(private val client: OkHttpClient, private val directory: File) : Closeable {

    private val environment by lazy { OrtEnvironment.getEnvironment() }
    private val models = mutableMapOf<TranslationSource, Model>()

    /**
     * [texts] in English, in their order, or as they are when [source] is English already.
     */
    @Synchronized
    fun toEnglish(texts: List<String>, source: TranslationSource): List<String> {
        val repository = REPOSITORIES[source] ?: return texts
        val model = models.getOrPut(source) { load(source, repository) }
        return texts.map { text -> translate(model, text) }
    }

    @Synchronized
    override fun close() {
        models.values.forEach(Model::close)
        models.clear()
    }

    private fun load(source: TranslationSource, repository: String): Model {
        val prefix = "opus-mt-${source.language}-en"
        val tokenizer = Tokenizer.parse(
            downloadOnce(client, directory, "$prefix-tokenizer.json", "$repository/tokenizer.json").readText(),
        )
        return OrtSession.SessionOptions().use { options ->
            Model(
                encoder = environment.createSession(
                    downloadOnce(client, directory, "$prefix-encoder.onnx", "$repository/$ENCODER").path,
                    options,
                ),
                decoder = environment.createSession(
                    downloadOnce(client, directory, "$prefix-decoder.onnx", "$repository/$DECODER").path,
                    options,
                ),
                tokenizer = tokenizer,
            )
        }
    }

    private fun translate(model: Model, text: String): String {
        val source = model.tokenizer.encode(text).take(MAX_SOURCE_TOKENS) + model.tokenizer.end
        val length = source.size.toLong()
        val ids = OnnxTensor.createTensor(environment, LongBuffer.wrap(source.toLongArray()), longArrayOf(1, length))
        val ones = LongBuffer.wrap(LongArray(source.size) { 1 })
        val mask = OnnxTensor.createTensor(environment, ones, longArrayOf(1, length))
        try {
            val hidden = model.encoder.run(
                model.encoder.inputNames.associateWith { if ("mask" in it) mask else ids },
            ).use { result ->
                // The hidden states outlive the result they come in, and floatBuffer is a copy of them
                val states = result.get(0) as OnnxTensor
                OnnxTensor.createTensor(environment, states.floatBuffer, states.info.shape)
            }
            hidden.use { states ->
                // Marian starts decoding from its padding token
                val tokens = mutableListOf(model.tokenizer.pad)
                val limit = source.size * 3 + MIN_TARGET_TOKENS
                while (tokens.size < limit) {
                    val next = nextToken(model, tokens, states, mask)
                    if (next == model.tokenizer.end) break
                    tokens += next
                }
                return model.tokenizer.decode(tokens.drop(1))
            }
        } finally {
            ids.close()
            mask.close()
        }
    }

    /**
     * The most likely token after [tokens], taken greedily, which keeps a short bubble fast to translate.
     */
    private fun nextToken(model: Model, tokens: List<Long>, states: OnnxTensor, mask: OnnxTensor): Long {
        val ids = OnnxTensor.createTensor(
            environment,
            LongBuffer.wrap(tokens.toLongArray()),
            longArrayOf(1, tokens.size.toLong()),
        )
        try {
            val inputs = model.decoder.inputInfo.mapValues { (name, node) ->
                when {
                    (node.info as TensorInfo).type == OnnxJavaType.FLOAT -> states
                    "mask" in name -> mask
                    else -> ids
                }
            }
            model.decoder.run(inputs).use { result ->
                val logits = result.get(0) as OnnxTensor
                val vocabularySize = logits.info.shape[2].toInt()
                val scores = logits.floatBuffer
                val last = (tokens.size - 1) * vocabularySize
                var best = model.tokenizer.end
                for (token in 0 until vocabularySize) {
                    if (token.toLong() == model.tokenizer.pad) continue
                    if (scores[last + token] > scores[last + best.toInt()]) best = token.toLong()
                }
                return best
            }
        } finally {
            ids.close()
        }
    }

    private class Model(val encoder: OrtSession, val decoder: OrtSession, val tokenizer: Tokenizer) : Closeable {
        override fun close() {
            encoder.close()
            decoder.close()
        }
    }

    /**
     * The SentencePiece unigram tokenizer of a Marian model, from the pieces and scores of its tokenizer.json.
     */
    private class Tokenizer(
        private val pieces: List<String>,
        private val scores: Map<String, Pair<Long, Float>>,
        val end: Long,
        val pad: Long,
        private val unknown: Long,
    ) {
        private val longestPiece = scores.keys.maxOf { it.length }
        private val unknownScore = scores.values.minOf { it.second } - UNKNOWN_PENALTY

        /**
         * The ids of [text], each word split into the pieces whose scores add up highest.
         */
        fun encode(text: String): List<Long> {
            return Normalizer.normalize(text, Normalizer.Form.NFKC)
                .split(WHITESPACE)
                .filter { it.isNotEmpty() }
                .flatMap { segment("$SPACE$it") }
        }

        fun decode(ids: List<Long>): String {
            return ids.filter { it != end && it != pad && it != unknown }
                .mapNotNull { pieces.getOrNull(it.toInt()) }
                .joinToString("")
                .replace(SPACE, ' ')
                .trim()
        }

        private fun segment(word: String): List<Long> {
            val best = FloatArray(word.length + 1) { Float.NEGATIVE_INFINITY }
            val from = IntArray(word.length + 1)
            val chosen = LongArray(word.length + 1)
            best[0] = 0f
            for (endIndex in 1..word.length) {
                for (start in maxOf(0, endIndex - longestPiece) until endIndex) {
                    if (best[start] == Float.NEGATIVE_INFINITY) continue
                    val piece = scores[word.substring(start, endIndex)]
                    val (id, score) = when {
                        piece != null -> piece
                        // A character the model doesn't know is kept as one unknown token
                        endIndex - start == 1 -> unknown to unknownScore
                        else -> continue
                    }
                    if (best[start] + score > best[endIndex]) {
                        best[endIndex] = best[start] + score
                        from[endIndex] = start
                        chosen[endIndex] = id
                    }
                }
            }
            val ids = ArrayDeque<Long>()
            var position = word.length
            while (position > 0) {
                ids.addFirst(chosen[position])
                position = from[position]
            }
            return ids
        }

        companion object {
            const val SPACE = '▁'
            const val UNKNOWN_PENALTY = 10f
            val WHITESPACE = Regex("\\s+")

            private val json = Json { ignoreUnknownKeys = true }

            fun parse(text: String): Tokenizer {
                val root = json.parseToJsonElement(text).jsonObject
                val vocabulary = root.getValue("model").jsonObject.getValue("vocab").jsonArray
                val pieces = vocabulary.map { (it as JsonArray)[0].jsonPrimitive.content }
                val special = root["added_tokens"]?.jsonArray.orEmpty()
                    .map { it as JsonObject }
                    .associate { token ->
                        val id = token.getValue("id").jsonPrimitive.int.toLong()
                        token.getValue("content").jsonPrimitive.content to id
                    }
                val scores = vocabulary.withIndex()
                    .filter { (_, entry) -> (entry as JsonArray)[0].jsonPrimitive.content !in special }
                    .associate { (index, entry) ->
                        val values = entry as JsonArray
                        values[0].jsonPrimitive.content to (index.toLong() to values[1].jsonPrimitive.float)
                    }
                return Tokenizer(
                    pieces = pieces,
                    scores = scores,
                    end = special["</s>"] ?: throw IOException("OPUS-MT tokenizer without </s>"),
                    pad = special["<pad>"] ?: throw IOException("OPUS-MT tokenizer without <pad>"),
                    unknown = special["<unk>"] ?: throw IOException("OPUS-MT tokenizer without <unk>"),
                )
            }
        }
    }

    private companion object {
        val REPOSITORIES = mapOf(
            TranslationSource.JAPANESE to "https://huggingface.co/Xenova/opus-mt-ja-en/resolve/main",
            TranslationSource.KOREAN to "https://huggingface.co/Xenova/opus-mt-ko-en/resolve/main",
            TranslationSource.CHINESE to "https://huggingface.co/Xenova/opus-mt-zh-en/resolve/main",
        )
        const val ENCODER = "onnx/encoder_model_quantized.onnx"
        const val DECODER = "onnx/decoder_model_quantized.onnx"

        /** Speech bubbles are short; this keeps a misread page of text from taking minutes. */
        const val MAX_SOURCE_TOKENS = 200
        const val MIN_TARGET_TOKENS = 16
    }
}
