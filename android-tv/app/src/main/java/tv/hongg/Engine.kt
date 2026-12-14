package tv.hongg

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.media3.common.*
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

enum class Stage(val label: String) {
    IDLE("空闲"), RESOLVING_SOURCE("获取播放地址"), PREPARING("准备播放"), BUFFERING("缓冲中"),
    PLAYING("播放中"), PAUSED("已暂停"), RETRYING("正在重试"), COMPLETED("播放完毕"), ERROR("播放异常")
}
interface PlaybackEngine {
    fun start(episode: Episode, resume: Long? = null)
    fun attach(view: PlayerView)
    fun close()
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object MediaCache {
    private var instance: SimpleCache? = null
    private var capacity = 0
    @Synchronized fun get(context: Context, mb: Int): SimpleCache {
        if (capacity != mb) {
            instance?.release()
            instance = null
            capacity = mb
        }
        return instance ?: SimpleCache(File(context.cacheDir,"segments"),
            LeastRecentlyUsedCacheEvictor(mb * 1024L * 1024), StandaloneDatabaseProvider(context))
            .also { instance = it }
    }
    private val indexing = kotlinx.coroutines.sync.Mutex()
    @Synchronized private fun snapshot(context: Context, mb: Int, clear: Boolean): List<CacheRecord> {
        val cache = instance ?: get(context,mb.coerceAtLeast(1))
        val cutoff = System.currentTimeMillis() - 24 * 3600000L
        return cache.keys.mapNotNull { key ->
            val spans = cache.getCachedSpans(key)
            val last = spans.maxOfOrNull { it.lastTouchTimestamp } ?: return@mapNotNull null
            if (clear || last < cutoff) {
                cache.removeResource(key)
                null
            } else CacheRecord(key, spans.sumOf { it.length },last)
        }
    }
    suspend fun sync(services: Services, clear: Boolean = false) = withContext(Dispatchers.IO) {
        indexing.withLock {
            val mb = services.store.rules.value.playback.cacheMb
            val rows = snapshot(services.context,mb,clear || mb == 0)
            services.library.replaceIndex(rows)
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class TvEngine(
    private val services: Services,
    private val providers: () -> List<GuardedProvider>,
    private val requestCheck: () -> Unit
) : PlaybackEngine {
    private val context = services.context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var player: ExoPlayer? = null
    private var view: PlayerView? = null
    private var task: Job? = null
    private var preload: Job? = null
    private var prepared: Pair<Long, PlaybackSource>? = null
    private var bufferingAt = 0L
    private var recoveryAt = 0L
    private var startedAt = 0L
    private var pendingPosition = 0L
    private var backup: Episode? = null
    private var foreground = true
    private var current: PlaybackSession? = null
    private var activeRules = services.store.rules.value
    private var providerRules = activeRules
    private var repairedVersion: Long? = null
    private val lowRam = context.getSystemService(ActivityManager::class.java)?.isLowRamDevice != false
    var queue by mutableStateOf(emptyList<Episode>())
    var selected by mutableStateOf<Episode?>(null)
        private set
    var state by mutableStateOf(Stage.IDLE)
        private set
    var error by mutableStateOf<SourceError?>(null)
        private set
    var retries by mutableIntStateOf(0)
        private set
    var recovery by mutableStateOf("无需恢复")
        private set
    var codec by mutableStateOf("待检测")
        private set
    var lastPlayback by mutableStateOf("无")
        private set
    var server by mutableStateOf("待连接")
        private set
    var address by mutableStateOf("待获取")
        private set
    var autoNext = true
    var reconnect = true
    var speed = 1f
        set(value) { field = value; player?.setPlaybackSpeed(value) }
    var height = 0
        set(value) { field = value; player?.let { tracks(it) } }

    init {
        scope.launch {
            var seconds = 0
            while (isActive) {
                delay(1000)
                val p = player ?: continue
                if (state == Stage.BUFFERING && SystemClock.elapsedRealtime() - bufferingAt > 30000)
                    fail(SourceError.BUFFER_TIMEOUT)
                if (!p.isPlaying) continue
                if (++seconds % 5 == 0) save()
                if (recoveryAt > 0 && SystemClock.elapsedRealtime() - recoveryAt > 90000) {
                    recoveryAt = 0
                    retries = 0
                }
                val remaining = p.duration - p.currentPosition
                if (remaining in 1..activeRules.playback.preloadSeconds * 1000L &&
                    preload == null && !lowRam && !services.connectivity.isActiveNetworkMetered) {
                    val next = adjacent(1) ?: continue
                    val rules = providerRules
                    preload = scope.launch {
                        try {
                            val media = provider(next).resolvePlayback(next)
                            if (media.fresh(System.currentTimeMillis() + remaining)) prepared = rules.version to media
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { services.record("预取","暂不可用") }
                    }
                }
            }
        }
    }

    private fun provider(episode: Episode) = providers().firstOrNull { it.source.id == episode.source }
        ?: throw SourceFailure(SourceError.SOURCE_EMPTY)

    fun onProvidersChanged(rules: Rules) {
        if (rules.version != providerRules.version) {
            preload?.cancel()
            preload = null
            prepared = null
        }
        providerRules = rules
        retryAfterRepair()
    }

    private fun retryAfterRepair() {
        val episode = selected ?: return
        if (state != Stage.ERROR || address != "失败" || !reconnect || !providerRules.playback.autoReconnect ||
            error !in setOf(SourceError.CONTENT_API_ERROR, SourceError.SOURCE_EMPTY, SourceError.EPISODE_NOT_FOUND,
                SourceError.SOURCE_EXPIRED, SourceError.HTTP_NOT_FOUND, SourceError.SERVER_UNAVAILABLE) ||
            providerRules.version == activeRules.version || repairedVersion == providerRules.version ||
            providers().none { it.source.id == episode.source }) return
        repairedVersion = providerRules.version
        backup = null
        retries++
        recovery = "重试中"
        state = Stage.RETRYING
        task = scope.launch { yield(); resolve(episode) }
    }
    fun adjacent(step: Int) = queue.getOrNull(queue.indexOf(selected) + step)
    fun background() { foreground = false; player?.pause(); save() }
    fun foreground() { foreground = true }
    fun seek(ms: Long) { player?.let { it.seekTo((it.currentPosition + ms).coerceAtLeast(0)) } }
    fun toggle() { player?.let { if (it.playWhenReady) it.pause() else it.play() } }
    override fun attach(view: PlayerView) { this.view = view; view.player = player }
    private fun save(completed: Boolean = false) {
        val p = player ?: return
        val media = current ?: return
        val item = Watch(media.media.episode.key, if (completed) 0 else p.currentPosition, p.duration.coerceAtLeast(0))
        services.scope.launch { services.library.save(item) }
    }
    private fun release() {
        val old = player
        player = null
        view?.player = null
        old?.release()
        current = null
    }
    fun stop() {
        val hadSession = player != null
        if (selected != null) lastPlayback = state.label
        task?.cancel()
        preload?.cancel()
        preload = null
        if (state != Stage.COMPLETED) save()
        release()
        if (hadSession) services.scope.launch { runCatching { MediaCache.sync(services) } }
        selected = null
        state = Stage.IDLE
    }
    override fun close() { stop(); scope.cancel(); view = null }

    override fun start(episode: Episode, resume: Long?) {
        stop()
        selected = episode
        repairedVersion = null
        backup = null
        recoveryAt = 0
        retries = 0
        error = null
        recovery = "无需恢复"
        pendingPosition = resume ?: 0
        codec = "待检测"
        server = "待连接"
        task = scope.launch {
            pendingPosition = resume ?: services.library.resume(episode.key) ?: 0
            resolve(episode)
        }
    }

    private suspend fun resolve(episode: Episode) {
        startedAt = SystemClock.elapsedRealtime()
        activeRules = providerRules
        state = Stage.RESOLVING_SOURCE
        address = "获取中"
        try {
            val target = backup ?: episode
            val source = provider(target)
            val ready = prepared?.takeIf { it.first == activeRules.version }?.second
            prepared = null
            val media = when {
                retries > 0 || backup != null -> source.refreshPlayback(target)
                ready != null && ready.episode == episode && ready.fresh() -> ready
                else -> source.resolvePlayback(episode)
            }
            currentCoroutineContext().ensureActive()
            if (!media.fresh()) throw SourceFailure(SourceError.SOURCE_EXPIRED)
            address = "成功"
            state = Stage.PREPARING
            current = PlaybackSession(media.copy(episode = episode), pendingPosition, activeRules.version)
            val p = createPlayer(source.source.allowCache && media.expiresAt == Long.MAX_VALUE)
            player = p
            view?.player = p
            tracks(p)
            val mime = when (media.quality.format) {
                "hls" -> MimeTypes.APPLICATION_M3U8
                "dash" -> MimeTypes.APPLICATION_MPD
                else -> MimeTypes.VIDEO_MP4
            }
            p.setMediaItem(MediaItem.Builder().setUri(media.url).setMimeType(mime).build(), pendingPosition)
            p.setPlaybackSpeed(speed)
            p.prepare()
            if (foreground) p.play()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (state == Stage.RESOLVING_SOURCE) { address = "失败"; requestCheck() }
            fail(classify(e))
            retryAfterRepair()
        }
    }

    private fun tracks(p: ExoPlayer) {
        val policy = activeRules.compatibility
        val max = if (lowRam) minOf(policy.lowMemoryHeight, policy.maxHeight) else policy.maxHeight
        val builder = p.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(Int.MAX_VALUE, if (height == 0) max else minOf(height,max))
        if (policy.preferAvc) builder.setPreferredVideoMimeTypes(MimeTypes.VIDEO_H264, MimeTypes.VIDEO_H265)
        p.trackSelectionParameters = builder.build()
    }

    private fun createPlayer(cache: Boolean): ExoPlayer {
        val cfg = activeRules.playback
        val timeout = activeRules.network.timeoutMs.toLong()
        val http = OkHttpClient.Builder().connectTimeout(timeout,TimeUnit.MILLISECONDS)
            .readTimeout(timeout,TimeUnit.MILLISECONDS).followSslRedirects(false).build()
        val upstream = DefaultDataSource.Factory(context, OkHttpDataSource.Factory(http))
        val data = if (cache && cfg.cacheMb > 0) CacheDataSource.Factory()
            .setCache(MediaCache.get(context,cfg.cacheMb)).setUpstreamDataSourceFactory(upstream)
            .setCacheKeyFactory { it.uri.toString().toByteArray().sha256() }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR) else upstream
        val startMs = when (cfg.mode) { "fast" -> 500; "stable" -> 3000; else -> 1500 }
        val maxMs = if (lowRam) minOf(cfg.maxBufferMs,20000) else cfg.maxBufferMs
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(minOf(cfg.minBufferMs,maxMs),maxMs,startMs,4000).build()
        val renderers = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(activeRules.compatibility.decoderFallback || cfg.engine == "compatible")
        return ExoPlayer.Builder(context,renderers).setLoadControl(load)
            .setMediaSourceFactory(DefaultMediaSourceFactory(data)).build().also { p ->
                p.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (p !== player) return
                        when (playbackState) {
                            Player.STATE_IDLE -> state = Stage.IDLE
                            Player.STATE_BUFFERING -> { state = Stage.BUFFERING; bufferingAt = SystemClock.elapsedRealtime() }
                            Player.STATE_READY -> {
                                server = "媒体已就绪"
                                state = if (p.playWhenReady) Stage.PLAYING else Stage.PAUSED
                                if (recovery == "重试中") {
                                    recovery = "恢复成功"
                                    services.record("恢复","成功 retry=$retries")
                                }
                            }
                            Player.STATE_ENDED -> {
                                state = Stage.COMPLETED
                                save(true)
                                if (autoNext && activeRules.playback.autoNext) adjacent(1)?.let { start(it,0) }
                            }
                        }
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (p === player && p.playbackState == Player.STATE_READY)
                            state = if (isPlaying) Stage.PLAYING else Stage.PAUSED
                    }
                    override fun onTracksChanged(tracks: Tracks) {
                        if (p !== player) return
                        val video = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
                        val index = video?.let { group -> (0 until group.length).firstOrNull(group::isTrackSelected) }
                        if (video != null && index != null) {
                            video.getTrackFormat(index).sampleMimeType?.let { codec = it }
                        }
                        if (tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO))
                            fail(SourceError.UNSUPPORTED_CODEC)
                    }
                    override fun onRenderedFirstFrame() {
                        if (p !== player) return
                        p.videoFormat?.sampleMimeType?.let { codec = it }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        if (p !== player) return
                        val causes = generateSequence<Throwable>(error) { it.cause }.toList()
                        val status = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                            .firstOrNull()?.responseCode
                        val code = when {
                            current?.media?.fresh() == false -> SourceError.SOURCE_EXPIRED
                            error.errorCode in 4001..4002 -> SourceError.DECODER_ERROR
                            error.errorCode in 4003..4005 -> SourceError.UNSUPPORTED_CODEC
                            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                                SourceError.NETWORK_TIMEOUT
                            else -> classify(causes.filterIsInstance<IOException>().lastOrNull() ?: error, status)
                        }
                        fail(code, "http=$status media3=${error.errorCode}")
                    }
                })
            }
    }

    private fun fail(code: SourceError, detail: String = "") {
        val episode = selected ?: return
        val now = SystemClock.elapsedRealtime()
        if (recoveryAt == 0L) recoveryAt = now
        error = code
        if (code == SourceError.CDN_CONNECTION_ERROR || code.name.startsWith("HTTP")) server = code.label
        val target = backup ?: episode
        val identity = target.key.toByteArray().sha256().take(12)
        services.record(state.name, "source=${target.source} ep=$identity ${code.name} $detail " +
            "codec=$codec retry=$retries elapsedMs=${now - startedAt}")
        player?.let { pendingPosition = it.currentPosition; save() }
        release()
        val wait = activeRules.network.retryDelay(code, retries, now - recoveryAt)
        if (wait == null && reconnect && activeRules.playback.autoReconnect && backup == null &&
            code in setOf(SourceError.SERVER_UNAVAILABLE, SourceError.CDN_CONNECTION_ERROR,
                SourceError.BUFFER_TIMEOUT, SourceError.NETWORK_TIMEOUT, SourceError.SOURCE_EMPTY)) {
            val alternative = activeRules.catalog.backup(episode)
            if (alternative != null) {
                backup = alternative
                recovery = "重试中"
                state = Stage.RETRYING
                task = scope.launch { yield(); resolve(episode) }
                return
            }
        }
        if (!reconnect || !activeRules.playback.autoReconnect || wait == null) {
            state = Stage.ERROR
            recovery = if (retries > 0) "恢复失败" else "已停止"
            return
        }
        state = Stage.RETRYING
        recovery = "重试中"
        retries++
        task = scope.launch {
            delay(wait)
            resolve(episode)
        }
    }
}
