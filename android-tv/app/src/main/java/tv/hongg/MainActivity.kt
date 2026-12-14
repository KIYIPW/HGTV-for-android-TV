package tv.hongg

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.datastore.preferences.core.*
import androidx.lifecycle.lifecycleScope
import androidx.media3.ui.PlayerView
import androidx.tv.material3.*
import coil.compose.AsyncImage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private val autoplay = booleanPreferencesKey("next")
private val reconnect = booleanPreferencesKey("reconnect")
private val quality = intPreferencesKey("height")
private val speed = floatPreferencesKey("speed")
private val searches = stringPreferencesKey("searches")

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val services by lazy { (application as TvApplication).services }
    private val db get() = services.library
    private val releases by lazy { Releases(this,BuildConfig.REPOSITORY) }
    private var adapters by mutableStateOf(listOf<GuardedProvider>())
    internal val engine by lazy { TvEngine(services,{ adapters },::onSourceFailure) }
    private var dramas by mutableStateOf(listOf<Drama>())
    private var page by mutableStateOf("首页")
    private var detail by mutableStateOf<Drama?>(null)
    private var configStatus by mutableStateOf("尚未连接")
    private var contentStatus by mutableStateOf("正在加载")
    private var apkStatus by mutableStateOf("")
    private var update by mutableStateOf<Release?>(null)
    private var scanning = false
    private var downloading by mutableStateOf(false)
    private var loading: Job? = null
    private var pendingCheck: Job? = null
    private var ready by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Color(0xFF10191F),
                onBackground = Color(0xFFE8EFF2),
                surfaceVariant = Color(0xFF293B46),
                onSurface = Color(0xFFE8EFF2)
            )) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                    Screen()
                }
            }
        }
        lifecycleScope.launch {
            services.store.restore(db.read("history"))
            ready = true
            launch { runCatching { MediaCache.sync(services) } }
            launch { services.store.rules.collect { load(it) } }
            if (services.store.rules.value.updates.checkApk && BuildConfig.REPOSITORY.isNotBlank()) checkApk()
            while (isActive) {
                refresh()
                delay(services.store.rules.value.network.checkMinutes * 60000L)
            }
        }
    }

    private fun load(rules: Rules = services.store.rules.value) {
        loading?.cancel()
        loading = lifecycleScope.launch {
            contentStatus = "正在加载"
            val current = services.providers(rules)
            adapters = current
            engine.onProvidersChanged(rules)
            val items = mutableListOf<Drama>()
            for (adapter in current) {
                try { items.addAll(adapter.getHome()) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    services.record("目录", "${adapter.source.id} ${classify(e).name}")
                    onSourceFailure()
                }
            }
            dramas = items
            detail = detail?.let { old -> items.find { it.source == old.source && it.id == old.id } }
            if (engine.selected == null) engine.queue = detail?.episodes.orEmpty()
            contentStatus = if (items.isEmpty()) "暂无内容，请检查来源" else "已获取 ${items.size} 部作品"
        }
    }

    private fun onSourceFailure() {
        if (!ready || services.repository.isBlank() || pendingCheck?.isActive == true) return
        val store = services.store
        val failedVersion = store.rules.value.version
        pendingCheck = lifecycleScope.launch {
            // Coalesce failures during the startup cooldown. A manual update can supersede this job.
            while (isActive) {
                val remaining = store.automaticCheckDelayMs()
                if (store.rules.value.version != failedVersion) return@launch
                if (remaining == 0L) break
                delay(remaining)
            }
            refresh()
        }
    }

    private fun refresh(manual: Boolean = false) {
        if (!ready || scanning) return
        if (services.repository.isBlank()) { configStatus = "构建时未指定 GitHub 仓库"; return }
        scanning = true
        lifecycleScope.launch {
            try {
                val result = services.store.check(manual)
                if (!result.contains("间隔") || manual) configStatus = result
                services.record("配置",result)
            } finally { scanning = false }
        }
    }

    private fun checkApk() {
        if (BuildConfig.REPOSITORY.isBlank()) { apkStatus = "未绑定发布仓库"; return }
        lifecycleScope.launch {
            apkStatus = "正在检查安装包"
            try {
                update = releases.latest()
                apkStatus = update?.let { "可更新到 ${it.tag} · ${it.size / 1048576} MB" } ?: "已是最新版"
            } catch (_: Exception) { apkStatus = "获取版本或校验信息失败" }
        }
    }
    private fun back() {
        when {
            engine.selected != null -> engine.stop()
            detail != null -> detail = null
            page != "首页" -> page = "首页"
            else -> finish()
        }
    }
    private fun handleRemote(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.keyCode == KeyEvent.KEYCODE_MENU) {
                engine.stop()
                detail = null
                page = "设置"
                return true
            }
            if (engine.selected != null) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> engine.seek(-10000)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> engine.seek(10000)
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> engine.adjacent(-1)?.let { engine.start(it) }
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT -> engine.adjacent(1)?.let { engine.start(it) }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                        if (engine.state == Stage.ERROR) engine.selected?.let { engine.start(it) } else engine.toggle()
                    else -> return false
                }
                return true
            }
        }
        return false
    }
    override fun onStart() { super.onStart(); engine.foreground() }
    override fun onStop() { engine.background(); super.onStop() }
    override fun onDestroy() { engine.close(); super.onDestroy() }

    @Composable private fun Screen() {
        val rules by services.store.rules.collectAsState()
        val prefs by settings.data.collectAsState(initial = emptyPreferences())
        val watches by db.watches().collectAsState(initial = emptyList())
        val stars by db.favorites().collectAsState(initial = emptyList())
        LaunchedEffect(prefs) {
            engine.autoNext = prefs[autoplay] ?: true
            engine.reconnect = prefs[reconnect] ?: true
            engine.height = prefs[quality] ?: 0
            engine.speed = prefs[speed] ?: 1f
        }
        BackHandler { back() }
        val root = Modifier.fillMaxSize().onPreviewKeyEvent { handleRemote(it.nativeKeyEvent) }
        if (engine.selected != null) {
            val playerFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { playerFocus.requestFocus() }
            Box(root.background(Color.Black).focusRequester(playerFocus).focusable()) {
                AndroidView(factory = { PlayerView(it).apply { controllerShowTimeoutMs = 3500; engine.attach(this) } },
                    modifier = Modifier.fillMaxSize())
                if (engine.state != Stage.PLAYING) {
                    val message = if (engine.state == Stage.ERROR) "${engine.error?.label} · 按确认键重试" else engine.state.label
                    Text(message,Modifier.padding(32.dp).background(Color(0xDA101820)).padding(12.dp),color = Color.White)
                }
            }
            return
        }
        val focus = remember { FocusRequester() }
        val item = detail
        Column(root.background(MaterialTheme.colorScheme.background).padding(36.dp,24.dp),
            verticalArrangement = Arrangement.spacedBy(15.dp)) {
            if (item != null) {
                val key = "${item.source}/${item.id}"
                val resume = watches.firstOrNull { it.episode.startsWith("$key/") }
                Text(item.title, fontSize = 26.sp)
                Text("共 ${item.episodes.size} 集 · 上下切集，左右快进快退，确认暂停")
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Button(onClick = {
                        engine.queue = item.episodes
                        engine.start(item.episodes.find { it.key == resume?.episode } ?: item.episodes.first())
                    },modifier = Modifier.focusRequester(focus)) { Text(if (resume == null) "立即播放" else "继续观看") }
                    Button(onClick = { lifecycleScope.launch {
                        if (key in stars) db.unstar(Favorite(key)) else db.star(Favorite(key))
                    } }) { Text(if (key in stars) "取消收藏" else "收藏") }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(10.dp)) {
                    items(item.episodes) { ep ->
                        Button(onClick = { engine.queue = item.episodes; engine.start(ep) }) { Text(ep.title) }
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (label in listOf("首页","分类","搜索","收藏","历史","设置")) {
                        Button(onClick = { page = label },modifier = if (page == label) Modifier.focusRequester(focus) else Modifier) {
                            Text(label)
                        }
                    }
                }
                if (page == "设置") SettingsPanel(prefs,rules)
                else {
                    if (rules.catalog.announcement.isNotBlank()) Text(rules.catalog.announcement,color = Color(0xFF9BD2C7))
                    if (update != null) Text("$apkStatus · 在设置中查看")
                    CatalogPanel(watches,stars,prefs,rules)
                }
            }
        }
        LaunchedEffect(item,page) { focus.requestFocus() }
    }

    @Composable private fun CatalogPanel(watches: List<Watch>, stars: List<String>, prefs: Preferences, rules: Rules) {
        var query by remember { mutableStateOf("") }
        var category by remember { mutableStateOf("") }
        if (page == "搜索" && rules.catalog.search) {
            BasicTextField(query,{ query = it.take(60) },Modifier.fillMaxWidth().background(Color(0xFF263C48)).padding(14.dp),
                textStyle = TextStyle(color = Color.White,fontSize = 18.sp),singleLine = true,
                decorationBox = { field -> if (query.isEmpty()) Text("输入片名"); field() })
            Text("最近搜索  " + prefs[searches].orEmpty().replace("\n","  "))
        }
        if (page == "分类") LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(adapters) { source -> Button(onClick = { category = source.source.id }) { Text(source.source.name) } }
        }
        val history = watches.map { it.episode.substringBeforeLast('/') }.distinct()
        val results = when (page) {
            "搜索" -> dramas.filter { rules.catalog.search && it.title.contains(query,true) }
            "分类" -> dramas.filter { category.isEmpty() || it.source == category }
            "收藏" -> dramas.filter { "${it.source}/${it.id}" in stars }
            "历史" -> history.mapNotNull { key -> dramas.find { "${it.source}/${it.id}" == key } }
            else -> dramas.sortedByDescending { "${it.source}/${it.id}" == history.firstOrNull() }
        }
        if (results.isEmpty()) {
            Text(if (dramas.isEmpty()) contentStatus else "没有匹配的作品")
            Button(onClick = { load() }) { Text("重新加载") }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp),contentPadding = PaddingValues(12.dp)) {
            items(results) { drama ->
                Button(onClick = {
                    detail = drama
                    if (page == "搜索" && query.isNotBlank()) lifecycleScope.launch {
                        settings.edit { it[searches] = (listOf(query) + it[searches].orEmpty().lines()).distinct().take(6).joinToString("\n") }
                    }
                }) {
                    drama.cover?.let { AsyncImage(it,null,Modifier.size(48.dp)) }
                    Text(drama.title + if ("${drama.source}/${drama.id}" in history) " · 继续观看" else "")
                }
            }
        }
    }

    @Composable private fun SettingsPanel(prefs: Preferences, rules: Rules) {
        val events by db.events().collectAsState(initial = emptyList())
        val cached by db.cachedBytes().collectAsState(initial = 0L)
        val next = prefs[autoplay] ?: true
        val retry = prefs[reconnect] ?: true
        val currentSpeed = prefs[speed] ?: 1f
        val currentHeight = prefs[quality] ?: 0
        val report = buildString {
            appendLine("网络 ${if (services.online()) "在线" else "未验证"} · GitHub $configStatus · 配置 v${rules.version}")
            appendLine("剧集 $contentStatus · 地址 ${engine.address} · 视频服务器 ${engine.server}")
            appendLine("最近播放 ${engine.lastPlayback} · 编码 ${engine.codec} · 最近错误 ${engine.error ?: "无"}")
            appendLine("重试 ${engine.retries} 次 · ${engine.recovery}")
            for (source in rules.catalog.sources) {
                val status = adapters.find { it.source.id == source.id }?.health
                val summary = when {
                    !source.enabled -> "已停用"
                    status == null || status.attempts == 0 -> "待检测"
                    else -> with(status) { "请求 $attempts · 成功 $percent% · 平均 ${averageMs}ms · $error" }
                }
                appendLine("${source.id} · $summary")
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(10.dp)) {
            item { Text("播放诊断   ·   映集 TV ${BuildConfig.VERSION_NAME}",fontSize = 22.sp) }
            item { Text(report) }
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { refresh(true) }) { Text("检查配置") }
                Button(onClick = { lifecycleScope.launch { configStatus = services.store.rollback(); services.record("配置",configStatus) } }) { Text("回滚配置") }
                Button(onClick = {
                    val text = report + events.joinToString("\n") { "${it.timestamp} ${it.trace} ${it.stage} ${it.detail}" }
                    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("诊断",text))
                    android.widget.Toast.makeText(this@MainActivity,"已复制脱敏报告",android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("复制脱敏报告") }
            } }
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { lifecycleScope.launch { settings.edit { it[autoplay] = !next } } }) { Text("连播 " + if (next) "开" else "关") }
                Button(onClick = { lifecycleScope.launch { settings.edit { it[reconnect] = !retry } } }) { Text("重连 " + if (retry) "开" else "关") }
                Button(onClick = { lifecycleScope.launch { settings.edit { it[speed] = if (currentSpeed >= 2) 1f else currentSpeed + .25f } } }) { Text("$currentSpeed 倍") }
                Button(onClick = { lifecycleScope.launch { settings.edit { it[quality] = when(currentHeight) { 0 -> 720; 720 -> 1080; else -> 0 } } } }) {
                    Text(if (currentHeight == 0) "自动画质" else "${currentHeight}p")
                }
            } }
            item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { lifecycleScope.launch { runCatching { MediaCache.sync(services,true) } } }) {
                    Text("清除缓存 ${cached / 1048576} MB")
                }
                Button(onClick = { checkApk() }) { Text("检查 APK") }
                update?.let { release ->
                    Button(enabled = !downloading, onClick = {
                        downloading = true
                        lifecycleScope.launch {
                            try { startActivity(releases.download(release)) }
                            catch (_: Exception) { apkStatus = "下载、验签或启动安装失败" }
                            finally { downloading = false }
                        }
                    }) { Text(if (downloading) "正在验证" else "下载并确认安装") }
                }
            } }
            item { Text(apkStatus + "\n" + update?.notes.orEmpty()) }
        }
    }
}
