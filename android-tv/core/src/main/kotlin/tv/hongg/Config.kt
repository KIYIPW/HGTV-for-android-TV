package tv.hongg

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl

val fileNames = listOf("sources", "resolver-profile", "playback", "network", "compatibility", "update")
    .map { "$it.json" }
val json = Json { prettyPrint = true }
fun ByteArray.sha256() = MessageDigest.getInstance("SHA-256").digest(this)
    .joinToString("") { "%02x".format(it) }

@Serializable
data class Manifest(
    val schema: Int, val version: Long, val minClient: Int, val maxClient: Int,
    val activeFrom: Long, val hashes: Map<String, String>, val signature: String
) {
    fun payload() = buildString {
        append("HonggTV/$schema/$version/$minClient/$maxClient/$activeFrom\n")
        for (file in fileNames) append("$file=${hashes.getValue(file)}\n")
    }.toByteArray()

    fun verify(publicKey: String, client: Int, now: Long) {
        require(schema == 1 && version > 0 && minClient >= 1 && client in minClient..maxClient)
        require(activeFrom in 0..now && hashes.keys == fileNames.toSet())
        require(hashes.values.all { it.matches(Regex("[0-9a-f]{64}")) })
        val key = X509EncodedKeySpec(Base64.getDecoder().decode(publicKey.trim()))
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(KeyFactory.getInstance("RSA").generatePublic(key))
        verifier.update(payload())
        require(verifier.verify(Base64.getDecoder().decode(signature)))
    }
}

@Serializable data class Source(
    val id: String, val name: String, val adapter: String, val enabled: Boolean,
    val priority: Int, val address: String, val allowCache: Boolean, val apiVersion: Int
)
@Serializable data class Mirror(val from: String, val to: String, val authorized: Boolean)
@Serializable data class Catalog(
    val sources: List<Source>, val announcement: String, val search: Boolean,
    val mirrors: List<Mirror> = emptyList()
) {
    fun backup(episode: Episode): Episode? {
        val mapping = mirrors.singleOrNull { it.authorized && it.from == episode.key } ?: return null
        val (source, drama, id) = mapping.to.split('/')
        if (sources.none { it.enabled && it.id == source }) return null
        return Episode(source, drama, id, episode.title)
    }
}
@Serializable data class Profile(
    val items: String, val id: String, val title: String, val episodes: String,
    val url: String, val language: String, val limit: Int
)
@Serializable data class Playback(
    val formatOrder: List<String>, val engine: String, val mode: String, val minBufferMs: Int,
    val maxBufferMs: Int, val preloadSeconds: Int, val autoNext: Boolean, val autoReconnect: Boolean,
    val cacheMb: Int
)
@Serializable data class Network(
    val timeoutMs: Int, val retries: Int, val baseDelayMs: Long, val budgetMs: Long, val checkMinutes: Int
)
@Serializable data class Compatibility(
    val preferAvc: Boolean, val maxHeight: Int, val lowMemoryHeight: Int, val decoderFallback: Boolean
)
@Serializable data class Updates(val checkApk: Boolean, val channel: String)

data class Rules(
    val version: Long, val catalog: Catalog, val profile: Profile, val playback: Playback,
    val network: Network, val compatibility: Compatibility, val updates: Updates
) {
    init {
        val sources = catalog.sources
        require(sources.size in 1..16 && sources.distinctBy { it.id }.size == sources.size)
        require(catalog.announcement.length <= 200)
        require(catalog.mirrors.size <= 200 && catalog.mirrors.distinctBy { it.from }.size == catalog.mirrors.size)
        for (mapping in catalog.mirrors) {
            require(mapping.authorized && mapping.from.substringBefore('/') != mapping.to.substringBefore('/'))
            for (key in listOf(mapping.from, mapping.to)) {
                require(key.matches(Regex("[a-z0-9_-]{1,32}(/[A-Za-z0-9_-]{1,64}){2}")))
                require(sources.any { it.id == key.substringBefore('/') && it.adapter == "catalog" })
            }
        }
        sources.forEach {
            require(it.id.matches(Regex("[a-z0-9_-]{1,32}")) && it.name.length in 1..60)
            require(it.apiVersion == 1 && it.priority in 0..100)
            require(it.adapter in listOf("samples", "catalog"))
            val address = it.address.toHttpUrl()
            require(address.isHttps && address.username.isEmpty() && address.password.isEmpty())
            require(address.query == null && address.fragment == null && address.port == 443)
            if (it.adapter == "samples") require(it.address.endsWith("/"))
        }
        with(profile) {
            require(listOf(items,id,title,episodes,url).all { it.matches(Regex("[a-zA-Z_][a-zA-Z0-9_]{0,39}")) })
            require(language in listOf("zh-CN","zh-TW","en") && limit in 1..100)
        }
        with(playback) {
            require(formatOrder.size == 3 && formatOrder.toSet() == setOf("mp4","dash","hls"))
            require(engine in listOf("media3","compatible") && mode in listOf("fast","balanced","stable"))
            require(minBufferMs in 5000..60000 && maxBufferMs in minBufferMs..120000)
            require(preloadSeconds in 0..90 && cacheMb in 0..512)
        }
        with(network) {
            require(timeoutMs in 2000..30000 && retries in 0..6 && baseDelayMs in 250..5000)
            require(budgetMs in 1000..90000 && checkMinutes in 15..1440)
        }
        require(compatibility.maxHeight in 360..4320 && compatibility.lowMemoryHeight in 360..1080)
        require(updates.channel == "stable")
    }
}

@Serializable data class BundleData(val manifest: Manifest, val files: Map<String, String>) {
    fun validate(key: String, client: Int, now: Long = System.currentTimeMillis()): Rules {
        manifest.verify(key, client, now)
        require(files.keys == fileNames.toSet())
        files.forEach { (name, value) ->
            require(value.toByteArray().sha256() == manifest.hashes[name])
        }
        return Rules(manifest.version, decode("sources"), decode("resolver-profile"),
            decode("playback"), decode("network"), decode("compatibility"), decode("update"))
    }

    private inline fun <reified T> decode(name: String): T =
        json.decodeFromString(files.getValue("$name.json"))
}
