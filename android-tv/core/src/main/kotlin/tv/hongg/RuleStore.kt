package tv.hongg

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
data class History(val highest: Long, val versions: List<BundleData>)

class RuleStore(
    private val bundled: BundleData,
    private val publicKey: String,
    private val client: Int,
    private val persist: suspend (String) -> Unit,
    private val fetch: suspend (String) -> String,
    private val probe: suspend (Rules) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val lock = Mutex()
    private val active = MutableStateFlow(validate(bundled))
    val rules = active.asStateFlow()
    private var history = History(active.value.version, listOf(bundled))
    private var lastAttempt: Long? = null

    private fun validate(bundle: BundleData) = bundle.validate(publicKey, client, now())

    suspend fun restore(raw: String?) = lock.withLock {
        if (raw == null) return@withLock
        val saved = runCatching { json.decodeFromString<History>(raw) }.getOrNull() ?: return@withLock
        val valid = saved.versions.filter { runCatching { validate(it) }.isSuccess }
        if (saved.highest < bundled.manifest.version || valid.isEmpty()) return@withLock
        history = History(saved.highest, valid)
        active.value = validate(valid.first())
    }

    private suspend fun commit(next: History) {
        val candidate = validate(next.versions.first())
        persist(json.encodeToString(next))
        history = next
        active.value = candidate
    }

    suspend fun rollback(): String = lock.withLock {
        if (history.versions.size < 2) return@withLock "没有更早的有效版本"
        commit(history.copy(versions = history.versions.drop(1)))
        "已回滚到 v${active.value.version}"
    }

    private fun remaining(time: Long, manual: Boolean): Long {
        val elapsed = time - (lastAttempt ?: return 0)
        val minimum = if (manual) 5000L else 60000L
        return if (elapsed in 0 until minimum) minimum - elapsed else 0
    }

    suspend fun automaticCheckDelayMs() = lock.withLock { remaining(now(), false) }

    suspend fun check(manual: Boolean = false): String = lock.withLock {
        val time = now()
        if (remaining(time, manual) > 0) return@withLock "检查间隔过短"
        lastAttempt = time
        try {
            val manifest = json.decodeFromString<Manifest>(fetch("manifest.json"))
            manifest.verify(publicKey, client, time)
            if (manifest.version <= history.highest) return@withLock "已连接，暂无新配置"
            val bundle = BundleData(manifest, fileNames.associateWith { fetch(it) })
            val candidate = validate(bundle)
            if (!probe(candidate)) return@withLock "来源探测失败，保留当前配置"
            commit(History(manifest.version, listOf(bundle) + history.versions.take(4)))
            "已应用 v${manifest.version}"
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: retrofit2.HttpException) {
            "CONFIG_UPDATE_FAILED · HTTP ${e.code()}，使用本地配置"
        } catch (_: java.io.IOException) {
            "CONFIG_UPDATE_FAILED · 无法连接，使用本地配置"
        } catch (_: Exception) {
            "CONFIG_INVALID · 校验或保存失败，保留当前配置"
        }
    }
}
