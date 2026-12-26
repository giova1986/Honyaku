package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.annotation.SuppressLint
import android.content.Context
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageErrorView
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderProgressIndicator
import eu.kanade.tachiyomi.ui.reader.viewer.findPanels
import eu.kanade.tachiyomi.ui.reader.viewer.processPagedImage
import eu.kanade.tachiyomi.widget.ViewPagerAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import logcat.LogPriority
import okio.Buffer
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat

/**
 * View of the ViewPager that contains a page of a chapter, and its [partner] next to it when pages are shown two at
 * a time.
 */
@SuppressLint("ViewConstructor")
class PagerPageHolder(
    readerThemedContext: Context,
    val viewer: PagerViewer,
    val page: ReaderPage,
    private val partner: ReaderPage?,
) : ReaderPageImageView(readerThemedContext), ViewPagerAdapter.PositionableView {

    /**
     * Item that identifies this view. Needed by the adapter to not recreate views.
     */
    override val item
        get() = page

    /**
     * Loading progress bar to indicate the current progress.
     */
    private var progressIndicator: ReaderProgressIndicator? = null // = ReaderProgressIndicator(readerThemedContext)

    /**
     * Error layout to show when the image fails to load.
     */
    private var errorLayout: ReaderPageErrorView? = null

    private val scope = MainScope()

    /**
     * Job for loading the page and processing changes to the page's status.
     */
    private var loadJob: Job? = null

    private val pages = listOfNotNull(page, partner)

    init {
        pageColorFilter = viewer.pageColorFilter
        loadJob = scope.launch { loadPageAndProcessStatus() }
    }

    /**
     * Called when this view is detached from the window. Unsubscribes any active subscription.
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        loadJob?.cancel()
        loadJob = null
    }

    private fun initProgressIndicator() {
        if (progressIndicator == null) {
            progressIndicator = ReaderProgressIndicator(context)
            addView(progressIndicator)
        }
    }

    /**
     * Loads the page and processes changes to the page's status.
     *
     * Returns immediately if the page has no PageLoader.
     * Otherwise, this function does not return. It will continue to process status changes until
     * the Job is cancelled.
     */
    private suspend fun loadPageAndProcessStatus() {
        val loader = page.chapter.pageLoader ?: return

        supervisorScope {
            pages.forEach {
                launch(Dispatchers.IO) {
                    loader.loadPage(it)
                }
            }
            combine(pages.map { it.statusFlow }) { it.toList() }.collectLatest { states ->
                val downloading = pages.getOrNull(states.indexOf(Page.State.DownloadImage))
                val error = states.firstNotNullOfOrNull { it as? Page.State.Error }
                when {
                    error != null -> setError(error.error, pages[states.indexOf(error)])
                    states.all { it == Page.State.Ready } -> setImage()
                    downloading != null -> {
                        setDownloading()
                        downloading.progressFlow.collectLatest { value ->
                            progressIndicator?.setProgress(value)
                        }
                    }
                    Page.State.LoadPage in states -> setLoading()
                    else -> setQueued()
                }
            }
        }
    }

    /**
     * Called when the page is queued.
     */
    private fun setQueued() {
        initProgressIndicator()
        progressIndicator?.show()
        removeErrorLayout()
    }

    /**
     * Called when the page is loading.
     */
    private fun setLoading() {
        initProgressIndicator()
        progressIndicator?.show()
        removeErrorLayout()
    }

    /**
     * Called when the page is downloading.
     */
    private fun setDownloading() {
        initProgressIndicator()
        progressIndicator?.show()
        removeErrorLayout()
    }

    /**
     * Called when the page is ready.
     */
    private suspend fun setImage() {
        progressIndicator?.setProgress(0)

        val streamFns = pages.map { it.stream ?: return }

        try {
            val buffers = withContext(Dispatchers.IO) {
                streamFns.map { streamFn -> streamFn().use { Buffer().readFrom(it) } }
            }
            // Splitting, merging and sampling the background decode the image, which is CPU work
            val (source, isAnimated, background) = withContext(Dispatchers.Default) {
                // Each page is translated on its own, so it's found in the cache whether shown alone or paired
                val translated = pages.zip(buffers) { page, buffer ->
                    val processed = if (viewer.pairsPages) {
                        buffer
                    } else {
                        viewer.simplePaged.processPagedImage(page, buffer, viewer is L2RPagerViewer) {
                            viewer.onPageSplit(page, it)
                        }
                    }
                    // Translating waits on ML Kit's own threads
                    withContext(Dispatchers.IO) {
                        val chapter = page.chapter.chapter
                        viewer.pageTranslator.translatePage(processed, viewer.translation, chapter, page.index) {
                            isActive
                        }
                    }
                }
                val source = when {
                    translated.size == 1 -> translated.single()
                    viewer is R2LPagerViewer -> ImageUtil.mergeSideBySide(translated[1], translated[0])
                    else -> ImageUtil.mergeSideBySide(translated[0], translated[1])
                }
                val isAnimated = ImageUtil.isAnimatedAndSupported(source)
                val background = if (!isAnimated && viewer.general.automaticBackground) {
                    ImageUtil.chooseBackground(context, source.peek().inputStream())
                } else {
                    null
                }
                Triple(source, isAnimated, background)
            }
            // Paired pages and cropped borders move the image away from the points the bubbles were found at
            val bubbles = if (partner == null && !viewer.paged.page.cropBorders && viewer.translation.enabled) {
                withContext(Dispatchers.IO) {
                    viewer.pageTranslator.translationsOf(page.chapter.chapter.id, page.index).orEmpty()
                        .map { it.bubble ?: it.bounds }
                }
            } else {
                emptyList()
            }
            val guided = viewer.paged.page.guidedView && partner == null && !viewer.paged.page.cropBorders
            val panels = if (guided && !isAnimated) {
                withContext(Dispatchers.Default) { findPanels(source, rightToLeft = viewer is R2LPagerViewer) }
            } else {
                emptyList()
            }
            withContext(Dispatchers.Main) {
                setImage(
                    source,
                    isAnimated,
                    Config(
                        zoomDuration = viewer.general.doubleTapAnimDuration,
                        minimumScaleType = viewer.paged.page.imageScaleType.value,
                        cropBorders = viewer.paged.page.cropBorders,
                        zoomStartPosition = viewer.imageZoomType,
                        landscapeZoom = viewer.paged.page.landscapeZoom,
                        bubbles = bubbles,
                        panels = panels,
                    ),
                )
                if (!isAnimated) {
                    pageBackground = background
                }
                removeErrorLayout()
            }
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e)
            withContext(Dispatchers.Main) {
                setError(e)
            }
        }
    }

    /**
     * Called when the page has an error.
     */
    private fun setError(error: Throwable?, failedPage: ReaderPage = page) {
        progressIndicator?.hide()
        showErrorLayout(error, failedPage)
    }

    override fun onImageLoaded() {
        super.onImageLoaded()
        progressIndicator?.hide()
    }

    /**
     * Called when an image fails to decode.
     */
    override fun onImageLoadError(error: Throwable?) {
        super.onImageLoadError(error)
        setError(error)
    }

    /**
     * Called when an image is zoomed in/out.
     */
    override fun onScaleChanged(newScale: Float) {
        super.onScaleChanged(newScale)
        viewer.activity.hideMenu()
    }

    private fun showErrorLayout(error: Throwable?, failedPage: ReaderPage) {
        val errorLayout = errorLayout ?: ReaderPageErrorView(context).also {
            addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            errorLayout = it
        }
        errorLayout.bind(
            page = failedPage,
            error = error,
            sourceId = viewer.activity.viewModel.manga?.source,
            onButtonPressChange = { pressed -> viewer.pager.setGestureDetectorEnabled(!pressed) },
        )
    }

    /**
     * Removes the decode error layout from the holder, if found.
     */
    private fun removeErrorLayout() {
        errorLayout?.let(::removeView)
        errorLayout = null
    }
}
