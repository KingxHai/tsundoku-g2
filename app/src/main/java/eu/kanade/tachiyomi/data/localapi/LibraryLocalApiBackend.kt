package eu.kanade.tachiyomi.data.localapi

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.track.interactor.TrackChapter
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.download.ChapterContentReader
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.track.source.SourceTrackerDispatcher
import eu.kanade.tachiyomi.jsplugin.JsPluginManager
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.ChapterLoader
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.viewer.text.shared.RegexReplacementsProcessor
import eu.kanade.tachiyomi.util.chapter.getNextUnread
import eu.kanade.tachiyomi.util.system.activeNetworkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.history.interactor.UpsertHistory
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock

/**
 * [LocalApiBackend] on top of the app's own interactors. Chapter text is read the way the novel reader
 * reads it, and progress is written with the same steps as `ReaderViewModel.saveNovelProgress`.
 */
@Inject
@SingleIn(AppScope::class)
class LibraryLocalApiBackend(
    private val context: Context,
    private val getLibraryManga: GetLibraryManga,
    private val getCategories: GetCategories,
    private val getManga: GetManga,
    private val getChapter: GetChapter,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val updateChapter: UpdateChapter,
    private val upsertHistory: UpsertHistory,
    private val sourceManager: SourceManager,
    private val downloadManager: DownloadManager,
    private val downloadProvider: DownloadProvider,
    private val downloadPreferences: DownloadPreferences,
    private val readerPreferences: ReaderPreferences,
    private val trackPreferences: TrackPreferences,
    private val trackChapter: TrackChapter,
    private val sourceTrackerDispatcher: SourceTrackerDispatcher,
    private val getIncognitoState: GetIncognitoState,
    private val localApiPreferences: LocalApiPreferences,
    private val chapterCache: ChapterCache,
    private val jsPluginManager: JsPluginManager,
    @AppCoroutineScope private val appScope: CoroutineScope,
) : LocalApiBackend {

    private val progressMutex = Mutex()

    override suspend fun library(): LocalApiLibrary {
        val categories = getCategories.await()
            .filterNot { it.isSystemCategory }
            .sortedBy { it.order }
        val categoryNames = categories.associate { it.id to it.name }
        val novels = getLibraryManga.await()
            .filter { it.manga.isNovel }
            .sortedByDescending { it.lastRead?.toEpochMilliseconds() ?: 0L }
            .map {
                LocalApiNovel(
                    id = it.manga.id,
                    title = it.manga.title,
                    author = it.manga.author.orEmpty(),
                    source = sourceManager.getOrStub(it.manga.source).name,
                    totalChapters = it.totalChapters,
                    unreadChapters = it.unreadCount,
                    lastReadAt = it.lastRead?.toEpochMilliseconds() ?: 0L,
                    categories = it.categories.mapNotNull(categoryNames::get),
                )
            }
        val used = novels.flatMap { it.categories }.toSet()
        return LocalApiLibrary(novels, categories.map { it.name }.filter { it in used }.distinct())
    }

    override suspend fun chapters(novelId: Long): LocalApiChapterList {
        val manga = novel(novelId)
        val chapters = readingOrder(manga).map { chapter ->
            LocalApiChapter(
                id = chapter.id,
                name = chapter.name,
                number = chapter.chapterNumber,
                read = chapter.read,
                progress = LocalApiProgress.fraction(chapter.lastPageRead.toLong(), chapter.read, LocalApiProgress.stored(localApiPreferences, chapter.id)),
                downloaded = isDownloaded(manga, chapter),
            )
        }
        return LocalApiChapterList(novelId = manga.id, title = manga.title, chapters = chapters)
    }

    /** The chapter the library's and the entry's "resume" button opens. */
    override suspend fun continueChapter(novelId: Long): LocalApiContinue {
        val manga = novel(novelId)
        val next = getChaptersByMangaId.await(manga.id, applyScanlatorFilter = true)
            .getNextUnread(manga, downloadManager)
            ?: throw LocalApiException(404, "nothing_to_read", "Every chapter is read")
        return LocalApiContinue(next.id)
    }

    override suspend fun chapterText(chapterId: Long): LocalApiChapterText {
        val chapter = getChapter.await(chapterId) ?: throw notFound("chapter")
        val manga = novel(chapter.mangaId)
        val raw = loadContent(manga, chapter)
        val text = LocalApiPlainText.fromChapterContent(applyReplacements(raw), chapter.url)
        val order = readingOrder(manga)
        val index = order.indexOfFirst { it.id == chapter.id }
        return LocalApiChapterText(
            id = chapter.id,
            novelId = manga.id,
            novelTitle = manga.title,
            name = chapter.name,
            text = text,
            progress = LocalApiProgress.fraction(chapter.lastPageRead.toLong(), chapter.read, LocalApiProgress.stored(localApiPreferences, chapter.id)),
            read = chapter.read,
            prevId = order.getOrNull(index - 1)?.takeIf { index > 0 }?.id,
            nextId = order.getOrNull(index + 1)?.takeIf { index >= 0 }?.id,
        )
    }

    /**
     * Mirrors `ReaderViewModel.saveNovelProgress` plus the history stamp of `setNovelVisibleChapter`,
     * except for the reader's backward-jump guard: a position sent here is always taken. The read flag
     * is only ever set, never cleared, as in the reader: it becomes true when [LocalApiProgressUpdate.read]
     * is true or the percent reaches the reader's "mark as read" threshold. Besides the percent, the exact
     * fraction is kept in the API's preferences (see [LocalApiProgress]).
     */
    override suspend fun setProgress(chapterId: Long, update: LocalApiProgressUpdate) {
        progressMutex.withLock {
            val chapter = getChapter.await(chapterId) ?: throw notFound("chapter")
            val manga = novel(chapter.mangaId)
            // The reader saves nothing in incognito mode; neither does the API.
            if (getIncognitoState.await(manga.source)) return

            val percent = LocalApiProgress.toPercent(update.progress)
            val wasRead = chapter.read
            val nowRead = wasRead || update.read || percent >= readerPreferences.novelMarkAsReadThreshold.get()

            updateChapter.await(
                ChapterUpdate(chapter.id) {
                    read = nowRead
                    lastPageRead = percent
                },
            )
            localApiPreferences.exactPosition(chapter.id)
                .set(LocalApiProgress.withExact(JsonObject(emptyMap()), update.progress).toString())

            val now = Clock.System.now()
            upsertHistory.await(HistoryUpdate(chapter.id, now, 0))
            getLibraryManga.applyChapterUpdates(mangaId = manga.id, lastRead = now)

            if (nowRead && !wasRead) onChapterRead(manga, chapter.copy(read = true, lastPageRead = percent))
        }
    }

    /** What the reader does when a chapter becomes read: badges, trackers, delete after reading. */
    private suspend fun onChapterRead(manga: Manga, chapter: Chapter) {
        val all = getChaptersByMangaId.await(manga.id)
        getLibraryManga.applyChapterUpdates(
            mangaId = manga.id,
            totalChapters = all.size.toLong(),
            readCount = all.count { it.read }.toLong(),
        )

        try {
            if (trackPreferences.autoUpdateTrack.get()) {
                trackChapter.await(context, manga.id, chapter.chapterNumber)
            }
            sourceTrackerDispatcher.notifyChaptersRead(manga, listOf(chapter))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Local API: tracker update failed" }
        }

        val removeAfterReadSlots = downloadPreferences.removeAfterReadSlots.get()
        if (removeAfterReadSlots != -1) {
            val order = readingOrder(manga)
            val index = order.indexOfFirst { it.id == chapter.id }
            val toDelete = order.getOrNull(index - removeAfterReadSlots)
                ?.let { if (it.id == chapter.id) chapter else it }
            if (index >= 0 && toDelete != null && toDelete.read) {
                downloadManager.enqueueChaptersToDelete(listOf(toDelete), manga)
                downloadManager.deletePendingChapters()
            }
        }
    }

    /**
     * The chapter's raw content: the downloaded copy when there is one, otherwise loaded through the
     * reader's [ChapterLoader], which picks the same page loader the reader would (local novel/EPUB,
     * lnreader JS plugin, extension, or a stub resolved to one of those).
     */
    private suspend fun loadContent(manga: Manga, chapter: Chapter): String {
        val source = sourceManager.getOrStub(manga.source)
        if (isDownloaded(manga, chapter)) {
            ChapterContentReader(context, downloadProvider).readDownloadedContent(manga, chapter, source)
                ?.let { return it }
        }

        val readerChapter = ReaderChapter(chapter)
        val loader = ChapterLoader(
            context = context,
            downloadManager = downloadManager,
            downloadProvider = downloadProvider,
            chapterCache = chapterCache,
            appScope = appScope,
            canLoadAhead = ::canLoadAhead,
            manga = manga,
            source = source,
            jsPluginManager = jsPluginManager,
            sourceManager = sourceManager,
        )
        try {
            withTimeout(SOURCE_TIMEOUT_MS) { loader.loadChapter(readerChapter) }
            val pageLoader = readerChapter.pageLoader ?: throw sourceError("No page loader")
            val pages = readerChapter.pages.orEmpty()
            return withTimeout(SOURCE_TIMEOUT_MS) {
                pages.map { pageText(pageLoader, it) }
            }
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
                .ifBlank { throw sourceError("The source returned no text") }
        } catch (e: LocalApiException) {
            throw e
        } catch (e: TimeoutCancellationException) {
            throw LocalApiException(502, "source_timeout", "The source did not answer in time", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Local API: loading ${chapter.name} failed" }
            throw LocalApiException(502, "source_error", e.message ?: e.javaClass.simpleName, e)
        } finally {
            readerChapter.pageLoader?.recycle()
        }
    }

    /** Same rule as `ReaderViewModel.canLoadAhead`. */
    private fun canLoadAhead(): Boolean =
        !readerPreferences.loadAheadOnlyOverWifi.get() || context.activeNetworkState().isWifi

    /** Loads [page] like the reader does: start the loader, wait until the page is ready or failed. */
    private suspend fun pageText(loader: PageLoader, page: ReaderPage): String {
        page.text?.takeIf { it.isNotBlank() }?.let { return it }
        coroutineScope {
            val job = launch { loader.loadPage(page) }
            val state = page.statusFlow.first { it == Page.State.Ready || it is Page.State.Error }
            job.cancel()
            if (state is Page.State.Error) throw state.error
        }
        return page.text.orEmpty()
    }

    /** The user's find/replace rules for novels, as the reader applies them. */
    private fun applyReplacements(content: String): String =
        try {
            RegexReplacementsProcessor.apply(content, readerPreferences)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Local API: replacements failed" }
            content
        }

    /** Chapters in the order the reader moves through them (first chapter first). */
    private suspend fun readingOrder(manga: Manga): List<Chapter> =
        getChaptersByMangaId.await(manga.id, applyScanlatorFilter = true)
            .sortedWith(getChapterSort(manga, sortDescending = false))

    private fun isDownloaded(manga: Manga, chapter: Chapter): Boolean =
        downloadManager.isChapterDownloaded(chapter.name, chapter.scanlator, chapter.url, manga.title, manga.source)

    private suspend fun novel(id: Long): Manga {
        val manga = getManga.await(id) ?: throw notFound("novel")
        if (!manga.isNovel) throw notFound("novel")
        return manga
    }

    private fun notFound(what: String) = LocalApiException(404, "not_found", "No such $what")

    private fun sourceError(message: String) = LocalApiException(502, "source_error", message)

    companion object {
        private const val SOURCE_TIMEOUT_MS = 90_000L
    }
}
