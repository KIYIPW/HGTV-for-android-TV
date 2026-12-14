package tv.hongg

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.QueryMap
import retrofit2.http.Streaming
import retrofit2.http.Url

data class Category(val id: String, val title: String)
data class Drama(val source: String, val id: String, val title: String, val episodes: List<Episode>, val cover: String? = null)
data class Episode(val source: String, val drama: String, val id: String, val title: String) {
    val key get() = "$source/$drama/$id"
}
data class SearchResult(val items: List<Drama>)
data class PlaybackQuality(val format: String, val codec: String, val height: Int)
data class PlaybackSource(
    val episode: Episode, val url: String, val quality: PlaybackQuality,
    val expiresAt: Long, val obtainedAt: Long = System.currentTimeMillis()
) {
    fun fresh(now: Long = System.currentTimeMillis()) = expiresAt > now + 15000
}
data class PlaybackSession(val media: PlaybackSource, val positionMs: Long, val configVersion: Long)
enum class SourceError(val label: String, val retryable: Boolean = false) {
    CONTENT_API_ERROR("目录数据无效"), EPISODE_NOT_FOUND("剧集不存在"), SOURCE_EMPTY("没有可用片源"),
    SOURCE_EXPIRED("地址已失效", true), HTTP_UNAUTHORIZED("需要登录"), HTTP_FORBIDDEN("访问被拒绝"),
    HTTP_NOT_FOUND("资源不存在"), HTTP_RATE_LIMITED("请求过于频繁"), NETWORK_TIMEOUT("网络超时", true),
    CDN_CONNECTION_ERROR("视频服务器连接失败", true), UNSUPPORTED_CODEC("设备不支持此编码"),
    DECODER_ERROR("视频解码失败"), BUFFER_TIMEOUT("缓冲超时", true), CONFIG_INVALID("配置无效"),
    CONFIG_UPDATE_FAILED("配置更新失败"), SERVER_UNAVAILABLE("服务暂不可用", true), UNKNOWN_ERROR("未知错误")
}
class SourceFailure(val code: SourceError) : Exception(code.name)
fun classify(error: Throwable, status: Int? = (error as? HttpException)?.code()): SourceError = when {
    error is SourceFailure -> error.code
    status == 401 -> SourceError.HTTP_UNAUTHORIZED
    status == 403 -> SourceError.HTTP_FORBIDDEN
    status == 404 -> SourceError.HTTP_NOT_FOUND
    status == 429 -> SourceError.HTTP_RATE_LIMITED
    status in 500..599 -> SourceError.SERVER_UNAVAILABLE
    status != null -> SourceError.CONTENT_API_ERROR
    error is SocketTimeoutException -> SourceError.NETWORK_TIMEOUT
    error is IOException -> SourceError.CDN_CONNECTION_ERROR
    error is IllegalArgumentException -> SourceError.CONTENT_API_ERROR
    else -> SourceError.UNKNOWN_ERROR
}

interface ContentProvider {
    val source: Source
    suspend fun getHome(): List<Drama>
    suspend fun getCategories() = listOf(Category(source.id, source.name))
    suspend fun getCategoryContents(id: String) = getHome().filter { it.source == id }
    suspend fun search(query: String) = SearchResult(getHome().filter { it.title.contains(query, true) })
    suspend fun getDramaDetail(id: String) = getHome().first { it.id == id }
    suspend fun getEpisodes(id: String) = getDramaDetail(id).episodes
    suspend fun resolvePlayback(episode: Episode): PlaybackSource
    suspend fun refreshPlayback(episode: Episode) = resolvePlayback(episode)
    suspend fun checkHealth(): Boolean
}

interface Web {
    @Streaming @GET
    suspend fun read(@Url url: String, @QueryMap query: Map<String,String> = emptyMap(),
                     @Header("Range") range: String? = null): ResponseBody
}
fun web(timeout: Int): Web {
    val http = OkHttpClient.Builder().callTimeout(timeout.toLong(), TimeUnit.MILLISECONDS)
        .followSslRedirects(false).retryOnConnectionFailure(false).build()
    return Retrofit.Builder().baseUrl("https://raw.githubusercontent.com/").client(http)
        .build().create(Web::class.java)
}
suspend fun Web.text(url: String, query: Map<String,String> = emptyMap(), limit: Long = 65536) =
    withContext(Dispatchers.IO) {
        read(url, query).use {
            require(!it.source().request(limit + 1))
            it.string()
        }
    }

class Samples(override val source: Source, private val api: Web) : ContentProvider {
    private val paths = mapOf(
        "mp4" to "exoplayer-test-media-0/BigBuckBunny_320x180.mp4",
        "hls" to "shaka-demo-assets/angel-one-hls/hls.m3u8",
        "dash" to "shaka-demo-assets/angel-one/dash.mpd"
    )
    private val episodes = paths.keys.map { Episode(source.id,"demo",it,it.uppercase()) }
    override suspend fun getHome() = listOf(Drama(source.id,"demo","公开测试片 · MP4 / HLS / DASH", episodes))
    override suspend fun resolvePlayback(episode: Episode): PlaybackSource {
        require(episode in episodes)
        return PlaybackSource(episode, source.address + paths.getValue(episode.id),
            PlaybackQuality(episode.id,"auto",0), Long.MAX_VALUE)
    }
    override suspend fun checkHealth() = withContext(Dispatchers.IO) {
        api.read(resolvePlayback(episodes.first()).url, range = "bytes=0-31").use {
            it.source().request(12) && it.source().buffer.clone().readByteString(12).utf8().contains("ftyp")
        }
    }
}

private fun JsonObject.field(key: String) = this[key]?.jsonPrimitive?.content
    ?: throw SourceFailure(SourceError.CONTENT_API_ERROR)
private fun String.identifier() = apply { require(matches(Regex("[A-Za-z0-9_-]{1,64}"))) }

class JsonCatalog(override val source: Source, private val rules: Rules, private val api: Web) : ContentProvider {
    private val profile = rules.profile
    private suspend fun rows(): List<JsonObject> {
        val params = mapOf("lang" to profile.language, "limit" to profile.limit.toString())
        val document = api.text(source.address, params, 1024 * 1024)
        return json.parseToJsonElement(document).jsonObject.getValue(profile.items).jsonArray
            .take(profile.limit).map { it.jsonObject }
    }
    override suspend fun getHome() = rows().map { row ->
        val drama = row.field(profile.id).identifier()
        val episodes = row.getValue(profile.episodes).jsonArray.map {
            Episode(source.id, drama, it.jsonObject.field(profile.id).identifier(), it.jsonObject.field(profile.title))
        }
        require(episodes.isNotEmpty() && episodes.distinctBy { it.id }.size == episodes.size)
        Drama(source.id, drama, row.field(profile.title), episodes,
            row["cover"]?.jsonPrimitive?.content?.takeIf { it.startsWith("https://") })
    }
    override suspend fun resolvePlayback(episode: Episode): PlaybackSource {
        require(episode.source == source.id)
        val row = rows().singleOrNull { it.field(profile.id) == episode.drama }
        val item = row?.getValue(profile.episodes)?.jsonArray?.map { it.jsonObject }
            ?.singleOrNull { it.field(profile.id) == episode.id }
            ?: throw SourceFailure(SourceError.EPISODE_NOT_FOUND)
        val variants = item["streams"]?.jsonArray?.map { it.jsonObject } ?: listOf(item)
        val options = variants.map { stream ->
            val uri = stream.field(profile.url).toHttpUrl()
            require(uri.isHttps && uri.username.isEmpty() && uri.password.isEmpty())
            val format = stream.field("format")
            require(format in rules.playback.formatOrder)
            val quality = PlaybackQuality(format, stream["codec"]?.jsonPrimitive?.content ?: "auto",
                stream["height"]?.jsonPrimitive?.int ?: 0)
            PlaybackSource(episode, uri.toString(), quality, stream["expiresAt"]?.jsonPrimitive?.long ?: Long.MAX_VALUE)
        }
        val fresh = options.filter { it.fresh() }
        if (fresh.isEmpty()) throw SourceFailure(SourceError.SOURCE_EXPIRED)
        return fresh.filter { it.quality.height in 0..rules.compatibility.maxHeight }
            .minWithOrNull(compareBy<PlaybackSource> { rules.compatibility.preferAvc && it.quality.codec == "hevc" }
                .thenBy { rules.playback.formatOrder.indexOf(it.quality.format) }.thenByDescending { it.quality.height })
            ?: throw SourceFailure(SourceError.UNSUPPORTED_CODEC)
    }
    override suspend fun checkHealth(): Boolean {
        resolvePlayback(getHome().first().episodes.first())
        return true
    }
}

fun Rules.providers(api: Web = web(network.timeoutMs)): List<ContentProvider> {
    return catalog.sources.filter { it.enabled }.sortedByDescending { it.priority }.map {
        when (it.adapter) {
            "samples" -> Samples(it, api)
            "catalog" -> JsonCatalog(it, this, api)
            else -> error("Unsupported adapter")
        }
    }
}

suspend fun Rules.healthy(api: Web = web(network.timeoutMs)): Boolean = providers(api).all {
    try { it.checkHealth() } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
}
