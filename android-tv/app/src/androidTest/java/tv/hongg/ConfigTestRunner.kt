package tv.hongg

import android.app.Application
import android.app.Instrumentation
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import retrofit2.Retrofit

// This application and its isolated trust anchor exist only in the instrumentation APK.
class ConfigTestRunner : AndroidJUnitRunner() {
    override fun newApplication(cl: ClassLoader, name: String, context: Context): Application =
        Instrumentation.newApplication(FixtureApplication::class.java, context)
}

class FixtureApplication : TvApplication() {
    lateinit var isolated: Services
    override val services: Services get() = isolated
}

class FixtureEndpoint(context: Context) : AutoCloseable {
    private val offset = AtomicLong()
    fun now() = System.currentTimeMillis() + offset.get()
    private val bundles = List(4) { i ->
        context.assets.open("fixture$i.json").bufferedReader().use { json.decodeFromString<BundleData>(it.readText()) }
    }
    @Volatile var index = 0
    @Volatile var field = "url"
    @Volatile var tamper = false
    @Volatile var offline = false
    @Volatile var disconnect = false
    val expireNext = AtomicBoolean()
    val version get() = bundles[index].manifest.version
    private val server = MockWebServer()
    val web: Web

    init {
        val certificate = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("127.0.0.1").build()
        val local = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(local.sslSocketFactory(), false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = requireNotNull(request.requestUrl)
                if (url.encodedPath == "/list") {
                    require(url.queryParameter("limit") != null && url.queryParameter("lang") != null)
                    val media = "https://storage.googleapis.com/exoplayer-test-media-0/BigBuckBunny_320x180.mp4"
                    val expires = if (expireNext.getAndSet(false)) 1L else System.currentTimeMillis() + 120000
                    return MockResponse().setBody("""{"items":[{"id":"test","title":"Test","episodes":[
                        {"id":"a","title":"A","format":"mp4","$field":"$media"},
                        {"id":"b","title":"B","format":"mp4","$field":"$media","expiresAt":$expires}
                    ]}]}""")
                }
                if (disconnect) return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                if (offline) return MockResponse().setResponseCode(503)
                if (!url.encodedPath.startsWith("/test/fixture/config-live/remote-config/"))
                    return MockResponse().setResponseCode(404)
                val bundle = bundles[index]
                val body = when (val file = url.pathSegments.last()) {
                    "manifest.json" -> json.encodeToString(if (tamper)
                        bundle.manifest.copy(version = bundle.manifest.version + 100) else bundle.manifest)
                    else -> bundle.files.getValue(file)
                }
                return MockResponse().setBody(body)
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
            .proxy(java.net.Proxy.NO_PROXY)
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1)).retryOnConnectionFailure(false)
            .addInterceptor { chain ->
                val request = chain.request()
                require(request.url.host in setOf("raw.githubusercontent.com","catalog.example.org"))
                val url = request.url.newBuilder().host("127.0.0.1").port(server.port).build()
                chain.proceed(request.newBuilder().url(url).build())
            }.build()
        web = Retrofit.Builder().baseUrl("https://127.0.0.1/").client(client).build().create(Web::class.java)
    }

    fun advance() { offset.addAndGet(61000) }
    override fun close() = server.shutdown()
}
