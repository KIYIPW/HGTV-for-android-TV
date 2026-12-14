package tv.hongg

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import androidx.media3.ui.PlayerView
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test
import java.util.UUID

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ConfigRecoveryTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val app = runner.targetContext.applicationContext as FixtureApplication
    private fun report(message: String) {
        runner.sendStatus(2, Bundle().apply { putString("stream","\n$message\n") })
    }

    private fun surface(view: View): PlayerView? = when (view) {
        is PlayerView -> view
        is ViewGroup -> view.children.firstNotNullOfOrNull { surface(it) }
        else -> null
    }

    private suspend fun await(message: String, timeout: Long = 35000, condition: suspend () -> Boolean) {
        try {
            withTimeout(timeout) { while (!condition()) delay(150) }
        } catch (e: TimeoutCancellationException) {
            val logs = app.services.library.events().first().take(5).map { it.detail }
            throw AssertionError("Timeout: $message $logs", e)
        }
    }

    @Test fun repairAndRollback() = runBlocking {
        val name = "config-test-${UUID.randomUUID()}.db"
        FixtureEndpoint(runner.context).use { host ->
            fun services() = Services(app, "test/fixture", name, { host.web }, host::now)
            val data = services()
            app.isolated = data
            val store = data.store
            val intent = Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val screen = runner.startActivitySync(intent) as MainActivity
            try {
                await("signed startup") { store.rules.value.version == host.version }
                await("catalog") { data.library.read("health/${host.version}/fixture") != null }
                check(store.check() == "检查间隔过短")
                report("Startup v${host.version} and rate limit OK")
                delay(650)
                runner.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
                runner.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
                delay(600)
                // Only the catalog changes. The release is picked up by the player's failure callback.
                host.field = "media"
                runner.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
                await("original mapping fails") {
                    withContext(Dispatchers.Main) {
                        screen.engine.state == Stage.ERROR && screen.engine.error == SourceError.CONTENT_API_ERROR
                    }
                }
                check(store.rules.value.version == host.version)
                val started = android.os.SystemClock.elapsedRealtime()
                host.index = 1
                // Keep wall clock time and send no more keys until the player recovers.
                await("automatic repair", 85000) { store.rules.value.version == host.version }
                report("Signed repair served after failure, auto-applied after ${android.os.SystemClock.elapsedRealtime() - started} ms")
                await("video playback") {
                    withContext(Dispatchers.Main) {
                        screen.engine.state == Stage.PLAYING && screen.engine.codec.startsWith("video/") &&
                            screen.engine.recovery == "恢复成功"
                    }
                }
                check(data.library.events().first().any { it.stage == "RESOLVING_SOURCE" && "CONTENT_API_ERROR" in it.detail })
                val player = withContext(Dispatchers.Main) { checkNotNull(surface(screen.window.decorView)?.player) }
                val before = withContext(Dispatchers.Main) { player.currentPosition }
                val repaired = host.version
                report("url -> media: auto-repaired v$repaired, codec=${screen.engine.codec}, retry=${screen.engine.retries}")
                host.index = 2
                host.tamper = true
                host.advance()
                check(store.check().contains("CONFIG_INVALID"))
                host.tamper = false
                host.advance()
                check(store.check().contains("来源探测失败"))
                check(store.rules.value.version == repaired)
                report("Rejected wrong signature and signed broken mapping")
                host.index = 3
                host.advance()
                check(store.check().contains("已应用"))
                check(store.rules.value.playback.mode == "fast")
                host.offline = true
                host.advance()
                check(store.check().contains("503"))
                delay(1500)
                withContext(Dispatchers.Main) {
                    check(surface(screen.window.decorView)?.player === player && player.isPlaying)
                    check(player.currentPosition > before)
                    report("Live update v${host.version}, HTTP 503: same player $before -> ${player.currentPosition} ms")
                }
                host.expireNext.set(true)
                runner.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
                await("expired second episode") {
                    withContext(Dispatchers.Main) {
                        val engine = screen.engine
                        engine.selected?.id == "b" && engine.error == SourceError.SOURCE_EXPIRED &&
                            engine.state == Stage.PLAYING && engine.recovery == "恢复成功"
                    }
                }
                report("Episode B: expired URL discarded, refreshed and playing, retry=${screen.engine.retries}")
                check(store.rollback().contains("v$repaired"))
                // Open an independent Room connection and restore the persisted last good snapshot.
                val reopened = services()
                try {
                    reopened.store.restore(reopened.library.read("history"))
                    check(reopened.store.rules.value.version == repaired)
                    host.disconnect = true
                    check(reopened.store.check().contains("无法连接"))
                    val provider = reopened.providers(reopened.store.rules.value).single()
                    check(provider.resolvePlayback(provider.getHome().single().episodes.first()).fresh())
                    host.disconnect = false
                    host.offline = false
                    host.advance()
                    check(reopened.store.check().contains("暂无新配置"))
                    check(reopened.store.rules.value.version == repaired)
                    report("Rollback v$repaired, offline Room restore, URL resolution and replay guard OK")
                } finally {
                    reopened.scope.cancel()
                    reopened.database.close()
                }
            } finally {
                runner.runOnMainSync { screen.finish() }
                runner.waitForIdleSync()
                data.scope.cancel()
                data.database.close()
                app.deleteDatabase(name)
            }
        }
    }
}
