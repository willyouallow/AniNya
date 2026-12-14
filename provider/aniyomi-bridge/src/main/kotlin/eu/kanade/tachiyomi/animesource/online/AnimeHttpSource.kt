package eu.kanade.tachiyomi.animesource.online

import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.asObservableSuccess
import eu.kanade.tachiyomi.network.awaitSingle
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.util.asJsoup
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import rx.Observable
import uy.kohesive.injekt.injectLazy
import java.net.URI
import java.security.MessageDigest

@Suppress("unused", "unused_parameter", "DEPRECATION")
abstract class AnimeHttpSource : AnimeCatalogueSource {

    protected val network: NetworkHelper by injectLazy()

    abstract val baseUrl: String

    open val versionId: Int = 1

    override val id: Long by lazy { generateId(name, lang, versionId) }

    val headers: Headers by lazy { headersBuilder().build() }

    open val client: OkHttpClient
        get() = network.client

    protected fun generateId(name: String, lang: String, versionId: Int): Long {
        val key = "${name.lowercase()}/$lang/$versionId"
        val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray())
        return (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }
            .reduce(Long::or) and Long.MAX_VALUE
    }

    protected open fun headersBuilder(): Headers.Builder = Headers.Builder().apply {
        add("User-Agent", network.defaultUserAgentProvider())
    }

    override fun toString(): String = "$name (${lang.uppercase()})"

    protected fun resolveUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.isEmpty() -> baseUrl
            else -> "${baseUrl.trimEnd('/')}/${trimmed.trimStart('/')}"
        }
    }

    @Deprecated("Use getPopularAnime instead")
    override fun fetchPopularAnime(page: Int): Observable<AnimesPage> =
        client.newCall(popularAnimeRequest(page)).asObservableSuccess().map { resp -> resp.use(::popularAnimeParse) }

    override suspend fun getPopularAnime(page: Int): AnimesPage =
        fetchPopularAnime(page).awaitSingle()

    protected abstract fun popularAnimeRequest(page: Int): Request
    protected abstract fun popularAnimeParse(response: Response): AnimesPage

    @Deprecated("Use getSearchAnime instead")
    override fun fetchSearchAnime(page: Int, query: String, filters: AnimeFilterList): Observable<AnimesPage> =
        client.newCall(searchAnimeRequest(page, query, filters)).asObservableSuccess().map { resp -> resp.use(::searchAnimeParse) }

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage =
        fetchSearchAnime(page, query, filters).awaitSingle()

    protected abstract fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request
    protected abstract fun searchAnimeParse(response: Response): AnimesPage

    @Deprecated("Use getLatestUpdates instead")
    override fun fetchLatestUpdates(page: Int): Observable<AnimesPage> =
        client.newCall(latestUpdatesRequest(page)).asObservableSuccess().map { resp -> resp.use(::latestUpdatesParse) }

    override suspend fun getLatestUpdates(page: Int): AnimesPage =
        fetchLatestUpdates(page).awaitSingle()

    protected abstract fun latestUpdatesRequest(page: Int): Request
    protected abstract fun latestUpdatesParse(response: Response): AnimesPage

    @Deprecated("Use getAnimeDetails instead")
    override fun fetchAnimeDetails(anime: SAnime): Observable<SAnime> =
        client.newCall(animeDetailsRequest(anime)).asObservableSuccess().map { resp ->
            resp.use(::animeDetailsParse).apply { initialized = true }
        }

    override suspend fun getAnimeDetails(anime: SAnime): SAnime =
        fetchAnimeDetails(anime).awaitSingle()

    open fun animeDetailsRequest(anime: SAnime): Request = GET(resolveUrl(anime.url), headers)
    protected abstract fun animeDetailsParse(response: Response): SAnime

    @Deprecated("Use getEpisodeList instead")
    override fun fetchEpisodeList(anime: SAnime): Observable<List<SEpisode>> =
        client.newCall(episodeListRequest(anime)).asObservableSuccess().map { resp -> resp.use(::episodeListParse) }

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> =
        fetchEpisodeList(anime).awaitSingle()

    protected open fun episodeListRequest(anime: SAnime): Request = GET(resolveUrl(anime.url), headers)
    protected abstract fun episodeListParse(response: Response): List<SEpisode>

    override suspend fun getSeasonList(anime: SAnime): List<SAnime> =
        client.newCall(seasonListRequest(anime)).awaitSuccess().use(::seasonListParse)

    protected open fun seasonListRequest(anime: SAnime): Request = GET(resolveUrl(anime.url), headers)
    protected open fun seasonListParse(response: Response): List<SAnime> = emptyList()

    @Deprecated("Use getVideoList instead")
    override fun fetchVideoList(episode: SEpisode): Observable<List<Video>> =
        client.newCall(videoListRequest(episode)).asObservableSuccess().map { resp ->
            resp.use(::videoListParse).sortVideos()
        }

    override suspend fun getVideoList(episode: SEpisode): List<Video> =
        fetchVideoList(episode).awaitSingle()

    protected open fun videoListRequest(episode: SEpisode): Request = GET(resolveUrl(episode.url), headers)
    protected open fun videoListParse(response: Response): List<Video> = emptyList()

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> =
        client.newCall(hosterListRequest(episode)).awaitSuccess().use(::hosterListParse).sortHosters()

    protected open fun hosterListRequest(episode: SEpisode): Request = GET(resolveUrl(episode.url), headers)
    protected open fun hosterListParse(response: Response): List<Hoster> = emptyList()

    override suspend fun getVideoList(hoster: Hoster): List<Video> {
        hoster.videoList?.let { return it.sortVideos() }
        return client.newCall(videoListRequest(hoster)).awaitSuccess().use { resp ->
            videoListParse(resp, hoster).sortVideos()
        }
    }

    protected open fun videoListRequest(hoster: Hoster): Request = GET(resolveUrl(hoster.hosterUrl), headers)
    protected open fun videoListParse(response: Response, hoster: Hoster): List<Video> = emptyList()

    open suspend fun resolveVideo(video: Video): Video? = video

    open fun List<Hoster>.sortHosters(): List<Hoster> = this
    protected open fun List<Video>.sortVideos(): List<Video> = this

    @Deprecated("Use resolveVideo instead")
    open fun fetchVideoUrl(video: Video): Observable<String> =
        client.newCall(videoUrlRequest(video)).asObservableSuccess().map { resp -> resp.use(::videoUrlParse) }

    @Deprecated("Use resolveVideo instead")
    open suspend fun getVideoUrl(video: Video): String =
        fetchVideoUrl(video).awaitSingle()

    @Deprecated("Use resolveVideo instead")
    protected open fun videoUrlRequest(video: Video): Request = GET(resolveUrl(video.url), headers)

    @Deprecated("Use resolveVideo instead")
    protected open fun videoUrlParse(response: Response): String = response.request.url.toString()

    fun SEpisode.setUrlWithoutDomain(url: String) {
        this.url = getUrlWithoutDomain(url)
    }

    fun SAnime.setUrlWithoutDomain(url: String) {
        this.url = getUrlWithoutDomain(url)
    }

    private fun getUrlWithoutDomain(orig: String): String = try {
        val uri = URI(orig.replace(" ", "%20"))
        buildString {
            append(uri.path.orEmpty())
            uri.query?.let { append('?').append(it) }
            uri.fragment?.let { append('#').append(it) }
        }
    } catch (_: Exception) {
        orig
    }

    open fun getAnimeUrl(anime: SAnime): String = resolveUrl(anime.url)
    open fun getEpisodeUrl(episode: SEpisode): String = resolveUrl(episode.url)
    open fun prepareNewEpisode(episode: SEpisode, anime: SAnime) = Unit
    override fun getFilterList(): AnimeFilterList = AnimeFilterList()
}

@Suppress("unused", "unused_parameter")
abstract class ParsedAnimeHttpSource : AnimeHttpSource() {

    override fun popularAnimeParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        val animes = document.select(popularAnimeSelector()).map(::popularAnimeFromElement)
        val hasNext = popularAnimeNextPageSelector()?.let { document.selectFirst(it) != null } ?: false
        return AnimesPage(animes, hasNext)
    }

    protected abstract fun popularAnimeSelector(): String
    protected abstract fun popularAnimeFromElement(element: Element): SAnime
    protected abstract fun popularAnimeNextPageSelector(): String?

    override fun searchAnimeParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        val animes = document.select(searchAnimeSelector()).map(::searchAnimeFromElement)
        val hasNext = searchAnimeNextPageSelector()?.let { document.selectFirst(it) != null } ?: false
        return AnimesPage(animes, hasNext)
    }

    protected abstract fun searchAnimeSelector(): String
    protected abstract fun searchAnimeFromElement(element: Element): SAnime
    protected abstract fun searchAnimeNextPageSelector(): String?

    override fun latestUpdatesParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        val animes = document.select(latestUpdatesSelector()).map(::latestUpdatesFromElement)
        val hasNext = latestUpdatesNextPageSelector()?.let { document.selectFirst(it) != null } ?: false
        return AnimesPage(animes, hasNext)
    }

    protected abstract fun latestUpdatesSelector(): String
    protected abstract fun latestUpdatesFromElement(element: Element): SAnime
    protected abstract fun latestUpdatesNextPageSelector(): String?

    override fun animeDetailsParse(response: Response): SAnime =
        animeDetailsParse(response.asJsoup())

    protected abstract fun animeDetailsParse(document: Document): SAnime

    override fun episodeListParse(response: Response): List<SEpisode> =
        response.asJsoup().select(episodeListSelector()).map(::episodeFromElement)

    protected abstract fun episodeListSelector(): String
    protected abstract fun episodeFromElement(element: Element): SEpisode

    override fun videoListParse(response: Response): List<Video> {
        val selector = videoListSelector()
        if (selector.isBlank()) return emptyList()
        return response.asJsoup().select(selector).map(::videoFromElement)
    }

    protected open fun videoListSelector(): String = ""
    protected open fun videoFromElement(element: Element): Video =
        throw UnsupportedOperationException("videoFromElement not implemented")
    protected open fun videoUrlParse(document: Document): String =
        throw UnsupportedOperationException("videoUrlParse not implemented")
}
