package tv.hongg

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlin.test.*

class TransportTest {
    @Test fun interruptedPublicationAndNetworkRecovery() = runBlocking {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val publicKey = Base64.getEncoder().encodeToString(keys.public.encoded)
        val local = localBundle()
        val seed = local.copy(manifest = local.manifest.copy(version = 1,activeFrom = 0,minClient = 1,maxClient = 5))
            .sign(keys.private)
        val fixed = seed.copy(manifest = seed.manifest.copy(version = 2)).sign(keys.private)
        val files = java.util.concurrent.ConcurrentHashMap(fixed.files)
        files["manifest.json"] = json.encodeToString(fixed.manifest)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val content = files[exchange.requestURI.path.drop(1)]?.toByteArray()
            if (content == null) exchange.sendResponseHeaders(503,-1)
            else {
                exchange.sendResponseHeaders(200,content.size.toLong())
                exchange.responseBody.use { it.write(content) }
            }
            exchange.close()
        }
        server.start()
        try {
            val api = web(3000)
            val base = "http://127.0.0.1:${server.address.port}/"
            var now = System.currentTimeMillis()
            var saves = 0
            val store = RuleStore(seed, publicKey, 1, { saves++ }, { file -> api.text(base + file) }, { true }, { now })
            files.remove("network.json")
            assertTrue(store.check().contains("503"))
            assertEquals(0, saves)
            files["network.json"] = "{}"
            now += 61000
            assertTrue(store.check().contains("CONFIG_INVALID"))
            assertEquals(1L,store.rules.value.version)
            files["network.json"] = fixed.files.getValue("network.json")
            now += 61000
            assertTrue(store.check().contains("v2"))
            assertEquals(2L,store.rules.value.version)
            assertEquals(1, saves)
        } finally {
            server.stop(0)
        }
    }
}
