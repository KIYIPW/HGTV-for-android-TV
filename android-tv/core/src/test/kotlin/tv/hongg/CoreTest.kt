package tv.hongg

import java.io.IOException
import java.security.KeyPairGenerator
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlin.test.*
import okhttp3.ResponseBody.Companion.toResponseBody

class CoreTest {
    private val initial = localBundle()
    private val client = java.io.File("android-tv/version.txt").readText().trim().toInt()
    private val rules = initial.validate(publicFile.readText(), client)

    @Test fun publishedRulesMatchInstalledTrustRoot() {
        val assets = publicFile.parentFile
        val seed = BundleData(json.decodeFromString(assets.resolve("manifest.json").readText()),
            fileNames.associateWith { assets.resolve(it).readText() })
        val bundled = seed.validate(publicFile.readText(), client)
        assertTrue(rules.version >= bundled.version)
        if (rules.version == bundled.version) assertEquals(seed, initial)
    }

    @Test fun integrityAndCompatibility() {
        assertFails { initial.validate(publicFile.readText(), 0) }
        assertFails { initial.copy(files = initial.files + ("network.json" to "{}")).validate(publicFile.readText(),client) }
        assertFails { initial.manifest.copy(version = initial.manifest.version + 1).verify(publicFile.readText(),client,Long.MAX_VALUE) }
        assertFails { rules.copy(network = rules.network.copy(retries = 999)) }
        assertFails { rules.copy(playback = rules.playback.copy(engine = "javascript")) }
        assertFails { rules.copy(catalog = rules.catalog.copy(sources = listOf(rules.catalog.sources.first().copy(address = "http://example.org")))) }
    }

    @Test fun mappingRepairAndOfflineRestore() = runBlocking {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val key = Base64.getEncoder().encodeToString(pair.public.encoded)
        val profile = Profile("items","id","title","episodes","url","zh-CN",50)
        fun revision(version: Long, field: String) = initial.copy(
            manifest = initial.manifest.copy(version = version),
            files = initial.files + ("resolver-profile.json" to json.encodeToString(profile.copy(url = field)))
        ).sign(pair.private)
        val first = revision(1,"old")
        var remote = revision(2,"media")
        var persisted: String? = null
        var clock = System.currentTimeMillis()
        var offline = false
        val api = object : Web {
            override suspend fun read(url: String, query: Map<String,String>, range: String?) =
                """{"items":[{"id":"a","title":"Test","episodes":[{"id":"b","title":"One","media":"https://example.org/video.mp4","format":"mp4"}]}]}""".toResponseBody()
        }
        fun provider(r: Rules) = JsonCatalog(r.catalog.sources.first().copy(adapter = "catalog"), r, api)
        fun store() = RuleStore(first, key, client, { persisted = it }, { name ->
            if (offline) throw IOException()
            if (name == "manifest.json") json.encodeToString(remote.manifest) else remote.files.getValue(name)
        }, { runCatching { provider(it).checkHealth() }.getOrDefault(false) }, { clock })
        val app = store()
        val snapshot = app.rules.value
        assertFails { provider(snapshot).checkHealth() }
        assertTrue(app.check().contains("v2"))
        assertTrue(provider(app.rules.value).checkHealth())
        assertEquals(1L,snapshot.version)
        assertTrue(app.check().contains("间隔"))
        assertEquals(60000L, app.automaticCheckDelayMs())
        clock += 59999
        assertEquals(1L, app.automaticCheckDelayMs())
        clock++
        assertEquals(0L, app.automaticCheckDelayMs())
        offline = true
        clock += 61000
        val restored = store()
        restored.restore(persisted)
        assertTrue(restored.check().contains("CONFIG_UPDATE_FAILED"))
        assertEquals(2L,restored.rules.value.version)
        offline = false
        clock += 61000
        remote = revision(3,"missing")
        assertTrue(restored.check().contains("探测失败"))
        clock += 61000
        remote = revision(4,"media").let { it.copy(files = it.files + ("network.json" to "{}")) }
        assertTrue(restored.check().contains("CONFIG_INVALID"))
        assertEquals(2L,restored.rules.value.version)
        restored.rollback()
        remote = revision(2,"media")
        clock += 61000
        restored.check()
        assertEquals(1L,restored.rules.value.version)
    }

    @Test fun backupRequiresExactSignedIdentity() {
        val first = rules.catalog.sources.first().copy(id = "a", adapter = "catalog")
        val second = first.copy(id = "b")
        val episode = Episode("a","show","one","第一集")
        val mapping = Mirror(episode.key,"b/other/11",true)
        val catalog = Catalog(listOf(first,second),"",true,listOf(mapping))
        assertEquals("b/other/11",rules.copy(catalog = catalog).catalog.backup(episode)?.key)
        assertNull(catalog.backup(episode.copy(id = "two")))
        assertNull(catalog.copy(sources = listOf(first,second.copy(enabled = false))).backup(episode))
        assertFails { rules.copy(catalog = catalog.copy(mirrors = listOf(mapping.copy(authorized = false)))) }
    }

    @Test fun boundedRecovery() {
        val net = Network(10000,4,1000,30000,60)
        listOf(1000,2000,4000,8000).forEachIndexed { i, base ->
            assertTrue(net.retryDelay(SourceError.NETWORK_TIMEOUT,i,0)!! in base..base+200)
        }
        assertNull(net.retryDelay(SourceError.NETWORK_TIMEOUT,4,0))
        assertNull(net.retryDelay(SourceError.NETWORK_TIMEOUT,0,29999))
        listOf(401,403,404,429).forEach { assertNull(net.retryDelay(classify(IOException(),it),0,0)) }
        assertNull(net.retryDelay(SourceError.UNSUPPORTED_CODEC,0,0))
    }

    @Test fun circuitRechecksBeforeRecovery() = runBlocking {
        var attempts = 0
        var probes = 0
        var time = 0L
        val fake = object : ContentProvider {
            override val source = rules.catalog.sources.first()
            override suspend fun getHome(): List<Drama> {
                if (++attempts <= 3) throw IOException()
                return emptyList()
            }
            override suspend fun resolvePlayback(episode: Episode): PlaybackSource = error("unused")
            override suspend fun checkHealth(): Boolean { probes++; return true }
        }
        val guarded = GuardedProvider(fake, SourceHealth(), {}, { time })
        repeat(4) { assertFails { guarded.getHome() } }
        assertEquals(3,attempts)
        time += 60001
        guarded.getHome()
        assertEquals(1,probes)
        assertEquals(0,guarded.health.consecutive)
    }
}
