package eu.kanade.tachiyomi.ui.reader.translation

/**
 * Whether and how the reader translates the text of pages, all of it part of what the pages are made with.
 *
 * @property to the ML Kit translate language code of the language pages are translated to.
 * @property detectBubbles whether text is grouped by the speech bubbles a model finds, rather than by ML Kit alone.
 * @property mangaOcr whether Japanese text the bubble detector finds is read by manga-ocr rather than ML Kit.
 * @property paddleOcr whether the lines of Korean and Chinese text ML Kit finds are read by PaddleOCR.
 * @property keepHonorifics whether language models keep honorifics such as -san as they are.
 * @property soundEffects whether Gemini also translates the sound effects drawn into the art.
 * @property fallback whether the other online engines with a key are asked when [engine] fails, before ML Kit.
 * @property uppercase whether translations are lettered in capitals, as many scanlations are.
 * @property soundEffectsBeside whether translated sound effects are lettered small beside the drawn ones, as many
 * scanlators do, rather than over them.
 * @property memory whether lines a series translated before are used again rather than sent to an engine.
 * @property nnapi whether models on the phone also run on its accelerator.
 * @property lama whether the art under text is drawn again by LaMa, better than MI-GAN but ten times its size.
 * @property detectSource whether the language pages are read in is told from their script rather than [from], which
 * is kept for pages with too little text to tell, as for sources in several languages.
 */
data class TranslationSettings(
    val enabled: Boolean,
    val engine: TranslationEngine,
    val from: TranslationSource,
    val to: String,
    val detectBubbles: Boolean,
    val mangaOcr: Boolean,
    val paddleOcr: Boolean,
    val keepHonorifics: Boolean,
    val soundEffects: Boolean,
    val geminiApiKey: String,
    val geminiModel: String,
    val openRouterApiKey: String,
    val openRouterModel: String,
    val groqApiKey: String,
    val groqModel: String,
    val deeplApiKey: String,
    val fallback: Boolean,
    val letteringFont: LetteringFont,
    val uppercase: Boolean,
    val soundEffectsBeside: Boolean,
    val memory: Boolean,
    val nnapi: Boolean,
    val detectSource: Boolean = false,
    val lama: Boolean = false,
)

/**
 * These settings for a series from a source in [language], a source's code such as "it", "pt-BR" or "all": off
 * when the source is already in the language pages are translated to, reading the source's language when it's one
 * pages can be read in, whatever the user picked for other sources, and telling it from the pages for a source in
 * several languages or the user's own files.
 */
fun TranslationSettings.forSourceLanguage(language: String?): TranslationSettings {
    val code = language?.substringBefore('-')?.lowercase() ?: return this
    if (code in MULTILINGUAL_SOURCES) return copy(detectSource = true)
    if (code == to.substringBefore('-').lowercase()) return copy(enabled = false)
    val source = TranslationSource.entries.find { it.language == code } ?: return this
    return copy(from = source)
}

/** The codes of sources in several languages: Mihon's for multilingual sources, and the local source's. */
private val MULTILINGUAL_SOURCES = setOf("all", "other")

/**
 * How a language model is told to handle honorifics, in English like the rest of the prompt.
 */
internal fun TranslationSettings.honorificsRule(): String {
    return if (keepHonorifics) {
        "Keep honorifics such as -san, -kun, -chan, -sama, -senpai, -sensei, -nim, hyung, oppa, unnie and noona " +
            "as they are, attached to the name. "
    } else {
        "Don't keep honorifics such as -san or -nim: carry what they say through word choice, titles or tone. "
    }
}
