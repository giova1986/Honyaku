package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateRemoteModel
import java.io.File

/**
 * A model translation downloaded onto the phone, which the user can delete to free space. It's downloaded again
 * the next time a page needs it.
 *
 * @property language the language a model is for, when it's for one.
 * @property bytes its size, or null when it can't be known, as for ML Kit's.
 */
data class DownloadedModel(
    val kind: Kind,
    val language: String?,
    val bytes: Long?,
    private val files: List<File>,
) {
    enum class Kind {
        QWEN,
        BUBBLE_DETECTOR,
        INPAINTER,
        LAMA,
        TEXT_SEGMENTATION,
        MANGA_OCR,
        PADDLE_OCR,
        OPUS_MT,
        ML_KIT,
    }

    /** Deletes the model from the phone. Blocking. */
    fun delete(context: Context) {
        when (kind) {
            Kind.QWEN -> LocalLanguageModel.delete(context)
            Kind.ML_KIT -> {
                val model = TranslateRemoteModel.Builder(language!!).build()
                Tasks.await(RemoteModelManager.getInstance().deleteDownloadedModel(model))
            }
            else -> files.forEach(File::delete)
        }
    }
}

/** The models translation downloaded onto the phone, biggest first. Blocking. */
fun downloadedModels(context: Context): List<DownloadedModel> {
    val files = File(context.filesDir, "translation").listFiles().orEmpty().filter { it.isFile }
    val models = files
        .groupBy { file ->
            val name = file.name
            when {
                name.startsWith("qwen") -> DownloadedModel.Kind.QWEN to null
                name.startsWith("comic-text-and-bubble") -> DownloadedModel.Kind.BUBBLE_DETECTOR to null
                name.startsWith("manga-ocr") -> DownloadedModel.Kind.MANGA_OCR to null
                name.startsWith("paddleocr-") -> DownloadedModel.Kind.PADDLE_OCR to null
                name.startsWith("migan") -> DownloadedModel.Kind.INPAINTER to null
                name.startsWith("lama-") -> DownloadedModel.Kind.LAMA to null
                name.startsWith("manga-text-segmentation") -> DownloadedModel.Kind.TEXT_SEGMENTATION to null
                name.startsWith("opus-mt-") -> {
                    DownloadedModel.Kind.OPUS_MT to name.removePrefix("opus-mt-").substringBefore('-')
                }
                else -> null
            }
        }
        .mapNotNull { (key, group) ->
            key?.let { (kind, language) -> DownloadedModel(kind, language, group.sumOf(File::length), group) }
        }
    val mlKit = try {
        Tasks.await(RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel::class.java))
            .map { DownloadedModel(DownloadedModel.Kind.ML_KIT, it.language, null, emptyList()) }
    } catch (_: Exception) {
        emptyList()
    }
    return models.sortedByDescending { it.bytes } + mlKit.sortedBy { it.language }
}
