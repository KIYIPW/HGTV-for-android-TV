package tv.hongg

import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import kotlinx.serialization.encodeToString

val configDir = File("remote-config")
val publicFile = File("android-tv/app/src/main/assets/config.pub")
fun localBundle() = BundleData(
    json.decodeFromString(configDir.resolve("manifest.json").readText()),
    fileNames.associateWith { configDir.resolve(it).readText() }
)

fun BundleData.sign(key: PrivateKey): BundleData {
    val header = manifest.copy(hashes = files.mapValues { it.value.toByteArray().sha256() })
    val signer = Signature.getInstance("SHA256withRSA")
    signer.initSign(key)
    signer.update(header.payload())
    return copy(manifest = header.copy(signature = Base64.getEncoder().encodeToString(signer.sign())))
}

fun main(args: Array<String>) {
    val operation = args.single()
    val bundle = localBundle()
    val client = File("android-tv/version.txt").readText().trim().toInt()
    if (operation == "initDev") {
        val privateFile = File(".local/dev.der")
        require(!privateFile.exists() && !publicFile.exists())
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(3072) }.generateKeyPair()
        privateFile.parentFile.mkdirs()
        privateFile.writeBytes(pair.private.encoded)
        publicFile.parentFile.mkdirs()
        publicFile.writeText(Base64.getEncoder().encodeToString(pair.public.encoded))
    }
    val key = publicFile.readText()
    if (operation == "probe") {
        val rules = bundle.validate(key, client)
        kotlinx.coroutines.runBlocking {
            val samples = rules.providers().filterIsInstance<Samples>().single()
            val api = web(rules.network.timeoutMs)
            for (episode in samples.getEpisodes("demo")) {
                val source = samples.resolvePlayback(episode)
                val start = System.nanoTime()
                val header = api.read(source.url,range = "bytes=0-511").use { response ->
                    response.source().readByteString(512).utf8()
                }
                val expected = mapOf("mp4" to "ftyp","dash" to "<MPD","hls" to "#EXTM3U")
                check(header.contains(expected.getValue(episode.id)))
                println("${episode.id}: header verified in ${(System.nanoTime() - start)/1000000} ms")
            }
        }
    } else if (operation == "tvFixtures") {
        // Never use the production signing environment for simulated releases.
        val dev = KeyFactory.getInstance("RSA").generatePrivate(
            PKCS8EncodedKeySpec(File(".local/dev.der").readBytes()))
        val seed = bundle.validate(key, client)
        val source = Source("fixture","验收片","catalog",true,1,"https://catalog.example.org/list",false,1)
        val output = File("android-tv/app/build/generated/configFixtures").apply { mkdirs() }
        for ((index, field) in listOf("url", "media", "missing", "media").withIndex()) {
            val version = seed.version + index + 1
            val files = bundle.files + mapOf(
                "sources.json" to json.encodeToString(Catalog(listOf(source), "回环测试", false)),
                "resolver-profile.json" to json.encodeToString(seed.profile.copy(url = field)),
                "playback.json" to json.encodeToString(seed.playback.copy(
                    mode = if (index == 3) "fast" else "balanced", autoReconnect = true)),
                "update.json" to json.encodeToString(Updates(false, "stable"))
            )
            val next = BundleData(bundle.manifest.copy(version = version), files).sign(dev)
            next.validate(key, client)
            output.resolve("fixture$index.json").writeText(json.encodeToString(next))
        }
    } else if (operation == "verify") {
        bundle.validate(key, client)
    } else {
        require(operation in setOf("sign","initDev"))
        val keyPath = System.getenv("TV_CONFIG_KEY") ?: ".local/dev.der"
        val privateKey = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(File(keyPath).readBytes()))
        val signed = bundle.sign(privateKey)
        signed.validate(key, client)
        configDir.resolve("manifest.json").writeText(json.encodeToString(signed.manifest) + "\n")
    }
    println("Validated configuration v${bundle.manifest.version} for client $client")
}
