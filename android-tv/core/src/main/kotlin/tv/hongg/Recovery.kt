package tv.hongg

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlin.random.Random

@Serializable
data class SourceHealth(
    val successes: Int = 0, val failures: Int = 0, val consecutive: Int = 0,
    val lastSuccess: Long = 0, val lastFailure: Long = 0, val totalMs: Long = 0,
    val error: String = ""
) {
    val attempts get() = successes + failures
    val averageMs get() = totalMs / attempts.coerceAtLeast(1)
    val percent get() = successes * 100L / attempts.coerceAtLeast(1)
}

class GuardedProvider(
    private val delegate: ContentProvider,
    initial: SourceHealth,
    private val save: suspend (SourceHealth) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis
) : ContentProvider by delegate {
    private val lock = Mutex()
    var health = initial
        private set

    private suspend fun <T> attempt(block: suspend () -> T): T = lock.withLock {
        val start = clock()
        if (health.consecutive >= 3 && start - health.lastFailure in 0L..59999L)
            throw SourceFailure(SourceError.SERVER_UNAVAILABLE)
        try {
            if (health.consecutive >= 3 && !delegate.checkHealth())
                throw SourceFailure(SourceError.SOURCE_EMPTY)
            val result = block()
            health = health.copy(successes = health.successes + 1, consecutive = 0, lastSuccess = clock(),
                totalMs = health.totalMs + clock() - start, error = "")
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            health = health.copy(failures = health.failures + 1, consecutive = health.consecutive + 1,
                lastFailure = clock(), error = classify(e).name, totalMs = health.totalMs + clock() - start)
            throw e
        } finally {
            save(health)
        }
    }

    override suspend fun getHome() = attempt { delegate.getHome() }
    override suspend fun resolvePlayback(episode: Episode) = attempt { delegate.resolvePlayback(episode) }
    override suspend fun refreshPlayback(episode: Episode) = attempt { delegate.refreshPlayback(episode) }
}

fun Network.retryDelay(error: SourceError, retriesUsed: Int, elapsedMs: Long): Long? {
    if (!error.retryable || retriesUsed >= retries) return null
    val delay = (baseDelayMs shl retriesUsed) + Random.nextLong(0, 201)
    return delay.takeIf { it + elapsedMs <= budgetMs }
}
